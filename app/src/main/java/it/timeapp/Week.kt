package it.timeapp

import java.util.BitSet

const val DAY_MINUTES = 1440

// One bit per minute, Monday first. Compile once per rule, never poll the clock.
class Week(schedules: List<Schedule>) {
    private val open = BitSet(7 * DAY_MINUTES)

    init {
        for (day in 1..7) {
            if (schedules.none { it.allow && day in it.days }) {
                open.set((day - 1) * DAY_MINUTES, day * DAY_MINUTES)
            }
        }
        // Write the top row last so it wins only where its intervals overlap others.
        for (index in schedules.indices.reversed()) applySlots(schedules[index])
    }

    private fun applySlots(schedule: Schedule) {
        for (day in schedule.days) {
            val base = (day - 1) * DAY_MINUTES
            for ((start, end) in schedule.slots) {
                if (start < end) {
                    open.set(base + start, base + end, schedule.allow)
                } else {
                    open.set(base + start, base + DAY_MINUTES, schedule.allow)
                    val next = day % 7 * DAY_MINUTES
                    open.set(next, next + end, schedule.allow)
                }
            }
        }
    }

    fun isClosed() = open.isEmpty

    fun sameHoursAs(other: Week) = open == other.open

    fun allows(day: Int, minute: Int) = open[(day - 1) * DAY_MINUTES + minute]

    // Midnight is always an edge for daily counters, even if a slot spans it.
    fun nextChange(day: Int, minute: Int): Int {
        val base = (day - 1) * DAY_MINUTES
        val at = base + minute
        val next = if (open[at]) open.nextClearBit(at) else open.nextSetBit(at)
        return if (next < 0) DAY_MINUTES else minOf(DAY_MINUTES, next - base)
    }

    fun intervals(day: Int, allowed: Boolean = true): List<Slot> = buildList {
        var start = 0
        while (start < DAY_MINUTES) {
            val end = nextChange(day, start)
            if (allows(day, start) == allowed) add(Slot(start, end))
            start = end
        }
    }
}
