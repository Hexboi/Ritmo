package it.timeapp

import android.content.Context
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config as RoboConfig
import org.robolectric.annotation.LooperMode
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit

internal fun awaitHistoryWorker() {
    // Wait for earlier writes and the read, then deliver its callback on the paused main looper.
    val field = History::class.java.getDeclaredField("worker").apply { isAccessible = true }
    (field.get(null) as ExecutorService).submit {}.get(15, TimeUnit.SECONDS)
    shadowOf(Looper.getMainLooper()).idle()
}

@RunWith(RobolectricTestRunner::class)
@RoboConfig(sdk = [28, 36], shadows = [ServiceInfoShadow::class])
@LooperMode(LooperMode.Mode.PAUSED)
class HistoryTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val day = LocalDate.of(2026, 1, 5)
    private val previous = DailyUsage("a", day.minusDays(1), 300_000, 3)
    private val current = DailyUsage("a", day, 60_000, 1)
    private val counter = Usage(day.toEpochDay(), opens = 1, millis = 60_000)

    private fun DailyUsage.on(date: LocalDate) = copy(date = date, endDate = date)

    private fun load(vararg selected: String, range: DateRange? = null): List<DailyUsage> {
        var result: List<DailyUsage>? = null
        History.load(app, selected.toSet(), range) {
            assertSame(Looper.getMainLooper(), Looper.myLooper())
            result = it
        }
        awaitHistoryWorker()
        return requireNotNull(result)
    }

    private fun importAndroid(
        vararg selected: String, read: (Set<String>, LocalDate) -> List<DailyUsage>
    ): ImportResult {
        var result: ImportResult? = null
        History.importAndroid(app, selected.toSet(), { _, packages, today ->
            assertNotSame(Looper.getMainLooper(), Looper.myLooper())
            read(packages, today)
        }) {
            assertSame(Looper.getMainLooper(), Looper.myLooper())
            result = it
        }
        awaitHistoryWorker()
        return requireNotNull(result)
    }

    @Test fun savedCountersSurviveRebootAndSimulationsAreReadOnly() {
        val config = Config(mapOf("a" to Rule(opens = 3)))
        Store.save(app, config)
        Settings.Global.putInt(app.contentResolver, Settings.Global.BOOT_COUNT, 7)
        Store.saveUsage(app, mapOf("a" to counter.copy(sessionMs = 20_000)))
        Settings.Global.putInt(app.contentResolver, Settings.Global.BOOT_COUNT, 8)
        val before = Store.prefs(app).all
        val tomorrow = day.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        Engine(config, Store.usage(app)).step("a", tomorrow, 10, ZoneOffset.UTC)
        assertEquals(listOf(current), load("a"))
        assertEquals(before, Store.prefs(app).all)
        assertFalse(app.getDatabasePath("history.db").exists())
    }

    @Test fun repeatedWritesAndOverlappingSnapshotsCountEachDayOnce() {
        val counters = mapOf("a" to counter, "b" to counter)
        Store.saveUsage(app, counters, listOf(previous, previous.copy(pkg = "b")))
        Store.saveUsage(app, counters, listOf(previous, current))
        assertEquals(listOf(previous, current), load("a"))
        assertEquals(listOf(previous.copy(pkg = "b"), current.copy(pkg = "b")), load("b"))
        assertEquals(4, load("a", "b").size)
        assertTrue(load().isEmpty())
    }

    @Test fun boundedReadIncludesFirstDayPerAppAndSixDayContextOnlyForDailyView() {
        val first = current.on(day.minusYears(4))
        val start = current.on(day.minusDays(6))
        val other = previous.copy(pkg = "b")
        val records = listOf(first, current.on(day.minusDays(7)), start, previous, current,
            current.on(day.plusDays(1)), other, other.on(day.plusDays(2)))
        Store.saveUsage(app, emptyMap(), records)
        val daily = DateRange.containing(day, Period.DAY)
        assertEquals(listOf(first, start, previous, current, other), load("a", "b", range = daily))
        val custom = DateRange(day.minusDays(1), day)
        assertEquals(listOf(first, previous, current, other), load("a", "b", range = custom))
        assertEquals(listOf(first, other), load("a", "b", range = DateRange(day.minusDays(3), day.minusDays(2))))
        assertEquals(records.size, load("a", "b").size)
    }

    @Test fun importKeepsExistingRowsAndUsesEachAppsFirstLocalDay() {
        val today = LocalDate.now()
        val local = current.on(today.minusDays(8))
        app.openOrCreateDatabase("history.db", Context.MODE_PRIVATE, null).use {
            it.execSQL("CREATE TABLE days (pkg TEXT, day INTEGER, ms INTEGER, opens INTEGER, " +
                "PRIMARY KEY(pkg, day)) WITHOUT ROWID")
            it.execSQL("INSERT INTO days VALUES ('a', ?, ?, ?)",
                arrayOf<Any>(local.date.toEpochDay(), local.millis, local.opens))
        }
        val group = Group("Social", 10, setOf("b", "c"))
        Store.save(app, Config(mapOf("a" to Rule()), listOf(group)))
        val latest = current.copy(pkg = "b").on(today.minusDays(3))
        Store.saveUsage(app, mapOf("b" to counter.copy(date = latest.date.toEpochDay())))
        val pending = current.copy(pkg = "c").on(today.minusDays(4))
        Store.prefs(app).edit().putStringSet("pendingDays",
            setOf("c|${pending.date.toEpochDay()}|${pending.millis}|${pending.opens}")).apply()
        val before = Store.usage(app)
        val a = DailyUsage("a", today.minusDays(12), 5000, 0, true)
        val b = DailyUsage("b", today.minusDays(4), 6000, 0, true)
        val c = DailyUsage("c", today.minusDays(6), 7000, 0, true)
        val input = listOf(b, c, a, a.copy(millis = 8000), local, latest, pending,
            a.on(today.minusDays(7)), b.on(today.minusDays(2)), c.on(today.minusDays(3)),
            a.on(today.minusDays(9)).copy(endDate = local.date), a.copy(pkg = "unknown"))
        var requested = emptySet<String>()
        val result = importAndroid("a", "b", "c", "unknown") { selected, _ ->
            requested = selected
            input
        }
        assertEquals(setOf("a", "b", "c"), requested)
        assertEquals(ImportResult(3, a.date), result)
        assertEquals(ImportResult(), importAndroid("a", "b", "c") { _, _ -> input })
        assertEquals(before, Store.usage(app))
        assertEquals(listOf(a, local), load("a"))
        assertEquals(listOf(b, latest), load("b"))
        assertEquals(listOf(c, pending), load("c"))
        assertEquals(listOf(a, local), load("a", range = DateRange(today.minusDays(1), today)))
        assertTrue(load("unknown").isEmpty())
    }

    @Test fun importsOnlyCompleteDaysAndLocalCountersAlwaysTakePrecedence() {
        Store.save(app, Config(mapOf("a" to Rule(), "b" to Rule())))
        val today = LocalDate.now()
        val yesterday = today.minusDays(1)
        val row = DailyUsage("a", yesterday, 1234, 0, true)
        val result = importAndroid("a") { _, _ ->
            listOf(row.on(today), row.on(today.plusDays(1)), row.copy(pkg = "b"),
                row.on(today.minusDays(2)).copy(endDate = today),
                row.on(today.minusDays(3)).copy(millis = 0), row)
        }
        assertEquals(ImportResult(1, yesterday), result)
        assertTrue(load("b").isEmpty())
        assertTrue(Store.usage(app).isEmpty())
        assertEquals(listOf(row), load("a"))
        val local = current.on(yesterday)
        Store.saveUsage(app, mapOf("a" to counter.copy(date = yesterday.toEpochDay())))
        assertEquals(listOf(local), load("a"))
        Store.saveUsage(app, emptyMap(), listOf(local))
        assertEquals(listOf(local), load("a"))
    }

    @Test fun finalRemovalPurgesImportsAndCancelsInFlightResults() {
        val config = Config(mapOf("a" to Rule()))
        Store.save(app, config)
        val row = DailyUsage("a", LocalDate.now().minusDays(3), 1234, 0, true)
        assertEquals(1, importAndroid("a") { _, _ -> listOf(row) }.saved)
        val removed = importAndroid("a") { _, _ ->
            Store.save(app, Config())
            listOf(row.on(row.date.minusDays(1)))
        }
        assertEquals(ImportResult(), removed)
        Store.save(app, config)
        assertTrue(load("a").isEmpty())
    }

    @Test fun unavailableSourceAndInterruptedImportLeaveNoPartialResults() {
        Store.save(app, Config(mapOf("a" to Rule())))
        assertTrue(importAndroid("a") { _, _ -> throw SecurityException() }.failed)
        val row = DailyUsage("a", LocalDate.now().minusDays(3), 1234, 0, true)
        assertEquals(1, importAndroid("a") { _, _ -> listOf(row) }.saved)
        app.openOrCreateDatabase("history.db", Context.MODE_PRIVATE, null).use {
            it.execSQL("CREATE TRIGGER reject BEFORE INSERT ON days WHEN NEW.ms=999 " +
                "BEGIN SELECT RAISE(ABORT, 'unavailable'); END")
        }
        val result = importAndroid("a") { _, _ ->
            listOf(row.on(row.date.minusDays(1)), row.on(row.date.minusDays(2)).copy(millis = 999))
        }
        assertEquals(ImportResult(failed = true), result)
        assertEquals(listOf(row), load("a"))
    }

    @Test fun pausedOrGroupedAppsKeepHistoryUntilFinalRemovalEvenWithoutService() {
        val group = Group("Social", 10, setOf("a", "b"))
        val paused = Config(mapOf("a" to Rule(enabled = false)))
        Store.save(app, Config(mapOf("a" to Rule())))
        Store.saveUsage(app, mapOf("a" to counter), listOf(previous))
        Store.save(app, paused)
        assertEquals(listOf(previous, current), load("a"))
        Store.save(app, Config(groups = listOf(group)))
        assertEquals(listOf(previous, current), load("a"))
        Store.save(app, Config())
        Store.save(app, paused)
        assertTrue(load("a").isEmpty())
        assertTrue(Store.usage(app).isEmpty())
    }

    @Test fun failedWriteLeavesCountersAndIsRetriedOnNextRead() {
        app.openOrCreateDatabase("history.db", Context.MODE_PRIVATE, null).use {
            it.execSQL("CREATE TABLE days (missing INTEGER)")
        }
        Store.saveUsage(app, mapOf("a" to counter), listOf(previous))
        assertEquals(listOf(current), load("a"))
        assertEquals(counter, Store.usage(app)["a"])
        app.deleteDatabase("history.db")
        assertEquals(listOf(previous, current), load("a"))
        assertEquals(listOf(previous, current), load("a"))
    }

    @Suppress("DEPRECATION")
    @Test fun realServiceArchivesAnOldGroupCounterAndDoesNotRestoreRemovedApps() {
        val pkg = "test.social"
        val group = Group("Social", 10, setOf(pkg, "other"))
        Store.save(app, Config(groups = listOf(group)))
        val yesterday = LocalDate.now().minusDays(1)
        Store.saveUsage(app, mapOf(pkg to counter.copy(date = yesterday.toEpochDay())))
        Store.acceptAccess(app)
        val service = Robolectric.setupService(LimitService::class.java)
        try {
            LimitService::class.java.getDeclaredMethod("onServiceConnected").apply {
                isAccessible = true
            }.invoke(service)
            val event = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
            event.packageName = pkg
            event.className = "MainActivity"
            service.onAccessibilityEvent(event)
            event.recycle()
            val rows = load(pkg)
            assertEquals(2, rows.size)
            assertEquals(current.copy(pkg = pkg).on(yesterday), rows.first())
            assertEquals(1, rows.last().opens)
            Store.save(app, Config())
            LimitService.refresh()
            Store.save(app, Config(mapOf(pkg to Rule())))
            LimitService.refresh()
            assertTrue(load(pkg).isEmpty())
            assertTrue(Store.usage(app).isEmpty())
        } finally {
            service.onDestroy()
        }
    }
}
