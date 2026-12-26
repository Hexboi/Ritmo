package it.timeapp

import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.DialogInterface
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.CheckBox
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import java.time.DayOfWeek
import java.time.format.TextStyle

private val allDay = Slot(0, DAY_MINUTES)

private fun Context.dayName(day: Int, short: Boolean = false): String {
    val locale = appLocale
    val style = if (short) TextStyle.SHORT_STANDALONE else TextStyle.FULL_STANDALONE
    return DayOfWeek.of(day).getDisplayName(style, locale).trimEnd('.')
        .replaceFirstChar { it.titlecase(locale) }
}

private fun Context.dayLabel(days: Set<Int>) = when (days) {
    (1..7).toSet() -> getString(R.string.schedule_daily)
    (1..5).toSet() -> getString(R.string.schedule_weekdays)
    setOf(6, 7) -> getString(R.string.schedule_weekend)
    else -> days.sorted().joinToString(", ") { dayName(it, short = days.size > 2) }
}

private fun Context.slotLabel(slot: Slot): String {
    val (start, end) = slot
    return when {
        slot == allDay -> getString(R.string.schedule_all_day)
        end == 0 || end == DAY_MINUTES -> "${timeLabel(start)} – ${getString(R.string.schedule_midnight)}"
        start == 0 -> "${getString(R.string.schedule_midnight)} – ${timeLabel(end)}"
        else -> {
            val until = if (end < start) getString(R.string.schedule_tomorrow, timeLabel(end))
                else timeLabel(end)
            "${timeLabel(start)} – $until"
        }
    }
}

fun MainActivity.scheduleEditor(page: LinearLayout, initial: List<Schedule>, focus: Boolean = false): List<Schedule> {
    val schedules = initial.toMutableList()
    val panel = page.panel()
    panel.sectionTitle(R.drawable.ic_calendar, getString(R.string.schedule_title))
    val hint = panel.label("", 14, 8, R.color.muted)
    val list = panel.put(stack())
    fun draw() {
        val reorder = !focus && schedules.size > 1
        hint.setText(if (focus) R.string.focus_plan_help else if (reorder) R.string.schedule_help else R.string.schedule_intro)
        fun move(from: Int, to: Int) {
            schedules.add(to, schedules.removeAt(from))
            draw()
        }
        list.removeAllViews()
        schedules.forEachIndexed { index, item ->
            val accent = if (focus || item.allow) R.color.brand else R.color.warning
            val row = list.panel(if (focus || item.allow) R.color.tint else R.color.peach, 10) {
                editSchedule(item, focus) { replacement ->
                    if (replacement == null) schedules.removeAt(index) else schedules[index] = replacement
                    draw()
                }
            }
            row.pad(14, 12)
            val title = row.put(stack(row = true))
            val tag = if (focus) R.string.focus_title else if (item.allow) R.string.schedule_allowed else R.string.schedule_blocked
            if (reorder) title.label((index + 1).toString(), 13, color = accent, bold = true).apply {
                gravity = Gravity.CENTER
                includeFontPadding = false
                minWidth = dp(26)
                minHeight = dp(26)
                pad(4, 2)
                rounded(R.color.panel, 16)
            }
            title.put(stack(), width = 0, weight = 1f, left = if (reorder) 8 else 0)
                .label(getString(tag), 14, color = accent, bold = true)
            if (reorder) {
                title.put(ImageView(this).apply {
                    setImageResource(R.drawable.ic_drag)
                    setColorFilter(paletteColor(accent))
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, width = dp(22), height = dp(22))
                row.enableScheduleDrag(::move)
                row.priorityActions(index, schedules.size, ::move)
            } else title.chevron(accent)
            val days = dayLabel(item.days)
            val hours = item.slots.map { slotLabel(it) }
            row.label(days, 17, 5, bold = true)
            row.label(hours.joinToString("\n"), 15, 3)
            val position = if (reorder) getString(R.string.schedule_position, index + 1, schedules.size) + ", " else ""
            row.contentDescription = position + getString(R.string.schedule_modify) + ", " + getString(tag) +
                ", " + days + ", " + hours.joinToString(", ")
        }
    }
    val add = action(getString(R.string.action_add), true) {
        editSchedule(null, focus) { item ->
            if (item != null) {
                schedules.add(item)
                draw()
            }
        }
    }.apply { startIcon(R.drawable.ic_plus, centered = true) }
    val preview = action(getString(R.string.schedule_week)) { showWeek(Week(schedules), focus) }
    panel.actionRow(add, preview)
    draw()
    return schedules
}

private fun View.priorityActions(index: Int, count: Int, move: (Int, Int) -> Unit) {
    accessibilityDelegate = object : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_LONG_CLICK)
            info.isLongClickable = false
            fun add(id: Int) = info.addAction(AccessibilityNodeInfo.AccessibilityAction(id, context.getString(id)))
            if (index > 0) add(R.string.schedule_move_up)
            if (index < count - 1) add(R.string.schedule_move_down)
        }

        override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
            when {
                action == R.string.schedule_move_up && index > 0 -> move(index, index - 1)
                action == R.string.schedule_move_down && index < count - 1 -> move(index, index + 1)
                else -> return super.performAccessibilityAction(host, action, args)
            }
            return true
        }
    }
}

private fun MainActivity.showWeek(week: Week, focus: Boolean) {
    val body = stack()
    val dialog = panelDialog(body, getString(if (focus) R.string.focus_week else R.string.schedule_week_title))
    body.label(getString(if (focus) R.string.focus_plan_help else R.string.schedule_week_help), 14, 6, R.color.muted)
    val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = paletteColor(R.color.brand) }
    for (day in 1..7) {
        val times = week.intervals(day, allowed = !focus)
        body.label(dayName(day), 15, 12, bold = true)
        val hours = if (times.isEmpty()) getString(if (focus) R.string.focus_free else R.string.schedule_no_time)
            else times.joinToString("  ·  ") { slotLabel(it) }
        body.label(hours, 14, 2, if (times.isEmpty()) R.color.warning else R.color.muted)
        body.put(object : View(this) {
            override fun onDraw(canvas: Canvas) {
                val unit = width.toFloat() / DAY_MINUTES
                val radius = height / 2f
                for ((start, end) in times) {
                    canvas.drawRoundRect(start * unit, 0f, end * unit, height.toFloat(), radius, radius, ink)
                }
            }
        }, top = 6, height = dp(5)).rounded(if (times.isEmpty()) R.color.peach else R.color.tint)
    }
    body.put(action(getString(R.string.action_close), true) { dialog.dismiss() }, 16)
    dialog.show()
}

// The dialog owns its draft. Back and Cancel never mutate the rule being edited.
private fun MainActivity.editSchedule(item: Schedule?, focus: Boolean, finish: (Schedule?) -> Unit) {
    val body = stack()
    val dialog = panelDialog(body, getString(if (item == null) R.string.schedule_new else R.string.schedule_edit))
    val scroll = body.parent as ScrollView
    var allow = item?.allow ?: !focus
    val slots = item?.slots?.filterNot { it == allDay }?.toMutableList() ?: mutableListOf()
    if (slots.isEmpty()) slots.add(Slot(600, 720))
    val full = CheckBox(this).apply {
        setText(R.string.schedule_all_day)
        setTextColor(paletteColor(R.color.ink))
        isChecked = item?.slots?.contains(allDay) == true
        minHeight = dp(48)
    }
    val times = stack()
    val description = stack()
    val help = description.label("", 14, color = R.color.muted)
    fun refreshMode() {
        help.setText(if (allow) R.string.schedule_if_allowed else R.string.schedule_if_blocked)
        full.visibility = if (allow) View.GONE else View.VISIBLE
        times.visibility = if (!allow && full.isChecked) View.GONE else View.VISIBLE
    }
    if (!focus) body.put(choices(listOf(R.string.schedule_allow, R.string.schedule_block),
        if (allow) 0 else 1, R.color.page) { allow = it == 0; refreshMode() }, 14)
    if (!focus) body.put(description, 8)
    body.label(getString(R.string.schedule_days), 16, 16, bold = true)
    val days = body.dayChoices(item?.days.orEmpty())
    body.label(getString(R.string.schedule_times), 16, 14, bold = true)
    body.put(full)
    body.put(times)
    full.setOnCheckedChangeListener { _, _ -> refreshMode() }
    refreshMode()
    val rows = times.put(stack())
    fun drawSlots() {
        rows.removeAllViews()
        slots.forEachIndexed { index, slot ->
            val row = rows.put(stack(row = true), 8)
            row.isBaselineAligned = false
            fun clock(start: Boolean) {
                val m = if (start) slot.start else slot.end
                val button = action(timeLabel(m)) {
                    fun update(time: Int) {
                        slots[index] = if (start) slot.copy(start = time) else slot.copy(end = time)
                        drawSlots()
                    }
                    val picker = TimePickerDialog(this, { _, h, minute -> update(h * 60 + minute) },
                        m / 60, m % 60, use24Hours)
                    picker.setButton(DialogInterface.BUTTON_NEUTRAL, getString(R.string.schedule_midnight)) { _, _ ->
                        update(0)
                    }
                    picker.show()
                }
                button.contentDescription = getString(
                    if (start) R.string.schedule_from else R.string.schedule_until, timeLabel(m))
                button.pad(4, 8)
                button.rounded(R.color.tint, 14, true)
                row.put(button, width = 0, weight = 1f)
            }
            clock(true)
            row.put(stack(), width = WRAP_CONTENT).label(" – ", color = R.color.muted)
            clock(false)
            if (slots.size > 1) {
                row.put(ImageButton(this).apply {
                    setImageResource(R.drawable.ic_picker_clear)
                    scaleType = ImageView.ScaleType.CENTER
                    setColorFilter(paletteColor(R.color.warning))
                    contentDescription = getString(R.string.schedule_remove_time, index + 1)
                    backgroundTintList = null
                    rounded(R.color.peach, 24, true)
                    pad(0)
                    setOnClickListener {
                        slots.removeAt(index)
                        drawSlots()
                    }
                }, width = dp(48), height = dp(48), left = 8)
            }
            val note = when {
                slot.start == slot.end -> R.string.schedule_equal
                slot.end == 0 -> R.string.schedule_end_day
                slot.end < slot.start -> R.string.schedule_next
                else -> null
            }
            if (note != null) rows.label(getString(note), 13, 3,
                if (slot.start == slot.end) R.color.warning else R.color.muted)
        }
    }
    drawSlots()
    times.put(action(getString(R.string.schedule_add_time)) {
        val start = (slots.last().end + 120) % DAY_MINUTES
        slots.add(Slot(start, (start + 120) % DAY_MINUTES))
        drawSlots()
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }.apply {
        startIcon(R.drawable.ic_plus, centered = true)
        rounded(R.color.page, 14, true)
    }, 10)
    if (item != null) {
        body.put(action(getString(R.string.schedule_remove)) {
            AlertDialog.Builder(this).setTitle(R.string.schedule_confirm)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.schedule_delete) { _, _ ->
                    dialog.dismiss()
                    finish(null)
                }.showPanel(destructive = true)
        }.apply {
            rounded(R.color.peach, 14, true)
            setTextColor(paletteColor(R.color.warning))
        }, 12)
    }
    val confirm = action(getString(if (item == null) R.string.action_add else R.string.schedule_done), true) {
        val selected = days.filterValues { it.isChecked }.keys.toSet()
        val ranges = if (!allow && full.isChecked) listOf(allDay) else slots.distinct().sortedBy { it.start }
        when {
            selected.isEmpty() -> notice(getString(R.string.schedule_day_required))
            ranges.any { it.start == it.end } -> notice(getString(R.string.schedule_equal))
            else -> {
                dialog.dismiss()
                finish(Schedule(allow, selected, ranges))
            }
        }
    }
    body.actionRow(action(getString(R.string.action_cancel)) { dialog.cancel() }, confirm)
    dialog.show()
}

private fun LinearLayout.dayChoices(selected: Set<Int>): Map<Int, CheckBox> = with(context) {
    val days = mutableMapOf<Int, CheckBox>()
    val all = CheckBox(this)
    val columns = if (resources.configuration.fontScale > 1.25f) 2 else 4
    for (group in (1..8).chunked(columns)) {
        val row = this@dayChoices.put(stack(row = true), 5)
        row.isBaselineAligned = false
        for (day in group) {
            val check = if (day == 8) all else CheckBox(this)
            check.apply {
                buttonDrawable = null
                backgroundTintList = null
                minWidth = 0
                minHeight = dp(48)
                gravity = Gravity.CENTER
                pad(1, 6)
                text = if (day == 8) getString(R.string.schedule_all) else dayName(day, short = true)
                contentDescription = if (day == 8) getString(R.string.schedule_daily) else dayName(day)
                textSize = 14f
                fun paint(checked: Boolean) {
                    rounded(if (checked) R.color.brand else R.color.page, 14, true)
                    setTextColor(paletteColor(if (checked) R.color.on_brand else R.color.ink))
                    setTypeface(Typeface.DEFAULT, if (checked) Typeface.BOLD else Typeface.NORMAL)
                }
                isChecked = if (day == 8) selected.size == 7 else day in selected
                paint(isChecked)
                setOnCheckedChangeListener { _, checked -> paint(checked) }
            }
            row.put(check, width = 0, height = MATCH_PARENT, weight = 1f, left = if (day == group.first()) 0 else 5)
            if (day != 8) {
                days[day] = check
                check.setOnClickListener { all.isChecked = days.values.all { it.isChecked } }
            }
        }
    }
    all.setOnClickListener { days.values.forEach { it.isChecked = all.isChecked } }
    days
}
