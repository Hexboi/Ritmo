@file:Suppress("DEPRECATION") // Android 7–9 require a ConditionProviderService.

package it.timeapp

import android.annotation.TargetApi
import android.app.Activity
import android.app.AutomaticZenRule
import android.app.NotificationManager
import android.app.NotificationManager.INTERRUPTION_FILTER_ALARMS
import android.app.NotificationManager.INTERRUPTION_FILTER_ALL
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.service.notification.Condition
import android.service.notification.ConditionProviderService
import android.widget.Toast

internal object FocusSilence {
    private const val OWNED = "owned"

    fun granted(context: Context): Boolean = try {
        context.getSystemService(NotificationManager::class.java)?.isNotificationPolicyAccessGranted == true
    } catch (_: RuntimeException) {
        false
    }

    fun request(activity: Activity) {
        val intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
        if (activity is MainActivity) {
            activity.openFirstAvailable(intent, Intent(Settings.ACTION_SETTINGS))
            return
        }
        try {
            activity.startActivity(intent)
        } catch (_: RuntimeException) {
            Toast.makeText(activity, R.string.setup_unavailable, Toast.LENGTH_LONG).show()
        }
    }

    fun sync(context: Context, active: Boolean) {
        try {
            val state = context.getSharedPreferences("focusSilence", Context.MODE_PRIVATE)
            if (!active && !state.contains(OWNED)) return
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (!manager.isNotificationPolicyAccessGranted) {
                if (Build.VERSION.SDK_INT in 24..28) FocusConditionProvider.stop()
                // Android 6 cannot relinquish a global filter once access is revoked.
                if (Build.VERSION.SDK_INT == 23 && state.getBoolean(OWNED, false)) showSettingsHint(context)
                if (state.contains(OWNED)) state.edit().remove(OWNED).apply()
                return
            }
            syncRule(context, manager, state, active)
            if (!active) state.edit().remove(OWNED).apply()
        } catch (_: RuntimeException) {
            // Access may have been revoked between checking and applying the rule.
            if (granted(context)) showSettingsHint(context)
        }
    }

    private fun showSettingsHint(context: Context) {
        try {
            Toast.makeText(context.withPreferences(), R.string.focus_silent_error, Toast.LENGTH_LONG).show()
        } catch (_: RuntimeException) {
            // Some devices do not allow background toasts or preferences before first unlock.
        }
    }

    private fun syncRule(context: Context, manager: NotificationManager, state: SharedPreferences,
                         active: Boolean) {
        if (Build.VERSION.SDK_INT < 24) {
            // Android 6 only has a global filter. Never replace a pre-existing mode or
            // reapply silence after a manual override during this Focus session.
            if (active && !state.contains(OWNED)) {
                val available = manager.currentInterruptionFilter == INTERRUPTION_FILTER_ALL
                state.edit().putBoolean(OWNED, available).apply()
                if (available) manager.setInterruptionFilter(INTERRUPTION_FILTER_ALARMS)
            } else if (!active && state.getBoolean(OWNED, false) &&
                manager.currentInterruptionFilter == INTERRUPTION_FILTER_ALARMS) {
                manager.setInterruptionFilter(INTERRUPTION_FILTER_ALL)
            }
            return
        }
        val uri = conditionUri(context)
        val current = manager.automaticZenRules.entries.firstOrNull { it.value.conditionId == uri }
        if (Build.VERSION.SDK_INT < 29 && (!active || current?.value?.isEnabled == false)) {
            FocusConditionProvider.stop()
        }
        val id = when {
            current != null -> current.key
            // Do not recreate a mode the user deleted during this Focus session.
            !active || state.contains(OWNED) -> return
            else -> {
                val name = context.getString(R.string.focus_mode_name)
                val rule = if (Build.VERSION.SDK_INT >= 29) {
                    AutomaticZenRule(name, null, ComponentName(context, MainActivity::class.java),
                        uri, null, INTERRUPTION_FILTER_ALARMS, true)
                } else {
                    AutomaticZenRule(name, ComponentName(context, FocusConditionProvider::class.java),
                        uri, INTERRUPTION_FILTER_ALARMS, true)
                }
                manager.addAutomaticZenRule(rule) ?: return showSettingsHint(context)
            }
        }
        if (active && !state.contains(OWNED)) state.edit().putBoolean(OWNED, true).apply()
        if (active && current?.value?.isEnabled == false) return
        if (Build.VERSION.SDK_INT >= 29) {
            manager.setAutomaticZenRuleState(id, context.focusCondition(active))
        } else {
            FocusConditionProvider.publish(active)
        }
    }
}

private fun conditionUri(context: Context): Uri =
    Uri.parse("condition://${context.packageName}/focus")

private fun Context.focusCondition(active: Boolean): Condition {
    if (Build.VERSION.SDK_INT < 24) throw UnsupportedOperationException("Automatic rules require Android 7")
    return Condition(conditionUri(this), getString(R.string.focus_mode_name),
        if (active) Condition.STATE_TRUE else Condition.STATE_FALSE)
}

// The manifest enables this service only on API 24–28. The runtime guards above also
// protect all direct references without requiring the AndroidX annotation library.
@TargetApi(24)
@Suppress("OVERRIDE_DEPRECATION", "UseRequiresApi")
class FocusConditionProvider : ConditionProviderService() {
    companion object {
        private var provider: FocusConditionProvider? = null
        private var wanted = false

        fun publish(active: Boolean) {
            wanted = active
            provider?.let { it.notifyCondition(it.focusCondition(active)) }
        }

        fun stop() { wanted = false }
    }

    override fun onConnected() = Unit

    override fun onSubscribe(conditionId: Uri) {
        if (conditionId != conditionUri(this) || !FocusSilence.granted(this)) return
        provider = this
        try {
            notifyCondition(focusCondition(wanted))
        } catch (_: RuntimeException) {
            // Android can withdraw policy access before the subscription reaches us.
            provider = null
        }
    }

    override fun onUnsubscribe(conditionId: Uri) {
        if (conditionId == conditionUri(this) && provider === this) provider = null
    }

    override fun onDestroy() {
        if (provider === this) provider = null
        super.onDestroy()
    }
}
