package it.timeapp

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject

object Store {
    internal fun prefs(context: Context) =
        context.getSharedPreferences("limits", Context.MODE_PRIVATE)

    internal fun accessAccepted(context: Context) = prefs(context).getBoolean("accessAccepted", false)

    internal fun acceptAccess(context: Context) {
        prefs(context).edit().putBoolean("accessAccepted", true).apply()
    }

    private fun JSONArray.strings() = (0 until length()).map { getString(it) }.toSet()

    private fun JSONObject.schedule(): Schedule {
        val days = getJSONArray("days")
        val times = getJSONArray("slots")
        return Schedule(
            allow = getBoolean("allow"),
            days = (0 until days.length()).map { days.getInt(it) }.toSet(),
            slots = List(times.length()) {
                val pair = times.getJSONArray(it)
                Slot(pair.getInt(0), pair.getInt(1))
            }
        )
    }

    private fun JSONObject.schedules(ordered: Boolean): List<Schedule> {
        // A single schedule may be stored directly on the rule.
        if (!has("schedules")) return listOfNotNull(schedule().takeIf { it.slots.isNotEmpty() })
        val items = getJSONArray("schedules")
        val schedules = List(items.length()) { items.getJSONObject(it).schedule() }
        if (ordered || schedules.size < 2) return schedules

        // Unordered schedules give blocks priority. Keep the order if the hours already match.
        val blocksFirst = schedules.sortedBy { it.allow }
        if (blocksFirst == schedules || Week(schedules).sameHoursAs(Week(blocksFirst))) return schedules
        return blocksFirst
    }

    private fun JSONObject.rule(ordered: Boolean) = Rule(
        enabled = getBoolean("enabled"), schedules = schedules(ordered),
        opens = getInt("opens"), session = getInt("session"),
        pause = getInt("pause"), grace = getInt("grace"), daily = getInt("daily")
    )

    private fun Rule.json() = JSONObject().put("enabled", enabled)
        .put("opens", opens).put("session", session).put("pause", pause)
        .put("grace", grace).put("daily", daily).put("schedules", JSONArray(schedules.map { s ->
            JSONObject().put("allow", s.allow).put("days", JSONArray(s.days))
                .put("slots", JSONArray(s.slots.map { listOf(it.start, it.end) }))
        }))

    private fun FocusTarget.json() = JSONObject().put("group", groupId)
        .put("except", except).put("silent", silent)

    private fun JSONObject.target() = FocusTarget(optString("group").ifEmpty { null },
        optBoolean("except"), optBoolean("silent"))

    fun startTimer(context: Context, target: FocusTarget, minutes: Int): FocusTimer {
        require(minutes in 1..DAY_MINUTES)
        val duration = minutes * 60_000L
        return FocusTimer(target, minutes, System.currentTimeMillis() + duration,
            SystemClock.elapsedRealtime() + duration, boot(context))
    }

    private fun FocusTimer.json() = target.json().put("minutes", minutes).put("until", until)
        .put("elapsed", elapsedEnd).put("boot", boot)

    private fun JSONObject.timer() = FocusTimer(target(), getInt("minutes"),
        getLong("until"), getLong("elapsed"), getInt("boot"))

    // Called on the main thread at bind, clock change and timer expiry, never per window.
    internal fun reconcileTimer(context: Context) {
        val p = prefs(context)
        val root = JSONObject(p.getString("rules", null) ?: return)
        val saved = root.optJSONObject("timer")?.timer() ?: return
        val now = System.currentTimeMillis()
        val elapsed = SystemClock.elapsedRealtime()
        val restored = saved.restore(now, elapsed, boot(context))
        val next = restored?.copy(until = now + (restored.elapsedEnd - elapsed))
        if (saved.boot == next?.boot && kotlin.math.abs(saved.until - next.until) < 1000) return
        root.put("timer", next?.json())
        p.edit().putString("rules", root.toString()).apply()
    }

    fun config(context: Context): Config {
        val root = JSONObject(prefs(context).getString("rules", null) ?: return Config())
        val ordered = root.optBoolean("orderedSchedules")
        val rules = root.getJSONObject("apps")
        val list = root.getJSONArray("groups")
        val focus = Focus(
            root.optJSONObject("timer")?.timer()?.restore(System.currentTimeMillis(),
                SystemClock.elapsedRealtime(), boot(context)),
            root.optJSONObject("plan")?.let { FocusPlan(it.target(), it.schedules(true), it.getBoolean("enabled")) }
        )
        return Config(rules.keys().asSequence().associateWith { rules.getJSONObject(it).rule(ordered) },
            List(list.length()) {
            val g = list.getJSONObject(it)
            val name = g.getString("name")
            val rule = g.optJSONObject("rule")?.rule(true) ?: Rule(daily = g.getInt("minutes"))
            Group(name, rule, g.getJSONArray("apps").strings(), g.optString("id", name))
        }, focus).validGroups()
    }

    // Return newly tracked apps so the optional history import reuses the same comparison.
    fun save(context: Context, config: Config, previous: Config = this.config(context)): Set<String> {
        val apps = JSONObject()
        for ((key, r) in config.rules) apps.put(key, r.json())
        val groups = JSONArray()
        for (g in config.groups) {
            groups.put(JSONObject().put("name", g.name).put("id", g.id).put("rule", g.rule.json())
                .put("apps", JSONArray(g.apps)))
        }
        val root = JSONObject().put("orderedSchedules", true).put("apps", apps).put("groups", groups)
        val focus = config.focus.validGroups(config.groups)
        focus.timer?.let { root.put("timer", it.json()) }
        focus.plan?.let { plan ->
            root.put("plan", plan.target.json().put("enabled", plan.enabled)
                .put("schedules", plan.rule.json().getJSONArray("schedules")))
        }
        val storage = prefs(context)
        val edit = storage.edit().putString("rules", root.toString())
        val before = previous.trackedApps()
        val after = config.trackedApps()
        val removed = before - after
        val added = after - before
        val reset = config.resetGroupKeys(previous)
        if (removed.isEmpty() && reset.isEmpty()) {
            edit.apply()
            return added
        }
        // Removing the final rule must work even when accessibility is disconnected.
        storage.getString("usage", null)?.let { json ->
            val counters = JSONObject(json)
            for (pkg in removed + reset) counters.remove(pkg)
            edit.putString("usage", counters.toString())
        }
        if (removed.isEmpty()) edit.apply() else History.persistChanges(context, edit, removed = removed)
        return added
    }

    // Elapsed time is comparable only within one boot. Android 6 has no public boot counter.
    private val processBoot = java.util.Random().nextInt()
    private fun boot(context: Context): Int {
        if (Build.VERSION.SDK_INT < 24) return processBoot
        return try {
            Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, processBoot)
        } catch (_: SecurityException) {
            processBoot
        }
    }

    fun usage(context: Context): MutableMap<String, Usage> {
        val p = prefs(context)
        val sameBoot = p.contains("boot") && p.getInt("boot", -2) == boot(context)
        val root = JSONObject(p.getString("usage", null) ?: return mutableMapOf())
        return root.keys().asSequence().associateWithTo(mutableMapOf()) { pkg ->
            val u = root.getJSONObject(pkg)
            Usage(
                date = u.getLong("date"), opens = u.getInt("opens"), millis = u.getLong("ms"),
                sessionMs = if (sameBoot) u.getLong("session") else 0,
                leftAt = if (sameBoot) u.getLong("left") else -1,
                pauseUntil = u.getLong("pause"),
                lastPackage = if (sameBoot) u.optString("lastPackage").ifEmpty { null } else null
            )
        }
    }

    fun saveUsage(context: Context, usage: Map<String, Usage>, closed: List<DailyUsage> = emptyList()) {
        val root = JSONObject()
        for ((key, u) in usage) {
            root.put(key, JSONObject().put("date", u.date).put("opens", u.opens)
                .put("ms", u.millis).put("session", u.sessionMs)
                .put("left", u.leftAt).put("pause", u.pauseUntil).put("lastPackage", u.lastPackage))
        }
        val edit = prefs(context).edit().putString("usage", root.toString()).putInt("boot", boot(context))
        if (closed.isEmpty()) edit.apply() else History.persistChanges(context, edit, closed)
    }
}
