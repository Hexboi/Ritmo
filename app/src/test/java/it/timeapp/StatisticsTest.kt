package it.timeapp

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class StatisticsTest {
    private val today = LocalDate.of(2024, 2, 28) // Wednesday, one day before leap day.
    private val apps = setOf("a", "b")

    @Test fun weeksRunFromMondayThroughSundayAcrossNewYear() {
        val monday = LocalDate.of(2024, 12, 30)
        val sunday = LocalDate.of(2025, 1, 5)
        val week = DateRange(monday, sunday, Period.WEEK)
        assertEquals(week, DateRange.containing(monday, Period.WEEK))
        assertEquals(week, DateRange.containing(sunday, Period.WEEK))
        assertEquals(sunday.plusDays(1), week.shift(1).start)
        assertEquals(monday.minusDays(1), week.shift(-1).end)
        assertEquals(week, week.shift(1).shift(-1))
    }

    @Test fun calendarNavigationPreservesLeapDayAndFullMonths() {
        val leap = today.plusDays(1)
        val february = DateRange.containing(leap, Period.MONTH)
        assertEquals(LocalDate.of(2024, 2, 1), february.start)
        assertEquals(leap, february.end)
        assertEquals(LocalDate.of(2024, 3, 31), february.shift(1).end)
        assertEquals(LocalDate.of(2023, 2, 28), february.shift(-12).end)
        assertEquals(leap, DateRange.containing(today, Period.DAY).shift(1).start)
        val year = DateRange.containing(leap, Period.YEAR)
        assertEquals(LocalDate.of(2024, 1, 1), year.start)
        assertEquals(LocalDate.of(2024, 12, 31), year.end)
        assertEquals(LocalDate.of(2025, 1, 1), year.shift(1).start)
    }

    @Test fun dayShowsSevenBarsButOnlyCountsTheSelectedDate() {
        val day = today.minusDays(2)
        val rows = listOf(
            DailyUsage("a", day.minusDays(7), 99, 9),
            DailyUsage("b", day.minusDays(6), 15, 2),
            DailyUsage("a", day, 42, 3),
            DailyUsage("a", day.plusDays(1), 88, 8)
        )
        val report = UsageReport(rows, apps, DateRange.containing(day, Period.DAY), today)
        assertEquals((6L downTo 0L).map { day.minusDays(it) }, report.dates)
        assertEquals(listOf(15L, 0L, 0L, 0L, 0L, 0L, 42L), report.bars.map { it.value(false) })
        assertEquals(listOf(2L, 0L, 0L, 0L, 0L, 0L, 3L), report.bars.map { it.value(true) })
        assertEquals(42L, report.total.millis)
        assertEquals(3, report.total.opens)
        assertEquals(setOf("a"), report.byApp.keys)
        assertEquals(1, report.activeDays)
        assertEquals(1, report.elapsedDays)
        assertEquals(day.minusDays(7), report.first)
    }

    @Test fun averagesIncludeIdleDaysButExcludeFutureDays() {
        val rows = listOf(
            DailyUsage("a", today.minusYears(1), 100, 1),
            DailyUsage("a", today, 60, 2),
            DailyUsage("b", today.plusDays(1), 200, 3)
        )
        for ((period, days) in listOf(Period.WEEK to 3, Period.MONTH to 28, Period.YEAR to 59)) {
            val report = UsageReport(rows, apps, DateRange.containing(today, period), today)
            assertEquals(today, report.end)
            assertEquals(days, report.elapsedDays)
            assertEquals(1, report.activeDays)
            assertEquals(60L, report.total.millis)
            assertEquals(2, report.total.opens)
            assertEquals(if (period == Period.YEAR) 2 else days, report.bars.size)
            assertEquals(60L, report.bars.last().millis)
        }
    }

    @Test fun appAndGroupFiltersCountSharedDaysOnceAndStartAtFirstRecordedUse() {
        val rows = listOf(
            DailyUsage("a", today, 120, 0),
            DailyUsage("b", today, 30, 2),
            DailyUsage("a", today.minusDays(2), 0, 1),
            DailyUsage("b", today.minusDays(5), 0, 0),
            DailyUsage("other", today.minusDays(6), 999, 9)
        )
        val month = DateRange.containing(today, Period.MONTH)
        val group = UsageReport(rows, apps, month, today)
        assertEquals(today.minusDays(2), group.first)
        assertEquals(3, group.elapsedDays)
        assertEquals(2, group.activeDays)
        assertEquals(150L, group.total.millis)
        assertEquals(3, group.total.opens)
        assertEquals(150L, group.bars.last().millis)
        assertEquals(apps, group.byApp.keys)
        assertEquals(120L, group.byApp.getValue("a").millis)
        assertEquals(1, group.byApp.getValue("a").opens)

        val app = UsageReport(rows, setOf("b"), month, today)
        assertEquals(today, app.first)
        assertEquals(1, app.elapsedDays)
        assertEquals(30L, app.total.millis)
        assertEquals(2, app.total.opens)
    }

    @Test fun customRangesIncludeBothEndpointsAndShiftByTheirFullLength() {
        val range = DateRange(today.minusDays(30), today)
        val rows = listOf(
            DailyUsage("a", range.start.minusDays(1), 8, 8),
            DailyUsage("a", range.start, 10, 1),
            DailyUsage("a", range.end, 20, 2),
            DailyUsage("a", range.end.plusDays(1), 9, 9)
        )
        val report = UsageReport(rows, apps, range, today.plusDays(1))
        assertEquals(Period.DAY, report.unit)
        assertEquals(31, report.dates.size)
        assertEquals(10L, report.bars.first().millis)
        assertEquals(20L, report.bars.last().millis)
        assertEquals(30L, report.total.millis)
        assertEquals(3, report.total.opens)
        assertEquals(range.end.plusDays(1), range.shift(1).start)
        assertEquals(range.start.minusDays(1), range.shift(-1).end)
        assertEquals(range, range.shift(-1).shift(1))
    }

    @Test fun longerRangesGroupPartialMonthsAndYearsWithoutAddingOutsideDays() {
        val start = LocalDate.of(2020, 12, 31)
        val end = LocalDate.of(2024, 1, 31)
        val rows = listOf(
            DailyUsage("a", start.minusDays(1), 9, 9),
            DailyUsage("a", start, 10, 1),
            DailyUsage("a", start.plusDays(1), 20, 2),
            DailyUsage("b", start.plusDays(31), 30, 3),
            DailyUsage("b", end, 40, 4),
            DailyUsage("b", end.plusDays(1), 9, 9)
        )
        val months = UsageReport(rows, apps, DateRange(start, start.plusDays(31)), today)
        assertEquals(Period.MONTH, months.unit)
        assertEquals(listOf(start.withDayOfMonth(1), start.plusDays(1)), months.dates)
        assertEquals(listOf(10L, 50L), months.bars.map { it.millis })
        assertEquals(6, months.total.opens)

        val years = UsageReport(rows, apps, DateRange(start, end), today)
        assertEquals(Period.YEAR, years.unit)
        assertEquals((2020..2024).map { LocalDate.of(it, 1, 1) }, years.dates)
        assertEquals(listOf(1, 5, 0, 0, 4), years.bars.map { it.opens })
        assertEquals(100L, years.total.millis)
    }

    @Test fun emptyOrZeroUsageLeavesNoFirstDateAndNoActiveApps() {
        val rows = listOf(DailyUsage("a", today, 0, 0), DailyUsage("b", today.plusDays(1), 10, 1))
        for (input in listOf(rows, emptyList())) {
            val report = UsageReport(input, apps, DateRange(today, today), today)
            assertNull(report.first)
            assertTrue(report.byApp.isEmpty())
            assertEquals(0, report.activeDays)
            assertEquals(0L, report.total.millis)
            assertEquals(0, report.bars.single().opens)
            assertEquals(0, report.elapsedDays)
            assertNull(report.total.value(false))
            assertNull(report.total.value(true))
        }
    }

    @Test fun androidGapsStayUnknownButIdleLocalDaysRemainMeasuredZeros() {
        val first = today.minusDays(6)
        val rows = listOf(
            DailyUsage("a", first, 20, 0, imported = true),
            DailyUsage("b", first.plusDays(2), 40, 0, imported = true),
            DailyUsage("a", first.plusDays(2), 60, 0, imported = true),
            DailyUsage("a", today.minusDays(2), 70, 4),
            DailyUsage("a", today, 10, 2)
        )
        val report = UsageReport(rows, apps, DateRange(first, today), today)
        assertEquals(first, report.first)
        assertEquals(today.minusDays(2), report.firstLocal)
        assertEquals(listOf(20L, null, 100L, null, 70L, 0L, 10L), report.bars.map { it.value(false) })
        assertEquals(listOf(null, null, null, null, 4L, 0L, 2L), report.bars.map { it.value(true) })
        assertEquals(5, report.elapsedDays)
        assertEquals(4, report.activeDays)
        assertEquals(3, report.localDays)
        assertEquals(2, report.localActiveDays)
        assertEquals(120L, report.total.importedMillis)
        assertEquals(40L, report.total.millis / report.elapsedDays)
        assertEquals(2, report.total.opens / report.localDays)

        val gap = UsageReport(rows, apps, DateRange(first.plusDays(1), first.plusDays(1)), today)
        assertTrue(gap.hasImports)
        assertNull(gap.total.value(false))
        assertNull(gap.total.value(true))
        assertEquals(0, gap.elapsedDays)
    }

    @Test fun mixedGroupCountsEachDateOnceAndNeverReportsImportedOpens() {
        val first = today.minusDays(2)
        val rows = listOf(
            DailyUsage("a", first, 30, 2),
            DailyUsage("b", first, 10, 0, imported = true),
            DailyUsage("b", first.plusDays(1), 20, 0, imported = true),
            DailyUsage("a", today, 0, 1)
        )
        for (input in listOf(rows, rows.reversed())) {
            val report = UsageReport(input, apps, DateRange(first, today), today)
            assertEquals(3, report.elapsedDays)
            assertEquals(2, report.localDays)
            assertEquals(30L, report.total.importedMillis)
            assertEquals(listOf(40L, 20L, 0L), report.bars.map { it.value(false) })
            assertEquals(listOf(2L, null, 1L), report.bars.map { it.value(true) })
            assertNull(report.byApp.getValue("b").value(true))
        }
        val justAndroid = UsageReport(rows, setOf("b"), DateRange(first, today), today)
        assertEquals(2, justAndroid.elapsedDays)
        assertEquals(0, justAndroid.localDays)
        assertNull(justAndroid.firstLocal)
        assertNull(justAndroid.total.value(true))
        assertEquals(listOf(10L, 20L, null), justAndroid.bars.map { it.value(false) })
    }

    @Test fun partialMonthsPreserveUnknownIntervalsAndSources() {
        val rows = listOf(
            DailyUsage("a", LocalDate.of(2023, 12, 31), 10, 0, imported = true),
            DailyUsage("a", today.minusDays(3), 15, 0, imported = true),
            DailyUsage("a", today, 5, 1)
        )
        val report = UsageReport(rows, apps, DateRange(rows.first().date, today), today)
        assertEquals(listOf(10L, null, 20L), report.bars.map { it.value(false) })
        assertEquals(listOf(null, null, 1L), report.bars.map { it.value(true) })
        assertEquals(15L, report.bars.last().importedMillis)
        assertEquals(3, report.elapsedDays)
        assertEquals(1, report.localDays)
    }

    @Test(expected = IllegalArgumentException::class)
    fun customEndBeforeStartIsRejected() {
        DateRange(today, today.minusDays(1))
    }
}
