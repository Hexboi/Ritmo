package it.timeapp

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings

internal enum class ControlSetting { ACCESSIBILITY, BATTERY, AUTOSTART, USAGE }

internal enum class BatterySettings(val hint: Int) {
    ANDROID(R.string.setup_battery_hint),
    SAMSUNG(R.string.setup_battery_samsung),
    OPLUS(R.string.setup_battery_oplus),
    HUAWEI(R.string.setup_battery_huawei),
    XIAOMI(R.string.setup_battery_xiaomi)
}

internal fun batterySettings(): BatterySettings {
    for (name in arrayOf(Build.BRAND, Build.MANUFACTURER)) {
        when (name.trim().lowercase()) {
            "xiaomi", "redmi", "poco" -> return BatterySettings.XIAOMI
            "samsung" -> return BatterySettings.SAMSUNG
            "oneplus", "oppo", "realme" -> return BatterySettings.OPLUS
            "huawei", "honor" -> return BatterySettings.HUAWEI
        }
    }
    return BatterySettings.ANDROID
}

internal fun MainActivity.backgroundHint() =
    if (batterySettings() == BatterySettings.XIAOMI) "\n\n" + getString(R.string.reconnect_xiaomi) else ""

// Android's exemption list is independent of any additional manufacturer restrictions.
internal fun Context.isAndroidBatteryUnrestricted(): Boolean? = try {
    getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(packageName)
} catch (_: RuntimeException) {
    null
}

// Android can flag a risk, but only the user can confirm the vendor setting.
internal fun MainActivity.shouldCheckXiaomiBattery() =
    batterySettings() == BatterySettings.XIAOMI && isAndroidBatteryUnrestricted() == false &&
        !getSharedPreferences("controls", Context.MODE_PRIVATE).getBoolean(ControlSetting.BATTERY.name, false)

internal fun MainActivity.openControlSetting(setting: ControlSetting): Boolean {
    val settings = Intent(Settings.ACTION_SETTINGS)
    return when (setting) {
        ControlSetting.ACCESSIBILITY -> {
            // Settings versions that support highlighting use the flattened service name.
            val key = ":settings:fragment_args_key"
            val service = ComponentName(this, LimitService::class.java).flattenToString()
            // Keep the system screen out of the app task so reopening the app returns to its controls.
            val access = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            if (batterySettings() == BatterySettings.XIAOMI) {
                access.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                settings.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            openFirstAvailable(access.putExtra(key, service)
                .putExtra(":settings:show_fragment_args", Bundle().apply { putString(key, service) }), settings)
        }
        ControlSetting.BATTERY -> {
            val app = Uri.fromParts("package", packageName, null)
            val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app)
            val standard = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            when (batterySettings()) {
                BatterySettings.XIAOMI -> {
                    val battery = Intent()
                        .setClassName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity")
                        .putExtra("package_name", packageName)
                        .putExtra("package_label", getString(R.string.app_name))
                    val hyperOS = Intent(battery).setClassName("com.miui.securitycenter",
                        "com.miui.powercenter.legacypowerrank.PowerDetailActivity")
                    openFirstAvailable(battery, hyperOS, details, standard, settings)
                }
                BatterySettings.SAMSUNG, BatterySettings.OPLUS ->
                    openFirstAvailable(Intent(Intent.ACTION_POWER_USAGE_SUMMARY), details, standard, settings)
                BatterySettings.HUAWEI -> {
                    if (Build.VERSION.SDK_INT >= 29)
                        openFirstAvailable(Intent(Settings.ACTION_APP_SEARCH_SETTINGS), settings, details, standard)
                    else openFirstAvailable(settings, details, standard)
                }
                BatterySettings.ANDROID -> openFirstAvailable(standard, details, settings)
            }
        }
        ControlSetting.AUTOSTART -> batterySettings() == BatterySettings.XIAOMI && openFirstAvailable(
            Intent("miui.intent.action.OP_AUTO_START").setPackage("com.miui.securitycenter"), settings
        )
        ControlSetting.USAGE -> openUsageSettings(R.string.setup_unavailable)
    }
}

internal fun MainActivity.openUsageSettings(unavailable: Int) = openFirstAvailable(
    Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.fromParts("package", packageName, null)),
    Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS),
    Intent(Settings.ACTION_SETTINGS),
    unavailable = unavailable
)

internal fun MainActivity.openFirstAvailable(vararg choices: Intent, unavailable: Int = R.string.setup_unavailable): Boolean {
    for (intent in choices) {
        try {
            // A custom ROM may lack the OEM package or have an unrelated app with that name.
            val vendor = intent.component?.packageName ?: intent.`package`
            if (vendor != null) {
                val info = packageManager.getApplicationInfo(vendor, 0)
                if (info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0) continue
            }
            startActivity(intent)
            return true
        } catch (_: PackageManager.NameNotFoundException) {
            continue
        } catch (_: ActivityNotFoundException) {
            continue
        } catch (_: SecurityException) {
            continue
        }
    }
    notice(getString(unavailable))
    return false
}
