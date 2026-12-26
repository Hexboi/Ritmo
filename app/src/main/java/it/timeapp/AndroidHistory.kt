package it.timeapp

import android.Manifest
import android.app.AppOpsManager
import android.app.usage.UsageStats
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Process
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

object AndroidHistory {
    // The three-argument check is available on API 26 and recommended again on API 36.
    @Suppress("DEPRECATION")
    fun allowed(context: Context): Boolean = try {
        val ops = context.getSystemService(AppOpsManager::class.java)
        when (ops?.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)) {
            AppOpsManager.MODE_ALLOWED -> true
            AppOpsManager.MODE_DEFAULT -> context.checkSelfPermission(Manifest.permission.PACKAGE_USAGE_STATS) ==
                PackageManager.PERMISSION_GRANTED
            else -> false
        }
    } catch (_: RuntimeException) {
        false
    }

    fun read(context: Context, packages: Set<String>, today: LocalDate): List<DailyUsage> {
        if (packages.isEmpty()) return emptyList()
        check(allowed(context))
        val zone = ZoneId.systemDefault()
        val until = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val manager = checkNotNull(context.getSystemService(UsageStatsManager::class.java))
        val stats = checkNotNull(manager.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, 0L, until))
        check(allowed(context)) // Some devices return an empty list if access was just revoked.
        val selected = stats.filter {
            it.packageName in packages && it.firstTimeStamp >= 0 && it.lastTimeStamp <= until &&
                it.totalTimeInForeground in 1L..(it.lastTimeStamp - it.firstTimeStamp)
        }.sortedWith(compareBy<UsageStats> { it.packageName }.thenBy { it.firstTimeStamp }
            .thenByDescending { it.lastTimeStamp }.thenByDescending { it.totalTimeInForeground })

        return buildList {
            var previousEnd = 0L
            var latestEnd = 0L
            for (stat in selected) {
                val pkg = stat.packageName
                val start = stat.firstTimeStamp
                val end = stat.lastTimeStamp
                val previous = lastOrNull()?.takeIf { it.pkg == pkg }
                if (previous != null && start < previousEnd) continue

                // AOSP daily buckets can start at any hour. Keep one whole bucket, including
                // its last covered date, so the importer can reject overlaps with local history.
                val first = Instant.ofEpochMilli(start).atZone(zone)
                val date = first.toLocalDate()
                val fragment = previous?.takeIf { it.date == date }
                if (fragment == null) {
                    latestEnd = maxOf(start + 86_400_000L, first.plusDays(1).toInstant().toEpochMilli())
                }
                if (end > latestEnd) continue
                val endDate = Instant.ofEpochMilli(end - 1).atZone(zone).toLocalDate()
                val millis = stat.totalTimeInForeground + (fragment?.millis ?: 0L)
                if (fragment != null) removeAt(lastIndex)
                add(DailyUsage(pkg, date, millis, opens = 0, imported = true, endDate = endDate))
                previousEnd = end
            }
        }
    }
}
