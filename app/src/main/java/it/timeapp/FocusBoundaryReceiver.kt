package it.timeapp

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

// A handler covers an interactive screen. Give Android a wake-up for silent transitions
// during sleep as well. This is intentionally inexact and needs no exact-alarm permission.
class FocusBoundaryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = LimitService.focusAlarm(context)

    companion object {
        internal fun schedule(context: Context, time: Long?) {
            val alarms = context.getSystemService(AlarmManager::class.java) ?: return
            val intent = Intent(context, FocusBoundaryReceiver::class.java)
            val flags = PendingIntent.FLAG_IMMUTABLE or if (time == null) PendingIntent.FLAG_NO_CREATE else 0
            val alarm = PendingIntent.getBroadcast(context, 0, intent, flags) ?: return
            if (time == null) alarms.cancel(alarm)
            else try {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, alarm)
            } catch (_: SecurityException) {
                // Screen-on and the service handler still reconcile the current state.
            }
        }
    }
}
