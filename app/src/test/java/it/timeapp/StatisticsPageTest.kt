package it.timeapp

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.time.LocalDate
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config as RoboConfig
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowAlertDialog

@RunWith(RobolectricTestRunner::class)
@RoboConfig(sdk = [35])
class StatisticsPageTest {
    private fun launch(test: MainActivity.() -> Unit) {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            controller.get().test()
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun View.tree(): List<View> = if (this is ViewGroup)
        listOf(this) + (0 until childCount).flatMap { getChildAt(it).tree() } else listOf(this)

    private fun MainActivity.label(id: Int) = window.decorView.tree().filterIsInstance<TextView>()
        .single { it.text.toString() == getString(id) }

    private fun MainActivity.control(id: Int) = window.decorView.tree()
        .single { it.contentDescription?.startsWith(getString(id)) == true }

    private fun MainActivity.openFromHome() {
        val entry = generateSequence<View>(label(R.string.stats_open)) { it.parent as? View }
        assertTrue(entry.first { it.isClickable }.performClick())
    }

    private fun MainActivity.total() = (label(R.string.stats_total).parent as ViewGroup)
        .getChildAt(1).let { (it as TextView).text.toString() }

    private fun MainActivity.average() = (label(R.string.stats_daily_average).parent as ViewGroup)
        .getChildAt(1).let { (it as TextView).text.toString() }

    private fun MainActivity.choose(name: String) {
        assertTrue(control(R.string.stats_filter).performClick())
        val list = ShadowAlertDialog.getLatestAlertDialog().listView
        val i = (0 until list.count).single { list.getItemAtPosition(it).toString() == name }
        list.performItemClick(list.adapter.getView(i, null, list), i, list.adapter.getItemId(i))
        assertTrue(control(R.string.stats_filter).contentDescription.toString().endsWith(name))
    }

    private fun awaitHistory() {
        val field = History::class.java.getDeclaredField("worker").apply { isAccessible = true }
        (field.get(null) as ExecutorService).submit {}.get(15, TimeUnit.SECONDS)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun homeOpensEmptyStatisticsAndBackRestoresSettingsShortcut() = launch {
        fun hasSettings() = window.decorView.tree().any { it.contentDescription == getString(R.string.pref_title) }
        assertTrue(hasSettings())
        openFromHome()
        assertTrue(label(R.string.stats_no_apps).isShown)
        assertTrue(label(R.string.home_add).isClickable)
        assertFalse(hasSettings())
        assertTrue(control(R.string.stats_back).performClick())
        assertTrue(label(R.string.home_title).isShown)
        assertTrue(hasSettings())
    }

    @Test fun groupAndAppFiltersChangeTotalsAndBarsWithoutChangingCounters() {
        val app = RuntimeEnvironment.getApplication()
        val today = LocalDate.of(2026, 1, 6) // Tuesday
        val group = Group("Social", 60, setOf("a", "b"))
        Store.save(app, Config(mapOf("a" to Rule(daily = 20), "c" to Rule(opens = 8)), listOf(group)))
        val counters = mapOf("a" to Usage(today.toEpochDay(), opens = 2, millis = 300_000))
        Store.saveUsage(app, counters)
        val samples = listOf(
            DailyUsage("a", today.minusDays(1), 120_000, 3),
            DailyUsage("a", today, 300_000, 2),
            DailyUsage("b", today, 660_000, 7),
            DailyUsage("c", today, 780_000, 4)
        )
        launch {
            StatisticsPage(this, page(), today).show(samples)
            fun checkBar(opens: Int) {
                val value = resources.getQuantityString(R.plurals.home_opens, opens, opens)
                assertTrue(control(R.string.stats_detail).contentDescription.toString().endsWith(value))
            }
            assertEquals(durationLabel(31 * 60_000L), total())
            choose(getString(R.string.stats_group, group.name))
            assertEquals(durationLabel(18 * 60_000L), total())
            val name = appName("b")
            val row = window.decorView.tree().filterIsInstance<TextView>().single { it.text.toString() == name }
            assertTrue(generateSequence<View>(row) { it.parent as? View }.first { it.isClickable }.performClick())
            assertTrue(control(R.string.stats_filter).contentDescription.toString().endsWith(name))
            assertEquals(durationLabel(11 * 60_000L), total())
            choose(appName("a"))
            assertEquals(durationLabel(7 * 60_000L), total())
            label(R.string.stats_opens).performClick()
            assertEquals("5", total())
            checkBar(2)
            assertFalse(control(R.string.stats_next_bar).isEnabled)
            control(R.string.stats_prev_bar).performClick()
            checkBar(3)
            assertFalse(control(R.string.stats_prev_bar).isEnabled)
            control(R.string.stats_next_bar).performClick()
            checkBar(2)
            assertEquals(counters, Store.usage(this))
        }
    }

    @Test fun importedTimeHasASourceAndNeverAppearsAsZeroOpens() {
        val today = LocalDate.of(2026, 1, 7) // Wednesday
        val app = RuntimeEnvironment.getApplication()
        Store.save(app, Config(mapOf("a" to Rule(daily = 20), "b" to Rule(opens = 8))))
        val rows = listOf(
            DailyUsage("a", today.minusDays(2), 900_000, 0, imported = true),
            DailyUsage("b", today, 540_000, 3)
        )
        launch {
            StatisticsPage(this, page(), today).show(rows)
            fun detail() = control(R.string.stats_detail).contentDescription.toString()
            assertEquals(durationLabel(1_440_000), total())
            assertEquals(durationLabel(720_000), average())
            assertTrue(label(R.string.stats_source_time).isShown)
            assertTrue(detail().contains(getString(R.string.app_name)))
            control(R.string.stats_prev_bar).performClick()
            assertTrue(detail().contains(getString(R.string.stats_source_missing)))
            control(R.string.stats_prev_bar).performClick()
            assertTrue(detail().contains(getString(R.string.stats_source_android)))
            label(R.string.stats_opens).performClick()
            assertEquals("3", total())
            assertEquals("3", average())
            assertTrue(detail().contains(getString(R.string.stats_source_missing)))
            assertTrue(label(R.string.stats_source_opens).isShown)
            choose(appName("a"))
            assertEquals("—", total())
            assertEquals("—", average())
            val zero = resources.getQuantityString(R.plurals.home_opens, 0, 0)
            assertFalse(window.decorView.tree().filterIsInstance<TextView>().any { zero in it.text.toString() })
        }
    }

    @Test fun afterImportReloadsAllAppsInTimeModeEvenOnMonday() {
        val today = LocalDate.of(2026, 1, 5)
        val earlier = today.minusDays(10)
        val app = RuntimeEnvironment.getApplication()
        Store.save(app, Config(mapOf("a" to Rule(daily = 20), "b" to Rule(opens = 8))))
        Store.saveUsage(app, mapOf("a" to Usage(today.toEpochDay(), opens = 2, millis = 120_000)),
            listOf(DailyUsage("b", earlier, 600_000, 1)))
        launch {
            val stats = StatisticsPage(this, page(), today)
            stats.show(listOf(DailyUsage("a", today, 120_000, 2)))
            choose(appName("a"))
            label(R.string.stats_opens).performClick()
            assertEquals("2", total())
            stats.showImported(earlier)
            awaitHistory()
            assertTrue(control(R.string.stats_filter).contentDescription.toString().endsWith(getString(R.string.stats_all)))
            assertEquals(durationLabel(720_000), total())
        }
    }

    @Test
    @LooperMode(LooperMode.Mode.PAUSED)
    fun stopDropsRowsAndChartThenRestoresFilterMetricAndSelectedBar() {
        val app = RuntimeEnvironment.getApplication()
        val today = LocalDate.now()
        val counters = mapOf("a" to Usage(today.toEpochDay(), opens = 2, millis = 120_000),
            "b" to Usage(today.toEpochDay(), opens = 3, millis = 180_000))
        Store.save(app, Config(mapOf("a" to Rule(daily = 20), "b" to Rule(daily = 45))))
        Store.saveUsage(app, counters, listOf(DailyUsage("a", today.minusDays(1), 60_000, 1)))
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            with(controller.get()) {
                openFromHome()
                awaitHistory()
                choose(appName("a"))
                label(R.string.stats_opens).performClick()
                label(R.string.stats_day).performClick()
                awaitHistory()
                control(R.string.stats_prev_bar).performClick()
                val detail = control(R.string.stats_detail).contentDescription
                val stats = checkNotNull(statistics)
                fun cache(name: String) = StatisticsPage::class.java.getDeclaredField(name)
                    .apply { isAccessible = true }.get(stats)
                assertTrue((cache("rows") as List<*>).isNotEmpty())
                stats.refresh()
                controller.pause().stop()
                awaitHistory()
                assertNull(cache("loaded"))
                assertTrue((cache("rows") as List<*>).isEmpty())
                assertFalse(window.decorView.tree().any { it is UsageChart })

                controller.restart().resume()
                awaitHistory()
                assertEquals("2", total())
                assertEquals(detail, control(R.string.stats_detail).contentDescription)
                assertTrue(control(R.string.stats_filter).contentDescription.toString().endsWith(appName("a")))
                assertEquals(counters, Store.usage(this))
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    @LooperMode(LooperMode.Mode.PAUSED)
    fun importCompletingWhileStoppedWaitsForResume() {
        val app = RuntimeEnvironment.getApplication()
        val today = LocalDate.now()
        val first = today.minusDays(10)
        Store.save(app, Config(mapOf("a" to Rule(daily = 20))))
        Store.saveUsage(app, mapOf("a" to Usage(today.toEpochDay(), opens = 1, millis = 60_000)),
            listOf(DailyUsage("a", first, 180_000, 0, imported = true)))
        launch {
            openFromHome()
            val stats = checkNotNull(statistics)
            stats.onStop()
            stats.showImported(first)
            stats.refresh()
            awaitHistory()
            assertFalse(window.decorView.tree().any { it is UsageChart })
            stats.onStart()
            stats.refresh()
            awaitHistory()
            assertEquals(durationLabel(240_000), total())
        }
    }

    @Test
    @LooperMode(LooperMode.Mode.PAUSED)
    fun homeLoadsArchivedYearsAndRefreshesTheSelectedAppOnResume() {
        val app = RuntimeEnvironment.getApplication()
        val today = LocalDate.now()
        val lastYear = today.withDayOfYear(1).minusYears(1)
        val a = Usage(today.toEpochDay(), opens = 2, millis = 300_000)
        val b = Usage(today.toEpochDay(), opens = 1, millis = 180_000)
        // The second date requires a range query, not just the first recorded day.
        val history = listOf(
            DailyUsage("a", lastYear, 600_000, 1),
            DailyUsage("a", lastYear.plusMonths(1), 900_000, 2),
            DailyUsage("a", today.minusDays(1), 120_000, 1)
        )
        Store.save(app, Config(mapOf("a" to Rule(daily = 60), "b" to Rule(daily = 45))))
        Store.saveUsage(app, mapOf("a" to a, "b" to b), history)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            with(controller.get()) {
                openFromHome()
                awaitHistory()
                assertTrue(label(R.string.stats_title).isShown)
                label(R.string.stats_year).performClick()
                awaitHistory()
                val thisYear = a.millis + history.filter { it.date.year == today.year }.sumOf { it.millis }
                assertEquals(durationLabel(thisYear + b.millis), total())
                choose(appName("a"))
                assertEquals(durationLabel(thisYear), total())

                control(R.string.stats_prev).performClick()
                awaitHistory()
                val previous = history.filter { it.date.year == lastYear.year }.sumOf { it.millis }
                assertEquals(durationLabel(previous), total())
                control(R.string.stats_current).performClick()
                awaitHistory()
                assertEquals(durationLabel(thisYear), total())
                assertFalse(control(R.string.stats_next).isEnabled)

                controller.pause()
                val updated = mapOf("a" to a.copy(millis = a.millis + 60_000), "b" to b)
                Store.saveUsage(app, updated)
                controller.resume()
                awaitHistory()
                assertEquals(durationLabel(thisYear + 60_000), total())
                assertEquals(updated, Store.usage(this))
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
