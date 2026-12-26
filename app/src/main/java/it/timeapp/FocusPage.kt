package it.timeapp

import android.app.AlertDialog
import android.content.Context
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.Switch
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

internal fun Context.focusUntil(time: Long): String {
    val end = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault())
    return getString(R.string.focus_until, clockLabel(end, seconds = end.second != 0))
}

private fun MainActivity.scopeLabel(target: FocusTarget): String {
    val group = config.groups.find { it.id == target.groupId } ?: return getString(R.string.focus_all)
    return getString(if (target.except) R.string.focus_except_name else R.string.focus_only_name, group.name)
}

internal fun MainActivity.openFocus(planTab: Boolean = false) {
    val screen = page()
    pageHeader(screen, getString(R.string.focus_title))
    val initial = config.focus
    val plan = initial.plan
    val running = initial.timer?.takeIf { it.elapsedEnd > SystemClock.elapsedRealtime() }
    val access = screen.panel(R.color.peach)
    access.label(getString(R.string.focus_access), 14, color = R.color.warning, bold = true)
    access.put(action(getString(R.string.focus_open_access)) { permissions() }, 8)
    val timerPage = stack()
    val planPage = stack()
    fun select(schedule: Boolean) {
        focusPlanTab = schedule
        timerPage.visibility = if (schedule) View.GONE else View.VISIBLE
        planPage.visibility = if (schedule) View.VISIBLE else View.GONE
    }
    screen.put(choices(listOf(R.string.focus_timer, R.string.schedule_title),
        if (planTab) 1 else 0, R.color.panel) {
            getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(screen.windowToken, 0)
            select(it == 1)
            focusUpdate?.invoke()
        }, 14)
    screen.put(timerPage)
    screen.put(planPage)
    select(planTab)
    val updates = mutableListOf<() -> Unit>()
    val timerLive = timerPage.put(stack())
    val timerForm = timerPage.put(stack())
    fun saveFocus(value: Focus) = save(config.copy(focus = value.copy(
        timer = value.timer?.takeIf { it.elapsedEnd > SystemClock.elapsedRealtime() })))

    if (running != null) {
        val live = timerLive.panel(R.color.tint)
        val title = live.sectionTitle(R.drawable.ic_focus, focusUntil(running.until))
        val countdown = live.label("", 38, 12, R.color.brand, true).apply { gravity = Gravity.CENTER }
        live.label(scopeLabel(running.target), 16, 8, bold = true)
        if (running.target.silent) live.label(getString(R.string.focus_silent), 14, 4)
        live.put(action(getString(R.string.focus_stop)) { saveFocus(initial.copy(timer = null)) }, 16).apply {
            rounded(R.color.panel, 24, true)
        }
        val tick = object : Runnable {
            override fun run() {
                // Refresh on resume or tab selection. Hidden screens need no per-second work.
                if (!countdown.isShown || countdown.windowVisibility != View.VISIBLE) return
                val left = running.elapsedEnd - SystemClock.elapsedRealtime()
                if (left <= 0) {
                    timerLive.visibility = View.GONE
                    timerForm.visibility = View.VISIBLE
                    return
                }
                title.text = focusUntil(System.currentTimeMillis() + left)
                val seconds = (left + 999) / 1000
                countdown.text = String.format(Locale.ROOT, "%02d:%02d:%02d",
                    seconds / 3600, seconds / 60 % 60, seconds % 60)
                countdown.postDelayed(this, minOf(1000L, left))
            }
        }
        updates.add {
            countdown.removeCallbacks(tick)
            countdown.post(tick)
        }
    }
    timerForm.visibility = if (running == null) View.VISIBLE else View.GONE
    val length = timerForm.panel()
    length.sectionTitle(R.drawable.ic_pref_time, getString(R.string.focus_length))
    val minutes = length.field(getString(R.string.focus_minutes), "25", "25", inline = true)
    val presets = length.put(stack(row = true), 10)
    for (n in listOf(15, 25, 50)) {
        presets.put(action(durationLabel(n * 60_000L)) {
            minutes.setText(String.format(appLocale, "%d", n))
            minutes.setSelection(minutes.length())
        }.apply { pad(3, 8) }, width = 0, weight = 1f, left = if (n == 15) 0 else 6)
    }
    val timerTarget = scopePanel(timerForm, running?.target ?: FocusTarget(), updates)
    timerForm.put(action(getString(R.string.focus_start), true) {
        val n = minutes.text.toString().toIntOrNull()
        if (n == null || n !in 1..DAY_MINUTES) {
            minutes.requestFocus()
            minutes.error = getString(R.string.focus_range)
            return@action
        }
        val target = timerTarget() ?: return@action
        if (!LimitService.connected) {
            permissions()
            return@action
        }
        saveFocus(initial.copy(timer = Store.startTimer(this, target, n)))
    }, 16)

    val planStatus = planPage.panel(R.color.tint)
    val statusText = planStatus.label("", 16, color = R.color.brand, bold = true)
    if (plan != null) {
        planStatus.put(action(getString(if (plan.enabled) R.string.focus_disable else R.string.focus_enable)) {
            saveFocus(initial.copy(plan = plan.copy(enabled = !plan.enabled)))
        }, 8).rounded(R.color.panel, 24, true)
    }
    val schedules = scheduleEditor(planPage, plan?.schedules.orEmpty(), focus = true)
    val planTarget = scopePanel(planPage, plan?.target ?: FocusTarget(), updates)
    val apply = action(getString(R.string.focus_save), true) {
        if (schedules.isEmpty()) return@action notice(getString(R.string.focus_required))
        val target = planTarget() ?: return@action
        saveFocus(initial.copy(plan = FocusPlan(target, schedules.toList())))
    }
    planPage.put(apply, 16)
    if (plan != null) planPage.put(action(getString(R.string.focus_remove)) {
        AlertDialog.Builder(this).setTitle(R.string.focus_confirm_remove)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.rule_remove) { _, _ -> saveFocus(initial.copy(plan = null)) }
            .showPanel(destructive = true)
    }, 10)
    screen.label(getString(R.string.focus_safety), 14, 16, R.color.muted)
    fun refresh() {
        access.visibility = if (LimitService.connected) View.GONE else View.VISIBLE
        planStatus.visibility = if (plan != null) View.VISIBLE else View.GONE
        val live = initial.state(System.currentTimeMillis(), SystemClock.elapsedRealtime())
        statusText.setText(when {
            plan?.enabled != true -> R.string.focus_paused
            live.plan != null && LimitService.connected -> R.string.focus_active
            else -> R.string.focus_planned
        })
        updates.forEach { it() }
    }
    focusUpdate = ::refresh
    refresh()
}

private fun MainActivity.scopePanel(
    parent: LinearLayout, initial: FocusTarget, refresh: MutableList<() -> Unit>
): () -> FocusTarget? {
    val scope = parent.panel()
    scope.sectionTitle(R.drawable.ic_group, getString(R.string.focus_apps))
    var groupId = initial.groupId
    var which = when {
        groupId == null -> 0
        initial.except -> 2
        else -> 1
    }
    val selection = stack()
    val info = scope.label("", 14, 8, R.color.muted)
    fun update() {
        info.setText(when (which) {
            1 -> R.string.focus_only_help
            2 -> R.string.focus_except_help
            else -> R.string.focus_all_help
        })
        selection.visibility = if (which == 0) View.GONE else View.VISIBLE
    }
    scope.put(choices(listOf(R.string.focus_all, R.string.focus_only, R.string.focus_except),
        which, R.color.page) { which = it; update() }, 10)
    scope.put(selection)
    val groups = config.groups.filter { it.apps.isNotEmpty() }
    if (groups.isEmpty()) {
        selection.label(getString(R.string.focus_group_needed), 14, 10, R.color.muted)
        selection.put(action(getString(R.string.home_create_group)) { picker(-1) }, 8)
    } else {
        val choose = getString(R.string.focus_choose)
        lateinit var button: android.widget.Button
        button = action(groups.find { it.id == groupId }?.name ?: choose) {
            AlertDialog.Builder(this).setTitle(choose)
                .setSingleChoiceItems(groups.map { it.name }.toTypedArray(), groups.indexOfFirst { it.id == groupId }) { d, i ->
                    groupId = groups[i].id
                    button.text = groups[i].name
                    d.dismiss()
                }.setNegativeButton(R.string.action_cancel, null).showPanel()
        }
        selection.put(button.apply { expandIcon(6) }, 10)
    }
    update()
    val sound = parent.panel()
    val silent = sound.put(Switch(this).apply {
        setText(R.string.focus_silent)
        setTextColor(paletteColor(R.color.ink))
        textSize = 16f
        switchPadding = dp(8)
        minHeight = dp(48)
        isChecked = initial.silent
    })
    sound.label(getString(R.string.focus_silent_hint), 14, 4, R.color.muted)
    val grant = sound.put(action(getString(R.string.focus_silent_grant)) { FocusSilence.request(this) }, 10)
    fun check() {
        grant.visibility = if (silent.isChecked && !FocusSilence.granted(this)) View.VISIBLE else View.GONE
    }
    refresh.add(::check)
    silent.setOnCheckedChangeListener { _, _ -> check() }
    return {
        when {
            which != 0 && groups.none { it.id == groupId } -> { notice(getString(R.string.focus_choose)); null }
            silent.isChecked && !FocusSilence.granted(this) -> { FocusSilence.request(this); null }
            else -> FocusTarget(groupId.takeIf { which != 0 }, which == 2, silent.isChecked)
        }
    }
}
