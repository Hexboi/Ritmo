package it.timeapp

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.telecom.InCallService
import android.telecom.TelecomManager
import android.view.inputmethod.InputMethodManager
import java.text.Collator

// A missing package, restricted profile or unavailable OEM service must not break other lookups.
private inline fun <T> packageData(read: () -> T): T? = try {
    read()
} catch (_: PackageManager.NameNotFoundException) {
    null
} catch (_: RuntimeException) {
    null
}

@Suppress("DEPRECATION")
internal fun Context.installedVersion(): String? = packageData {
    packageManager.getPackageInfo(packageName, 0).versionName
}

@Suppress("DEPRECATION")
internal fun Context.defaultHomePackage(): String? = packageData {
    val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
}

internal fun Context.defaultKeyboardPackage(): String? = packageData {
    Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        ?.let { ComponentName.unflattenFromString(it)?.packageName }
}

internal val permissionControllers = setOf("com.android.permissioncontroller", "com.google.android.permissioncontroller")
internal val packageInstallers = setOf("com.android.packageinstaller", "com.google.android.packageinstaller",
    "com.miui.packageinstaller")

@Suppress("DEPRECATION")
fun protectedApps(context: Context, keyboard: String? = context.defaultKeyboardPackage()): Set<String> = buildSet {
    add(context.packageName)
    addAll(permissionControllers)
    addAll(packageInstallers)
    // A long literal list produces filled-new-array/range, which crashes on Android 6 x86_64.
    add("android")
    add("com.android.systemui")
    add("com.android.settings")
    add("com.android.phone")
    add("com.android.emergency")
    add("com.android.server.telecom")
    add("com.miui.securitycenter")
    add("com.miui.powerkeeper")
    val pm = context.packageManager
    val intents = listOf(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
        Intent(Intent.ACTION_DIAL),
        Intent(Intent.ACTION_DIAL, Uri.parse("tel:")),
        Intent(Settings.ACTION_SETTINGS),
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
        Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS),
        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS),
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
        Intent(Intent.ACTION_POWER_USAGE_SUMMARY)
    )
    for (intent in intents) {
        packageData { pm.queryIntentActivities(intent, 0) }?.forEach { it.activityInfo?.packageName?.let(::add) }
    }
    // A vendor can handle the in-call screen in a different package from the dialer.
    packageData { pm.queryIntentServices(Intent(InCallService.SERVICE_INTERFACE), PackageManager.GET_META_DATA) }
        ?.forEach {
            val service = it.serviceInfo ?: return@forEach
            if (service.permission == Manifest.permission.BIND_INCALL_SERVICE &&
                service.metaData?.getBoolean(TelecomManager.METADATA_IN_CALL_SERVICE_UI) == true) {
                add(service.packageName)
            }
        }
    val telecom = packageData { context.getSystemService(TelecomManager::class.java) }
    packageData { telecom?.defaultDialerPackage }?.let(::add)
    // Emergency calls use the preinstalled phone app even with another default dialer.
    if (Build.VERSION.SDK_INT >= 29) packageData { telecom?.systemDialerPackage }?.let(::add)
    packageData { context.getSystemService(InputMethodManager::class.java)?.enabledInputMethodList }
        ?.forEach { add(it.packageName) }
    keyboard?.let(::add)
}

data class InstalledApp(val pkg: String, val name: String)

// Keep Focus away from background services and unlaunchable system components.
@Suppress("DEPRECATION")
internal fun Context.launchablePackages(): Set<String> {
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return packageData { packageManager.queryIntentActivities(intent, 0) }.orEmpty()
        .mapNotNullTo(mutableSetOf()) { it.activityInfo?.takeIf { a -> a.enabled }?.packageName }
}

private fun CharSequence?.appLabel(pkg: String) = this?.toString()?.take(80)?.trim().orEmpty().ifEmpty { pkg }

@Suppress("DEPRECATION")
fun selectableApps(context: Context): List<InstalledApp> {
    val pm = context.packageManager
    val protected = protectedApps(context)
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val order = Collator.getInstance(context.appLocale)
    return packageData { pm.queryIntentActivities(intent, 0) }.orEmpty().asSequence()
        .filter { it.activityInfo?.enabled == true && it.activityInfo.packageName !in protected }
        .distinctBy { it.activityInfo.packageName }
        .map {
            val pkg = it.activityInfo.packageName
            InstalledApp(pkg, packageData { it.loadLabel(pm) }.appLabel(pkg))
        }
        .sortedWith { a, b -> order.compare(a.name, b.name) }.toList()
}

internal fun Context.appIconOrNull(pkg: String): Drawable? = packageData { packageManager.getApplicationIcon(pkg) }

@Suppress("DEPRECATION")
fun Context.appName(pkg: String): String = packageData {
    packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).appLabel(pkg)
} ?: getString(R.string.pref_missing, pkg)
