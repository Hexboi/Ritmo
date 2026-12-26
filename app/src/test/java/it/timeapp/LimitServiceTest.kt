package it.timeapp

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.UserManager
import android.provider.Settings
import android.telecom.InCallService
import android.telecom.TelecomManager
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config as RoboConfig
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowAccessibilityService
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowToast
import java.time.Duration
import java.time.LocalDate
import java.util.TimeZone

// Robolectric does not bind a real accessibility manager. Record the filters sent to it.
@Implements(AccessibilityService::class)
class ServiceInfoShadow : ShadowAccessibilityService() {
    var info = AccessibilityServiceInfo()
        private set
    var reads = 0
        private set
    var unavailable = false
    @Implementation protected fun getServiceInfo(): AccessibilityServiceInfo? {
        reads++
        return if (unavailable) null else info
    }
    @Implementation protected fun setServiceInfo(value: AccessibilityServiceInfo) { info = value }
}

@RunWith(RobolectricTestRunner::class)
@RoboConfig(sdk = [23, 28, 31, 33, 36], shadows = [ServiceInfoShadow::class])
@LooperMode(LooperMode.Mode.PAUSED)
class LimitServiceTest {
    private lateinit var service: LimitService
    private val main get() = shadowOf(Looper.getMainLooper())
    private val actions get() = shadowOf(service).globalActionsPerformed
    private val usage get() = Store.usage(service).getValue("test.social")
    private val prompt get() = requireNotNull(ShadowDialog.getLatestDialog()).also { assertTrue(it.isShowing) }

    private fun choose(id: Int) {
        fun View.buttons(): List<Button> = when (this) {
            is Button -> listOf(this)
            is ViewGroup -> (0 until childCount).flatMap { getChildAt(it).buttons() }
            else -> emptyList()
        }
        val dialog = prompt
        val text = dialog.context.getString(id)
        dialog.window!!.decorView.buttons().single { it.text == text }.performClick()
        main.idle()
        assertFalse(dialog.isShowing)
    }

    @Before fun connect() {
        service = Robolectric.setupService(LimitService::class.java)
        Store.save(service, Config(mapOf("test.social" to Rule(session = 1))))
        Store.acceptAccess(service)
        bind()
        main.idle()
        assertTrue(LimitService.connected)
    }

    private fun bind() {
        LimitService::class.java.getDeclaredMethod("onServiceConnected").apply {
            isAccessible = true
        }.invoke(service)
    }

    @After fun disconnect() {
        service.onDestroy()
        assertFalse(LimitService.connected)
    }

    @Suppress("DEPRECATION")
    private fun window(
        pkg: String, name: String = "MainActivity", fullScreen: Boolean = false, eventTime: Long? = null
    ) {
        val event = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
        event.packageName = pkg
        event.className = name
        event.isFullScreen = fullScreen
        if (eventTime != null) event.eventTime = eventTime
        service.onAccessibilityEvent(event)
        event.recycle()
    }

    @RoboConfig(sdk = [33, 36])
    @Test fun externalWindowsCannotStartOrInterruptPhoneLimits() {
        fun external(pkg: String) {
            @Suppress("DEPRECATION")
            val event = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
            event.packageName = pkg
            event.className = "MainActivity"
            // The system assigns the display before dispatch. Only the getter is public SDK.
            event.javaClass.getMethod("setDisplayId", Int::class.javaPrimitiveType).invoke(event, 2)
            service.onAccessibilityEvent(event)
        }
        external("test.social")
        assertTrue(Store.usage(service).isEmpty())
        window("test.social")
        main.idleFor(Duration.ofSeconds(25))
        external("other.app")
        main.idleFor(Duration.ofSeconds(36))
        assertTrue(prompt.isShowing)
        external("other.app")
        assertTrue(prompt.isShowing)
        assertEquals(1, usage.opens)
        assertEquals(60_000L, usage.millis)
    }

    @Test fun longSessionsSaveProgressWithoutCountingAnotherOpenOrMovingTheLimit() {
        Store.save(service, Config(mapOf("test.social" to Rule(daily = 3))))
        LimitService.refresh()
        window("test.social")
        main.idleFor(Duration.ofSeconds(125))
        assertEquals(120_000L, usage.millis)
        assertEquals(1, usage.opens)
        assertFalse(ShadowDialog.getLatestDialog()?.isShowing == true)
        main.idleFor(Duration.ofSeconds(56))
        assertTrue(prompt.isShowing)
        assertEquals(180_000L, usage.millis)
        main.idleFor(Duration.ofSeconds(70))
        assertEquals(180_000L, usage.millis)
        assertEquals(1, usage.opens)
    }

    @RoboConfig(minSdk = 23, maxSdk = 36)
    @Test fun firstReopenBlocksWhenConsentPrecedesBinding() =
        freshInstallWithOneOpening(bindFirst = false)

    @RoboConfig(minSdk = 23, maxSdk = 36)
    @Test fun firstReopenBlocksWhenBindingPrecedesConsent() =
        freshInstallWithOneOpening(bindFirst = true)

    private fun freshInstallWithOneOpening(bindFirst: Boolean) {
        service.onDestroy()
        service = Robolectric.setupService(LimitService::class.java)
        Store.prefs(service).edit().remove("accessAccepted").apply()
        registerHome()
        Store.save(service, Config(mapOf("test.social" to Rule(opens = 1, grace = 0))))
        if (bindFirst) {
            bind()
            assertFalse(LimitService.connected)
            assertEquals(0, service.serviceInfo.eventTypes)
            window("test.social")
        }
        Store.acceptAccess(service)
        if (bindFirst) LimitService.refresh() else bind()
        assertTrue(LimitService.connected)
        assertTrue(Store.usage(service).isEmpty())
        val idleFilter = if (Build.VERSION.SDK_INT >= 31) setOf("test.social", "test.home") else null
        assertEquals(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, service.serviceInfo.eventTypes)
        assertEquals(idleFilter, service.serviceInfo.packageNames?.toSet())

        window("test.social")
        main.idle()
        assertEquals(1, usage.opens)
        assertFalse(ShadowDialog.getLatestDialog()?.isShowing == true)
        assertNull(service.serviceInfo.packageNames)

        window("test.home", "Launcher")
        main.idle()
        assertEquals(idleFilter, service.serviceInfo.packageNames?.toSet())
        window("test.social")
        main.idle()
        assertTrue(prompt.isShowing)
        assertEquals(1, usage.opens)
        assertEquals(setOf("test.social"), Store.usage(service).keys)
    }

    @RoboConfig(sdk = [23, 36])
    @Suppress("DEPRECATION")
    @Test fun systemHomeDismissesPromptEvenWithoutALauncherWindow() {
        freshInstallWithOneOpening(bindFirst = false)
        val first = prompt
        val before = usage
        val app = requireNotNull(service.application)
        fun closeDialogs(reason: String?) {
            app.sendBroadcast(Intent(Intent.ACTION_CLOSE_SYSTEM_DIALOGS).apply {
                if (reason != null) putExtra("reason", reason)
            })
            main.idle()
        }

        closeDialogs("homekey")
        assertTrue(first.isShowing)
        shadowOf(app).grantPermissions(Manifest.permission.BIND_ACCESSIBILITY_SERVICE)
        closeDialogs("recentapps")
        assertTrue(first.isShowing)
        closeDialogs(null)
        assertTrue(first.isShowing)
        closeDialogs("homekey")
        assertFalse(first.isShowing)
        assertTrue(actions.isEmpty())
        window("test.social")
        main.idle()
        assertTrue(prompt !== first)
        assertEquals(before, usage)

        closeDialogs("homekey")
        // Deliver Home between the decision and the queued show callback.
        app.sendBroadcast(Intent(Intent.ACTION_CLOSE_SYSTEM_DIALOGS).putExtra("reason", "homekey"))
        window("test.social")
        main.idle()
        assertFalse(ShadowDialog.getLatestDialog()?.isShowing == true)
        assertEquals(before, usage)
        window("test.social")
        main.idle()
        assertTrue(prompt.isShowing)
        assertEquals(before, usage)
    }

    @Test fun initialSubscriptionWorksEvenWhenServiceInfoIsUnavailable() {
        service.onDestroy()
        service = Robolectric.setupService(LimitService::class.java)
        val shadow = shadowOf(service) as ServiceInfoShadow
        shadow.unavailable = true
        bind()
        assertTrue(LimitService.connected)
        assertEquals(0, shadow.reads)
        assertEquals(AccessibilityServiceInfo.FEEDBACK_GENERIC, shadow.info.feedbackType)
        assertEquals(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, shadow.info.eventTypes)
        if (Build.VERSION.SDK_INT >= 31) {
            assertEquals(listOf("test.social"), shadow.info.packageNames?.toList())
        }
    }

    @RoboConfig(sdk = [31, 33, 35, 36])
    @Test fun entryAndExitNeverReadServiceInfoSynchronously() {
        val shadow = shadowOf(service) as ServiceInfoShadow
        // Check recorded writes directly. Even one read would wait for a slow system service.
        shadow.unavailable = true
        shadow.info.notificationTimeout = 3_000L
        window("test.social")
        assertEquals(0, shadow.reads)
        assertNull(shadow.info.packageNames)
        assertEquals(0L, shadow.info.notificationTimeout)
        assertEquals(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, shadow.info.eventTypes)

        window("test.other")
        assertEquals(0, shadow.reads)
        assertEquals(listOf("test.social"), shadow.info.packageNames?.toList())
        assertEquals(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, shadow.info.eventTypes)
    }

    @RoboConfig(sdk = [31, 33, 35, 36])
    @Test fun clearsInheritedNotificationTimeoutOnEntryAndExit() {
        service.serviceInfo.notificationTimeout = 3_000L
        window("test.social")
        assertEquals(0L, service.serviceInfo.notificationTimeout)
        assertNull(service.serviceInfo.packageNames)

        service.serviceInfo.notificationTimeout = 3_000L
        window("test.other")
        assertEquals(0L, service.serviceInfo.notificationTimeout)
        assertEquals(listOf("test.social"), service.serviceInfo.packageNames?.toList())
    }

    @RoboConfig(sdk = [24, 31, 36])
    @Test fun clockSyncKeepsTheSameDailyBlockVisibleAfterBoot() {
        val before = startInDirectBoot()
        window("test.social")
        main.idle()
        val original = prompt
        for (action in listOf(Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED)) {
            service.sendBroadcast(Intent(action))
            main.idle()
            assertTrue(original.isShowing)
            assertEquals(before, usage)
        }
        choose(R.string.overlay_close)
    }

    @RoboConfig(sdk = [24, 31, 36])
    @Test fun clockSyncReleasesAnExpiredDailyBlockWhenTheLocalDayChanges() {
        val originalZone = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("GMT-12:00"))
            val before = startInDirectBoot()
            window("test.social")
            main.idle()
            val original = prompt
            service.sendBroadcast(Intent(Intent.ACTION_TIME_CHANGED))
            main.idle()
            assertTrue(original.isShowing)
            TimeZone.setDefault(TimeZone.getTimeZone("GMT+14:00"))
            service.sendBroadcast(Intent(Intent.ACTION_TIMEZONE_CHANGED))
            main.idle()
            assertFalse(original.isShowing)
            assertFalse(ShadowDialog.getLatestDialog()?.isShowing == true)
            assertTrue(usage.date > before.date)
            assertEquals(1, usage.opens)
            window("test.other")
            var archived: List<DailyUsage>? = null
            History.load(service, setOf("test.social")) { archived = it }
            awaitHistoryWorker()
            val oldDay = requireNotNull(archived).single { it.date.toEpochDay() == before.date }
            assertEquals(before.opens, oldDay.opens)
            assertEquals(before.millis, oldDay.millis)
        } finally {
            TimeZone.setDefault(originalZone)
        }
    }

    @RoboConfig(sdk = [24, 31, 36])
    @Test fun clockSyncKeepsThePauseDeadlineScheduled() {
        val app = requireNotNull(service.application)
        service.onDestroy()
        val before = Usage(LocalDate.now().toEpochDay(), opens = 1,
            pauseUntil = System.currentTimeMillis() + 30_000L)
        Store.save(app, Config(mapOf("test.social" to Rule(session = 1, pause = 1, grace = 0))))
        Store.saveUsage(app, mapOf("test.social" to before))
        service = Robolectric.setupService(LimitService::class.java)
        bind()
        window("test.social")
        main.idle()
        val original = prompt
        // Robolectric advances uptime independently of the wall clock used for pauses.
        main.idleFor(Duration.ofSeconds(2))
        val remaining = before.pauseUntil - System.currentTimeMillis()
        service.sendBroadcast(Intent(Intent.ACTION_TIME_CHANGED))
        main.idle()
        assertTrue(original.isShowing)
        assertEquals(1, usage.opens)
        // Ignore unrelated framework messages in the main queue. A check at the old
        // uptime would be two seconds early, and a lost timer would never reevaluate.
        main.idleFor(Duration.ofMillis(remaining - 1_000L))
        assertTrue(original.isShowing)
        main.idleFor(Duration.ofSeconds(2))
        assertFalse(original.isShowing)
    }

    private fun startInDirectBoot(
        consent: Boolean = true,
        unbindWhileLocked: Boolean = false,
        unlockSignal: String? = Intent.ACTION_USER_UNLOCKED,
        lockedSeconds: Long = 2,
        userPresentBeforeStorageReady: Boolean = false
    ): Usage {
        val app = requireNotNull(service.application)
        service.onDestroy()
        val users = shadowOf(requireNotNull(app.getSystemService(UserManager::class.java)))
        val before = Usage(LocalDate.now().toEpochDay(), opens = 1, millis = 42_000L)
        Store.save(app, Config(mapOf("test.social" to Rule(opens = 1, grace = 0))))
        Store.saveUsage(app, mapOf("test.social" to before))
        val limits = Store.prefs(app)
        val appearance = app.getSharedPreferences("appearance", 0)
        val rules = limits.getString("rules", null)
        val counters = limits.getString("usage", null)
        // Robolectric can expose cached preferences while locked. Fail any premature typed reads.
        limits.edit().putInt("accessAccepted", -1).putInt("rules", -1).putInt("usage", -1).apply()
        appearance.edit().putInt("language", -1).apply()
        users.setUserUnlocked(false)
        try {
            service = Robolectric.setupService(LimitService::class.java)
            bind()
            assertFalse(LimitService.connected)
            assertEquals(0, service.serviceInfo.eventTypes)
            LimitService.refresh()
            window("test.social")
            app.sendBroadcast(Intent(Intent.ACTION_SCREEN_ON))
            app.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
            app.sendBroadcast(Intent(Intent.ACTION_USER_UNLOCKED))
            main.idleFor(Duration.ofSeconds(lockedSeconds))
            assertFalse(LimitService.connected)
            assertEquals(0, service.serviceInfo.eventTypes)
            assertFalse(ShadowDialog.getLatestDialog()?.isShowing == true)
            assertTrue(actions.isEmpty())
            if (userPresentBeforeStorageReady) {
                app.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
                main.idle()
                assertFalse(LimitService.bound)
                assertEquals(0, service.serviceInfo.eventTypes)
            }
            if (unbindWhileLocked) service.onUnbind(Intent())
        } finally {
            users.setUserUnlocked(true)
            appearance.edit().remove("language").apply()
            limits.edit().putBoolean("accessAccepted", consent).putString("rules", rules)
                .putString("usage", counters).apply()
        }
        if (unlockSignal == null) {
            main.idleFor(Duration.ofMillis(600))
        } else repeat(2) {
            app.sendBroadcast(Intent(unlockSignal))
            main.idleFor(Duration.ofMillis(100))
        }
        assertEquals(before, usage)
        assertFalse(ShadowDialog.getLatestDialog()?.isShowing == true)
        return before
    }

    @RoboConfig(sdk = [24, 28, 33, 36])
    @Test fun exhaustedLimitDoesNotNeedADelayedWakeupAfterBoot() {
        val before = startInDirectBoot()
        main.idleFor(Duration.ofSeconds(93))
        window("test.social", "Calculator")
        assertFalse(ShadowDialog.getLatestDialog()?.isShowing == true)
        main.idle()
        assertTrue(prompt.isShowing)
        assertEquals(before, usage)
    }

    @RoboConfig(sdk = [35, 36])
    @Test fun threeSecondOldEntryStillBlocksWithoutChargingUsage() {
        val before = startInDirectBoot()
        val sent = SystemClock.uptimeMillis()
        main.idleFor(Duration.ofSeconds(3))
        window("test.social", eventTime = sent)
        main.idle()
        assertTrue(prompt.isShowing)
        assertTrue(actions.isEmpty())
        assertEquals(before, usage)
    }

    @RoboConfig(sdk = [35, 36])
    @Test fun olderAppWindowCannotRestoreABlockAfterHome() {
        val before = startInDirectBoot()
        val sent = SystemClock.uptimeMillis()
        window("test.social", eventTime = sent)
        main.idle()
        val first = prompt
        main.idleFor(Duration.ofMillis(200))
        window("test.home", "Launcher", eventTime = SystemClock.uptimeMillis())
        assertFalse(first.isShowing)
        main.idleFor(Duration.ofSeconds(3))
        window("test.social", "DetailsActivity", eventTime = sent + 100)
        main.idle()
        assertFalse(ShadowDialog.getLatestDialog()?.isShowing == true)
        assertTrue(actions.isEmpty())
        assertEquals(before, usage)
    }

    @RoboConfig(sdk = [35, 36])
    @Test fun homeReceivedWhileIdlePreventsChargingAnOlderOpening() {
        main.idleFor(Duration.ofSeconds(3))
        val home = SystemClock.uptimeMillis()
        window("test.home", "Launcher", eventTime = home)
        window("test.social", eventTime = home - 1)
        main.idle()
        assertTrue(Store.usage(service).isEmpty())
        assertTrue(actions.isEmpty())
    }

    @RoboConfig(sdk = [35, 36])
    @Test fun olderHomeCannotDismissANewerBlock() {
        val before = startInDirectBoot()
        val sent = SystemClock.uptimeMillis()
        window("test.social", eventTime = sent)
        main.idle()
        val current = prompt
        window("test.home", "Launcher", eventTime = sent - 1)
        main.idle()
        assertTrue(current.isShowing)
        assertTrue(actions.isEmpty())
        assertEquals(before, usage)
    }

    @RoboConfig(sdk = [35, 36])
    @Test fun windowsSentInTheSameMillisecondFollowDeliveryOrder() {
        val before = startInDirectBoot()
        val sent = SystemClock.uptimeMillis()
        window("test.home", "Launcher", eventTime = sent)
        window("test.social", eventTime = sent)
        main.idle()
        val current = prompt
        window("test.home", "Launcher", eventTime = sent)
        main.idle()
        assertFalse(current.isShowing)
        assertTrue(actions.isEmpty())
        assertEquals(before, usage)
    }

    @RoboConfig(sdk = [31, 35, 36])
    @Test fun queuedHomeCancelsBlockForThreeSecondOldEntry() {
        registerHome()
        val before = startInDirectBoot()
        val idleFilter = setOf("test.social", "test.home")
        // Android chooses which events to queue before the service sees the delayed entry.
        assertEquals(idleFilter, service.serviceInfo.packageNames?.toSet())
        val sent = SystemClock.uptimeMillis()
        main.idleFor(Duration.ofSeconds(3))
        // Home is already queued behind the incoming callback but ahead of its block.
        Handler(Looper.getMainLooper()).post { window("test.home", "Launcher", eventTime = sent + 500) }
        val previous = ShadowDialog.getLatestDialog()
        window("test.social", eventTime = sent)
        assertNull(service.serviceInfo.packageNames)
        main.idleFor(Duration.ofSeconds(4))
        assertEquals(previous, ShadowDialog.getLatestDialog())
        assertTrue(actions.isEmpty())
        assertEquals(idleFilter, service.serviceInfo.packageNames?.toSet())
        assertEquals(mapOf("test.social" to before), Store.usage(service))

        window("test.social", eventTime = SystemClock.uptimeMillis())
        main.idle()
        assertTrue(prompt.isShowing)
        assertEquals(mapOf("test.social" to before), Store.usage(service))
    }

    @RoboConfig(sdk = [31, 36])
    @Test fun androidResolverIsNotAddedToTheIdleFilter() {
        registerHome("android")
        startInDirectBoot()
        assertEquals("android", service.defaultHomePackage())
        assertEquals(listOf("test.social"), service.serviceInfo.packageNames?.toList())
    }

    @RoboConfig(sdk = [24, 28, 33, 36])
    @Test fun queuedExitOrPermissionTakesPriorityOverAnImmediateBlock() {
        val before = startInDirectBoot()
        window("test.social")
        window("test.other")
        main.idle()
        assertFalse(ShadowDialog.getLatestDialog()?.isShowing == true)
        window("test.social")
        window("com.android.permissioncontroller", "PermissionDialog")
        main.idle()
        assertFalse(ShadowDialog.getLatestDialog()?.isShowing == true)
        assertTrue(actions.isEmpty())
        window("test.social")
        main.idle()
        assertTrue(prompt.isShowing)
        assertEquals(before, usage)
    }

    @RoboConfig(minSdk = 24, maxSdk = 36)
    @Test fun firstWindowAfterUnlockHonorsTheExhaustedDailyLimit() =
        assertLimitAfterUnlock(Intent.ACTION_USER_UNLOCKED)

    @RoboConfig(sdk = [24, 28, 33, 36])
    @Test fun userPresentRecoversWhenTheStorageBroadcastIsMissing() =
        assertLimitAfterUnlock(Intent.ACTION_USER_PRESENT)

    @RoboConfig(sdk = [24, 28, 33, 36])
    @Test fun screenOnRecoversWhenTheStorageBroadcastIsMissing() =
        assertLimitAfterUnlock(Intent.ACTION_SCREEN_ON)

    @RoboConfig(minSdk = 24, maxSdk = 36)
    @Test fun delayedBroadcastDoesNotLoseFirstWindowWhenStorageIsReady() =
        assertLimitAfterUnlock(null)

    @RoboConfig(sdk = [24, 28, 33, 36])
    @Test fun lateStorageSignalDoesNotResetAnActiveBlock() {
        val before = startInDirectBoot(unlockSignal = null)
        window("test.social")
        main.idleFor(Duration.ofSeconds(1))
        val current = prompt
        service.application.sendBroadcast(Intent(Intent.ACTION_USER_UNLOCKED))
        main.idleFor(Duration.ofSeconds(2))
        assertTrue(current.isShowing)
        assertEquals(before, usage)
    }

    @RoboConfig(sdk = [24, 31, 36])
    @Test fun lateUserPresentRestartsStorageChecksBeforeTheFirstWindow() {
        val before = startInDirectBoot(
            unlockSignal = null, lockedSeconds = 35, userPresentBeforeStorageReady = true
        )
        assertTrue(LimitService.connected)
        window("test.social")
        main.idle()
        assertTrue(prompt.isShowing)
        assertEquals(before, usage)
    }

    @RoboConfig(sdk = [24, 28, 33, 36])
    @Test fun prolongedLockStopsRetriesButStillRespondsToUnlock() {
        val before = startInDirectBoot(unlockSignal = null, lockedSeconds = 35)
        assertFalse(LimitService.bound)
        assertEquals(0, service.serviceInfo.eventTypes)
        service.application.sendBroadcast(Intent(Intent.ACTION_USER_UNLOCKED))
        main.idle()
        assertTrue(LimitService.connected)
        assertEquals(before, usage)
    }

    @RoboConfig(sdk = [24, 28, 33, 36])
    @Test fun storageRetryCannotReplaceConsentOrReviveUnboundService() {
        startInDirectBoot(consent = false, unlockSignal = null)
        assertTrue(LimitService.bound)
        assertFalse(LimitService.connected)
        assertEquals(0, service.serviceInfo.eventTypes)
        startInDirectBoot(unbindWhileLocked = true, unlockSignal = null)
        assertFalse(LimitService.bound)
        assertEquals(0, service.serviceInfo.eventTypes)
    }

    private fun assertLimitAfterUnlock(signal: String?) {
        val before = startInDirectBoot(unlockSignal = signal)
        assertTrue(LimitService.connected)
        assertEquals(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, service.serviceInfo.eventTypes)
        window("test.social")
        main.idleFor(Duration.ofSeconds(1))
        choose(R.string.overlay_close)
        assertEquals(listOf(AccessibilityService.GLOBAL_ACTION_HOME), actions)
        assertEquals(before, usage)
    }

    @RoboConfig(sdk = [24, 28, 33, 36])
    @Test fun unlockCannotReplaceConsent() {
        val before = startInDirectBoot(consent = false)
        assertFalse(LimitService.connected)
        assertEquals(0, service.serviceInfo.eventTypes)
        window("test.social")
        main.idleFor(Duration.ofSeconds(1))
        assertEquals(before, usage)
        assertFalse(ShadowDialog.getLatestDialog()?.isShowing == true)
        assertTrue(actions.isEmpty())
    }

    @RoboConfig(sdk = [24, 28, 33, 36])
    @Test fun disconnectBeforeFirstUnlockDoesNotReactivateTheOldService() {
        val before = startInDirectBoot(unbindWhileLocked = true)
        assertFalse(LimitService.bound)
        assertFalse(LimitService.connected)
        assertEquals(0, service.serviceInfo.eventTypes)
        window("test.social")
        main.idleFor(Duration.ofSeconds(1))
        assertEquals(before, usage)
        assertFalse(ShadowDialog.getLatestDialog()?.isShowing == true)
        assertTrue(actions.isEmpty())
    }

    @Test fun directBindingIgnoresWindowsAndKeepsGroupUsageUntilExplicitAcceptance() {
        service.onDestroy()
        service = Robolectric.setupService(LimitService::class.java)
        Store.prefs(service).edit().remove("accessAccepted").apply()
        val group = Group("Social", 10, setOf("test.social", "test.other"))
        Store.save(service, Config(groups = listOf(group)))
        val before = Usage(LocalDate.now().toEpochDay(), opens = 2, millis = 6_000)
        Store.saveUsage(service, mapOf("test.social" to before))
        bind()
        assertTrue(LimitService.bound)
        assertFalse(LimitService.connected)
        assertEquals(0, service.serviceInfo.eventTypes)
        window("test.social")
        main.idleFor(Duration.ofSeconds(5))
        LimitService.controlsOpened()
        LimitService.refresh()
        assertEquals(before, usage)
        assertEquals(Duration.ZERO, main.nextScheduledTaskTime)
        var notified = false
        val listener = { notified = LimitService.connected }
        LimitService.connectionListeners.add(listener)
        try {
            Store.acceptAccess(service)
            LimitService.refresh()
            assertTrue(notified)
            assertEquals(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, service.serviceInfo.eventTypes)
            window("test.social")
            assertEquals(3, usage.opens)
            assertEquals(before.millis, usage.millis)
        } finally {
            LimitService.connectionListeners.remove(listener)
        }
    }

    @Test fun inCallUiInSeparatePackageCannotBeLimited() {
        val pkg = "vendor.calls"
        val pm = shadowOf(service.packageManager)
        val component = ComponentName(pkg, "$pkg.CallService")
        val info = pm.addServiceIfNotPresent(component)
        info.permission = Manifest.permission.BIND_INCALL_SERVICE
        pm.addIntentFilterForService(component, IntentFilter(InCallService.SERVICE_INTERFACE))
        assertFalse(pkg in protectedApps(service))
        info.metaData = Bundle().apply { putBoolean(TelecomManager.METADATA_IN_CALL_SERVICE_UI, true) }
        assertTrue(pkg in protectedApps(service))
        Store.save(service, Config(mapOf(pkg to Rule(session = 1))))
        LimitService.refresh()
        assertEquals(0, service.serviceInfo.eventTypes)
        window(pkg)
        assertFalse(pkg in Store.usage(service))
    }

    @Test fun changingDialerStopsMonitoringWithoutDiscardingTheGroupCounter() {
        val pkg = "test.social"
        val telecom = shadowOf(requireNotNull(service.getSystemService(TelecomManager::class.java)))
        Store.save(service, Config(groups = listOf(Group("Social", 10, setOf(pkg, "test.second")))))
        LimitService.refresh()
        window(pkg)
        main.idleFor(Duration.ofSeconds(4))
        telecom.setDefaultDialerPackage(pkg)
        if (Build.VERSION.SDK_INT >= 29) telecom.setSystemDialerPackage("vendor.emergency")
        service.sendBroadcast(Intent(TelecomManager.ACTION_DEFAULT_DIALER_CHANGED))
        main.idle()
        assertTrue(pkg in protectedApps(service))
        if (Build.VERSION.SDK_INT >= 29) assertTrue("vendor.emergency" in protectedApps(service))
        window(pkg)
        main.idleFor(Duration.ofSeconds(8))
        window("test.other")
        assertEquals(4_000L, usage.millis)
        assertEquals(1, usage.opens)
    }

    @Test fun focusOnlyTimerBlocksWithoutCreatingUsageAndAutoReleases() {
        val group = Group("Quiet", Rule(enabled = false), setOf("test.video", "com.android.settings"))
        val timer = Store.startTimer(service, FocusTarget(group.id), 1)
        Store.save(service, Config(groups = listOf(group), focus = Focus(timer)))
        LimitService.refresh()
        window("com.android.settings")
        main.idle()
        assertFalse(ShadowDialog.getLatestDialog()?.isShowing == true)
        window("test.video")
        main.idle()
        val first = prompt
        choose(R.string.overlay_emergency)
        assertFalse(first.isShowing)
        window("home.test")
        window("test.video")
        main.idle()
        val second = prompt
        main.idleFor(Duration.ofSeconds(61))
        assertFalse(second.isShowing)
        assertTrue(Store.usage(service).isEmpty())
        assertNull(Store.config(service).focus.timer)
        assertEquals(0, service.serviceInfo.eventTypes)
    }

    @Test fun focusCanBeStoppedWhileTheOverlayIsVisibleAndRestoresOrdinaryLimits() {
        val group = Group("Test", Rule(enabled = false), setOf("test.social"))
        val focus = Focus(plan = FocusPlan(FocusTarget(group.id),
            listOf(Schedule(false, slots = listOf(Slot(0, DAY_MINUTES))))))
        val config = Config(mapOf("test.social" to Rule(opens = 1, grace = 0)), listOf(group), focus)
        Store.save(service, config)
        LimitService.refresh()
        window("test.social")
        main.idle()
        val block = prompt
        assertTrue(Store.usage(service).isEmpty())
        Store.save(service, config.copy(focus = Focus()))
        LimitService.refresh()
        main.idle()
        assertFalse(block.isShowing)
        assertEquals(1, usage.opens)
        window("home.test")
        window("test.social")
        main.idle()
        assertTrue(prompt.isShowing)
    }

    @Test fun lateUserPresentStartsOnlyTheStillVisibleAppAtUnlock() {
        val keyguard = shadowOf(requireNotNull(service.getSystemService(KeyguardManager::class.java)))
        keyguard.setKeyguardLocked(true)
        window("test.social")
        main.idleFor(Duration.ofSeconds(2))
        assertTrue(Store.usage(service).isEmpty())
        keyguard.setKeyguardLocked(false)
        service.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        main.idleFor(Duration.ofSeconds(4))
        window("test.other")
        assertEquals(4_000L, usage.millis)
        assertEquals(1, usage.opens)
    }

    @RoboConfig(sdk = [24, 28, 33, 36])
    @Test fun startupKeyguardFlagDoesNotShortenTheWaitOnAPhoneWithoutCredentials() {
        val keyguard = shadowOf(requireNotNull(service.getSystemService(KeyguardManager::class.java)))
        keyguard.setKeyguardLocked(true)
        keyguard.setIsKeyguardSecure(true)
        keyguard.setIsDeviceSecure(false)
        val before = startInDirectBoot()
        window("test.social")
        main.idleFor(Duration.ofSeconds(14))
        assertEquals(before, usage)
        assertFalse(ShadowDialog.getLatestDialog()?.isShowing == true)
        keyguard.setKeyguardLocked(false)
        main.idleFor(Duration.ofMillis(1200))
        assertTrue(prompt.isShowing)
        assertEquals(before, usage)
    }

    @RoboConfig(sdk = [24, 28, 33, 36])
    @Test fun credentialProtectedDeviceStillDiscardsAStaleWindow() {
        val keyguard = shadowOf(requireNotNull(service.getSystemService(KeyguardManager::class.java)))
        keyguard.setKeyguardLocked(true)
        keyguard.setIsKeyguardSecure(true)
        keyguard.setIsDeviceSecure(true)
        val before = startInDirectBoot()
        window("test.social")
        main.idleFor(Duration.ofSeconds(7))
        keyguard.setKeyguardLocked(false)
        service.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        main.idleFor(Duration.ofSeconds(1))
        assertFalse(ShadowDialog.getLatestDialog()?.isShowing == true)
        assertEquals(before, usage)
    }

    private fun registerHome(pkg: String = "test.home") {
        val launcher = ComponentName(pkg, "$pkg.Launcher")
        val pm = shadowOf(service.packageManager)
        pm.addActivityIfNotPresent(launcher)
        pm.addIntentFilterForActivity(launcher, IntentFilter(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            addCategory(Intent.CATEGORY_DEFAULT)
        })
    }

    @RoboConfig(sdk = [36])
    @Test fun launcherTaskbarKeepsTheSameBlockUntilAnActualExit() {
        registerHome()
        val before = startInDirectBoot()
        window("test.social")
        main.idle()
        val visible = prompt
        service.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        main.idle()
        window("test.home", "android.widget.FrameLayout")
        main.idle()
        assertTrue("A taskbar event must not uncover the app", visible.isShowing)
        window("test.social")
        main.idle()
        assertTrue(visible === prompt)
        assertEquals(before, usage)
        window("test.home", "test.home.Launcher")
        main.idle()
        assertFalse(visible.isShowing)
        assertTrue(actions.isEmpty())
    }

    @RoboConfig(sdk = [36])
    @Test fun partialLauncherCannotCancelAQueuedBlockButFullHomeAndOtherAppsCan() {
        registerHome()
        val before = startInDirectBoot()
        for (exit in listOf("test.home", "test.other")) {
            window("test.social")
            window("test.home", "android.widget.FrameLayout")
            main.idle()
            val block = prompt
            window(exit, "android.widget.FrameLayout", fullScreen = exit == "test.home")
            main.idle()
            assertFalse(block.isShowing)
        }
        assertEquals(before, usage)
    }

    @RoboConfig(sdk = [24, 28, 33, 36])
    @Test fun startupPartialHomeFrameDoesNotDiscardTheFirstApp() {
        registerHome()
        val before = startInDirectBoot()
        val keyguard = shadowOf(requireNotNull(service.getSystemService(KeyguardManager::class.java)))
        keyguard.setKeyguardLocked(true)
        window("test.social")
        main.idleFor(Duration.ofSeconds(3))
        window("test.home", "android.widget.FrameLayout")
        main.idleFor(Duration.ofSeconds(7))
        assertEquals(before, usage)
        assertFalse(ShadowDialog.getLatestDialog()?.isShowing == true)
        keyguard.setKeyguardLocked(false)
        main.idleFor(Duration.ofMillis(1200))
        assertTrue(prompt.isShowing)
        assertEquals(before, usage)
    }

    @RoboConfig(sdk = [24, 28, 33, 36])
    @Test fun startupRealHomeOrAnotherAppStillCancelsTheBlock() {
        registerHome()
        for (exit in listOf("launcher", "full", "unrelated", "unlocked")) {
            val before = startInDirectBoot()
            val keyguard = shadowOf(requireNotNull(service.getSystemService(KeyguardManager::class.java)))
            keyguard.setKeyguardLocked(true)
            window("test.social")
            window("test.home", "android.widget.FrameLayout")
            when (exit) {
                "launcher" -> window("test.home", "test.home.Launcher")
                "full" -> window("test.home", "android.widget.FrameLayout", fullScreen = true)
                "unrelated" -> window("test.other", "android.widget.FrameLayout")
                "unlocked" -> {
                    keyguard.setKeyguardLocked(false)
                    window("test.home", "android.widget.FrameLayout")
                }
            }
            keyguard.setKeyguardLocked(false)
            main.idleFor(Duration.ofSeconds(2))
            assertFalse(ShadowDialog.getLatestDialog()?.isShowing == true)
            assertEquals(before, usage)
        }
    }

    @RoboConfig(sdk = [24, 28, 33, 36])
    @Test fun startupLateBindWhileLockedRetainsTheFirstWindow() {
        service.onDestroy()
        service = Robolectric.setupService(LimitService::class.java)
        val keyguard = shadowOf(requireNotNull(service.getSystemService(KeyguardManager::class.java)))
        keyguard.setKeyguardLocked(true)
        keyguard.setIsKeyguardSecure(true)
        keyguard.setIsDeviceSecure(false)
        bind()
        window("test.social")
        main.idleFor(Duration.ofSeconds(10))
        assertTrue(Store.usage(service).isEmpty())
        keyguard.setKeyguardLocked(false)
        main.idleFor(Duration.ofMillis(1200))
        assertEquals(1, usage.opens)
        assertEquals(0L, usage.millis)
    }

    @RoboConfig(sdk = [24, 28, 33, 36])
    @Test fun startupGraceIsNotRenewedOnAnOrdinaryServiceRebind() {
        service.onDestroy()
        main.idleFor(Duration.ofMinutes(3))
        service = Robolectric.setupService(LimitService::class.java)
        val keyguard = shadowOf(requireNotNull(service.getSystemService(KeyguardManager::class.java)))
        keyguard.setKeyguardLocked(true)
        bind()
        window("test.social")
        main.idleFor(Duration.ofSeconds(7))
        keyguard.setKeyguardLocked(false)
        service.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        main.idleFor(Duration.ofSeconds(1))
        assertTrue(Store.usage(service).isEmpty())
    }

    @RoboConfig(sdk = [24, 28, 33, 36])
    @Test fun slowFirstDismissalHonorsTheLimitWithoutExtendingOrdinaryUnlocks() {
        val before = startInDirectBoot(unlockSignal = null)
        val keyguard = shadowOf(requireNotNull(service.getSystemService(KeyguardManager::class.java)))
        keyguard.setKeyguardLocked(true)
        window("test.social")
        main.idleFor(Duration.ofSeconds(2))
        window("android", "AlertDialog")
        window("test.social")
        main.idleFor(Duration.ofSeconds(42))
        assertEquals(before, usage)
        assertFalse(ShadowDialog.getLatestDialog()?.isShowing == true)
        keyguard.setKeyguardLocked(false)
        main.idleFor(Duration.ofMillis(1200))
        choose(R.string.overlay_close)
        assertEquals(before, usage)

        keyguard.setKeyguardLocked(true)
        window("test.social")
        main.idleFor(Duration.ofSeconds(6))
        keyguard.setKeyguardLocked(false)
        service.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        main.idleFor(Duration.ofSeconds(1))
        assertFalse(ShadowDialog.getLatestDialog()?.isShowing == true)
        assertEquals(before, usage)
    }

    @RoboConfig(sdk = [24, 28, 33, 36])
    @Test fun bootWindowExpiresAndIsCancelledByExitOrScreenOff() {
        for (cancel in listOf("exit", "off", "timeout")) {
            val before = startInDirectBoot()
            val keyguard = shadowOf(requireNotNull(service.getSystemService(KeyguardManager::class.java)))
            keyguard.setKeyguardLocked(true)
            window("test.social")
            main.idleFor(Duration.ofSeconds(8))
            when (cancel) {
                "exit" -> window("test.other")
                "off" -> service.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
                else -> main.idleFor(Duration.ofSeconds(54))
            }
            main.idle()
            keyguard.setKeyguardLocked(false)
            service.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
            main.idleFor(Duration.ofSeconds(2))
            assertEquals(before, usage)
            assertFalse(ShadowDialog.getLatestDialog()?.isShowing == true)
            assertTrue(actions.isEmpty())
        }
    }

    @Test fun recentWindowDuringOrdinaryUnlockRestartsTheShortWait() {
        val keyguard = shadowOf(requireNotNull(service.getSystemService(KeyguardManager::class.java)))
        keyguard.setKeyguardLocked(true)
        window("test.social")
        main.idleFor(Duration.ofSeconds(4))
        window("test.social")
        main.idleFor(Duration.ofMillis(1500))
        keyguard.setKeyguardLocked(false)
        service.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        main.idleFor(Duration.ofSeconds(1))
        assertEquals(1, usage.opens)
    }

    @Test fun staleWindowCannotTriggerABlockAfterSlowUnlock() {
        val keyguard = shadowOf(requireNotNull(service.getSystemService(KeyguardManager::class.java)))
        keyguard.setKeyguardLocked(true)
        window("test.social")
        main.idleFor(Duration.ofSeconds(6))
        keyguard.setKeyguardLocked(false)
        service.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        main.idleFor(Duration.ofSeconds(2))
        assertTrue(Store.usage(service).isEmpty())
        assertEquals(Duration.ZERO, main.nextScheduledTaskTime)
    }

    @Test fun delayedKeyguardDismissalWithoutBroadcastStillHonorsFirstWindow() {
        val keyguard = shadowOf(requireNotNull(service.getSystemService(KeyguardManager::class.java)))
        Store.save(service, Config(mapOf("test.social" to Rule(opens = 1, grace = 0))))
        LimitService.refresh()
        window("test.social")
        window("test.other")
        keyguard.setKeyguardLocked(true)
        window("test.social")
        main.idleFor(Duration.ofMillis(2400))
        assertFalse(ShadowDialog.getLatestDialog()?.isShowing == true)
        keyguard.setKeyguardLocked(false)
        main.idleFor(Duration.ofMillis(800))
        assertTrue(prompt.isShowing)
        assertEquals(1, usage.opens)
        assertEquals(0L, usage.millis)
    }

    @Test fun timeSyncDuringUnlockKeepsThePendingWindowUntilScreenOff() {
        val keyguard = shadowOf(requireNotNull(service.getSystemService(KeyguardManager::class.java)))
        keyguard.setKeyguardLocked(true)
        window("test.social")
        service.sendBroadcast(Intent(Intent.ACTION_TIME_CHANGED))
        service.sendBroadcast(Intent(Intent.ACTION_TIMEZONE_CHANGED))
        main.idleFor(Duration.ofMillis(1200))
        assertTrue(Store.usage(service).isEmpty())
        keyguard.setKeyguardLocked(false)
        main.idleFor(Duration.ofMillis(1800))
        service.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        main.idle()
        assertEquals(1, usage.opens)
        assertEquals(1000L, usage.millis)

        keyguard.setKeyguardLocked(true)
        window("test.social")
        service.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        main.idle()
        keyguard.setKeyguardLocked(false)
        main.idleFor(Duration.ofSeconds(6))
        assertEquals(1, usage.opens)
        assertEquals(Duration.ZERO, main.nextScheduledTaskTime)
    }

    @Test fun exitBeforeDelayedUnlockCancelsThePendingWindow() {
        val keyguard = shadowOf(requireNotNull(service.getSystemService(KeyguardManager::class.java)))
        keyguard.setKeyguardLocked(true)
        window("test.social")
        main.idleFor(Duration.ofMillis(1500))
        window("test.other")
        keyguard.setKeyguardLocked(false)
        main.idleFor(Duration.ofSeconds(6))
        assertTrue(Store.usage(service).isEmpty())
        assertFalse(ShadowDialog.getLatestDialog()?.isShowing == true)
        assertEquals(Duration.ZERO, main.nextScheduledTaskTime)
    }

    @Test fun unlockWithoutBroadcastNeverChargesLockedTime() {
        val keyguard = shadowOf(requireNotNull(service.getSystemService(KeyguardManager::class.java)))
        keyguard.setKeyguardLocked(true)
        window("test.social")
        main.idleFor(Duration.ofSeconds(2))
        assertTrue(Store.usage(service).isEmpty())
        window("test.social")
        main.idleFor(Duration.ofMillis(500))
        keyguard.setKeyguardLocked(false)
        main.idleFor(Duration.ofMillis(2500))
        window("test.other")
        assertEquals(2_000L, usage.millis)
        assertEquals(1, usage.opens)
        assertEquals(Duration.ZERO, main.nextScheduledTaskTime)
    }

    @Test fun legacyPermissionPromptAndRoleChangePreserveThePendingBlock() {
        window("test.social")
        main.idleFor(Duration.ofSeconds(61))
        val original = prompt
        window("com.android.packageinstaller", "com.android.packageinstaller.permission.ui.GrantPermissionsActivity")
        assertFalse(original.isShowing)
        service.sendBroadcast(Intent(Intent.ACTION_INPUT_METHOD_CHANGED))
        main.idle()
        window("test.social")
        choose(R.string.overlay_close)
        assertEquals(60_000L, usage.millis)
        assertEquals(1, usage.opens)
    }

    @Test fun clockAndTimeZoneChangesDoNotStartANewSessionBehindAnUntimedPrompt() {
        window("test.social")
        main.idleFor(Duration.ofMinutes(1))
        service.sendBroadcast(Intent(Intent.ACTION_TIME_CHANGED))
        main.idleFor(Duration.ofSeconds(1))
        val original = prompt
        service.sendBroadcast(Intent(Intent.ACTION_TIMEZONE_CHANGED))
        main.idleFor(Duration.ofSeconds(1))
        assertTrue(original.isShowing)
        assertEquals(1, usage.opens)
        assertEquals(60_000L, usage.millis)
        choose(R.string.overlay_close)
    }

    @Test fun keyboardSettingsEndTheSessionEvenWhenTheKeyboardIsActive() {
        val keyboard = "vendor.keyboard"
        Settings.Secure.putString(service.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD,
            "$keyboard/.InputService")
        service.sendBroadcast(Intent(Intent.ACTION_INPUT_METHOD_CHANGED))
        main.idle()
        window("test.social")
        main.idleFor(Duration.ofSeconds(2))
        window(keyboard, "android.inputmethodservice.SoftInputWindow")
        main.idleFor(Duration.ofSeconds(3))
        window(keyboard, "vendor.keyboard.SettingsActivity")
        main.idleFor(Duration.ofSeconds(65))
        assertEquals(5_000L, usage.millis)
        assertEquals(1, usage.opens)
        assertFalse(ShadowDialog.getLatestDialog()?.isShowing == true)
    }

    @Test fun permissionRequestsKeepTheSessionButThePermissionManagerEndsIt() {
        window("test.social")
        main.idleFor(Duration.ofSeconds(2))
        window("com.android.permissioncontroller", "com.android.permissioncontroller.permission.ui.GrantPermissionsActivity")
        main.idleFor(Duration.ofSeconds(3))
        window("com.android.permissioncontroller", "PermissionRationaleActivity")
        main.idleFor(Duration.ofSeconds(2))
        window("test.social")
        main.idleFor(Duration.ofSeconds(3))
        window("com.google.android.permissioncontroller", "ManagePermissionsActivity")
        main.idleFor(Duration.ofSeconds(65))
        assertEquals(10_000L, usage.millis)
        assertEquals(1, usage.opens)
        assertFalse(ShadowDialog.getLatestDialog()?.isShowing == true)
    }

    @Test fun listensForExitsOnlyDuringUseAndDoesNotPoll() {
        val idleFilter = if (Build.VERSION.SDK_INT >= 31) listOf("test.social") else null
        assertEquals(idleFilter, service.serviceInfo.packageNames?.toList())
        assertEquals(Duration.ZERO, main.nextScheduledTaskTime)
        window("test.social")
        main.idle()
        assertNull(service.serviceInfo.packageNames)
        assertEquals(60_000L, main.nextScheduledTaskTime.toMillis() - SystemClock.uptimeMillis())
        window("test.other")
        main.idle()
        assertEquals(idleFilter, service.serviceInfo.packageNames?.toList())
        assertEquals(Duration.ZERO, main.nextScheduledTaskTime)
        Store.save(service, Config())
        LimitService.refresh()
        assertEquals(0, service.serviceInfo.eventTypes)
    }

    @Test fun newDefaultKeyboardStaysProtectedAndDoesNotInterruptTheSession() {
        val keyboard = "test.keyboard"
        val rules = Store.config(service).rules + (keyboard to Rule(session = 1))
        Store.save(service, Config(rules))
        LimitService.refresh()
        Settings.Secure.putString(service.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD,
            "$keyboard/.InputService")
        service.sendBroadcast(Intent(Intent.ACTION_INPUT_METHOD_CHANGED))
        main.idle()
        assertTrue(keyboard in protectedApps(service))
        if (Build.VERSION.SDK_INT >= 31) {
            assertEquals(listOf("test.social"), service.serviceInfo.packageNames?.toList())
        }
        window("test.social")
        main.idleFor(Duration.ofSeconds(2))
        window(keyboard, "InputService")
        main.idleFor(Duration.ofSeconds(3))
        window("test.other")
        assertEquals(5_000L, usage.millis)
        assertFalse(keyboard in Store.usage(service))
    }

    @Test fun duplicateAndSystemWindowsKeepOneSessionAndExitCancelsDeadline() {
        window("test.social")
        main.idleFor(Duration.ofSeconds(5))
        window("test.social", "DetailsActivity")
        window("com.android.systemui", "StatusBar")
        main.idleFor(Duration.ofSeconds(2))
        window("com.android.permissioncontroller", "PermissionDialog")
        main.idleFor(Duration.ofSeconds(3))
        window("test.social")
        main.idleFor(Duration.ofSeconds(7))
        window("test.other")
        main.idleFor(Duration.ofMinutes(2))
        assertEquals(1, usage.opens)
        assertEquals(17_000L, usage.millis)
        assertTrue(actions.isEmpty())
    }

    @Test fun exitAfterDeadlineCancelsPendingOverlay() {
        window("test.social")
        main.idleFor(Duration.ofMinutes(1))
        assertEquals(60_000L, usage.millis)
        window("test.other")
        main.idleFor(Duration.ofSeconds(1))
        assertTrue(actions.isEmpty())
        assertEquals(0, ShadowToast.shownToastCount())
        assertFalse(ShadowDialog.getLatestDialog()?.isShowing == true)
    }

    @Test fun deadlineShowsOverlayUntilUserChoosesHome() {
        window("test.social")
        main.idleFor(Duration.ofSeconds(61))
        val initial = prompt
        window(service.packageName, "android.app.Dialog")
        window("test.social")
        main.idleFor(Duration.ofSeconds(3))
        assertTrue(initial.isShowing)
        assertTrue(actions.isEmpty())
        choose(R.string.overlay_close)
        assertEquals(listOf(AccessibilityService.GLOBAL_ACTION_HOME), actions)
        assertEquals(0, ShadowToast.shownToastCount())
        assertEquals(60_000L, usage.millis)
    }

    @Test fun closedScheduleBlocksInstagramOnFirstAndSecondLaunchWithoutChargingUsage() {
        val pkg = "com.instagram.android"
        val blocked = Schedule(allow = false, slots = listOf(Slot(0, DAY_MINUTES)))
        val rules = Store.config(service).rules + (pkg to Rule(schedules = listOf(blocked)))
        Store.save(service, Config(rules))
        LimitService.refresh()

        repeat(2) { attempt ->
            window(pkg)
            main.idleFor(Duration.ofMillis(59))
            assertEquals(attempt, actions.size)
            main.idleFor(Duration.ofMillis(2))
            assertEquals(attempt, actions.size)
            choose(R.string.overlay_close)
            assertEquals(List(attempt + 1) { AccessibilityService.GLOBAL_ACTION_HOME }, actions)
            window("com.miui.home", "Launcher")
            val counters = Store.usage(service).getValue(pkg)
            assertEquals(0, counters.opens)
            assertEquals(0L, counters.millis)
            assertEquals(0L, counters.sessionMs)
        }
        main.idleFor(Duration.ofSeconds(1))
        assertEquals(2, actions.size)
    }

    @Test fun deadlineDuringPermissionDialogWaitsForTheApp() {
        window("test.social")
        window("com.android.permissioncontroller", "PermissionDialog")
        main.idleFor(Duration.ofSeconds(63))
        assertTrue(actions.isEmpty())
        window("test.social")
        main.idleFor(Duration.ofSeconds(1))
        choose(R.string.overlay_close)
        assertEquals(listOf(AccessibilityService.GLOBAL_ACTION_HOME), actions)
    }

    @Test fun emergencyAtSessionEndCountsTimeOnceAndEndsOnScreenOff() {
        Store.save(service, Config(mapOf("test.social" to Rule(session = 1, daily = 1))))
        LimitService.refresh()
        window("test.social")
        main.idleFor(Duration.ofSeconds(75))
        assertEquals(60_000L, usage.millis)
        val start = SystemClock.elapsedRealtime()
        choose(R.string.overlay_emergency)
        main.idleFor(Duration.ofSeconds(5))
        window("test.social", "DetailsActivity")
        service.sendBroadcast(Intent(Intent.ACTION_TIME_CHANGED))
        main.idleFor(Duration.ofSeconds(3))
        val elapsed = SystemClock.elapsedRealtime() - start
        service.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        main.idleFor(Duration.ofSeconds(8))
        assertEquals(60_000L + elapsed, usage.millis)
        assertEquals(1, usage.opens)
        assertTrue(actions.isEmpty())
        window("test.social")
        main.idleFor(Duration.ofSeconds(1))
        val second = prompt
        service.onUnbind(Intent())
        assertFalse(second.isShowing)
    }

    @Test fun deniedOpeningWaitsForChoiceAndDoesNotGrantAccessToNextApp() {
        val closed = Rule(schedules = listOf(Schedule(allow = false, slots = listOf(Slot(0, DAY_MINUTES)))))
        Store.save(service, Config(mapOf("test.social" to closed, "test.second" to closed)))
        LimitService.refresh()
        window("test.social")
        main.idleFor(Duration.ofSeconds(7))
        assertEquals(0, usage.opens)
        assertEquals(0L, usage.millis)
        val start = SystemClock.elapsedRealtime()
        choose(R.string.overlay_emergency)
        main.idleFor(Duration.ofSeconds(11))
        val elapsed = SystemClock.elapsedRealtime() - start
        window("test.second")
        main.idleFor(Duration.ofSeconds(2))
        assertEquals(1, usage.opens)
        assertEquals(elapsed, usage.millis)
        val second = prompt
        window("com.android.permissioncontroller", "PermissionDialog")
        assertFalse(second.isShowing)
        window("test.second")
        main.idle()
        val third = prompt
        window("com.miui.home", "Launcher")
        assertFalse(third.isShowing)
        assertEquals(0, Store.usage(service).getValue("test.second").opens)
        window("test.social")
        main.idleFor(Duration.ofMillis(100))
        val last = prompt
        Store.save(service, Config())
        LimitService.refresh()
        assertFalse(last.isShowing)
        assertTrue(actions.isEmpty())
    }

    @RoboConfig(minSdk = 23, maxSdk = 36)
    @Test fun systemRebindLoadsSavedRulesWithoutOpeningMainActivity() {
        val closed = Rule(schedules = listOf(Schedule(allow = false, slots = listOf(Slot(0, DAY_MINUTES)))))
        Store.save(service, Config(mapOf("test.social" to closed)))
        service.onUnbind(Intent())
        service.onDestroy()
        service = Robolectric.setupService(LimitService::class.java)
        bind()
        service.onTaskRemoved(Intent())
        assertTrue(LimitService.connected)
        window("test.social")
        main.idleFor(Duration.ofMillis(100))
        choose(R.string.overlay_close)
        assertEquals(0, usage.opens)
    }

    @Test fun screenOffStopsTimeAndRequiresANewWindowToResume() {
        window("test.social")
        main.idleFor(Duration.ofSeconds(4))
        service.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        main.idleFor(Duration.ofSeconds(8))
        service.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        main.idleFor(Duration.ofSeconds(3))
        window("test.social")
        main.idleFor(Duration.ofSeconds(6))
        window("test.other")
        assertEquals(1, usage.opens)
        assertEquals(10_000L, usage.millis)
    }
}
