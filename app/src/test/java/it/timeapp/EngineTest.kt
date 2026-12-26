package it.timeapp

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class EngineTest {
    private val monday = Instant.parse("2026-01-05T00:00:00Z").toEpochMilli()
    private val minute = 60_000L
    private val hour = 60 * minute

    private fun engine(rule: Rule) = Engine(Config(mapOf("a" to rule)))

    private fun Engine.at(offset: Long, pkg: String? = "a", emergency: Boolean = false) =
        step(pkg, monday + offset, offset, ZoneOffset.UTC, emergency)

    private fun Decision.expectBlock(retry: Long?, reason: BlockReason = BlockReason.SCHEDULE,
                                     group: String? = null) {
        val denied = requireNotNull(block)
        assertEquals(reason, denied.reason)
        assertEquals(retry?.let { monday + it }, denied.retryAt?.toInstant()?.toEpochMilli())
        assertEquals(group, denied.groupName)
    }

    private fun allow(start: Int, end: Int, vararg days: Int) = Schedule(
        days = if (days.isEmpty()) (1..7).toSet() else days.toSet(),
        slots = listOf(Slot(start, end))
    )

    private fun block(start: Int, end: Int, vararg days: Int) =
        allow(start, end, *days).copy(allow = false)

    @Test fun weeklyPreviewAndEnforcementAgreeForEveryMinute() {
        val schedules = listOf(block(600, 630, 1), allow(480, 720, 1), allow(1260, 0, 2),
            block(0, 1440, 2, 5), block(1320, 60, 6))
        val rule = Rule(schedules = schedules)
        val expected = listOf(
            listOf(Slot(480, 600), Slot(630, 720)),
            listOf(Slot(1260, 1440)),
            listOf(Slot(0, 1440)), listOf(Slot(0, 1440)), emptyList(),
            listOf(Slot(0, 1320)), listOf(Slot(60, 1440))
        )
        val e = engine(rule)
        expected.forEachIndexed { index, intervals ->
            assertEquals(intervals, rule.week.intervals(index + 1))
            for (m in 0 until 1440) {
                val allowed = intervals.any { m in it.start until it.end }
                assertEquals(allowed, e.at((index * 1440 + m) * minute).block == null)
            }
        }
    }

    @Test fun skippedSpringHourStartsTheBlockAtTheClockChange() {
        val e = engine(Rule(schedules = listOf(block(150, 195, 7))))
        val start = Instant.parse("2026-03-29T00:50:00Z").toEpochMilli()
        val rome = ZoneId.of("Europe/Rome")
        assertEquals(10 * minute, e.step("a", start, 0, rome).delayMs)
        val denied = e.step("a", start + 10 * minute, 10 * minute, rome).block
        assertEquals(start + 25 * minute, denied?.retryAt?.toInstant()?.toEpochMilli())
    }

    @Test fun overlappingAndAdjacentSlotsHaveOneDeadline() {
        val schedule = Schedule(slots = listOf(Slot(600, 720), Slot(720, 780), Slot(770, 840)))
        val e = engine(Rule(schedules = listOf(schedule)))
        e.at(10 * hour - 1).expectBlock(10 * hour)
        assertEquals(0, e.usage.getValue("a").opens)
        assertEquals(4 * hour, e.at(10 * hour).delayMs)
        assertEquals(2 * hour, e.at(12 * hour).delayMs)
        assertEquals(1, e.usage.getValue("a").opens)
        e.at(14 * hour).expectBlock(34 * hour)
        assertNull(e.active)
    }

    @Test fun differentDaysHaveSeparateWindowsAndUnscheduledDaysRemainFree() {
        val e = engine(Rule(schedules = listOf(
            allow(600, 720, 1), allow(900, 960, 2), block(660, 690, 3)
        )))
        assertEquals(2 * hour, e.at(10 * hour).delayMs)
        e.at(12 * hour).expectBlock(39 * hour)
        assertNotNull(e.at(34 * hour).block)
        assertEquals(hour, e.at(39 * hour).delayMs)
        e.at(40 * hour).expectBlock(48 * hour)
        assertEquals(11 * hour, e.at(48 * hour).delayMs)
        e.at(59 * hour).expectBlock(59 * hour + 30 * minute)
        assertNull(e.at(59 * hour + 30 * minute).block)
        assertEquals(24 * hour, e.at(72 * hour).delayMs)
    }

    @Test fun firstMatchingScheduleSetsDeadlinesAndReopeningTimes() {
        val schedules = listOf(
            allow(600, 720, 1, 2), allow(690, 780, 1), allow(780, 840, 1),
            block(740, 760, 1), block(750, 770, 1), block(770, 780, 1)
        )
        val allowFirst = engine(Rule(schedules = schedules))
        assertEquals(4 * hour, allowFirst.at(10 * hour).delayMs)
        assertEquals(100 * minute, allowFirst.at(740 * minute).delayMs)
        allowFirst.at(14 * hour).expectBlock(34 * hour)

        val blockFirst = engine(Rule(schedules = schedules.reversed()))
        assertEquals(140 * minute, blockFirst.at(10 * hour).delayMs)
        blockFirst.at(740 * minute).expectBlock(13 * hour)
        assertEquals(hour, blockFirst.at(13 * hour).delayMs)
        blockFirst.at(14 * hour).expectBlock(34 * hour)
        assertEquals(2 * hour, blockFirst.at(34 * hour).delayMs)
    }

    @Test fun higherExceptionCanOpenASingleMinuteInAFullWeekBan() {
        val ban = block(0, 1440)
        val exception = allow(600, 601, 1)
        val closed = Rule(schedules = listOf(ban, exception))
        assertTrue(closed.blocksAllWeek())
        engine(closed).at(10 * hour).expectBlock(null)

        val open = closed.copy(schedules = listOf(exception, ban))
        assertFalse(open.blocksAllWeek())
        val e = engine(open)
        e.at(10 * hour - 1).expectBlock(10 * hour)
        assertEquals(minute, e.at(10 * hour).delayMs)
        e.at(601 * minute).expectBlock(7 * 24 * hour + 10 * hour)
    }

    @Test fun nightBanBelongsToTheStartingDay() {
        val e = engine(Rule(schedules = listOf(block(1320, 120, 1))))
        assertEquals(hour, e.at(21 * hour).delayMs)
        e.at(22 * hour).expectBlock(26 * hour)
        assertNotNull(e.at(25 * hour).block)
        assertNull(e.at(26 * hour).block)
        assertNull(e.at(47 * hour).block)
    }

    @Test fun sundayNightJoinsMondayWindowsAndRespectsOvernightBan() {
        val e = engine(Rule(schedules = listOf(
            block(1380, 30, 7), allow(1320, 120, 7), allow(60, 180, 1), allow(600, 660, 1)
        )))
        val nextMonday = 7 * 24 * hour
        assertEquals(hour, e.at(nextMonday - 2 * hour).delayMs)
        e.at(nextMonday - hour).expectBlock(nextMonday + 30 * minute)
        assertNotNull(e.at(nextMonday).block)
        assertEquals(150 * minute, e.at(nextMonday + 30 * minute).delayMs)
        e.at(nextMonday + 3 * hour).expectBlock(nextMonday + 10 * hour)
    }

    @Test fun mondayExceptionOverridesOnlyPartOfSundayNightBan() {
        val schedules = listOf(allow(30, 60, 1), block(1380, 120, 7), allow(0, 180, 1))
        val week = Week(schedules)
        assertEquals(listOf(Slot(30, 60), Slot(120, 180)), week.intervals(1))
        assertEquals(listOf(Slot(0, 1380)), week.intervals(7))
        val e = engine(Rule(schedules = schedules))
        e.at(0).expectBlock(30 * minute)
        assertEquals(30 * minute, e.at(30 * minute).delayMs)
        e.at(hour).expectBlock(2 * hour)
    }

    @Test fun overnightAllowanceLeavesTheRestOfAnUnscheduledDayFree() {
        val e = engine(Rule(schedules = listOf(allow(1320, 120, 1))))
        assertEquals(2 * hour, e.at(22 * hour).delayMs)
        assertEquals(24 * hour, e.at(24 * hour).delayMs)
        assertNull(e.at(26 * hour).block)
        assertNull(e.at(47 * hour).block)
    }

    @Test fun endAtMidnightDoesNotBlockTheFirstMinuteOfTheNextDay() {
        val e = engine(Rule(schedules = listOf(block(1260, 0, 1), allow(0, 1, 2))))
        assertEquals(1L, e.at(21 * hour - 1).delayMs)
        e.at(21 * hour).expectBlock(24 * hour)
        assertNotNull(e.at(24 * hour - 1).block)
        assertEquals(minute, e.at(24 * hour).delayMs)
        assertNotNull(e.at(24 * hour + minute).block)
    }

    @Test fun midnightResetsCountersButPreservesTheCurrentSession() {
        val e = engine(Rule(opens = 1, schedules = listOf(allow(1320, 120)), session = 20, daily = 10))
        val midnight = 24 * hour
        assertEquals(5 * minute, e.at(midnight - 5 * minute).delayMs)
        assertEquals(10 * minute, e.at(midnight).delayMs)
        assertEquals(0, e.usage.getValue("a").opens)
        assertEquals(0L, e.usage.getValue("a").millis)
        assertEquals(5 * minute, e.usage.getValue("a").sessionMs)
        e.at(midnight + 10 * minute).expectBlock(48 * hour, BlockReason.DAILY)
    }

    @Test fun delayedMidnightEventSplitsElapsedTime() {
        val closed = mutableListOf<DailyUsage>()
        val e = Engine(Config(mapOf("a" to Rule(session = 20, daily = 30)))) { closed.add(it) }
        e.at(24 * hour - 5 * minute)
        assertTrue(closed.isEmpty())
        assertEquals(13 * minute, e.at(24 * hour + 2 * minute).delayMs)
        assertEquals(2 * minute, e.usage.getValue("a").millis)
        assertEquals(0, e.usage.getValue("a").opens)
        e.at(24 * hour + 3 * minute, null)
        assertEquals(listOf(DailyUsage("a", LocalDate.of(2026, 1, 5), 5 * minute, 1)), closed)
    }

    @Test fun groupOnlySwitchClosesBothOldCountersExactlyOnce() {
        val day = LocalDate.of(2026, 1, 5)
        val closed = mutableListOf<DailyUsage>()
        val group = Group("Social", 10, setOf("a", "b"))
        val e = Engine(Config(groups = listOf(group))) { closed.add(it) }
        e.at(24 * hour - 4 * minute, "b")
        e.at(24 * hour - 2 * minute)
        assertTrue(closed.isEmpty())
        assertEquals(9 * minute, e.at(24 * hour + minute, "b").delayMs)
        e.at(24 * hour + 3 * minute)
        assertEquals(listOf(DailyUsage("a", day, 2 * minute, 1),
            DailyUsage("b", day, 2 * minute, 1)), closed)
        assertEquals(minute, e.usage.getValue("a").millis)
        assertEquals(2 * minute, e.usage.getValue("b").millis)
    }

    @Test fun delayedRolloverUsesActualLengthsOfSpringAndAutumnDays() {
        val rome = ZoneId.of("Europe/Rome")
        for ((day, hours) in listOf(LocalDate.of(2026, 3, 29) to 23, LocalDate.of(2026, 10, 25) to 25)) {
            val closed = mutableListOf<DailyUsage>()
            val e = Engine(Config(mapOf("a" to Rule()))) { closed.add(it) }
            val start = day.atStartOfDay(rome).toInstant().toEpochMilli() - minute
            val end = day.plusDays(1).atStartOfDay(rome).toInstant().toEpochMilli() + 2 * minute
            e.step("a", start, 0, rome)
            e.step(null, end, end - start, rome)
            assertEquals(listOf(DailyUsage("a", day.minusDays(1), minute, 1),
                DailyUsage("a", day, hours * hour, 0)), closed.sortedBy { it.date })
            assertEquals(2 * minute, e.usage.getValue("a").millis)
            assertEquals(0, e.usage.getValue("a").opens)
        }
    }

    @Test fun lastOpeningSurvivesOnlyShortInterruptions() {
        val e = engine(Rule(opens = 3, session = 20))
        repeat(2) {
            assertNull(e.at(it * minute).block)
            e.at(it * minute + 1000, null)
        }
        e.at(2 * minute)
        e.at(21 * minute, null)
        assertEquals(minute, e.at(21 * minute + 29_999).delayMs)
        e.at(22 * minute, "unrelated")
        assertNull(e.active)
        assertFalse("unrelated" in e.usage)
        repeat(2) {
            e.at(22 * minute + 30_000 + it).expectBlock(24 * hour, BlockReason.OPENS)
        }
        assertEquals(3, e.usage.getValue("a").opens)
    }

    @Test fun noGraceMeansEveryReturnConsumesAnOpening() {
        val e = engine(Rule(opens = 1, grace = 0))
        e.at(0)
        e.at(1, null)
        e.at(1).expectBlock(24 * hour, BlockReason.OPENS)
    }

    @Test fun aClosedSlotEndsGraceEvenWithoutEventsDuringTheGap() {
        val schedule = Schedule(slots = listOf(Slot(0, 60), Slot(61, 90)))
        val e = engine(Rule(opens = 1, grace = 120, schedules = listOf(schedule)))
        e.at(0)
        e.at(hour - 1000, null)
        assertNotNull(e.at(hour + minute).block)
    }

    @Test fun graceSurvivesJoinedSchedulesButNotABriefBanDuringAbsence() {
        val e = engine(Rule(opens = 1, grace = 120, schedules = listOf(
            block(615, 616, 1), allow(540, 600), allow(600, 660)
        )))
        e.at(9 * hour)
        e.at(10 * hour - 1000, null)
        assertEquals(14 * minute, e.at(10 * hour + minute).delayMs)
        e.at(615 * minute - 1000, null)
        e.at(616 * minute).expectBlock(33 * hour, BlockReason.OPENS)
        assertEquals(1, e.usage.getValue("a").opens)
    }

    @Test fun pauseAndSlotsDetermineTheNextOpeningTogether() {
        val schedule = Schedule(slots = listOf(Slot(600, 720), Slot(840, 960)))
        val e = engine(Rule(session = 20, pause = 5, schedules = listOf(schedule)))
        val end = 12 * hour - 2 * minute
        assertEquals(20 * minute, e.at(end - 20 * minute).delayMs)
        e.at(end).expectBlock(14 * hour, BlockReason.SESSION)
        e.at(end + minute).expectBlock(14 * hour, BlockReason.PAUSE)
        assertNotNull(e.at(end + 5 * minute).block)
        assertEquals(20 * minute, e.at(14 * hour).delayMs)
        assertEquals(2, e.usage.getValue("a").opens)
    }

    @Test fun overnightPauseSkipsTomorrowWindowWhenABanCoversItsRemainder() {
        val e = engine(Rule(session = 1, pause = 6, opens = 1, schedules = listOf(
            allow(1320, 0, 1), block(4, 15, 2), allow(0, 10, 2), allow(600, 720, 2)
        )))
        e.at(24 * hour - 2 * minute)
        e.at(24 * hour - minute).expectBlock(34 * hour, BlockReason.SESSION)
        e.at(24 * hour + 5 * minute).expectBlock(34 * hour)
        assertEquals(minute, e.at(34 * hour).delayMs)
    }

    @Test fun switchingAtExpirationStartsPauseWithoutBlockingOtherApp() {
        val e = engine(Rule(session = 1, pause = 2))
        e.at(0)
        assertEquals(Decision(), e.at(minute, "other"))
        assertNotNull(e.at(2 * minute).block)
        assertNull(e.at(3 * minute).block)
    }

    @Test fun zeroPauseAllowsImmediateFreshSession() {
        val e = engine(Rule(session = 1))
        e.at(0)
        e.at(minute).expectBlock(minute, BlockReason.SESSION)
        assertNull(e.active)
        assertEquals(minute, e.at(minute + 1).delayMs)
        assertEquals(2, e.usage.getValue("a").opens)
    }

    @Test fun shorterSessionDuringGraceCannotScheduleANegativeDelay() {
        val e = engine(Rule(session = 2))
        e.at(0)
        e.at(minute, null)
        e.config = Config(mapOf("a" to Rule(session = 1, pause = 2)))
        assertNotNull(e.at(minute + 1000).block)
        assertNotNull(e.at(2 * minute).block)
        assertEquals(minute, e.at(3 * minute + 1000).delayMs)
    }

    @Test fun overnightPauseSurvivesRestartAndDailyReset() {
        val e = engine(Rule(session = 1, pause = 5, opens = 1))
        e.at(24 * hour - 2 * minute)
        e.at(24 * hour - minute).expectBlock(24 * hour + 4 * minute, BlockReason.SESSION)
        val restored = Engine(e.config, e.usage.toMutableMap())
        assertNotNull(restored.at(24 * hour).block)
        assertEquals(0, restored.usage.getValue("a").opens)
        assertNull(restored.at(24 * hour + 4 * minute).block)
    }

    @Test fun fullWeekBanHasNoInventedRetryTime() {
        val ban = Schedule(allow = false, slots = listOf(Slot(0, 720), Slot(720, 0)))
        val rule = Rule(schedules = listOf(ban))
        assertTrue(rule.blocksAllWeek())
        assertFalse(Rule(schedules = listOf(ban.copy(days = setOf(1, 2)))).blocksAllWeek())
        val gap = ban.copy(slots = listOf(Slot(0, 719), Slot(720, 0)))
        assertFalse(Rule(schedules = listOf(gap)).blocksAllWeek())
        val e = engine(rule)
        e.at(hour).expectBlock(null)
    }

    @Test fun allowancesAndBansCanCloseTheWholeWeekExceptOneSundayMinute() {
        val schedules = listOf(
            block(540, 600), block(600, 660), block(720, 780, 6), block(720, 779, 7),
            allow(540, 660, 1, 2, 3, 4, 5), allow(720, 780, 6, 7)
        )
        val closed = Rule(schedules = listOf(block(779, 780, 7)) + schedules)
        assertTrue(closed.blocksAllWeek())
        engine(closed).at(0).expectBlock(null)
        val sunday = Rule(schedules = schedules)
        assertFalse(sunday.blocksAllWeek())
        val e = engine(sunday)
        e.at(0).expectBlock(6 * 24 * hour + 779 * minute)
        assertEquals(minute, e.at(6 * 24 * hour + 779 * minute).delayMs)
    }

    @Test fun groupOnlyAppsShareTheirBudgetEvenWhenSwitchingDirectly() {
        val e = Engine(Config(groups = listOf(Group("Social", 5, setOf("a", "b")))))
        assertEquals(5 * minute, e.at(0).delayMs)
        assertEquals(3 * minute, e.at(2 * minute, "b").delayMs)
        e.at(5 * minute).expectBlock(24 * hour, BlockReason.GROUP, "Social")
        assertNull(e.active)
        assertNotNull(e.at(6 * minute, "b").block)
        assertEquals(5 * minute, e.at(24 * hour).delayMs)
    }

    @Test fun groupCountsEachMemberOpeningButNotRepeatedEventsOrQuickReturns() {
        val group = Group("Social", Rule(opens = 2, grace = 10), setOf("a", "b"))
        val e = Engine(Config(groups = listOf(group)))
        assertNull(e.at(0).block)
        assertNull(e.at(500).block)
        e.at(1_000, null)
        assertNull(e.at(10_999).block)
        assertEquals(1, e.usage.getValue(group.usageKey).opens)
        assertNull(e.at(11_000, "b").block)
        assertEquals(2, e.usage.getValue(group.usageKey).opens)
        e.at(11_001).expectBlock(24 * hour, BlockReason.OPENS, "Social")
        e.at(11_002).expectBlock(24 * hour, BlockReason.OPENS, "Social")
        assertEquals(2, e.usage.getValue(group.usageKey).opens)
        assertNull(e.at(24 * hour).block)
        assertEquals(1, e.usage.getValue(group.usageKey).opens)
    }

    @Test fun differentGroupGracePeriodsAreIndependentOfIndividualGrace() {
        val fast = Group("Fast", Rule(grace = 0, opens = 2), setOf("a", "b"))
        val slow = Group("Slow", Rule(grace = 10, opens = 1), setOf("a", "b"))
        val e = Engine(Config(mapOf("a" to Rule(opens = 1, grace = 60)), listOf(fast, slow)))
        e.at(0)
        e.at(1_000, null)
        assertNull(e.at(1_001).block)
        assertEquals(2, e.usage.getValue(fast.usageKey).opens)
        assertEquals(1, e.usage.getValue(slow.usageKey).opens)
        assertEquals(1, e.usage.getValue("a").opens)
        e.at(2_000, null)
        e.at(2_001).expectBlock(24 * hour, BlockReason.OPENS, "Fast")
    }

    @Test fun memberStatisticsFollowTheGroupGraceWhenNoIndividualRuleIsEnabled() {
        val group = Group("Social", Rule(opens = 5, grace = 0), setOf("a", "b"))
        val e = Engine(Config(groups = listOf(group)))
        e.at(0)
        e.at(1, null)
        e.at(2)
        e.at(3, "b")
        e.at(4)
        assertEquals(3, e.usage.getValue("a").opens)
        assertEquals(1, e.usage.getValue("b").opens)
        assertEquals(4, e.usage.getValue(group.usageKey).opens)
    }

    @Test fun existingMemberTotalsAreIncludedWhenGroupIsCreated() {
        val group = Group("Social", Rule(opens = 3, daily = 5), setOf("a", "b", "c"))
        val day = monday / (24 * hour)
        val usage = mutableMapOf(
            "a" to Usage(day, opens = 2, millis = 2 * minute),
            "b" to Usage(day, opens = 1, millis = minute),
            "c" to Usage(day - 1, opens = 10, millis = 5 * minute)
        )
        val e = Engine(Config(groups = listOf(group)), usage)
        assertEquals(3, group.opensToday(usage, day))
        e.at(6 * hour, "c").expectBlock(24 * hour, BlockReason.OPENS, "Social")
        e.config = Config(groups = listOf(group.copy(rule = group.rule.copy(opens = 4))))
        assertEquals(2 * minute, e.at(6 * hour, "c").delayMs)
        e.at(6 * hour + 2 * minute, "c").expectBlock(24 * hour, BlockReason.GROUP, "Social")
    }

    @Test fun sharedSessionContinuesAcrossMembersAndPauseSurvivesRestart() {
        val group = Group("Social", Rule(session = 3, pause = 2, grace = 0), setOf("a", "b"))
        val e = Engine(Config(groups = listOf(group)))
        assertEquals(3 * minute, e.at(0).delayMs)
        assertEquals(2 * minute, e.at(minute, "b").delayMs)
        assertEquals(minute, e.at(2 * minute).delayMs)
        e.at(3 * minute, "b").expectBlock(5 * minute, BlockReason.SESSION, "Social")
        val restored = Engine(e.config, e.usage.toMutableMap())
        restored.at(4 * minute).expectBlock(5 * minute, BlockReason.PAUSE, "Social")
        assertEquals(3 * minute, restored.at(5 * minute).delayMs)
        assertEquals(minute, restored.usage.getValue("b").millis)
        assertEquals(2 * minute, restored.usage.getValue("a").millis)
    }

    @Test fun groupPauseMayEndWithinTheLastIndividualOpening() {
        val group = Group("Social", Rule(session = 1, pause = 1), setOf("a", "b"))
        for (grace in listOf(60, 61)) {
            val e = Engine(Config(mapOf("a" to Rule(opens = 1, grace = grace)), listOf(group)))
            e.at(0)
            val retry = if (grace == 60) 24 * hour else 2 * minute
            e.at(minute).expectBlock(retry, BlockReason.SESSION, "Social")
            e.at(minute + 500).expectBlock(retry, BlockReason.PAUSE, "Social")
            if (grace == 60) e.at(2 * minute).expectBlock(24 * hour, BlockReason.OPENS)
            else assertEquals(minute, e.at(2 * minute).delayMs)
            assertEquals(1, e.usage.getValue("a").opens)
        }
    }

    @Test fun individualPauseMayEndWithinTheLastGroupOpeningUnlessAScheduleEndsGrace() {
        for (closed in listOf(false, true)) {
            val schedules = if (closed) listOf(block(2, 3)) else emptyList()
            val group = Group("Social", Rule(opens = 1, grace = 180, schedules = schedules), setOf("a", "b"))
            val e = Engine(Config(mapOf("a" to Rule(session = 1, pause = 2)), listOf(group)))
            e.at(0)
            e.at(minute).expectBlock(if (closed) 24 * hour else 3 * minute, BlockReason.SESSION)
            if (closed) e.at(3 * minute).expectBlock(24 * hour, BlockReason.OPENS, "Social")
            else assertEquals(minute, e.at(3 * minute).delayMs)
            assertEquals(1, e.usage.getValue(group.usageKey).opens)
        }
    }

    @Test fun shortGroupExitPreservesSessionButDifferentMemberCountsAnOpening() {
        val group = Group("Social", Rule(session = 3, grace = 60, opens = 2), setOf("a", "b"))
        val e = Engine(Config(groups = listOf(group)))
        e.at(0)
        e.at(minute, null)
        val restored = Engine(e.config, e.usage.toMutableMap())
        assertEquals(2 * minute, restored.at(2 * minute - 1, "b").delayMs)
        assertEquals(2, restored.usage.getValue(group.usageKey).opens)
        assertEquals(3 * minute, e.at(2 * minute).delayMs)
        assertEquals(2, e.usage.getValue(group.usageKey).opens)
    }

    @Test fun groupSessionCrossesMidnightWithoutInventingGroupHistory() {
        val group = Group("Social", Rule(session = 3, opens = 2, pause = 4), setOf("a", "b"))
        val closed = mutableListOf<DailyUsage>()
        val e = Engine(Config(groups = listOf(group))) { closed.add(it) }
        val midnight = 24 * hour
        assertEquals(2 * minute, e.at(midnight - 2 * minute).delayMs)
        assertEquals(minute, e.at(midnight, "b").delayMs)
        assertEquals(1, e.usage.getValue(group.usageKey).opens)
        e.at(midnight + minute, null)
        e.at(midnight + 2 * minute).expectBlock(midnight + 5 * minute, BlockReason.PAUSE, "Social")
        assertEquals(listOf(DailyUsage("a", LocalDate.of(2026, 1, 5), 2 * minute, 1)), closed)
    }

    @Test fun groupSchedulesIntersectIndividualWindowsAndRespectOvernightBans() {
        val group = Group("Social", Rule(schedules = listOf(block(1320, 120, 1))), setOf("a", "b"))
        val other = Group("News", Rule(schedules = listOf(allow(150, 210, 2))), setOf("a", "c"))
        val e = Engine(Config(mapOf("a" to Rule(schedules = listOf(allow(180, 240, 2)))),
            listOf(group, other)))
        assertEquals(hour, e.at(21 * hour).delayMs)
        e.at(22 * hour).expectBlock(27 * hour, BlockReason.SCHEDULE, "Social")
        e.at(23 * hour, "b").expectBlock(26 * hour, BlockReason.SCHEDULE, "Social")
        assertEquals(30 * minute, e.at(27 * hour).delayMs)
        e.at(27 * hour + 30 * minute).expectBlock(48 * hour, BlockReason.SCHEDULE, "News")
    }

    @Test fun disjointGroupWindowsHaveNoRetryAndDisabledGroupsHaveNoEffect() {
        val early = Group("Early", Rule(schedules = listOf(allow(0, 600))), setOf("a", "b"))
        val late = Group("Late", Rule(schedules = listOf(allow(600, 0))), setOf("a", "c"))
        val e = Engine(Config(groups = listOf(early, late)))
        e.at(hour).expectBlock(null, BlockReason.SCHEDULE, "Late")
        val off = late.copy(rule = late.rule.copy(enabled = false))
        e.config = Config(groups = listOf(early, off))
        assertEquals(9 * hour, e.at(hour).delayMs)
        assertEquals(Decision(), e.at(2 * hour, "c"))
        assertFalse("c" in e.usage)
    }

    @Test fun emergencyDoesNotAddAnOpeningToAnExpiredGroupSessionOrCancelItsPause() {
        val group = Group("Social", Rule(session = 1, pause = 5, grace = 60), setOf("a", "b"))
        val e = Engine(Config(groups = listOf(group)))
        e.at(0)
        e.at(minute).expectBlock(6 * minute, BlockReason.SESSION, "Social")
        e.at(2 * minute).expectBlock(6 * minute, BlockReason.PAUSE, "Social")
        assertNull(e.at(3 * minute, emergency = true).block)
        assertEquals(1, e.usage.getValue(group.usageKey).opens)
        e.at(3 * minute + 1, "b").expectBlock(6 * minute, BlockReason.PAUSE, "Social")
        assertEquals(minute + 1, e.usage.getValue("a").millis)
        assertEquals(0, e.usage.getValue("b").opens)
    }

    @Test fun mostRestrictiveOfSeveralGroupsAndIndividualLimitWins() {
        val e = Engine(Config(
            rules = mapOf("a" to Rule(daily = 2), "b" to Rule(enabled = false, daily = 1)),
            groups = listOf(Group("Web", 10, setOf("a", "b")), Group("Social", 5, setOf("a", "b")))
        ))
        assertEquals(2 * minute, e.at(0).delayMs)
        assertNotNull(e.at(2 * minute).block)
        assertEquals(3 * minute, e.at(2 * minute, "b").delayMs)
        e.at(5 * minute, "b").expectBlock(24 * hour, BlockReason.GROUP, "Social")
    }

    @Test fun emergencyDuringClosedHoursConsumesDailyAndSharedMinutes() {
        val e = Engine(Config(
            rules = mapOf("a" to Rule(schedules = listOf(allow(600, 720)), daily = 3)),
            groups = listOf(Group("Social", 5, setOf("a", "b")))
        ))
        e.at(9 * hour).expectBlock(10 * hour)
        assertEquals(15 * hour - minute, e.at(9 * hour + minute, emergency = true).delayMs)
        assertTrue(e.emergencyActive)
        assertEquals(3 * minute, e.at(9 * hour + 3 * minute, "b").delayMs)
        assertFalse(e.emergencyActive)
        e.at(9 * hour + 3 * minute, null)
        assertEquals(1, e.usage.getValue("a").opens)
        assertEquals(minute, e.at(10 * hour).delayMs)
        e.at(10 * hour + minute).expectBlock(34 * hour, BlockReason.DAILY)
    }

    @Test fun continuingAnExpiredSessionSkipsPromptTimeAndKeepsThePause() {
        val e = engine(Rule(session = 10, pause = 5))
        e.at(0)
        e.at(10 * minute).expectBlock(15 * minute, BlockReason.SESSION)
        e.at(11 * minute).expectBlock(15 * minute, BlockReason.PAUSE)
        assertNull(e.at(12 * minute, emergency = true).block)
        e.at(13 * minute, null)
        assertEquals(1, e.usage.getValue("a").opens)
        assertEquals(11 * minute, e.usage.getValue("a").millis)
        e.at(13 * minute).expectBlock(15 * minute, BlockReason.PAUSE)
        assertNull(e.at(15 * minute).block)
    }

    @Test fun closingThePromptEndsTheOpeningEvenWhenRemainingDailyTimeIsNegative() {
        val e = engine(Rule(daily = 1))
        e.at(0)
        e.at(minute).expectBlock(24 * hour, BlockReason.DAILY)
        e.at(minute, null)
        e.at(2 * minute).expectBlock(24 * hour, BlockReason.DAILY)
        assertEquals(24 * hour - 2 * minute, e.at(2 * minute, emergency = true).delayMs)
        e.at(4 * minute, null)
        assertEquals(2, e.usage.getValue("a").opens)
        assertEquals(3 * minute, e.usage.getValue("a").millis)
        e.at(4 * minute).expectBlock(24 * hour, BlockReason.DAILY)
    }

    @Test fun emergencyCannotBeResumedByGraceOrRestoringCounters() {
        val e = engine(Rule(opens = 1, grace = 30))
        e.at(0)
        e.at(minute, null)
        e.at(2 * minute).expectBlock(24 * hour, BlockReason.OPENS)
        e.at(2 * minute, emergency = true)
        assertEquals(2, e.usage.getValue("a").opens)
        val restored = Engine(e.config, e.usage.toMutableMap())
        restored.at(2 * minute).expectBlock(24 * hour, BlockReason.OPENS)
        e.at(3 * minute, null)
        e.at(3 * minute + 1).expectBlock(24 * hour, BlockReason.OPENS)
    }

    @Test fun emergencyAcrossMidnightKeepsHistoryAndChargesBothDays() {
        val closed = mutableListOf<DailyUsage>()
        val group = Group("Social", 1, setOf("a", "b"))
        val e = Engine(Config(groups = listOf(group))) { closed.add(it) }
        val midnight = 24 * hour
        e.at(midnight - 4 * minute)
        e.at(midnight - 3 * minute).expectBlock(midnight, BlockReason.GROUP, "Social")
        assertEquals(2 * minute, e.at(midnight - 2 * minute, emergency = true).delayMs)
        assertNull(e.at(midnight + minute, emergency = true).block)
        assertEquals(listOf(DailyUsage("a", LocalDate.of(2026, 1, 5), 3 * minute, 1)), closed)
        e.at(midnight + minute, "b").expectBlock(2 * midnight, BlockReason.GROUP, "Social")
        assertEquals(minute, e.usage.getValue("a").millis)
        assertEquals(0, e.usage.getValue("a").opens)
    }

    @Test fun clockChangeDoesNotExtendSession() {
        val e = engine(Rule(session = 5))
        e.at(0)
        assertEquals(3 * minute, e.step("a", monday + hour, 2 * minute, ZoneOffset.UTC).delayMs)
    }

    @Test fun repeatedHourReevaluatesTheSchedule() {
        val e = engine(Rule(schedules = listOf(block(130, 140))))
        val start = Instant.parse("2026-10-25T00:50:00Z").toEpochMilli()
        val rome = ZoneId.of("Europe/Rome")
        // 02:50 CEST, then 02:00 CET, then 02:10 CET.
        assertEquals(20 * minute, e.step("a", start, 0, rome).delayMs)
        assertNotNull(e.step("a", start + 20 * minute, 20 * minute, rome).block)
    }
}
