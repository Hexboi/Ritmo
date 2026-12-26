package it.timeapp

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.DialogInterface
import android.os.Looper
import android.os.Process
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.time.LocalDate
import java.time.ZoneId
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
import org.robolectric.shadows.ShadowToast
import org.robolectric.shadows.ShadowUsageStatsManager.UsageStatsBuilder

@RunWith(RobolectricTestRunner::class)
@RoboConfig(sdk = [26, 36])
@LooperMode(LooperMode.Mode.PAUSED)
class HistoryImportTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val today = LocalDate.now()
    private val day = today.minusDays(8)
    private val original = Config(mapOf("solo" to Rule(daily = 20)),
        listOf(Group("Group", 40, setOf("solo", "group"))))

    private fun access(enabled: Boolean) {
        val ops = checkNotNull(app.getSystemService(AppOpsManager::class.java))
        shadowOf(ops).setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName,
            if (enabled) AppOpsManager.MODE_ALLOWED else AppOpsManager.MODE_IGNORED)
    }

    private fun seed(pkg: String, date: LocalDate = day) {
        val start = date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val manager = checkNotNull(app.getSystemService(UsageStatsManager::class.java))
        shadowOf(manager).addUsageStats(UsageStatsManager.INTERVAL_DAILY,
            UsageStatsBuilder.newBuilder().setPackageName(pkg).setFirstTimeStamp(start)
                .setLastTimeStamp(start + 3_600_000).setTotalTimeInForeground(600_000).build())
    }

    private fun idle() {
        val worker = History::class.java.getDeclaredField("worker").apply { isAccessible = true }
        (worker.get(null) as ExecutorService).submit {}.get(15, TimeUnit.SECONDS)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun imported(): List<String> {
        var saved: List<DailyUsage>? = null
        History.load(app, setOf("solo", "group", "future", "revoked")) { saved = it }
        idle()
        return checkNotNull(saved).filter { it.imported }.map { it.pkg }.sorted()
    }

    private fun View.widgets(): List<View> = if (this is ViewGroup)
        (0 until childCount).flatMap { getChildAt(it).widgets() } else listOf(this)

    private fun MainActivity.label(id: Int) = window.decorView.widgets().filterIsInstance<TextView>()
        .single { it.text.toString() == getString(id) }

    private fun MainActivity.requestAccess() {
        label(R.string.import_start).performClick()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertTrue(dialog.isShowing)
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val intent = shadowOf(this).nextStartedActivity
        assertEquals(Settings.ACTION_USAGE_ACCESS_SETTINGS, intent.action)
        assertEquals("package:$packageName", intent.dataString)
        assertTrue(historyImport.waiting)
    }

    @Test fun missingUsageSettingsShowImportInstructionsWithoutWaitingForAccess() {
        Store.save(app, original)
        access(false)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        shadowOf(app).checkActivities(true)
        try {
            with(controller.get()) {
                openStatistics()
                idle()
                label(R.string.import_start).performClick()
                ShadowAlertDialog.getLatestAlertDialog().getButton(DialogInterface.BUTTON_POSITIVE).performClick()
                shadowOf(Looper.getMainLooper()).idle()
                assertEquals(getString(R.string.import_settings_missing), ShadowToast.getTextOfLatestToast())
                assertFalse(historyImport.waiting || historyImport.busy)
                assertFalse(Store.prefs(this).getBoolean("importAndroid", false))
            }
        } finally {
            shadowOf(app).checkActivities(false)
            controller.pause().stop().destroy()
        }
    }

    @Test fun existingRulesAndGroupsThenOnlyNewAppsAreImportedUntilRevoked() {
        Store.save(app, original)
        val counters = mapOf("solo" to Usage(today.toEpochDay(), opens = 3, millis = 60_000))
        Store.saveUsage(app, counters)
        for (pkg in listOf("solo", "group", "future", "revoked")) seed(pkg)
        access(false)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val activity = controller.get()
            activity.openStatistics()
            idle()
            activity.requestAccess()
            controller.pause()
            access(true)
            controller.resume()
            idle()
            idle()
            assertEquals(original, Store.config(app))
            assertEquals(counters, Store.usage(app))
            assertEquals(listOf("group", "solo"), imported())
            assertTrue(activity.label(R.string.stats_source_time).isShown)
            assertTrue(activity.label(R.string.import_manage).isShown)
            assertTrue(activity.label(R.string.import_manage).performClick())
            assertEquals(Settings.ACTION_USAGE_ACCESS_SETTINGS, shadowOf(activity).nextStartedActivity.action)
            assertFalse(activity.historyImport.waiting)

            // A second Android day for an existing app must not be read on a rule edit.
            seed("solo", day.minusDays(1))
            val edited = original.copy(rules = mapOf("solo" to Rule(daily = 30)))
            activity.save(edited)
            val added = edited.copy(groups = listOf(Group("Group", 40, setOf("group", "future"))))
            activity.save(added)
            assertEquals(listOf("future", "group", "solo"), imported())
            access(false)
            activity.save(added.copy(rules = added.rules + ("revoked" to Rule(daily = 5))))
            assertEquals(listOf("future", "group", "solo"), imported())
            assertEquals(counters, Store.usage(app))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun permissionIsOptionalAndDenyingItDoesNotOptIn() {
        Store.save(app, original)
        seed("solo")
        access(false)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val activity = controller.get()
            activity.openStatistics()
            idle()
            activity.label(R.string.import_start).performClick()
            ShadowAlertDialog.getLatestAlertDialog().cancel()
            assertNull(shadowOf(activity).nextStartedActivity)
            activity.requestAccess()
            controller.pause().resume()
            idle()
            assertTrue(activity.label(R.string.import_denied).isShown)
            assertTrue(imported().isEmpty())
            assertFalse(Store.prefs(app).getBoolean("importAndroid", false))
            assertEquals(original, Store.config(app))
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
