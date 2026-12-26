package it.timeapp

import android.app.AlertDialog
import android.content.Context
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import it.timeapp.ControlSetting.*

internal class ControlsPage(
    private val activity: MainActivity,
    private val body: LinearLayout,
    pending: String?
) {
    private val battery = batterySettings()
    private val xiaomi = battery == BatterySettings.XIAOMI
    private val answers by lazy { activity.getSharedPreferences("controls", Context.MODE_PRIVATE) }
    private val rows = mutableMapOf<ControlSetting, Row>()
    var checking = ControlSetting.entries.find { xiaomi && it.name == pending && (it == BATTERY || it == AUTOSTART) }
        private set

    init {
        with(activity) {
            pageHeader(body, getString(R.string.setup_title))
            body.label(getString(R.string.setup_intro), 14, 10, R.color.muted)
            section(R.string.setup_required)
            row(ACCESSIBILITY, R.string.setup_access, R.drawable.ic_accessibility)
            section(R.string.setup_background)
            if (xiaomi) row(AUTOSTART, R.string.setup_auto, R.drawable.ic_autostart)
            row(BATTERY, R.string.setup_battery, R.drawable.ic_battery)
            if (xiaomi) {
                val recents = body.panel(top = 8)
                recents.label(getString(R.string.background_xiaomi), 14, color = R.color.muted)
                recents.put(action(getString(R.string.background_close)) { finishAndRemoveTask() }, 10)
            }
            section(R.string.setup_optional)
            row(USAGE, R.string.setup_usage, R.drawable.ic_stats)
        }
    }

    private fun section(title: Int) {
        body.label(activity.getString(title), 16, 18, bold = true)
    }

    private fun row(setting: ControlSetting, title: Int, icon: Int) = with(activity) {
        val card = body.panel(top = 8) {
            when (setting) {
                ACCESSIBILITY -> permissions()
                USAGE -> if (AndroidHistory.allowed(activity)) openControlSetting(USAGE) else usagePermissions()
                AUTOSTART, BATTERY -> if (openControlSetting(setting) && xiaomi) checking = setting
            }
        }
        val line = card.put(stack(row = true))
        val symbol = line.badge(icon)
        val labels = line.put(stack(), width = 0, weight = 1f, left = 12)
        labels.label(getString(title), 17, bold = true)
        val badge = labels.label("", 13, 4, bold = true).apply {
            layoutParams.width = WRAP_CONTENT
            gravity = Gravity.CENTER
        }
        line.chevron()
        rows[setting] = Row(symbol, badge, card.label("", 14, 10, R.color.muted))
    }

    private class Row(val icon: ImageView, val badge: TextView, val hint: TextView) {
        private var shown = 0

        fun update(status: Int, detail: Int, enabled: Boolean?) {
            if (shown == status) return
            shown = status
            badge.setText(status)
            val color = when (enabled) {
                true -> R.color.brand
                false -> R.color.warning
                null -> R.color.muted
            }
            val surface = when (enabled) {
                true -> R.color.tint
                false -> R.color.peach
                null -> R.color.page
            }
            val foreground = badge.context.paletteColor(color)
            icon.setColorFilter(foreground)
            icon.rounded(surface, 13)
            badge.setTextColor(foreground)
            badge.rounded(surface, 12)
            badge.pad(10, 3)
            hint.setText(detail)
        }
    }

    fun refresh() {
        val access = rows.getValue(ACCESSIBILITY)
        when {
            LimitService.connected -> access.update(R.string.setup_enabled, R.string.setup_access_ok, true)
            LimitService.bound -> access.update(R.string.home_consent, R.string.setup_consent_needed, null)
            activity.enabledInSettings() -> access.update(R.string.setup_waiting, R.string.setup_access_waiting, null)
            else -> access.update(R.string.setup_disabled, R.string.setup_access_hint, false)
        }
        if (xiaomi) {
            reported(AUTOSTART, R.string.setup_auto_hint)
            reported(BATTERY, battery.hint)
        } else {
            val unrestricted = activity.isAndroidBatteryUnrestricted()
            val status = when (unrestricted) {
                true -> R.string.setup_unrestricted
                false -> R.string.setup_optimized
                null -> R.string.setup_check
            }
            rows.getValue(BATTERY).update(status, battery.hint, unrestricted?.takeIf { it })
        }
        val allowed = AndroidHistory.allowed(activity)
        rows.getValue(USAGE).update(if (allowed) R.string.setup_granted else R.string.setup_denied,
            R.string.setup_usage_hint, allowed.takeIf { it })
    }

    private fun reported(setting: ControlSetting, hint: Int) {
        val value = if (answers.contains(setting.name)) answers.getBoolean(setting.name, false) else null
        val status = when (value) {
            true -> R.string.setup_reported_on
            false -> R.string.setup_reported_off
            null -> R.string.setup_check
        }
        rows.getValue(setting).update(status, hint, value)
    }

    fun onReturn() {
        refresh()
        // HyperOS exposes these settings to the user but provides no reliable public getter.
        val setting = checking ?: return
        checking = null
        fun remember(answer: Boolean?) {
            val edit = answers.edit()
            if (answer == null) edit.remove(setting.name) else edit.putBoolean(setting.name, answer)
            edit.apply()
            refresh()
        }
        AlertDialog.Builder(activity)
            .setTitle(if (setting == AUTOSTART) R.string.setup_confirm_auto else R.string.setup_confirm_battery)
            .setMessage(R.string.setup_confirm_hint)
            .setPositiveButton(R.string.setup_yes) { _, _ -> remember(true) }
            .setNegativeButton(R.string.setup_no) { _, _ -> remember(false) }
            .setNeutralButton(R.string.setup_unsure) { _, _ -> remember(null) }
            .showPanel()
    }
}
