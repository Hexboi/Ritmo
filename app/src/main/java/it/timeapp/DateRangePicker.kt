package it.timeapp

import android.app.DatePickerDialog
import android.view.Gravity
import android.view.View
import android.widget.Button
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

fun MainActivity.pickRange(range: DateRange, today: LocalDate, applyRange: (DateRange) -> Unit) {
    val dates = arrayOf(minOf(range.start, today), minOf(range.end, today))
    val format = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        .withLocale(appLocale)
    val maxDate = today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    val body = stack()
    val dialog = panelDialog(body, getString(R.string.stats_custom), titleSize = 22)
    val confirm = action(getString(R.string.stats_apply), primary = true) {
        if (dates[0] <= dates[1]) {
            dialog.dismiss()
            applyRange(DateRange(dates[0], dates[1]))
        }
    }
    val buttons = mutableListOf<Button>()
    val warning = stack().apply {
        label(getString(R.string.stats_bad_dates), 14, 8, R.color.warning)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }

    fun refresh() {
        buttons.forEachIndexed { index, button ->
            val label = if (index == 0) R.string.stats_from else R.string.stats_to
            button.text = getString(label, dates[index].format(format))
        }
        confirm.isEnabled = dates[0] <= dates[1]
        confirm.alpha = if (confirm.isEnabled) 1f else .45f
        warning.visibility = if (confirm.isEnabled) View.GONE else View.VISIBLE
    }

    for (index in dates.indices) {
        buttons += body.put(action("") {
            val date = dates[index]
            val picker = DatePickerDialog(this, { _, year, month, day ->
                dates[index] = minOf(today, LocalDate.of(year, month + 1, day))
                refresh()
            }, date.year, date.monthValue - 1, date.dayOfMonth)
            picker.datePicker.maxDate = maxDate
            picker.show()
        }.apply {
            val icon = getDrawable(R.drawable.ic_calendar)?.mutate()
            icon?.setTint(paletteColor(R.color.brand))
            setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null)
            compoundDrawablePadding = dp(12)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            textSize = 16f
            pad(14, 12)
            rounded(R.color.page, 14, true)
        }, if (index == 0) 16 else 8)
    }
    body.put(warning)
    body.put(action(getString(R.string.stats_last_week)) {
        dates[0] = today.minusDays(6)
        dates[1] = today
        refresh()
    }.apply { rounded(R.color.panel, 14, true) }, 4)
    body.actionRow(action(getString(R.string.action_cancel)) { dialog.cancel() }, confirm)
    refresh()
    dialog.show()
}
