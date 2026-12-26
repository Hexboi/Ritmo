package it.timeapp

import android.app.AlertDialog
import android.widget.LinearLayout
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

data class ImportResult(val saved: Int = 0, val first: LocalDate? = null, val failed: Boolean = false)

internal class HistoryImport(private val activity: MainActivity) {
    var waiting = false
    var busy = false
        private set
    private var message: String? = null
    private val optedIn get() = Store.prefs(activity).getBoolean("importAndroid", false)

    fun panel(body: LinearLayout) = with(activity) {
        val active = optedIn && AndroidHistory.allowed(activity)
        val card = body.panel(top = 16)
        card.sectionTitle(R.drawable.ic_history, getString(R.string.import_title))
        card.label(getString(if (active) R.string.import_active else R.string.import_hint), 14, 10, R.color.muted)
        message?.let { card.label(it, 14, 8, R.color.brand, bold = true) }
        val title = when {
            busy -> R.string.import_working
            active -> R.string.import_again
            else -> R.string.import_start
        }
        val load = action(getString(title), primary = true) {
            if (active && AndroidHistory.allowed(activity)) start() else explain()
        }.apply { isEnabled = !busy }
        val manage = if (active) action(getString(R.string.import_manage)) { settings(false) } else null
        card.actionRow(load, manage)
    }

    private fun explain() = with(activity) {
        val allowed = AndroidHistory.allowed(activity)
        AlertDialog.Builder(activity)
            .setTitle(R.string.import_title)
            .setMessage(getString(R.string.import_disclosure) +
                if (allowed) "" else "\n\n" + getString(R.string.import_instructions))
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(if (allowed) R.string.import_start else R.string.access_open) { _, _ ->
                if (allowed) start() else settings(true)
            }.showPanel()
    }

    private fun settings(importOnReturn: Boolean) {
        val opened = activity.openUsageSettings(R.string.import_settings_missing)
        waiting = opened && importOnReturn
    }

    fun onReturn() {
        if (!waiting) return
        waiting = false
        if (AndroidHistory.allowed(activity)) start()
        else message = activity.getString(R.string.import_denied)
    }

    fun onAdded(added: Set<String>) {
        message = null
        if (added.isEmpty() || !optedIn || !AndroidHistory.allowed(activity)) return
        History.importAndroid(activity, added) {
            if (!activity.isDestroyed) {
                if (it.failed) message = activity.getString(R.string.import_error)
                activity.statistics?.refresh()
            }
        }
    }

    private fun start() = with(activity) {
        if (busy) return@with
        Store.prefs(activity).edit().putBoolean("importAndroid", true).apply()
        busy = true
        message = null
        statistics?.draw()
        History.importAndroid(activity, config.trackedApps()) { result ->
            busy = false
            if (isDestroyed || isFinishing) return@importAndroid
            val first = result.first
            val text = when {
                result.failed -> getString(R.string.import_error)
                first == null -> getString(R.string.import_empty)
                else -> getString(R.string.import_done, first.format(
                    DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(appLocale)))
            }
            message = text
            notice(text)
            if (first != null) statistics?.showImported(first) else statistics?.refresh()
        }
    }
}
