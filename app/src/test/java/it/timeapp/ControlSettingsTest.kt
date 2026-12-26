package it.timeapp

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config as RoboConfig
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowActivity
import org.robolectric.shadows.ShadowBuild
import org.robolectric.shadows.ShadowToast

// Robolectric checks whether an activity exists but does not enforce its exported flag.
@Implements(Activity::class)
class ExportCheckingActivity : ShadowActivity() {
    val denied = mutableListOf<ComponentName>()

    @Implementation protected fun startActivity(intent: Intent) {
        val info = intent.resolveActivityInfo(realActivity.packageManager, 0)
        if (info != null && !info.exported && info.packageName != realActivity.packageName) {
            denied.add(ComponentName(info.packageName, info.name))
            throw SecurityException("Activity not exported")
        }
        realActivity.startActivity(intent, null)
    }
}

@RunWith(RobolectricTestRunner::class)
@RoboConfig(sdk = [23, 35, 36])
class ControlSettingsTest {
    @Test fun brandAndManufacturerMatchIndependentlyWithGenericFallback() {
        val expected = mapOf(
            " Xiaomi " to BatterySettings.XIAOMI, "Redmi" to BatterySettings.XIAOMI, "POCO" to BatterySettings.XIAOMI,
            "Samsung" to BatterySettings.SAMSUNG, "OnePlus" to BatterySettings.OPLUS,
            "OPPO" to BatterySettings.OPLUS, "realme" to BatterySettings.OPLUS,
            "HUAWEI" to BatterySettings.HUAWEI, "HONOR" to BatterySettings.HUAWEI,
            "Google" to BatterySettings.ANDROID, "Motorola" to BatterySettings.ANDROID,
            "vivo" to BatterySettings.ANDROID, "iQOO" to BatterySettings.ANDROID, "Fairphone" to BatterySettings.ANDROID
        )
        expected.forEach { (name, settings) ->
            ShadowBuild.setBrand("unknown")
            ShadowBuild.setManufacturer(name)
            assertEquals(name, settings, batterySettings())
            ShadowBuild.setBrand(name)
            ShadowBuild.setManufacturer("unknown")
            assertEquals(name, settings, batterySettings())
        }
    }

    @Test fun honorUsesSettingsSearchOnlyWhereSupported() {
        ShadowBuild.setManufacturer("HONOR")
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val activity = controller.get()
            assertTrue(activity.openControlSetting(ControlSetting.BATTERY))
            val action = if (Build.VERSION.SDK_INT >= 29) Settings.ACTION_APP_SEARCH_SETTINGS else Settings.ACTION_SETTINGS
            assertEquals(action, shadowOf(activity).nextStartedActivity.action)
            assertFalse(activity.openControlSetting(ControlSetting.AUTOSTART))
            assertNull(shadowOf(activity).nextStartedActivity)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun xiaomiIgnoresUserInstalledCopiesOfVendorPackages() {
        ShadowBuild.setBrand("Redmi")
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val activity = controller.get()
            for (pkg in listOf("com.miui.powerkeeper", "com.miui.securitycenter")) {
                shadowOf(activity.packageManager).installPackage(PackageInfo().apply {
                    packageName = pkg
                    applicationInfo = ApplicationInfo().apply { packageName = pkg }
                })
            }
            assertTrue(activity.openControlSetting(ControlSetting.BATTERY))
            assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, shadowOf(activity).nextStartedActivity.action)
            assertTrue(activity.openControlSetting(ControlSetting.AUTOSTART))
            assertEquals(Settings.ACTION_SETTINGS, shadowOf(activity).nextStartedActivity.action)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test @RoboConfig(shadows = [ExportCheckingActivity::class])
    fun privateXiaomiActivitiesFallBackToOtherVendorAndThenAndroidSettings() {
        ShadowBuild.setBrand("POCO")
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val activity = controller.get()
            val launches = shadowOf(activity) as ExportCheckingActivity
            val pm = shadowOf(activity.packageManager)
            val first = ComponentName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity")
            val second = ComponentName("com.miui.securitycenter", "com.miui.powercenter.legacypowerrank.PowerDetailActivity")
            val autostart = ComponentName("com.miui.securitycenter", "com.miui.securitycenter.Autostart")
            val privateActivity = pm.addActivityIfNotPresent(first)
            privateActivity.exported = false
            privateActivity.applicationInfo.flags = privateActivity.applicationInfo.flags or ApplicationInfo.FLAG_SYSTEM
            val alternative = pm.addActivityIfNotPresent(second)
            alternative.exported = true
            alternative.applicationInfo.flags = alternative.applicationInfo.flags or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
            pm.addActivityIfNotPresent(autostart).exported = false
            pm.addIntentFilterForActivity(autostart, IntentFilter("miui.intent.action.OP_AUTO_START").apply {
                addCategory(Intent.CATEGORY_DEFAULT)
            })

            assertTrue(activity.openControlSetting(ControlSetting.BATTERY))
            val direct = launches.nextStartedActivity
            assertEquals(second, direct.component)
            assertEquals(activity.packageName, direct.getStringExtra("package_name"))

            alternative.exported = false
            assertTrue(activity.openControlSetting(ControlSetting.BATTERY))
            val details = launches.nextStartedActivity
            assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, details.action)
            assertEquals("package:${activity.packageName}", details.dataString)
            assertTrue(activity.openControlSetting(ControlSetting.AUTOSTART))
            assertEquals(Settings.ACTION_SETTINGS, launches.nextStartedActivity.action)
            assertEquals(listOf(first, first, second, autostart), launches.denied)
            assertNull(launches.nextStartedActivity)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun batteryStateReflectsOnlyTheAndroidExemptionForTimeApp() {
        val app = RuntimeEnvironment.getApplication()
        val power = shadowOf(checkNotNull(app.getSystemService(PowerManager::class.java)))
        power.setIgnoringBatteryOptimizations("other", true)
        assertEquals(false, app.isAndroidBatteryUnrestricted())
        power.setIgnoringBatteryOptimizations(app.packageName, true)
        assertEquals(true, app.isAndroidBatteryUnrestricted())
    }

    @Test fun accessibilityHighlightsOnlyTheTimeAppService() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        try {
            assertTrue(activity.openControlSetting(ControlSetting.ACCESSIBILITY))
            val intent = shadowOf(activity).nextStartedActivity
            assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, intent.action)
            ShadowBuild.setManufacturer("unknown")
            for ((brand, hint) in testedBatteryHints) {
                ShadowBuild.setBrand(brand)
                assertTrue(activity.openControlSetting(ControlSetting.ACCESSIBILITY))
                val flags = shadowOf(activity).nextStartedActivity.flags
                assertEquals(brand, hint == R.string.setup_battery_xiaomi, flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
            }
            val service = ComponentName(activity, LimitService::class.java).flattenToString()
            assertEquals(service, intent.getStringExtra(":settings:fragment_args_key"))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun onlyGeneralSettingsAvailablePreservesTheXiaomiAccessibilityTaskBoundary() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val app = shadowOf(activity.application)
        app.checkActivities(true)
        try {
            val settings = ComponentName("com.android.settings", "com.android.settings.Settings")
            with(shadowOf(activity.packageManager)) {
                addActivityIfNotPresent(settings).exported = true
                addIntentFilterForActivity(settings, IntentFilter(Settings.ACTION_SETTINGS).apply {
                    addCategory(Intent.CATEGORY_DEFAULT)
                })
            }
            ShadowBuild.setManufacturer("unknown")
            val launches = shadowOf(activity)
            for ((brand, hint) in testedBatteryHints) {
                ShadowBuild.setBrand(brand)
                val xiaomi = hint == R.string.setup_battery_xiaomi
                for (setting in ControlSetting.entries) {
                    val sample = "$brand/$setting"
                    if (setting == ControlSetting.AUTOSTART && !xiaomi) {
                        assertFalse(sample, activity.openControlSetting(setting))
                        assertNull(sample, launches.nextStartedActivity)
                        continue
                    }
                    assertTrue(sample, activity.openControlSetting(setting))
                    val fallback = launches.nextStartedActivity
                    assertEquals(sample, Settings.ACTION_SETTINGS, fallback.action)
                    assertNull(sample, fallback.data)
                    assertNull(sample, fallback.`package`)
                    assertNull(sample, fallback.component)
                    assertFalse(sample, fallback.hasExtra(":settings:fragment_args_key"))
                    assertEquals(sample, xiaomi && setting == ControlSetting.ACCESSIBILITY,
                        fallback.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
                    assertNull(sample, launches.nextStartedActivity)
                }
            }
        } finally {
            app.checkActivities(false)
            controller.pause().stop().destroy()
        }
    }

    @Test fun missingShortcutsFallBackToAppDetailsAndGeneralUsageAccess() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val app = shadowOf(activity.application)
        app.checkActivities(true)
        try {
            val settings = ComponentName("com.android.settings", "com.android.settings.Settings")
            with(shadowOf(activity.packageManager)) {
                addActivityIfNotPresent(settings).exported = true
                addIntentFilterForActivity(settings, IntentFilter(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    addCategory(Intent.CATEGORY_DEFAULT)
                    addDataScheme("package")
                })
                addIntentFilterForActivity(settings, IntentFilter(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
                    addCategory(Intent.CATEGORY_DEFAULT)
                })
            }
            ShadowBuild.setManufacturer("unknown")
            for (brand in testedBatteryHints.keys) {
                ShadowBuild.setBrand(brand)
                assertTrue(brand, activity.openControlSetting(ControlSetting.BATTERY))
                val details = shadowOf(activity).nextStartedActivity
                assertEquals(brand, Settings.ACTION_APPLICATION_DETAILS_SETTINGS, details.action)
                assertEquals(brand, "package:${activity.packageName}", details.dataString)
            }
            assertTrue(activity.openControlSetting(ControlSetting.USAGE))
            val usage = shadowOf(activity).nextStartedActivity
            assertEquals(Settings.ACTION_USAGE_ACCESS_SETTINGS, usage.action)
            assertNull(usage.data)
            shadowOf(activity.packageManager).addIntentFilterForActivity(settings, IntentFilter(Settings.ACTION_SETTINGS).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
            })
            assertTrue(activity.openControlSetting(ControlSetting.ACCESSIBILITY))
            assertEquals(Settings.ACTION_SETTINGS, shadowOf(activity).nextStartedActivity.action)
            assertFalse(activity.openFirstAvailable(Intent("it.timeapp.MISSING")))
            assertEquals(activity.getString(R.string.setup_unavailable), ShadowToast.getTextOfLatestToast())
        } finally {
            app.checkActivities(false)
            controller.pause().stop().destroy()
        }
    }
}
