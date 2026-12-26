package it.timeapp

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

private const val MINUTE = 60_000L
private val groupOnly = Rule()

data class Decision(val block: Block? = null, val delayMs: Long? = null)

class Engine(
    var config: Config,
    val usage: MutableMap<String, Usage> = mutableMapOf(),
    private val onDayClosed: ((DailyUsage) -> Unit)? = null
) {
    var active: String? = null
        private set
    var emergencyActive = false
        private set
    private var interrupted: String? = null
    private val interruptedOpenings = mutableSetOf<String>()
    private var lastElapsed = 0L

    fun step(
        pkg: String?, now: Long, elapsed: Long, zone: ZoneId = ZoneId.systemDefault(),
        emergency: Boolean = false
    ): Decision {
        val previous = active
        val leavingEmergency = emergencyActive && previous != pkg
        if (pkg != interrupted) {
            interrupted = null
            interruptedOpenings.clear()
        }
        val individual = pkg?.let { config.rules[it] }?.takeIf { it.enabled }
        val groups = if (pkg == null) emptyList() else config.groups.filter { it.rule.enabled && pkg in it.apps }
        val monitored = individual != null || groups.isNotEmpty()
        if (previous == null && !monitored) return Decision()

        val local = Instant.ofEpochMilli(now).atZone(zone)
        val day = local.toLocalDate()
        val date = day.toEpochDay()
        val midnight = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

        // Charge the previous app before checking a shared budget on the next one.
        if (previous != null) {
            val old = usage.getValue(previous)
            val delta = (elapsed - lastElapsed).coerceAtLeast(0)
            val today = if (old.date == date) delta else {
                minOf(delta, now - day.atStartOfDay(zone).toInstant().toEpochMilli())
            }
            val u = old.onDay(previous, day, zone, delta - today)
            val charged = u.copy(millis = u.millis + today, sessionMs = u.sessionMs + delta)
            val rule = config.rules[previous]?.takeIf { it.enabled } ?: groupOnly
            usage[previous] = if (pkg == previous) charged
                else charged.leave(rule, local, now, elapsed)

            // Group minutes come from the members. Only session state and openings are shared.
            for (group in config.groups) {
                if (!group.rule.enabled || previous !in group.apps) continue
                val key = group.usageKey
                val counter = usage[key] ?: continue
                val updated = counter.copy(sessionMs = counter.sessionMs + delta)
                usage[key] = if (pkg in group.apps && !leavingEmergency) updated
                    else updated.leave(group.rule, local, now, elapsed)
            }
            active = null
            emergencyActive = false
        }
        if (pkg == null || !monitored) return Decision()

        val app = usage[pkg]?.onDay(pkg, day, zone) ?: Usage(date = date)
        val limits = ArrayList<Limit>(groups.size + 1)
        limits.add(Limit(pkg, individual ?: groupOnly, app, previous == pkg, pkg,
            local, now, elapsed, app.millis))
        for (group in groups) {
            val key = group.usageKey
            val stored = usage[key]
            val counter = when {
                stored == null -> Usage(date = date, opens = group.opensToday(usage, date))
                stored.date != date -> stored.copy(date = date, opens = 0)
                else -> stored
            }
            val used = if (group.rule.daily > 0) group.apps.sumOf { member ->
                usage[member]?.takeIf { it.date == date }?.millis ?: 0L
            } else 0L
            val continuing = previous in group.apps && !leavingEmergency && counter.lastPackage == previous
            limits.add(Limit(key, group.rule, counter, continuing, pkg, local, now, elapsed,
                used, group.name))
        }

        // Check every applicable rule before granting (and counting) an opening.
        val denied = if (emergency) null else {
            limits.firstOrNull { it.reason == BlockReason.GROUP } ?: limits.firstOrNull { it.reason != null }
        }
        if (denied != null) {
            interrupted = pkg
            var earliest = now
            for (limit in limits) {
                if (limit.sameOpening) interruptedOpenings.add(limit.key)
                val u = limit.counter
                usage[limit.key] = when {
                    limit.reason != null -> u.copy(leftAt = -1, sessionMs = 0, pauseUntil = limit.pause)
                    limit.continuing -> u.copy(leftAt = elapsed)
                    else -> u
                }
                if (limit.dailyLeft <= 0) earliest = maxOf(earliest, midnight)
                earliest = maxOf(earliest, limit.pause)
            }
            var retry = limits.retryAt(local, earliest)
            // A different rule may reopen while the last permitted opening is still in grace.
            val candidate = retry?.toInstant()?.toEpochMilli()
            if (candidate != null && candidate < midnight && limits.any {
                    it.opensUsed && !usage.getValue(it.key).canResume(it.rule, local.zone,
                        candidate, elapsed + (candidate - now))
                }) retry = limits.retryAt(local, midnight)
            return Decision(block = Block(requireNotNull(denied.reason), local, retry, denied.groupName))
        }

        fun Limit.resumesOpening() = sameOpening || emergency && key in interruptedOpenings
        var delay = midnight - now
        for (limit in limits) {
            val u = limit.counter
            // An app without an individual rule follows the strictest active group’s re-entry policy.
            val resume = if (individual == null && limit.groupName == null) {
                limits.all { it.groupName == null || it.resumesOpening() }
            } else limit.resumesOpening()
            usage[limit.key] = u.copy(
                opens = if (resume) u.opens else u.opens + 1,
                sessionMs = limit.session, leftAt = -1, pauseUntil = if (emergency) u.pauseUntil else 0,
                lastPackage = if (limit.groupName == null) null else pkg
            )
            if (!emergency) {
                delay = minOf(delay, limit.dailyLeft)
                val rule = limit.rule
                if (rule.session > 0) delay = minOf(delay, rule.session * MINUTE - limit.session)
                val end = rule.nextState(local, now + delay, allowed = false)
                if (end != null) delay = end - now
            }
        }
        interrupted = null
        interruptedOpenings.clear()
        active = pkg
        emergencyActive = emergency
        lastElapsed = elapsed
        return Decision(delayMs = delay)
    }

    private fun Usage.leave(rule: Rule, local: ZonedDateTime, now: Long, elapsed: Long) = when {
        rule.session > 0 && sessionMs >= rule.session * MINUTE ->
            copy(sessionMs = 0, leftAt = -1, pauseUntil = now + rule.pause * MINUTE)
        !emergencyActive && rule.allows(local) -> copy(leftAt = elapsed)
        else -> copy(leftAt = -1, sessionMs = 0)
    }

    private fun Usage.onDay(pkg: String, day: LocalDate, zone: ZoneId, carry: Long = 0): Usage {
        if (date == day.toEpochDay()) return this
        if (onDayClosed != null) {
            // A delayed midnight event can span more than one local day, including a DST change.
            var remaining = carry
            var previous = day.minusDays(1)
            while (remaining > 0 && previous.toEpochDay() > date) {
                val start = previous.atStartOfDay(zone)
                val length = start.until(previous.plusDays(1).atStartOfDay(zone), ChronoUnit.MILLIS)
                val part = minOf(remaining, length)
                if (part > 0) onDayClosed(DailyUsage(pkg, previous, part, 0))
                remaining -= part
                previous = previous.minusDays(1)
            }
            if (millis + remaining > 0 || opens > 0) {
                onDayClosed(DailyUsage(pkg, LocalDate.ofEpochDay(date), millis + remaining, opens))
            }
        }
        return copy(date = day.toEpochDay(), opens = 0, millis = 0)
    }
}

// A new group starts from the members’ existing openings. Once active it has its own grace period.
fun Group.opensToday(usage: Map<String, Usage>, date: Long): Int =
    usage[usageKey]?.takeIf { it.date == date && rule.enabled }?.opens
        ?: apps.sumOf { pkg -> usage[pkg]?.takeIf { it.date == date }?.opens ?: 0 }

private fun Usage.canResume(rule: Rule, zone: ZoneId, now: Long, elapsed: Long): Boolean {
    val away = elapsed - leftAt
    return leftAt >= 0 && away in 0L until rule.grace * 1000L &&
        rule.nextState(Instant.ofEpochMilli(now - away).atZone(zone), now, allowed = false) == null
}

private class Limit(
    val key: String, val rule: Rule, val counter: Usage, val continuing: Boolean, pkg: String,
    local: ZonedDateTime, now: Long, elapsed: Long, used: Long, val groupName: String? = null
) {
    private val resume = continuing || counter.canResume(rule, local.zone, now, elapsed)
    // A switch inside the group carries the session but still opens a different member.
    val sameOpening = resume && (groupName == null || counter.lastPackage == pkg)
    val session = if (resume) counter.sessionMs else 0L
    private val expired = rule.session > 0 && session >= rule.session * MINUTE
    val opensUsed = rule.opens > 0 && counter.opens >= rule.opens
    val dailyLeft = if (rule.daily > 0) rule.daily * MINUTE - used else Long.MAX_VALUE
    val pause = when {
        expired -> now + rule.pause * MINUTE
        rule.session > 0 && rule.pause > 0 -> counter.pauseUntil
        else -> 0L
    }
    val reason = when {
        dailyLeft <= 0 -> if (groupName != null) BlockReason.GROUP else BlockReason.DAILY
        opensUsed && !sameOpening -> BlockReason.OPENS
        expired -> BlockReason.SESSION
        pause > now -> BlockReason.PAUSE
        !rule.allows(local) -> BlockReason.SCHEDULE
        else -> null
    }
}

internal fun Rule.allows(time: ZonedDateTime) =
    week.allows(time.dayOfWeek.value, time.hour * 60 + time.minute)

fun Rule.blocksAllWeek() = week.isClosed()

// Jump only to a possible schedule change, including a clock change during daylight saving time.
internal fun Rule.nextState(from: ZonedDateTime, before: Long, allowed: Boolean): Long? {
    if (schedules.isEmpty()) return if (allowed) from.toInstant().toEpochMilli() else null
    if (allowed && week.isClosed()) return null
    var time = from
    while (time.toInstant().toEpochMilli() < before) {
        if (allows(time) == allowed) return time.toInstant().toEpochMilli()
        val minute = time.hour * 60 + time.minute
        val next = week.nextChange(time.dayOfWeek.value, minute)
        val edge = time.truncatedTo(ChronoUnit.MINUTES).plusMinutes((next - minute).toLong())
        val change = time.zone.rules.nextTransition(time.toInstant())?.instant
        time = if (change != null && change.isBefore(edge.toInstant())) change.atZone(time.zone) else edge
    }
    return null
}

// A retry must be allowed simultaneously by the app and every group, including overnight slots.
private fun List<Limit>.retryAt(now: ZonedDateTime, earliest: Long): ZonedDateTime? {
    var start = Instant.ofEpochMilli(earliest).atZone(now.zone)
    val before = start.plusDays(8).toInstant().toEpochMilli()
    while (true) {
        val closed = firstOrNull { !it.rule.allows(start) } ?: return start
        val next = closed.rule.nextState(start, before, allowed = true) ?: return null
        start = Instant.ofEpochMilli(next).atZone(now.zone)
    }
}
