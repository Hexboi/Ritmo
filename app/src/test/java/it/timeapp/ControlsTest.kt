package it.timeapp

import android.app.AppOpsManager
import android.content.DialogInterface
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config as RoboConfig
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowBuild
import java.io.File

internal val testedBatteryHints = mapOf(
    "Xiaomi" to R.string.setup_battery_xiaomi, "Redmi" to R.string.setup_battery_xiaomi,
    "POCO" to R.string.setup_battery_xiaomi, "Samsung" to R.string.setup_battery_samsung,
    "OnePlus" to R.string.setup_battery_oplus, "OPPO" to R.string.setup_battery_oplus,
    "realme" to R.string.setup_battery_oplus, "Huawei" to R.string.setup_battery_huawei,
    "Honor" to R.string.setup_battery_huawei, "Motorola" to R.string.setup_battery_hint,
    "Google" to R.string.setup_battery_hint, "vivo" to R.string.setup_battery_hint,
    "iQOO" to R.string.setup_battery_hint
)

@RunWith(RobolectricTestRunner::class)
@RoboConfig(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ControlsTest {
    private fun View.tree(): List<View> = if (this is ViewGroup)
        listOf(this) + (0 until childCount).flatMap { getChildAt(it).tree() } else listOf(this)

    private fun MainActivity.labels(id: Int) = window.decorView.tree().filterIsInstance<TextView>()
        .filter { it.text.toString() == getString(id) }

    private fun MainActivity.tap(id: Int) {
        val view = labels(id).firstOrNull()
            ?: window.decorView.tree().first { it.contentDescription == getString(id) }
        val row = generateSequence(view) { it.parent as? View }.first { it.isClickable }
        assertTrue(row.isEnabled && row.performClick())
    }

    private fun MainActivity.capture(name: String) {
        shadowOf(Looper.getMainLooper()).idle()
        val screen = window.decorView
        fun exact(size: Int) = View.MeasureSpec.makeMeasureSpec(dp(size), View.MeasureSpec.EXACTLY)
        screen.measure(exact(360), exact(800))
        screen.layout(0, 0, dp(360), dp(800))
        val body = screen.tree().filterIsInstance<ScrollView>().single().getChildAt(0)
        val bitmap = Bitmap.createBitmap(body.width, maxOf(body.height, screen.height), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(paletteColor(R.color.page))
        body.draw(canvas)
        val output = File("build/screens/controls-$name.png")
        output.parentFile?.mkdirs()
        output.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
    }

    private fun usage(mode: Int) {
        val app = RuntimeEnvironment.getApplication()
        val ops = shadowOf(checkNotNull(app.getSystemService(AppOpsManager::class.java)))
        ops.setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName, mode)
    }

    @Test fun androidRefreshesUsageAccessWithoutStartingAnImport() {
        ShadowBuild.setManufacturer("Google")
        usage(AppOpsManager.MODE_IGNORED)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        with(controller.get()) {
            tap(R.string.home_empty)
            assertTrue(labels(R.string.setup_disabled).single().isShown)
            assertTrue(labels(R.string.setup_denied).single().isShown)
            assertTrue(labels(R.string.setup_auto).isEmpty())
            assertTrue(labels(R.string.background_close).isEmpty())
            assertTrue(labels(R.string.background_xiaomi).isEmpty())
            capture("android")
            tap(R.string.setup_usage)
            assertNull(shadowOf(this).nextStartedActivity)
            val dialog = ShadowAlertDialog.getLatestAlertDialog()
            assertTrue(dialog.isShowing)
            dialog.getButton(DialogInterface.BUTTON_NEGATIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertNull(shadowOf(this).nextStartedActivity)
            tap(R.string.setup_usage)
            ShadowAlertDialog.getLatestAlertDialog().getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(Settings.ACTION_USAGE_ACCESS_SETTINGS, shadowOf(this).nextStartedActivity.action)
            controller.pause()
            usage(AppOpsManager.MODE_ALLOWED)
            controller.resume()
            assertTrue(labels(R.string.setup_granted).single().isShown)
            assertFalse(historyImport.waiting || historyImport.busy)
            assertFalse(Store.prefs(this).getBoolean("importAndroid", false))
            tap(R.string.setup_usage)
            assertEquals(Settings.ACTION_USAGE_ACCESS_SETTINGS, shadowOf(this).nextStartedActivity.action)
            controller.pause()
            usage(AppOpsManager.MODE_IGNORED)
            controller.resume()
            assertTrue(labels(R.string.setup_denied).single().isShown)
            assertTrue(labels(R.string.setup_optimized).single().isShown)
            tap(R.string.setup_battery)
            assertEquals(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, shadowOf(this).nextStartedActivity.action)
            controller.pause()
            shadowOf(checkNotNull(getSystemService(PowerManager::class.java)))
                .setIgnoringBatteryOptimizations(packageName, true)
            controller.resume()
            assertTrue(labels(R.string.setup_unrestricted).single().isShown)
            assertFalse(ShadowAlertDialog.getLatestAlertDialog()?.isShowing == true)
            tap(R.string.stats_back)
            assertTrue(labels(R.string.home_title).single().isShown)
        }
        controller.pause().stop().destroy()
    }

    @Test
    @RoboConfig(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 1.3f)
    fun batteryTipsAndShortcutsMatchThePhoneWithoutClaimingVendorExemptions() {
        // Keep Xiaomi packages installed even on other brands, so a wrong shortcut cannot hide behind fallback.
        installXiaomiPackages()
        ShadowBuild.setManufacturer("unknown")
        val app = RuntimeEnvironment.getApplication()
        for (language in supportedLanguages) {
            app.setLanguage(language)
            val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
            try {
                with(controller.get()) {
                    assertEquals(language, appLocale.language)
                    for ((brand, hint) in testedBatteryHints) {
                        val sample = "$brand/$language"
                        val xiaomi = hint == R.string.setup_battery_xiaomi
                        ShadowBuild.setBrand(brand)
                        openControls(ControlSetting.AUTOSTART.name)
                        val screen = window.decorView
                        fun exact(size: Int) = View.MeasureSpec.makeMeasureSpec(dp(size), View.MeasureSpec.EXACTLY)
                        screen.measure(exact(320), exact(640))
                        screen.layout(0, 0, dp(320), dp(640))
                        for (id in listOf(R.string.setup_title, R.string.setup_access, R.string.setup_battery,
                            R.string.setup_usage, hint)) {
                            val label = labels(id).single()
                            assertTrue("$sample ${label.text}", label.isShown && label.lineCount > 0 &&
                                label.layout.height + label.compoundPaddingTop + label.compoundPaddingBottom <= label.height &&
                                label.layout.getEllipsisCount(label.lineCount - 1) == 0)
                        }
                        for (id in listOf(R.string.setup_auto, R.string.setup_auto_hint,
                            R.string.background_close, R.string.background_xiaomi)) {
                            assertEquals(sample, xiaomi, labels(id).isNotEmpty())
                        }
                        assertEquals(sample, xiaomi, backgroundHint().isNotEmpty())
                        assertEquals(sample, !xiaomi, labels(R.string.setup_optimized).isNotEmpty())
                        if (language == "it" && brand in listOf("Samsung", "OnePlus", "Huawei")) capture(brand.lowercase())
                        tap(R.string.setup_battery)
                        val intent = shadowOf(this).nextStartedActivity
                        if (xiaomi) {
                            assertEquals(sample, "com.miui.powerkeeper", intent.component?.packageName)
                            assertEquals(sample, packageName, intent.getStringExtra("package_name"))
                        } else {
                            val expected = when (hint) {
                                R.string.setup_battery_huawei -> Settings.ACTION_APP_SEARCH_SETTINGS
                                R.string.setup_battery_hint -> Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS
                                else -> Intent.ACTION_POWER_USAGE_SUMMARY
                            }
                            assertEquals(sample, expected, intent.action)
                            assertNull(sample, intent.component)
                            assertNull(sample, intent.`package`)
                            assertFalse(sample, openControlSetting(ControlSetting.AUTOSTART))
                            assertNull(sample, shadowOf(this).nextStartedActivity)
                        }
                        controller.pause().resume()
                        val dialog = ShadowAlertDialog.getLatestAlertDialog()
                        assertEquals(sample, xiaomi, dialog?.isShowing == true)
                        if (xiaomi) {
                            assertEquals(sample, getString(R.string.setup_confirm_battery), shadowOf(dialog).title.toString())
                            dialog.dismiss()
                            tap(R.string.setup_auto)
                            assertEquals(sample, "com.miui.securitycenter", shadowOf(this).nextStartedActivity.`package`)
                            controller.pause().resume()
                            val auto = ShadowAlertDialog.getLatestAlertDialog()
                            assertEquals(sample, getString(R.string.setup_confirm_auto), shadowOf(auto).title.toString())
                            auto.dismiss()
                        }
                    }
                }
            } finally {
                controller.pause().stop().destroy()
            }
        }
    }

    @Test fun changingAndroidExemptionNeverConfirmsVendorSettings() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            with(controller.get()) {
                val power = shadowOf(checkNotNull(getSystemService(PowerManager::class.java)))
                ShadowBuild.setBrand("unknown")
                for ((manufacturer, hint) in testedBatteryHints) {
                    ShadowBuild.setManufacturer(manufacturer)
                    val xiaomi = hint == R.string.setup_battery_xiaomi
                    power.setIgnoringBatteryOptimizations(packageName, false)
                    openControls()
                    for (exempt in listOf(true, false)) {
                        controller.pause()
                        power.setIgnoringBatteryOptimizations(packageName, exempt)
                        controller.resume()
                        val sample = "$manufacturer/exempt=$exempt"
                        assertEquals(sample, !xiaomi && exempt, labels(R.string.setup_unrestricted).isNotEmpty())
                        assertEquals(sample, !xiaomi && !exempt, labels(R.string.setup_optimized).isNotEmpty())
                        assertEquals(sample, if (xiaomi) 2 else 0, labels(R.string.setup_check).size)
                        assertTrue(sample, labels(R.string.setup_reported_on).isEmpty())
                        assertTrue(sample, labels(R.string.setup_reported_off).isEmpty())
                        assertTrue(sample, labels(hint).single().isShown)
                        assertFalse(sample, ShadowAlertDialog.getLatestAlertDialog()?.isShowing == true)
                    }
                }
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun installXiaomiPackages() {
        for (pkg in listOf("com.miui.powerkeeper", "com.miui.securitycenter")) {
            shadowOf(RuntimeEnvironment.getApplication().packageManager).installPackage(PackageInfo().apply {
                packageName = pkg
                applicationInfo = ApplicationInfo().apply {
                    packageName = pkg
                    flags = ApplicationInfo.FLAG_SYSTEM
                }
            })
        }
    }

    @Test
    @RoboConfig(shadows = [ServiceInfoShadow::class])
    fun xiaomiHomeWarnsOnlyWhileBatteryRestrictionsNeedChecking() {
        ShadowBuild.setManufacturer("unknown")
        ShadowBuild.setBrand("Redmi")
        val app = RuntimeEnvironment.getApplication()
        Store.save(app, Config(mapOf("sample" to Rule(opens = 1))))
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val service = Robolectric.setupService(LimitService::class.java)
        try {
            with(controller.get()) {
                val power = shadowOf(checkNotNull(getSystemService(PowerManager::class.java)))
                fun status(warn: Boolean) {
                    assertTrue(labels(if (warn) R.string.home_check_battery else R.string.home_active).single().isShown)
                    assertTrue(labels(if (warn) R.string.home_xiaomi_limits else R.string.setup_banner).single().isShown)
                }
                power.setIgnoringBatteryOptimizations(packageName, false)
                LimitService::class.java.getDeclaredMethod("onServiceConnected").apply {
                    isAccessible = true
                }.invoke(service)
                assertTrue(labels(R.string.home_consent).single().isShown)
                Store.acceptAccess(app)
                LimitService.refresh()
                status(true)
                power.setIgnoringBatteryOptimizations(packageName, true)
                home()
                status(false)
                power.setIgnoringBatteryOptimizations(packageName, false)
                ShadowBuild.setBrand("Samsung")
                home()
                status(false)
                ShadowBuild.setBrand("POCO")
                home()
                status(true)
                openControls(ControlSetting.BATTERY.name)
                controller.pause().resume()
                ShadowAlertDialog.getLatestAlertDialog().getButton(DialogInterface.BUTTON_POSITIVE).performClick()
                shadowOf(Looper.getMainLooper()).idle()
                home()
                status(false)
            }
        } finally {
            controller.pause().stop().destroy()
            service.onDestroy()
        }
    }

    @Test fun xiaomiKeepsBatteryAndAutostartAnswersSeparateAcrossRecreation() {
        ShadowBuild.setManufacturer("Xiaomi")
        installXiaomiPackages()
        usage(AppOpsManager.MODE_IGNORED)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        fun answer(question: Int, button: Int) {
            controller.pause().resume()
            val dialog = ShadowAlertDialog.getLatestAlertDialog()
            assertTrue(dialog.isShowing)
            assertEquals(controller.get().getString(question), shadowOf(dialog).title.toString())
            assertTrue(dialog.getButton(button).performClick())
            shadowOf(Looper.getMainLooper()).idle()
        }
        with(controller.get()) {
            capture("home")
            tap(R.string.home_empty)
            assertTrue(labels(R.string.setup_access).single().isShown)
            assertTrue(labels(R.string.setup_usage).single().isShown)
            assertTrue(labels(R.string.background_xiaomi).single().isShown)
            assertEquals(2, labels(R.string.setup_check).size)
            capture("xiaomi")
            tap(R.string.setup_battery)
            assertEquals("com.miui.powerkeeper", shadowOf(this).nextStartedActivity.component?.packageName)
            assertFalse(ShadowAlertDialog.getLatestAlertDialog()?.isShowing == true)
            answer(R.string.setup_confirm_battery, DialogInterface.BUTTON_POSITIVE)
            assertEquals(1, labels(R.string.setup_reported_on).size)
            assertEquals(1, labels(R.string.setup_check).size)
            tap(R.string.setup_auto)
            assertEquals("com.miui.securitycenter", shadowOf(this).nextStartedActivity.`package`)
            answer(R.string.setup_confirm_auto, DialogInterface.BUTTON_NEGATIVE)
        }
        controller.recreate()
        with(controller.get()) {
            assertTrue(labels(R.string.setup_title).single().isShown)
            assertEquals(1, labels(R.string.setup_reported_on).size)
            assertEquals(1, labels(R.string.setup_reported_off).size)
            assertFalse(ShadowAlertDialog.getLatestAlertDialog()?.isShowing == true)
            capture("confirmed")
            tap(R.string.setup_auto)
            answer(R.string.setup_confirm_auto, DialogInterface.BUTTON_NEUTRAL)
            assertEquals(1, labels(R.string.setup_check).size)
            assertEquals(1, labels(R.string.setup_reported_on).size)
            assertTrue(labels(R.string.setup_reported_off).isEmpty())
            @Suppress("DEPRECATION")
            onBackPressed()
            assertTrue(labels(R.string.home_title).single().isShown)
            tap(R.string.home_empty)
            tap(R.string.background_close)
            assertTrue(isFinishing)
        }
        controller.pause().stop().destroy()
    }
}
