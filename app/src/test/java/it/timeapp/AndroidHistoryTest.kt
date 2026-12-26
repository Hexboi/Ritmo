package it.timeapp

import android.Manifest
import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.os.Process
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config as RoboConfig
import org.robolectric.shadows.ShadowUsageStatsManager.UsageStatsBuilder

@RunWith(RobolectricTestRunner::class)
@RoboConfig(sdk = [26, 36])
class AndroidHistoryTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val today = LocalDate.of(2026, 11, 2)
    private val yesterday = today.minusDays(1)
    private val hour = 3_600_000L

    private fun access(mode: Int) {
        val ops = checkNotNull(app.getSystemService(AppOpsManager::class.java))
        shadowOf(ops).setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName, mode)
    }

    private fun start(date: LocalDate) = date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun add(pkg: String, from: Long, to: Long, millis: Long,
                    interval: Int = UsageStatsManager.INTERVAL_DAILY) {
        val manager = checkNotNull(app.getSystemService(UsageStatsManager::class.java))
        shadowOf(manager).addUsageStats(interval, UsageStatsBuilder.newBuilder().setPackageName(pkg)
            .setFirstTimeStamp(from).setLastTimeStamp(to).setTotalTimeInForeground(millis).build())
    }

    @Test fun missingAccessIsDifferentFromEmptyHistory() {
        access(AppOpsManager.MODE_ALLOWED)
        assertTrue(AndroidHistory.allowed(app))
        assertTrue(AndroidHistory.read(app, setOf("a"), today).isEmpty())
        access(AppOpsManager.MODE_IGNORED)
        assertFalse(AndroidHistory.allowed(app))
        assertThrows(IllegalStateException::class.java) { AndroidHistory.read(app, setOf("a"), today) }
        access(AppOpsManager.MODE_DEFAULT)
        shadowOf(app).denyPermissions(Manifest.permission.PACKAGE_USAGE_STATS)
        assertFalse(AndroidHistory.allowed(app))
        shadowOf(app).grantPermissions(Manifest.permission.PACKAGE_USAGE_STATS)
        assertTrue(AndroidHistory.allowed(app))
    }

    @Test fun importsOnlyRequestedPackagesAndFinishedDailyIntervals() {
        access(AppOpsManager.MODE_ALLOWED)
        val old = today.minusYears(2)
        val day = start(yesterday)
        val until = start(today)
        add("a", start(old), start(old.plusDays(1)), 40_000)
        add("a", day, until, 90_000)
        add("other", day, until, 300_000)
        add("a", until, until + hour, 60_000)
        add("b", day + hour, until + hour, 60_000)
        add("b", day, until, 60_000, UsageStatsManager.INTERVAL_WEEKLY)
        add("b", start(today.minusDays(7)), until, 60_000)
        add("b", day, day + hour, 0)
        add("b", day, day + hour, hour + 1)
        assertEquals(listOf(
            DailyUsage("a", old, 40_000, 0, imported = true),
            DailyUsage("a", yesterday, 90_000, 0, imported = true)
        ), AndroidHistory.read(app, setOf("a", "b"), today))
    }

    @Test fun mergesDisjointFragmentsOnceAndIgnoresOverlappingCopies() {
        access(AppOpsManager.MODE_ALLOWED)
        val day = start(yesterday)
        add("a", day + 3 * hour, day + 5 * hour, 90_000)
        add("a", day, day + 3 * hour, 60_000)
        add("a", day, day + 3 * hour, 60_000)
        add("a", day + hour, day + 2 * hour, 50_000)
        add("b", day, day + hour, 120_000)
        assertEquals(listOf(
            DailyUsage("a", yesterday, 150_000, 0, imported = true),
            DailyUsage("b", yesterday, 120_000, 0, imported = true)
        ), AndroidHistory.read(app, setOf("a", "b"), today))
    }

    @Test fun keepsRollingDayAndLocalMidnightBoundariesThroughClockChanges() {
        access(AppOpsManager.MODE_ALLOWED)
        val original = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Europe/Rome"))
            val spring = LocalDate.of(2026, 3, 29)
            val autumn = LocalDate.of(2026, 10, 25)
            val rolling = start(today.minusDays(2)) + 6 * hour
            add("a", start(spring), start(spring) + 24 * hour, 10_000)
            add("a", start(autumn), start(autumn.plusDays(1)), 20_000)
            add("a", rolling, rolling + 24 * hour - 1, 30_000)
            assertEquals(listOf(
                DailyUsage("a", spring, 10_000, 0, imported = true, endDate = spring.plusDays(1)),
                DailyUsage("a", autumn, 20_000, 0, imported = true),
                DailyUsage("a", today.minusDays(2), 30_000, 0, imported = true, endDate = yesterday)
            ), AndroidHistory.read(app, setOf("a"), today))
        } finally {
            TimeZone.setDefault(original)
        }
    }
}
