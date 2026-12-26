package it.timeapp

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.ResolveInfo
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView.OnScrollListener
import android.widget.EditText
import android.widget.ImageView
import android.widget.ListView
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.ThreadPoolExecutor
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

@RunWith(RobolectricTestRunner::class)
@RoboConfig(sdk = [35], qualifiers = "w320dp-h640dp-xhdpi")
class PickerTest {
    private fun View.tree(): List<View> = if (this is ViewGroup)
        listOf(this) + (0 until childCount).flatMap { getChildAt(it).tree() } else listOf(this)

    private fun MainActivity.iconWorker() =
        MainActivity::class.java.getDeclaredField("worker").apply { isAccessible = true }.get(this) as ExecutorService

    private fun MainActivity.awaitIcons() {
        iconWorker().submit {}.get(15, TimeUnit.SECONDS)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun stoppingReleasesIconsAndPendingLoadsCannotRestoreOldDrawables() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val gate = CountDownLatch(1)
        try {
            with(controller.get()) {
                val pm = shadowOf(packageManager)
                val body = page()
                val first = ImageView(this).also { body.addView(it) }
                val pending = ImageView(this).also { body.addView(it) }
                pm.setApplicationIcon("example.first", ColorDrawable(Color.RED))
                pm.setApplicationIcon("example.pending", ColorDrawable(Color.RED))
                showIcon(first, "example.first")
                awaitIcons()
                assertEquals(Color.RED, (first.drawable as ColorDrawable).color)

                iconWorker().execute { gate.await(15, TimeUnit.SECONDS) }
                showIcon(pending, "example.pending")
                controller.pause().stop()
                gate.countDown()
                awaitIcons()
                assertNull(first.drawable)
                assertNull(pending.drawable)

                pm.setApplicationIcon("example.first", ColorDrawable(Color.BLUE))
                pm.setApplicationIcon("example.pending", ColorDrawable(Color.BLUE))
                controller.restart().resume()
                awaitIcons()
                assertEquals(Color.BLUE, (first.drawable as ColorDrawable).color)
                assertEquals(Color.BLUE, (pending.drawable as ColorDrawable).color)
            }
        } finally {
            gate.countDown()
            controller.pause().stop().destroy()
        }
    }

    @Suppress("DEPRECATION")
    private fun installPickerApps() {
        val app = RuntimeEnvironment.getApplication()
        val pm = shadowOf(app.packageManager)
        val launch = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        for (title in listOf("Musica", "Video")) {
            val info = ApplicationInfo().apply {
                packageName = "example." + title.lowercase()
                nonLocalizedLabel = title
                enabled = true
            }
            pm.installPackage(PackageInfo().apply { packageName = info.packageName; applicationInfo = info })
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
    }

    @Test fun adaptiveIconsUseViewBoundsOnLoadAndCacheHitWithoutStretchingLegacyIcons() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            with(controller.get()) {
                val pm = shadowOf(packageManager)
                val large = GradientDrawable().apply { setSize(3072, 3072) }
                pm.setApplicationIcon("example.adaptive", AdaptiveIconDrawable(ColorDrawable(Color.RED), large))
                pm.setApplicationIcon("example.legacy", GradientDrawable().apply { setSize(160, 80) })
                val side = dp(40)
                val square = Rect(0, 0, side, side)
                val icon = ImageView(this).apply { layout(0, 0, side, side) }

                showIcon(icon, "example.adaptive")
                awaitIcons()
                assertTrue(icon.drawable.intrinsicWidth > side)
                assertEquals(square, icon.drawable.bounds)

                showIcon(icon, "example.legacy")
                awaitIcons()
                assertEquals(ImageView.ScaleType.FIT_CENTER, icon.scaleType)
                assertEquals(Rect(0, 0, 160, 80), icon.drawable.bounds)

                showIcon(icon, "example.adaptive", cacheOnly = true)
                assertTrue(icon.drawable is AdaptiveIconDrawable)
                assertEquals(square, icon.drawable.bounds)
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    @LooperMode(LooperMode.Mode.PAUSED)
    fun recycledRowIgnoresIconAlreadyWaitingOnMainThread() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val gate = CountDownLatch(1)
        try {
            with(controller.get()) {
                val pm = shadowOf(packageManager)
                pm.setApplicationIcon("example.musica", ColorDrawable(Color.RED))
                pm.setApplicationIcon("example.video", ColorDrawable(Color.BLUE))
                val icon = ImageView(this).also { page().addView(it) }
                val worker = iconWorker()
                showIcon(icon, "example.musica")
                // Finish the first read, leaving its UI callback queued while the row changes app.
                worker.submit {}.get(15, TimeUnit.SECONDS)
                worker.execute { gate.await(15, TimeUnit.SECONDS) }
                showIcon(icon, "example.video")
                shadowOf(Looper.getMainLooper()).idle()
                assertNull(icon.drawable)
                gate.countDown()
                awaitIcons()
                assertEquals(Color.BLUE, (icon.drawable as ColorDrawable).color)
            }
        } finally {
            gate.countDown()
            controller.pause().stop().destroy()
        }
    }

    @Test
    @LooperMode(LooperMode.Mode.PAUSED)
    fun flingSkipsRecycledIconsAndIdleLoadsTheVisibleApp() = checkFling(interrupted = false)

    @Test
    @LooperMode(LooperMode.Mode.PAUSED)
    fun touchBetweenFlingsDoesNotStartIconLoads() = checkFling(interrupted = true)

    @Test
    @LooperMode(LooperMode.Mode.PAUSED)
    fun slowDragLoadsRowsThatStayVisible() = checkFling(interrupted = false, slowDrag = true)

    private fun checkFling(interrupted: Boolean, slowDrag: Boolean = false) {
        installPickerApps()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            with(controller.get()) {
                val pm = shadowOf(packageManager)
                pm.setApplicationIcon("example.musica", ColorDrawable(Color.RED))
                pm.setApplicationIcon("example.video", ColorDrawable(Color.BLUE))
                picker()
                val list = window.decorView.tree().filterIsInstance<ListView>().single()
                val listener = checkNotNull(shadowOf(list).onScrollListener)
                listener.onScrollStateChanged(list, OnScrollListener.SCROLL_STATE_FLING)
                awaitIcons()
                val worker = iconWorker() as ThreadPoolExecutor
                val tasks = worker.taskCount
                fun exact(size: Int) = View.MeasureSpec.makeMeasureSpec(dp(size), View.MeasureSpec.EXACTLY)
                list.measure(exact(280), exact(48))
                list.layout(0, 0, list.measuredWidth, list.measuredHeight)
                assertEquals(1, list.childCount)
                val row = list.getChildAt(0) as ViewGroup
                val icon = row.getChildAt(0) as ImageView
                assertSame(row, list.adapter.getView(1, row, list))
                assertSame(row, list.adapter.getView(0, row, list))
                assertNull(icon.drawable)
                assertEquals(tasks, worker.taskCount)

                if (interrupted) {
                    listener.onScrollStateChanged(list, OnScrollListener.SCROLL_STATE_TOUCH_SCROLL)
                    assertSame(row, list.adapter.getView(1, row, list))
                    assertSame(row, list.adapter.getView(0, row, list))
                    listener.onScrollStateChanged(list, OnScrollListener.SCROLL_STATE_FLING)
                    shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS)
                    assertNull(icon.drawable)
                    assertEquals(tasks, worker.taskCount)
                }

                if (slowDrag) {
                    listener.onScrollStateChanged(list, OnScrollListener.SCROLL_STATE_TOUCH_SCROLL)
                    val ui = shadowOf(Looper.getMainLooper())
                    ui.idleFor(60, TimeUnit.MILLISECONDS)
                    listener.onScroll(list, 0, 1, list.count)
                    assertEquals(tasks, worker.taskCount)
                    ui.idleFor(40, TimeUnit.MILLISECONDS)
                } else {
                    listener.onScrollStateChanged(list, OnScrollListener.SCROLL_STATE_IDLE)
                }
                awaitIcons()
                assertEquals(Color.RED, (icon.drawable as ColorDrawable).color)
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun clearingSearchKeepsSelectionAndRebindingDoesNotLeakItToAnotherApp() {
        installPickerApps()
        val app = RuntimeEnvironment.getApplication()
        Store.save(app, Config(mapOf("example.video" to Rule(daily = 30))))
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            with(controller.get()) {
                picker(-1)
                awaitIcons()
                val views = window.decorView.tree()
                val list = views.filterIsInstance<ListView>().single()
                val search = views.filterIsInstance<EditText>().single { it.hint == getString(R.string.picker_search) }
                val clear = views.single { it.contentDescription == getString(R.string.picker_clear_search) }
                views.filterIsInstance<EditText>().first().setText("Svago")
                search.setText("VIDEO")
                assertEquals(1, list.count)
                val row = list.adapter.getView(0, null, list)
                assertTrue(list.performItemClick(row, 0, 0))
                controller.pause().stop().restart().resume()
                awaitIcons()
                assertEquals("VIDEO", search.text.toString())
                assertEquals(1, list.count)
                fun bind(index: Int, title: String, selected: Boolean) {
                    assertSame(row, list.adapter.getView(index, row, list))
                    assertEquals(selected, row.isActivated)
                    val id = if (selected) R.string.picker_selected else R.string.picker_unselected
                    assertEquals(getString(id, title), row.contentDescription)
                }
                bind(0, "Video", true)
                search.setText("no match")
                assertEquals(0, list.count)
                assertEquals(View.VISIBLE, clear.visibility)
                assertTrue(clear.performClick())
                assertTrue(search.text.isEmpty())
                assertEquals(View.GONE, clear.visibility)
                assertEquals(2, list.count)
                bind(0, "Musica", false)
                bind(1, "Video", true)
                bind(0, "Musica", false)
                assertTrue(list.performItemClick(row, 0, 0))
                assertTrue(Store.config(this).groups.isEmpty())
                val save = views.filterIsInstance<TextView>().single { it.text == getString(R.string.rule_save) }
                assertTrue(save.performClick())
                assertEquals(Group("Svago", Rule(enabled = false), setOf("example.video", "example.musica")),
                    Store.config(this).groups.single())
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    @RoboConfig(sdk = [23], qualifiers = "fr-rFR-w320dp-h480dp-xhdpi")
    fun groupFieldsRemainUsableWhenTheKeyboardShrinksTheWindow() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            with(controller.get()) {
                picker(-1)
                awaitIcons()
                val views = window.decorView.tree()
                val tabs = views.filterIsInstance<RadioGroup>().first()
                val screen = (tabs.parent as ViewGroup).parent as ViewGroup
                val save = views.filterIsInstance<TextView>().single { it.text == getString(R.string.rule_save) }
                val fields = views.filterIsInstance<EditText>()
                fun resize(height: Int) {
                    fun exact(size: Int) = View.MeasureSpec.makeMeasureSpec(dp(size), View.MeasureSpec.EXACTLY)
                    screen.measure(exact(320), exact(height))
                    screen.layout(0, 0, dp(320), dp(height))
                }
                resize(408)
                fields.first().requestFocus()
                resize(168)
                val nameForm = views.filterIsInstance<ScrollView>().single { it.isShown }
                assertTrue(nameForm.height >= dp(48))
                resize(408)
                assertTrue(tabs.isShown && save.isShown)
                tabs.check(tabs.getChildAt(1).id)
                fields[2].requestFocus()
                resize(208)
                val editor = views.filterIsInstance<ScrollView>().single { it.isShown }
                assertTrue(editor.height >= dp(96))
                fields[2].setText("45")
                resize(408)
                assertTrue(tabs.isShown && save.isShown)
                assertEquals("45", fields[2].text.toString())
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun focusGroupCanContainOneAppAndKeepsItsIdAfterRenaming() {
        installPickerApps()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            with(controller.get()) {
                fun saveDraft() = window.decorView.tree().filterIsInstance<TextView>()
                    .single { it.text == getString(R.string.rule_save) }.performClick()
                fun oneMember(name: String) {
                    picker(-1)
                    awaitIcons()
                    val views = window.decorView.tree()
                    views.filterIsInstance<EditText>().first().setText(name)
                    val list = views.filterIsInstance<ListView>().single()
                    assertTrue(list.performItemClick(list.adapter.getView(0, null, list), 0, 0))
                    assertTrue(saveDraft())
                }
                oneMember("Solo")
                val original = Store.config(this).groups.single()
                assertEquals(setOf("example.musica"), original.apps)
                assertFalse(original.rule.enabled)
                assertFalse(config.hasActiveLimits())
                picker(0)
                window.decorView.tree().filterIsInstance<EditText>().first().setText("Pass")
                assertTrue(saveDraft())
                oneMember("Solo")
                val groups = Store.config(this).groups
                assertEquals(original.copy(name = "Pass"), groups.first())
                assertNotEquals(groups.first().id, groups.last().id)
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
