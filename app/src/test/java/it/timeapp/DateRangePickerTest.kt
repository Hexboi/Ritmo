package it.timeapp

import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.DialogInterface
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config as RoboConfig
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlertDialog

@RunWith(RobolectricTestRunner::class)
@RoboConfig(sdk = [35])
class DateRangePickerTest {
    private val today = LocalDate.of(2024, 3, 4)
    private val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
    private val activity get() = controller.get()
    private val applied = mutableListOf<DateRange>()

    @After fun close() { controller.pause().stop().destroy() }

    private fun open(range: DateRange): AlertDialog {
        activity.pickRange(range, today) { applied.add(it) }
        return ShadowAlertDialog.getLatestAlertDialog()
    }

    private fun View.findLabel(title: String): TextView? {
        if (visibility != View.VISIBLE) return null
        if (this is TextView && text.toString() == title) return this
        if (this is ViewGroup) for (i in 0 until childCount) {
            getChildAt(i).findLabel(title)?.let { return it }
        }
        return null
    }

    private fun AlertDialog.button(id: Int) = requireNotNull(window!!.decorView.findLabel(activity.getString(id)))

    private fun AlertDialog.click(id: Int = R.string.stats_apply) {
        button(id).performClick()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun AlertDialog.change(id: Int, from: LocalDate, to: LocalDate) {
        val format = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
            .withLocale(activity.appLocale)
        val title = activity.getString(id, from.format(format))
        requireNotNull(window!!.decorView.findLabel(title)).performClick()
        val picker = ShadowAlertDialog.getLatestAlertDialog() as DatePickerDialog
        val max = Instant.ofEpochMilli(picker.datePicker.maxDate)
        assertEquals(today, max.atZone(ZoneId.systemDefault()).toLocalDate())
        picker.updateDate(to.year, to.monthValue - 1, to.dayOfMonth)
        picker.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun clampsMonthEndThenAllowsCorrectingReversedDatesToOneDay() {
        val march = DateRange.containing(today, Period.MONTH)
        val dialog = open(march)
        val leap = LocalDate.of(2024, 2, 29)
        dialog.change(R.string.stats_to, today, leap)
        assertFalse(dialog.button(R.string.stats_apply).isEnabled)
        dialog.click()
        assertTrue(dialog.isShowing)
        assertTrue(applied.isEmpty())
        val warning = activity.getString(R.string.stats_bad_dates)
        assertNotNull(dialog.window!!.decorView.findLabel(warning))
        dialog.change(R.string.stats_from, march.start, leap)
        assertNull(dialog.window!!.decorView.findLabel(warning))
        assertTrue(dialog.button(R.string.stats_apply).isEnabled)
        dialog.click()
        assertEquals(listOf(DateRange(leap, leap)), applied)
    }

    @Test fun sevenDayShortcutIsOnlyAppliedOnConfirmation() {
        val range = DateRange.containing(today, Period.DAY)
        val shortcut = activity.getString(R.string.stats_last_week)
        val first = open(range)
        requireNotNull(first.window!!.decorView.findLabel(shortcut)).performClick()
        first.click(R.string.action_cancel)
        assertTrue(applied.isEmpty())
        val second = open(range)
        requireNotNull(second.window!!.decorView.findLabel(shortcut)).performClick()
        second.click()
        assertEquals(listOf(DateRange(today.minusDays(6), today)), applied)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun datesAndActionsFitANarrowDialogInEveryLanguage() {
        val range = DateRange(LocalDate.of(2023, 9, 28), today)
        for (language in supportedLanguages) {
            activity.setLanguage(language)
            activity.getSharedPreferences("appearance", 0).edit()
                .putString("theme", if (language == "en") "dark" else "light").apply()
            controller.recreate()
            assertEquals(language, activity.appLocale.language)
            val dialog = open(range)
            val screen = dialog.window!!.decorView
            screen.measure(View.MeasureSpec.makeMeasureSpec(activity.dp(280), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(activity.dp(600), View.MeasureSpec.AT_MOST))
            screen.layout(0, 0, screen.measuredWidth, screen.measuredHeight)
            val format = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
                .withLocale(activity.appLocale)
            val start = activity.getString(R.string.stats_from, range.start.format(format))
            val end = activity.getString(R.string.stats_to, range.end.format(format))
            val cancel = dialog.button(R.string.action_cancel)
            val apply = dialog.button(R.string.stats_apply)
            assertSame(cancel.parent, apply.parent)
            assertTrue(cancel.right < apply.left)
            for (button in listOf(requireNotNull(screen.findLabel(start)), requireNotNull(screen.findLabel(end)),
                dialog.button(R.string.stats_last_week), cancel, apply)) {
                assertTrue(button.isClickable && button.width >= activity.dp(48) && button.height >= activity.dp(48))
                assertEquals(0, button.layout.getEllipsisCount(button.lineCount - 1))
            }
            dialog.dismiss()
        }
    }
}
