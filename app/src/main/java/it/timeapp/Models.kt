package it.timeapp

data class Slot(val start: Int, val end: Int)

data class Schedule(
    val allow: Boolean = true,
    val days: Set<Int> = (1..7).toSet(),
    val slots: List<Slot>
)

data class Rule(
    val enabled: Boolean = true,
    val schedules: List<Schedule> = emptyList(),
    val opens: Int = 0,
    val session: Int = 0,
    val pause: Int = 0,
    val grace: Int = 30,
    val daily: Int = 0
) {
    val week = if (schedules.isEmpty()) freeWeek else Week(schedules)
}

private val freeWeek = Week(emptyList())

data class Group(val name: String, val rule: Rule, val apps: Set<String>, val id: String = name) {
    constructor(name: String, minutes: Int, apps: Set<String>) : this(name, Rule(daily = minutes), apps)
    val minutes get() = rule.daily
    // Colons cannot occur in an app's Android package name.
    val usageKey get() = ":group:$id"
}

data class Config(
    val rules: Map<String, Rule> = emptyMap(),
    val groups: List<Group> = emptyList(),
    val focus: Focus = Focus()
) {
    // Pausing an individual rule keeps its previous totals available.
    fun trackedApps(): Set<String> = buildSet {
        addAll(rules.keys)
        groups.forEach { addAll(it.apps) }
    }

    fun hasActiveLimits() = rules.values.any { it.enabled } ||
        groups.any { it.rule.enabled && it.apps.isNotEmpty() } || focus.configured

    fun validGroups(): Config = copy(focus = focus.validGroups(groups))

    fun resetGroupKeys(previous: Config): Set<String> = previous.groups.mapNotNullTo(mutableSetOf()) { old ->
        val current = groups.find { it.id == old.id }
        old.usageKey.takeIf { current == null || !current.rule.enabled || current.apps != old.apps }
    }

    fun monitored(): Set<String> = buildSet {
        for ((pkg, rule) in rules) if (rule.enabled) add(pkg)
        groups.filter { it.rule.enabled }.forEach { addAll(it.apps) }
    }
}

data class Usage(
    val date: Long = 0,
    val opens: Int = 0,
    val millis: Long = 0,
    val sessionMs: Long = 0,
    val leftAt: Long = -1,
    val pauseUntil: Long = 0,
    val lastPackage: String? = null
)
