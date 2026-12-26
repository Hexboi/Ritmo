package it.timeapp

import android.app.AlertDialog
import android.content.DialogInterface
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config as RoboConfig
import org.robolectric.shadows.ShadowAlertDialog

@RunWith(RobolectricTestRunner::class)
@RoboConfig(sdk = [35], shadows = [ServiceInfoShadow::class])
class FocusPageTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val main get() = shadowOf(Looper.getMainLooper())
    private fun View.widgets(): List<View> = if (this is ViewGroup)
        listOf(this) + (0 until childCount).flatMap { getChildAt(it).widgets() } else listOf(this)

    private fun View.tap(id: Int) {
        val label = context.getString(id)
        val button = widgets().filterIsInstance<TextView>().single {
            it.isShown && it.isClickable && it.text.toString() == label
        }
        button.performClick()
        if (button is android.widget.RadioButton) assertTrue(button.isChecked)
        main.idle()
    }

    @Test fun timerValidatesAndStopsInEveryLanguage() {
        Store.acceptAccess(app)
        val service = Robolectric.setupService(LimitService::class.java)
        try {
            LimitService::class.java.getDeclaredMethod("onServiceConnected").apply {
                isAccessible = true
            }.invoke(service)
            for (tag in supportedLanguages) {
                app.setLanguage(tag)
                val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
                try {
                    val activity = controller.get()
                    val root = activity.window.decorView
                    activity.openFocus()
                    main.idle()
                    val edit = root.widgets().filterIsInstance<EditText>().single()
                    edit.setText("0")
                    root.tap(R.string.focus_start)
                    assertNotNull(edit.error)
                    assertNull(Store.config(app).focus.timer)
                    edit.setText("18")
                    root.tap(R.string.focus_start)
                    assertEquals(18, Store.config(app).focus.timer?.minutes)
                    activity.openFocus()
                    main.idle()
                    root.tap(R.string.focus_stop)
                    assertNull(Store.config(app).focus.timer)
                } finally { controller.pause().stop().destroy() }
            }
        } finally { service.onDestroy() }
    }

    @Test fun scheduleWithExceptionCanBeEditedPausedAndDeleted() {
        val group = Group("Reading", Rule(enabled = false), setOf("test.reader"))
        Store.save(app, Config(groups = listOf(group)))
        Store.acceptAccess(app)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val activity = controller.get()
            val root = activity.window.decorView
            activity.openFocus(planTab = true)
            main.idle()
            root.tap(R.string.focus_except)
            root.tap(R.string.focus_choose)
            val groupDialog = ShadowAlertDialog.getLatestAlertDialog()
            groupDialog.listView.performItemClick(null, 0, 0L)
            main.idle()
            root.tap(R.string.action_add)
            val dialog = ShadowAlertDialog.getLatestAlertDialog().window!!.decorView
            val checks = dialog.widgets().filterIsInstance<CheckBox>()
            checks.first { it.contentDescription != null }.performClick()
            checks.single { it.text == activity.getString(R.string.schedule_all_day) }.performClick()
            dialog.tap(R.string.action_add)
            root.tap(R.string.focus_save)
            val expected = FocusPlan(FocusTarget(group.id, true),
                listOf(Schedule(false, setOf(1), listOf(Slot(0, 1440)))))
            assertEquals(expected, Store.config(app).focus.plan)
            ShadowAlertDialog.getLatestAlertDialog()?.dismiss()
            activity.openFocus(true)
            main.idle()
            root.tap(R.string.focus_disable)
            assertEquals(expected.copy(enabled = false), Store.config(app).focus.plan)
            activity.openFocus(true)
            main.idle()
            root.tap(R.string.focus_remove)
            ShadowAlertDialog.getLatestAlertDialog().getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            main.idle()
            assertNull(Store.config(app).focus.plan)
        } finally { controller.pause().stop().destroy() }
    }
}
