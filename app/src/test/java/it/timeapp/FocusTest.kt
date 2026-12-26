package it.timeapp

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class FocusTest {
    private val zone = ZoneId.of("Europe/Rome")
    private val monday = ZonedDateTime.of(2026, 1, 5, 23, 0, 0, 0, zone)
    private val group = Group("Study", Rule(enabled = false), setOf("editor", "notes"))
    private val all = setOf("editor", "notes", "video")
    private val night = Schedule(false, setOf(1), listOf(Slot(1380, 60)))
    private fun Focus.at(t: ZonedDateTime) = state(t.toInstant().toEpochMilli(), 0, t.zone)
    private fun FocusState.forApp(pkg: String) = block(pkg, listOf(group), monday)

    @Test fun allOnlyAndExceptAreDistinctAndNeverBroadenWhenGroupIsDeleted() {
        for ((target, blocked) in listOf(
            FocusTarget() to all, FocusTarget("Study") to group.apps,
            FocusTarget("Study", true) to setOf("video")
        )) {
            val focus = Focus(plan = FocusPlan(target, listOf(night)))
            assertEquals(blocked, focus.targets(all, listOf(group)))
            assertEquals(blocked, all.filterTo(mutableSetOf()) { focus.at(monday).forApp(it) != null })
            if (target.groupId != null) {
                assertFalse(focus.validGroups(emptyList()).configured)
                assertFalse(target.includes("video", emptyList()))
            }
            assertEquals(focus, focus.validGroups(listOf(group.copy(name = "New name"))))
        }
    }

    @Test fun monotonicTimerSurvivesClockChangesAndNeverExtendsAfterReboot() {
        val timer = FocusTimer(FocusTarget(silent = true), 1, 100000L, 70000L, 3)
        assertSame(timer, timer.restore(500000L, 30000L, 3))
        assertEquals(540000L, Focus(timer).state(500000L, 30000L, zone).timerEnd)
        assertNull(timer.restore(1000L, 70000L, 3))
        assertEquals(17000L, timer.restore(85000L, 2000L, 4)?.elapsedEnd)
        assertNull(timer.restore(120000L, 2000L, 4))
        assertNull(timer.restore(0L, 1000L, 4))
        assertFalse(Focus(timer).state(120000L, 70000L, zone).silent)
    }

    @Test fun recurringQuietHoursHaveExclusiveEndsAndCarryIntoTomorrow() {
        val plan = FocusPlan(FocusTarget(silent = true), listOf(night))
        val focus = Focus(plan = plan)
        val before = focus.at(monday.minusSeconds(1))
        assertNull(before.forApp("notes"))
        assertEquals(monday.toInstant().toEpochMilli(), before.nextChange)
        assertTrue(focus.at(monday).silent)
        assertEquals(monday.plusHours(2), focus.at(monday).forApp("video")?.retryAt)
        assertTrue(focus.at(monday.plusMinutes(119)).silent)
        assertFalse(focus.at(monday.plusHours(2)).silent)
        assertEquals(monday.plusDays(7).toInstant().toEpochMilli(), focus.at(monday.plusHours(2)).nextChange)
        assertNull(Focus(plan = plan.copy(enabled = false)).at(monday).nextChange)
    }

    @Test fun overlappingTimerAndScheduleBothApplyAndOnlyOneRequestsSilence() {
        val timer = FocusTimer(FocusTarget("Study", true, true), 25, 0, 1500000L, 1)
        val plan = FocusPlan(FocusTarget("Study"), listOf(night))
        val state = Focus(timer, plan).at(monday)
        assertTrue(state.silent)
        assertEquals(monday.plusMinutes(25), state.forApp("video")?.retryAt)
        assertEquals(monday.plusHours(2), state.forApp("editor")?.retryAt)
        assertEquals(monday.plusMinutes(25).toInstant().toEpochMilli(), state.nextChange)
        val all = Focus(timer, plan.copy(target = FocusTarget())).at(monday)
        assertEquals(monday.plusHours(2), all.forApp("video")?.retryAt)
    }

    @Test fun timerContinuesStraightIntoAPlannedNightOnlyForItsTargets() {
        val timer = FocusTimer(FocusTarget(), 25, 0, 25 * 60_000L, 1)
        val plan = FocusPlan(FocusTarget("Study"), listOf(night))
        val state = Focus(timer, plan).at(monday.minusMinutes(25))
        assertNull(state.plan)
        assertEquals(monday, state.forApp("video")?.retryAt)
        assertEquals(monday.plusHours(2), state.forApp("notes")?.retryAt)
        val separated = Focus(timer, plan).at(monday.minusMinutes(26))
        assertEquals(monday.minusMinutes(1), separated.forApp("notes")?.retryAt)
    }

    @Test fun dstGapUsesActualLocalBoundariesAndWholeWeekRemainsStoppable() {
        val sunday = ZonedDateTime.of(2026, 3, 29, 1, 30, 0, 0, zone)
        val gap = Focus(plan = FocusPlan(FocusTarget(), listOf(Schedule(false, setOf(7), listOf(Slot(90, 210))))))
        assertEquals(sunday.plusHours(1).toInstant().toEpochMilli(), gap.at(sunday).nextChange)
        val always = Focus(plan = FocusPlan(FocusTarget(), listOf(Schedule(false, slots = listOf(Slot(0, 1440))))))
        assertEquals(BlockReason.FOCUS, always.at(monday).forApp("video")?.reason)
        assertNull(always.at(monday).nextChange)
        assertEquals(listOf(Slot(0, 1440)), always.plan!!.rule.week.intervals(2, allowed = false))
    }
}
