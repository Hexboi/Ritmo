package it.timeapp

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

data class FocusTarget(val groupId: String? = null, val except: Boolean = false, val silent: Boolean = false) {
    fun includes(pkg: String, groups: List<Group>): Boolean {
        if (groupId == null) return !except
        val group = groups.find { it.id == groupId && it.apps.isNotEmpty() } ?: return false
        return (pkg in group.apps) != except
    }
}

data class FocusTimer(
    val target: FocusTarget, val minutes: Int, val until: Long, val elapsedEnd: Long, val boot: Int
) {
    // Use elapsed time through sleep and wall-clock changes, wall time only across boots.
    fun restore(now: Long, elapsed: Long, currentBoot: Int): FocusTimer? {
        val remaining = if (currentBoot == boot) elapsedEnd - elapsed else until - now
        if (remaining !in 1..minutes * 60_000L) return null
        return if (boot == currentBoot) this else copy(elapsedEnd = elapsed + remaining, boot = currentBoot)
    }
}

data class FocusPlan(val target: FocusTarget, val schedules: List<Schedule>, val enabled: Boolean = true) {
    val rule = Rule(schedules = schedules)
}

data class Focus(val timer: FocusTimer? = null, val plan: FocusPlan? = null) {
    private val scheduled get() = plan?.takeIf { it.enabled && it.schedules.isNotEmpty() }
    val configured get() = timer != null || scheduled != null
    val needsSilence get() = timer?.target?.silent == true || scheduled?.target?.silent == true
    val needsAllApps get() = listOfNotNull(timer?.target, scheduled?.target).any { it.groupId == null || it.except }

    // A deleted allow-list must never turn into "block everything".
    fun validGroups(groups: List<Group>): Focus {
        fun valid(t: FocusTarget) = if (t.groupId == null) !t.except
            else groups.any { it.id == t.groupId && it.apps.isNotEmpty() }
        return Focus(timer?.takeIf { valid(it.target) }, plan?.takeIf { valid(it.target) })
    }

    fun targets(launchable: Set<String>, groups: List<Group>): Set<String> = buildSet {
        for (t in listOfNotNull(timer?.target, scheduled?.target)) {
            if (t.groupId != null && !t.except) {
                groups.find { it.id == t.groupId }?.let { addAll(it.apps) }
            } else addAll(launchable.filter { t.includes(it, groups) })
        }
    }

    fun state(now: Long, elapsed: Long, zone: ZoneId = ZoneId.systemDefault()): FocusState {
        val time = Instant.ofEpochMilli(now).atZone(zone)
        val running = timer?.takeIf { it.elapsedEnd > elapsed }
        val timerEnd = running?.let { now + (it.elapsedEnd - elapsed) }
        val rule = scheduled?.rule
        val active = rule != null && !rule.allows(time)
        val edge = rule?.nextState(time, time.plusDays(8).toInstant().toEpochMilli(), allowed = active)
        return FocusState(running?.target, timerEnd, scheduled?.takeIf { active }, edge, scheduled)
    }
}

data class FocusState(
    val timer: FocusTarget?, val timerEnd: Long?, val plan: FocusPlan?, val planEdge: Long?,
    private val weekly: FocusPlan?
) {
    val nextChange get() = listOfNotNull(timerEnd, planEdge).minOrNull()
    val silent get() = timer?.silent == true || plan?.target?.silent == true

    fun block(pkg: String, groups: List<Group>, now: ZonedDateTime): Block? {
        val timed = timer?.includes(pkg, groups) == true
        val scheduled = plan?.target?.includes(pkg, groups) == true
        if (!timed && !scheduled) return null
        // A scheduled period may start before the timer ends, even if it is not active yet.
        val end = if (timed && timerEnd != null) {
            val atEnd = Instant.ofEpochMilli(timerEnd).atZone(now.zone)
            if (weekly != null && weekly.target.includes(pkg, groups) && !weekly.rule.allows(atEnd))
                weekly.rule.nextState(atEnd, atEnd.plusDays(8).toInstant().toEpochMilli(), true)
            else timerEnd
        } else planEdge
        return Block(BlockReason.FOCUS, now, end?.let { Instant.ofEpochMilli(it).atZone(now.zone) })
    }
}
