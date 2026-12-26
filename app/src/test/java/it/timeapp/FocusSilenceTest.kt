package it.timeapp

import android.app.NotificationManager
import android.app.NotificationManager.INTERRUPTION_FILTER_ALARMS
import android.app.NotificationManager.INTERRUPTION_FILTER_ALL
import android.app.NotificationManager.INTERRUPTION_FILTER_NONE
import android.app.NotificationManager.INTERRUPTION_FILTER_PRIORITY
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.provider.Settings
import android.service.notification.Condition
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
import org.robolectric.shadows.ShadowNotificationManager

// Robolectric tracks rule creation but does not model changes to its active state.
@Implements(NotificationManager::class)
class FocusNotificationManager : ShadowNotificationManager() {
    val updates = mutableListOf<Pair<String, Int>>()

    @Implementation(minSdk = 29)
    protected fun setAutomaticZenRuleState(id: String, condition: Condition) {
        check(getAutomaticZenRule(id).conditionId == condition.id)
        updates += id to condition.state
    }
}

@RunWith(RobolectricTestRunner::class)
@RoboConfig(sdk = [23, 24, 28, 29, 35, 36])
class FocusSilenceTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val manager get() = checkNotNull(app.getSystemService(NotificationManager::class.java))

    @Test fun noSilentModeWithoutAccessAndRequestOnlyOpensAndroidSettings() {
        assertFalse(FocusSilence.granted(app))
        FocusSilence.sync(app, true)
        assertEquals(INTERRUPTION_FILTER_ALL, manager.currentInterruptionFilter)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val activity = controller.get()
            FocusSilence.request(activity)
            assertEquals(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS,
                shadowOf(activity).nextStartedActivity.action)
            assertFalse(FocusSilence.granted(app))
        } finally {
            controller.pause().stop().destroy()
        }
        shadowOf(manager).setNotificationPolicyAccessGranted(true)
        assertTrue(FocusSilence.granted(app))
        if (Build.VERSION.SDK_INT >= 24) assertTrue(manager.automaticZenRules.isEmpty())
        assertEquals(Build.VERSION.SDK_INT in 24..28, app.resources.getBoolean(R.bool.focus_legacy_provider))
    }

    @Test @RoboConfig(sdk = [23])
    fun marshmallowKeepsPreexistingModesAndRespectsChangesDuringFocus() {
        shadowOf(manager).setNotificationPolicyAccessGranted(true)
        for (original in listOf(INTERRUPTION_FILTER_PRIORITY, INTERRUPTION_FILTER_NONE, INTERRUPTION_FILTER_ALARMS)) {
            manager.setInterruptionFilter(original)
            FocusSilence.sync(app, true)
            assertEquals(original, manager.currentInterruptionFilter)
            FocusSilence.sync(app, false)
            assertEquals(original, manager.currentInterruptionFilter)
        }
        manager.setInterruptionFilter(INTERRUPTION_FILTER_ALL)
        FocusSilence.sync(app, true)
        assertEquals(INTERRUPTION_FILTER_ALARMS, manager.currentInterruptionFilter)
        FocusSilence.sync(app, false)
        assertEquals(INTERRUPTION_FILTER_ALL, manager.currentInterruptionFilter)
        FocusSilence.sync(app, true)
        manager.setInterruptionFilter(INTERRUPTION_FILTER_PRIORITY)
        FocusSilence.sync(app, true)
        FocusSilence.sync(app, false)
        assertEquals(INTERRUPTION_FILTER_PRIORITY, manager.currentInterruptionFilter)
    }

    @Test @RoboConfig(sdk = [24, 28])
    fun nougatThroughPieRegisterOnlyOneProtectedProviderRule() {
        shadowOf(manager).setNotificationPolicyAccessGranted(true)
        FocusSilence.sync(app, true)
        FocusSilence.sync(app, true)
        val rule = manager.automaticZenRules.values.single()
        assertEquals(ComponentName(app, FocusConditionProvider::class.java), rule.owner)
        assertEquals(INTERRUPTION_FILTER_ALARMS, rule.interruptionFilter)
        assertEquals("condition://${app.packageName}/focus", rule.conditionId.toString())
        FocusSilence.sync(app, false)
        assertEquals(INTERRUPTION_FILTER_ALL, manager.currentInterruptionFilter)
    }

    @Test @RoboConfig(sdk = [29, 35, 36], shadows = [FocusNotificationManager::class])
    fun modernFocusChangesItsOwnRuleOnlyAndNeverRecreatesDeletedModeMidSession() {
        val recorder = shadowOf(manager) as FocusNotificationManager
        recorder.setNotificationPolicyAccessGranted(true)
        manager.setInterruptionFilter(INTERRUPTION_FILTER_PRIORITY)
        FocusSilence.sync(app, true)
        val (id, rule) = manager.automaticZenRules.entries.single()
        assertEquals(ComponentName(app, MainActivity::class.java), rule.configurationActivity)
        assertEquals(INTERRUPTION_FILTER_ALARMS, rule.interruptionFilter)
        assertEquals(listOf(id to Condition.STATE_TRUE), recorder.updates)
        FocusSilence.sync(app, false)
        assertEquals(id to Condition.STATE_FALSE, recorder.updates.last())
        assertEquals(INTERRUPTION_FILTER_PRIORITY, manager.currentInterruptionFilter)
        FocusSilence.sync(app, true)
        assertEquals(id to Condition.STATE_TRUE, recorder.updates.last())
        assertTrue(manager.removeAutomaticZenRule(id))
        FocusSilence.sync(app, true)
        assertTrue(manager.automaticZenRules.isEmpty())
        recorder.setNotificationPolicyAccessGranted(false)
        FocusSilence.sync(app, false)
        assertEquals(3, recorder.updates.size)
    }
}
