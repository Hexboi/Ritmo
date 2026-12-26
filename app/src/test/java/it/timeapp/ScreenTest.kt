package it.timeapp

import android.app.AlertDialog
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.time.LocalDate
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config as RoboConfig
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlertDialog

@RunWith(RobolectricTestRunner::class)
@RoboConfig(sdk = [35], qualifiers = "it-rIT-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenTest {
    private fun View.displays(label: String): Boolean {
        if (width <= 0 || height <= 0 || visibility != View.VISIBLE) return false
        if (this is TextView && text.toString() == label) return true
        return this is ViewGroup && (0 until childCount).any { getChildAt(it).displays(label) }
    }

    private fun View.actionWithTitle(title: String): TextView? {
        if (this is TextView && isClickable && text.toString().trim().endsWith(title)) return this
        if (this is ViewGroup) {
            for (i in 0 until childCount) getChildAt(i).actionWithTitle(title)?.let { return it }
        }
        return null
    }

    @Test fun translatedButtonsFitNarrowScreens() {
        val app = RuntimeEnvironment.getApplication()
        Store.save(app, Config(mapOf("sample" to Rule(daily = 20))))
        for (language in supportedLanguages) {
            app.setLanguage(language)
            val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
            val activity = controller.get()
            assertEquals(language, activity.appLocale.language)
            val view = activity.window.decorView
            fun exact(dp: Int) = View.MeasureSpec.makeMeasureSpec(activity.dp(dp), View.MeasureSpec.EXACTLY)
            fun measure() {
                view.measure(exact(320), exact(640))
                view.layout(0, 0, activity.dp(320), activity.dp(640))
            }
            measure()
            assertTrue(view.displays(activity.getString(R.string.home_title)))
            assertTrue(view.displays(activity.getString(R.string.home_apps)))
            assertTrue(view.displays(activity.getString(R.string.home_groups)))
            for (id in listOf(R.string.action_add, R.string.home_create_group)) {
                val button = requireNotNull(view.actionWithTitle(activity.getString(id)))
                assertTrue(button.height >= activity.dp(48))
                assertEquals(0, button.layout.getEllipsisCount(button.lineCount - 1))
            }
            fun checkButton(id: Int): TextView {
                val label = activity.getString(id)
                val button = requireNotNull(view.actionWithTitle(label))
                assertTrue("$language · $label", button.isShown && button.width > 0 &&
                    button.height >= activity.dp(48) &&
                    button.layout.height + button.compoundPaddingTop + button.compoundPaddingBottom <= button.height &&
                    button.layout.getEllipsisCount(button.lineCount - 1) == 0)
                return button
            }
            activity.preferencesPage()
            measure()
            assertTrue(checkButton(R.string.about_title).performClick())
            measure()
            for (id in listOf(R.string.about_license, R.string.about_notice,
                R.string.about_third_party, R.string.about_apache, R.string.about_desugar)) checkButton(id)
            activity.openFocus()
            measure()
            for (id in listOf(R.string.focus_timer, R.string.schedule_title, R.string.focus_all,
                R.string.focus_only, R.string.focus_except, R.string.focus_start, R.string.focus_silent)) checkButton(id)
            requireNotNull(view.actionWithTitle(activity.getString(R.string.schedule_title))).performClick()
            measure()
            assertTrue(view.displays(activity.getString(R.string.focus_save)))
            assertTrue(view.displays(activity.getString(R.string.focus_plan_help)))
            activity.picker(-1)
            measure()
            assertTrue(view.displays(activity.getString(R.string.picker_new_group)))
            assertTrue(view.displays(activity.getString(R.string.rule_save)))
            val limitsTab = requireNotNull(view.actionWithTitle(activity.getString(R.string.group_limits)))
            limitsTab.performClick()
            assertTrue((limitsTab as android.widget.RadioButton).isChecked)
            measure()
            for (id in listOf(R.string.daily_minutes, R.string.rule_opens, R.string.rule_session,
                    R.string.rule_pause, R.string.rule_grace, R.string.schedule_title, R.string.group_try)) {
                assertTrue("$language · " + activity.getString(id), view.displays(activity.getString(id)))
            }
            activity.editRule("sample")
            measure()
            val start = requireNotNull(view.actionWithTitle(activity.getString(R.string.action_add)))
            assertTrue(start.performClick())
            val dialog = ShadowAlertDialog.getLatestAlertDialog()
            val sheet = requireNotNull(dialog.window).decorView
            sheet.measure(exact(300), View.MeasureSpec.makeMeasureSpec(activity.dp(620), View.MeasureSpec.AT_MOST))
            sheet.layout(0, 0, sheet.measuredWidth, sheet.measuredHeight)
            for (time in listOf(600, 720)) {
                val stamp = activity.timeLabel(time)
                val button = requireNotNull(sheet.actionWithTitle(stamp))
                assertTrue("$language · $stamp", button.height >= activity.dp(48) &&
                    button.layout.height + button.compoundPaddingTop + button.compoundPaddingBottom <= button.height)
            }
            dialog.dismiss()
            for (id in listOf(R.string.action_add, R.string.schedule_week, R.string.rule_try,
                R.string.rule_save, R.string.rule_remove)) {
                val label = activity.getString(id)
                val button = requireNotNull(view.actionWithTitle(label))
                assertTrue("$language · $label", button.height >= activity.dp(48) &&
                    button.layout.height + button.compoundPaddingTop + button.compoundPaddingBottom <= button.height &&
                    button.layout.getEllipsisCount(button.lineCount - 1) == 0)
            }
            val day = LocalDate.of(2026, 12, 20)
            StatisticsPage(activity, activity.page(), day).show(listOf(DailyUsage("sample", day, 60_000, 1)))
            for (period in listOf(R.string.stats_day, R.string.stats_week, R.string.stats_month, R.string.stats_year)) {
                requireNotNull(view.actionWithTitle(activity.getString(period))).performClick()
                measure()
                assertTrue(view.displays(activity.getString(R.string.stats_title)))
                assertTrue(view.displays(activity.durationLabel(60_000)))
                for (id in listOf(R.string.stats_dates, period, R.string.stats_time, R.string.stats_opens,
                    R.string.import_start)) {
                    val button = requireNotNull(view.actionWithTitle(activity.getString(id)))
                    assertTrue("$language · ${button.text}", button.width > 0 && button.height >= activity.dp(48))
                }
            }
            controller.pause().stop().destroy()
        }
    }

    @Test fun smallScreen() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val view = activity.window.decorView
        fun capture(name: String, dialog: AlertDialog? = null, screen: View = view) {
            shadowOf(Looper.getMainLooper()).idle()
            fun exact(px: Int) = View.MeasureSpec.makeMeasureSpec(px, View.MeasureSpec.EXACTLY)
            screen.measure(exact(720), exact(1600))
            screen.layout(0, 0, 720, 1600)
            if (name == "picker" || name == "group" || name == "group-edit") {
                val worker = MainActivity::class.java.getDeclaredField("worker").apply { isAccessible = true }
                (worker.get(activity) as java.util.concurrent.ExecutorService).submit {}.get(15, java.util.concurrent.TimeUnit.SECONDS)
                shadowOf(Looper.getMainLooper()).idle()
                screen.measure(exact(720), exact(1600))
                screen.layout(0, 0, 720, 1600)
            }
            val bitmap = Bitmap.createBitmap(720, 1600, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            screen.draw(canvas)
            if (dialog != null) {
                // A native dialog has its own window, separate from the activity's decor.
                val window = requireNotNull(dialog.window)
                val decor = window.decorView
                val width = activity.dp(320)
                val maxHeight = activity.dp(730)
                decor.measure(exact(width), View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST))
                val height = decor.measuredHeight
                assertTrue(height in 1..maxHeight)
                decor.layout(0, 0, width, height)
                canvas.drawColor(Color.argb((window.attributes.dimAmount * 255).toInt(), 0, 0, 0))
                canvas.translate((bitmap.width - width) / 2f, (bitmap.height - height) / 2f)
                decor.draw(canvas)
            }
            val output = File("build/screens/$name.png")
            output.parentFile?.mkdirs()
            output.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
        }
        fun captureDialog(name: String, label: Int) {
            val title = activity.getString(label)
            val trigger = requireNotNull(view.actionWithTitle(title)) { title }
            assertTrue(trigger.performClick())
            val dialog = ShadowAlertDialog.getLatestAlertDialog()
            assertTrue(dialog.isShowing)
            capture(name, dialog)
            dialog.dismiss()
            shadowOf(Looper.getMainLooper()).idle()
        }
        val pm = shadowOf(activity.packageManager)
        val launch = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        for (title in listOf("Video", "Musica", "Lettura")) {
            val info = ApplicationInfo().apply {
                packageName = "example." + title.lowercase()
                nonLocalizedLabel = title
                enabled = true
            }
            pm.installPackage(PackageInfo().apply {
                packageName = info.packageName
                applicationInfo = info
            })
            pm.addResolveInfoForIntent(launch, ResolveInfo().apply {
                activityInfo = ActivityInfo().apply {
                    applicationInfo = info
                    packageName = info.packageName
                    name = "Main"
                    nonLocalizedLabel = title
                    enabled = true
                }
            })
        }
        assertEquals(listOf("Lettura", "Musica", "Video"), selectableApps(activity).map { it.name })
        capture("home")
        activity.openFocus()
        capture("focus-timer")
        activity.openFocus(planTab = true)
        capture("focus-plan")
        activity.picker()
        capture("picker")
        activity.editRule("example.video")
        capture("editor")
        activity.picker(-1)
        capture("group")
        activity.preferencesPage()
        capture("settings")
        assertTrue(view.displays(activity.getString(R.string.pref_jade)))
        val about = requireNotNull(view.actionWithTitle(activity.getString(R.string.about_title)))
        val settings = generateSequence(about.parent) { it.parent }.filterIsInstance<ScrollView>().first()
        settings.scrollTo(0, settings.getChildAt(0).height)
        capture("settings-links")
        assertTrue(about.performClick())
        capture("about")
        assertTrue(requireNotNull(view.actionWithTitle(activity.getString(R.string.about_license))).performClick())
        capture("about-license")
        val schedules = listOf(
            Schedule(allow = false, days = setOf(1), slots = listOf(Slot(600, 630))),
            Schedule(days = setOf(1), slots = listOf(Slot(480, 720))),
            Schedule(days = setOf(2), slots = listOf(Slot(1260, 0)))
        )
        val group = Group("Svago", 60, setOf("example.video", "example.musica"))
        activity.save(Config(mapOf("example.video" to Rule(schedules = schedules)), listOf(group)))
        ShadowAlertDialog.getLatestAlertDialog().dismiss()
        activity.editRule("example.video")
        shadowOf(Looper.getMainLooper()).idle()
        fun checkPair(left: Int, right: Int) {
            val first = requireNotNull(view.actionWithTitle(activity.getString(left)))
            val second = requireNotNull(view.actionWithTitle(activity.getString(right)))
            val row = first.parent as LinearLayout
            assertTrue(row === second.parent && row.orientation == LinearLayout.HORIZONTAL)
            assertTrue(first.right < second.left && first.width > 0)
            assertTrue(first.height == second.height && first.height >= activity.dp(48))
        }
        val save = requireNotNull(view.actionWithTitle(activity.getString(R.string.rule_save)))
        val scroll = generateSequence(save.parent) { it.parent }.filterIsInstance<ScrollView>().first()
        scroll.scrollTo(0, scroll.getChildAt(0).height)
        capture("schedule")
        checkPair(R.string.action_add, R.string.schedule_week)
        checkPair(R.string.rule_save, R.string.rule_remove)
        assertTrue(view.displays(activity.getString(R.string.schedule_allowed)))
        assertTrue(view.displays(activity.getString(R.string.schedule_blocked)))
        captureDialog("week", R.string.schedule_week)
        captureDialog("rule-preview", R.string.rule_try)
        captureDialog("slot", R.string.action_add)
        activity.picker(0)
        capture("group-edit")
        checkPair(R.string.rule_save, R.string.rule_remove)
        requireNotNull(view.actionWithTitle(activity.getString(R.string.group_limits))).performClick()
        capture("group-limits")
        activity.save(Config(mapOf("example.video" to Rule(opens = 3, session = 20, daily = 45)), listOf(group)))
        val now = LocalDate.now().toEpochDay()
        val counters = mapOf("example.video" to Usage(now, opens = 2, millis = 18 * 60_000L),
            "example.musica" to Usage(now, opens = 3, millis = 8 * 60_000L))
        Store.saveUsage(activity, counters)
        activity.home()
        capture("limits")
        assertEquals(counters, Store.usage(activity))
        val today = LocalDate.of(2026, 12, 20)
        val samples = listOf(14, 35, 18, 40, 25, 16, 29).flatMapIndexed { i, minutes ->
            val day = today.minusDays(6L - i)
            listOf(DailyUsage("example.video", day, minutes * 60_000L, i + 1),
                DailyUsage("example.musica", day, (3 + i) * 60_000L, 2))
        }
        val statsBody = activity.page()
        StatisticsPage(activity, statsBody, today).show(samples)
        capture("statistics")
        assertTrue(view.displays("Le mie statistiche"))
        assertTrue(view.displays("3 h 39 min"))
        val statsScroll = statsBody.parent as ScrollView
        statsScroll.scrollTo(0, statsBody.height)
        capture("statistics-apps")
        assertTrue(view.displays("81%"))
        statsScroll.scrollTo(0, 0)
        requireNotNull(view.actionWithTitle("Aperture")).performClick()
        requireNotNull(view.actionWithTitle("Giorno")).performClick()
        capture("statistics-day")
        assertTrue(view.displays("78%"))
        requireNotNull(view.actionWithTitle("Mese")).performClick()
        capture("statistics-month")
        assertTrue(view.displays("42"))
        captureDialog("statistics-dates", R.string.stats_dates)
        requireNotNull(view.actionWithTitle(activity.getString(R.string.stats_year))).performClick()
        capture("statistics-year")
        StatisticsPage(activity, activity.page(), today).show(emptyList())
        capture("statistics-import")
        captureDialog("statistics-access", R.string.import_start)
        val imported = samples.map {
            if (it.date < today.minusDays(2)) it.copy(imported = true, opens = 0) else it
        }
        StatisticsPage(activity, activity.page(), today).show(imported)
        capture("statistics-history")
        assertTrue(view.displays(activity.getString(R.string.stats_source_time)))
        val prefs = activity.getSharedPreferences("appearance", 0)
        controller.pause().stop().destroy()
        prefs.edit().putString("theme", "dark").putString("palette", "BLUE").apply()
        val dark = Robolectric.buildActivity(MainActivity::class.java).setup()
        capture("home-dark", screen = dark.get().window.decorView)
        dark.get().editRule("example.video")
        capture("editor-dark", screen = dark.get().window.decorView)
        dark.get().preferencesPage()
        capture("settings-dark", screen = dark.get().window.decorView)
        assertTrue(dark.get().window.decorView.displays(dark.get().getString(R.string.pref_blue)))
        StatisticsPage(dark.get(), dark.get().page(), today).show(samples)
        capture("statistics-dark", screen = dark.get().window.decorView)
        dark.pause().stop().destroy()
    }
}
