package it.timeapp

import android.app.AlertDialog
import android.os.SystemClock
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import java.time.Instant
import java.time.ZoneId

fun MainActivity.editRule(pkg: String) {
    val existing = config.rules[pkg]
    val initial = existing ?: Rule()
    val name = appName(pkg)
    val page = page()
    val header = pageHeader(page, name)
    showIcon(header.put(ImageView(this), width = dp(40), height = dp(40), left = 8), pkg)
    val read = ruleFields(page, initial, pkg)
    page.put(action(getString(R.string.rule_try)) {
        val rule = read() ?: return@action
        previewRule(config.copy(rules = config.rules + (pkg to rule)), pkg)
    }, 16)
    val saveButton = action(getString(R.string.rule_save), true) {
        val rule = read() ?: return@action
        confirmRule(name, rule) { save(config.copy(rules = config.rules + (pkg to rule))) }
    }
    val remove = existing?.let {
        removeButton(getString(R.string.rule_remove_confirm, name)) {
            save(config.copy(rules = config.rules - pkg))
        }
    }
    page.actionRow(saveButton, remove)
}

// Keep both editors on the same validation, time fields and scheduling controls.
internal fun MainActivity.ruleFields(page: LinearLayout, initial: Rule, pkg: String? = null): () -> Rule? {
    val group = pkg == null
    val status = page.panel().apply { pad(16, 8) }
    val enabled = status.put(Switch(this).apply {
        setText(if (group) R.string.group_enabled else R.string.individual)
        textSize = 16f
        setTextColor(paletteColor(R.color.ink))
        switchPadding = dp(8)
        isChecked = initial.enabled
        minHeight = dp(48)
    })
    if (group) {
        status.label(getString(R.string.group_shared), 14, color = R.color.muted)
            .setPadding(0, 0, 0, dp(6))
    } else {
        val membership = config.groups.filter { it.rule.enabled && pkg in it.apps }
        if (membership.isNotEmpty()) {
            status.label(getString(R.string.rule_groups, membership.joinToString { it.name }),
                14, color = R.color.muted).setPadding(0, 0, 0, dp(6))
        }
    }

    val amounts = page.panel()
    amounts.sectionTitle(R.drawable.ic_pref_time, getString(R.string.rule_limits))
    amounts.label(getString(R.string.rule_optional), 14, 8, R.color.muted)
    fun value(n: Int) = if (n == 0) "" else n.toString()
    fun example(n: Int) = getString(R.string.rule_example, n)
    fun limit(label: Int, text: String, hint: String = getString(R.string.rule_none)) =
        amounts.field(getString(label), text, hint, inline = true)
    val daily = limit(R.string.daily_minutes, value(initial.daily), example(45))
    val opens = limit(R.string.rule_opens, value(initial.opens), example(3))
    val session = limit(R.string.rule_session, value(initial.session), example(20))
    val pause = limit(R.string.rule_pause, value(initial.pause))
    val grace = limit(R.string.rule_grace, initial.grace.toString())
    amounts.label(getString(if (group) R.string.group_grace_help else R.string.rule_grace_help),
        14, 10, R.color.muted)

    val schedules = scheduleEditor(page, initial.schedules)

    return fun(): Rule? {
        fun number(field: EditText, max: Int): Int? {
            val text = field.text.toString()
            if (text.isBlank()) return 0
            val n = text.toIntOrNull()
            if (n != null && n in 0..max) return n
            field.requestFocus()
            field.error = getString(R.string.rule_range, max)
            return null
        }
        val r = Rule(
            enabled = enabled.isChecked, schedules = schedules.toList(),
            daily = number(daily, DAY_MINUTES) ?: return null,
            opens = number(opens, 999999) ?: return null,
            session = number(session, DAY_MINUTES) ?: return null,
            pause = number(pause, DAY_MINUTES) ?: return null,
            grace = number(grace, 86400) ?: return null
        )
        if (r.pause > 0 && r.session == 0) {
            pause.requestFocus()
            pause.error = getString(R.string.rule_session_required)
            return null
        }
        if (r.daily == 0 && r.opens == 0 && r.session == 0 && r.schedules.isEmpty()) {
            if (group) return r.copy(enabled = false)
            notice(getString(R.string.rule_limit_required))
            return null
        }
        return r
    }
}

internal fun MainActivity.previewRule(next: Config, pkg: String? = null) {
    val usage = Store.usage(this)
    if (pkg == null) usage.keys.removeAll(next.resetGroupKeys(config))
    val target = pkg ?: next.groups.single().previewApp(usage)
    val now = System.currentTimeMillis()
    val elapsed = SystemClock.elapsedRealtime()
    // The individual preview includes Focus. A group's isolated preview has no Focus configuration.
    val focus = if (next.focus.configured) next.focus.state(now, elapsed).block(
        target, next.groups, Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())
    ) else null
    val result = if (focus != null) Decision(block = focus) else Engine(next, usage).step(target, now, elapsed)
    val outcome = result.block?.let { blockMessage(it) } ?: when {
        result.delayMs == null -> getString(R.string.rule_unlimited)
        else -> {
            val zone = ZoneId.systemDefault()
            val end = Instant.ofEpochMilli(now + result.delayMs).atZone(zone)
            if (end.toLocalDate() != Instant.ofEpochMilli(now).atZone(zone).toLocalDate()) {
                getString(R.string.rule_midnight)
            } else {
                getString(R.string.rule_until, clockLabel(end))
            }
        }
    }
    val body = stack()
    val dialog = panelDialog(body, getString(R.string.rule_preview, appName(target)))
    if (pkg == null) body.label(getString(R.string.group_preview_only, next.groups.single().name),
        14, 12, R.color.muted)
    val blocked = result.block != null
    body.panel(if (blocked) R.color.peach else R.color.tint)
        .label(outcome, 16, color = if (blocked) R.color.warning else R.color.brand, bold = true)
    if (!LimitService.connected) body.label(getString(R.string.preview_limits_inactive), 14, 12, R.color.muted)
    body.put(action(getString(R.string.action_close), true) { dialog.dismiss() }, 16)
    dialog.show()
}

internal fun Group.previewApp(usage: Map<String, Usage>) =
    usage[usageKey]?.lastPackage?.takeIf { it in apps } ?: apps.first()

internal fun MainActivity.confirmRule(name: String, rule: Rule, commit: () -> Unit) {
    if (rule.enabled && rule.blocksAllWeek()) {
        AlertDialog.Builder(this).setTitle(R.string.rule_week_title)
            .setMessage(getString(R.string.rule_week_message, name))
            .setNegativeButton(R.string.rule_edit, null)
            .setPositiveButton(R.string.rule_save_anyway) { _, _ -> commit() }.showPanel()
    } else commit()
}
