package it.timeapp

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit

enum class Period { DAY, WEEK, MONTH, YEAR, CUSTOM }

// Keep calendar boundaries for navigation, but never average over future dates.
data class DateRange(val start: LocalDate, val end: LocalDate, val period: Period = Period.CUSTOM) {
    init { require(!end.isBefore(start)) }
    val chartStart get() = if (period == Period.DAY) start.minusDays(6) else start

    fun shift(direction: Long): DateRange {
        val next = when (period) {
            Period.DAY -> start.plusDays(direction)
            Period.WEEK -> start.plusWeeks(direction)
            Period.MONTH -> start.plusMonths(direction)
            Period.YEAR -> start.plusYears(direction)
            Period.CUSTOM -> {
                val days = (ChronoUnit.DAYS.between(start, end) + 1) * direction
                return DateRange(start.plusDays(days), end.plusDays(days))
            }
        }
        return containing(next, period)
    }

    companion object {
        fun containing(date: LocalDate, period: Period): DateRange {
            val first = when (period) {
                Period.WEEK -> date.with(DayOfWeek.MONDAY)
                Period.MONTH -> date.withDayOfMonth(1)
                Period.YEAR -> date.withDayOfYear(1)
                else -> date
            }
            val last = when (period) {
                Period.WEEK -> first.plusDays(6)
                Period.MONTH -> first.plusMonths(1).minusDays(1)
                Period.YEAR -> first.plusYears(1).minusDays(1)
                else -> first
            }
            return DateRange(first, last, period)
        }
    }
}

class Totals {
    var millis = 0L
        private set
    var opens = 0
        private set
    var importedMillis = 0L
        private set
    var local = false
        internal set

    fun add(row: DailyUsage) {
        millis += row.millis
        if (row.imported) importedMillis += row.millis
        else {
            local = true
            opens += row.opens
        }
    }

    // Unknown counts are distinct from a measured zero, including on imported-only days.
    fun value(byOpens: Boolean): Long? = when {
        byOpens -> if (local) opens.toLong() else null
        local || importedMillis > 0 -> millis
        else -> null
    }
}

// One pass over local daily totals. The day view also shows the six preceding days.
class UsageReport(rows: List<DailyUsage>, packages: Set<String>, range: DateRange, today: LocalDate) {
    val end = minOf(range.end, today)
    private val start = minOf(range.chartStart, end)
    private val month = start.withDayOfMonth(1)
    private val months = ChronoUnit.MONTHS.between(month, end).toInt() + 1
    private val days = ChronoUnit.DAYS.between(start, end).toInt() + 1
    val unit = when {
        range.period == Period.YEAR -> Period.MONTH
        days <= 31 -> Period.DAY
        months <= 36 -> Period.MONTH
        else -> Period.YEAR
    }
    val dates = when (unit) {
        Period.DAY -> List(days) { start.plusDays(it.toLong()) }
        Period.MONTH -> List(months) { month.plusMonths(it.toLong()) }
        else -> List(end.year - start.year + 1) { start.withDayOfYear(1).plusYears(it.toLong()) }
    }
    val bars = List(dates.size) { Totals() }
    val total = Totals()
    val byApp = mutableMapOf<String, Totals>()
    val activeDays: Int
    val localActiveDays: Int
    var first: LocalDate? = null
        private set
    var firstLocal: LocalDate? = null
        private set
    val elapsedDays: Int
    val localDays: Int
    val hasImports: Boolean

    private fun index(date: LocalDate) = when (unit) {
        Period.DAY -> ChronoUnit.DAYS.between(start, date).toInt()
        Period.MONTH -> ChronoUnit.MONTHS.between(month, date.withDayOfMonth(1)).toInt()
        else -> date.year - start.year
    }

    init {
        // A date shared by multiple apps is local if any of them has a Ritmo record.
        val used = mutableMapOf<LocalDate, Boolean>()
        for (row in rows) {
            if (row.pkg !in packages || row.date > today || (row.millis == 0L && (row.imported || row.opens == 0))) continue
            if (row.date < (first ?: LocalDate.MAX)) first = row.date
            if (!row.imported && row.date < (firstLocal ?: LocalDate.MAX)) firstLocal = row.date
            if (range.start > end || row.date < start || row.date > end) continue
            bars[index(row.date)].add(row)
            used[row.date] = !row.imported || used[row.date] == true
            if (row.date < range.start) continue
            total.add(row)
            byApp.getOrPut(row.pkg) { Totals() }.add(row)
        }
        // Count idle days only after local tracking began. Android can leave gaps in its history.
        val localStart = firstLocal ?: LocalDate.MAX
        val coverage = IntArray(dates.size) { i ->
            val from = maxOf(start, dates[i], localStart)
            val until = if (i == dates.lastIndex) end else dates[i + 1].minusDays(1)
            if (range.start > end || from > until) 0 else ChronoUnit.DAYS.between(from, until).toInt() + 1
        }
        var active = 0
        var localActive = 0
        for ((date, local) in used) {
            if (!local && date >= localStart) coverage[index(date)]--
            if (date < range.start) continue
            active++
            if (local) localActive++
        }
        for (i in bars.indices) bars[i].local = coverage[i] > 0
        localDays = if (range.period == Period.DAY) coverage.last() else coverage.sum()
        total.local = localDays > 0
        activeDays = active
        localActiveDays = localActive
        elapsedDays = localDays + active - localActive
        val earliest = first
        hasImports = bars.any { it.importedMillis > 0 } ||
            (earliest != null && earliest < localStart && start < localStart && end >= earliest)
    }
}
