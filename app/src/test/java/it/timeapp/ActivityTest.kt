package it.timeapp

import android.app.AlertDialog
import android.content.ComponentName
import android.content.DialogInterface
import android.content.Intent
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config as RoboConfig
import org.robolectric.shadows.ShadowAlertDialog

@RunWith(RobolectricTestRunner::class)
@RoboConfig(sdk = [23, 24, 26, 28, 35, 36], qualifiers = "it-rIT")
class ActivityTest {
    private fun View.widgets(): List<View> = if (this is ViewGroup)
        listOf(this) + (0 until childCount).flatMap { getChildAt(it).widgets() } else listOf(this)

    private fun MainActivity.fields() = window.decorView.widgets().filterIsInstance<EditText>()
    private fun View.press(text: String) {
        val button = widgets().filterIsInstance<TextView>().single { it.text.toString() == text }
        assertTrue(button.isEnabled && button.isClickable)
        button.performClick()
    }

    private fun MainActivity.press(text: String) = window.decorView.press(text)
    private fun MainActivity.addSchedule(): AlertDialog {
        press(getString(R.string.action_add))
        return ShadowAlertDialog.getLatestAlertDialog()
    }

    private fun AlertDialog.confirm() {
        val standard = getButton(DialogInterface.BUTTON_POSITIVE)
        if (standard?.isShown == true) {
            assertTrue(standard.performClick())
        } else {
            val labels = listOf(context.getString(R.string.action_add), context.getString(R.string.schedule_done))
            val confirm = window!!.decorView.widgets().filterIsInstance<TextView>()
                .single { it.isShown && it.isClickable && it.text.toString() in labels }
            assertTrue(confirm.performClick())
        }
        shadowOf(Looper.getMainLooper()).idle()
    }
    private fun AlertDialog.day(number: Int) = window!!.decorView.widgets()
        .filterIsInstance<CheckBox>().filter { it.contentDescription != null }[number - 1]

    private fun LimitService.connectForTest() {
        LimitService::class.java.getDeclaredMethod("onServiceConnected").apply {
            isAccessible = true
        }.invoke(this)
    }

    @Test
    @RoboConfig(sdk = [35], shadows = [ServiceInfoShadow::class])
    fun waitingConsentAndTrackingStatusFollowTheServiceInEveryLanguage() {
        val app = RuntimeEnvironment.getApplication()
        Store.save(app, Config(mapOf("sample" to Rule(session = 10))))
        Settings.Secure.putString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ComponentName(app, LimitService::class.java).flattenToString())
        for (language in supportedLanguages) {
            app.setLanguage(language)
            Store.prefs(app).edit().remove("accessAccepted").apply()
            val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
            val service = Robolectric.setupService(LimitService::class.java)
            try {
                with(controller.get()) {
                    fun label(id: Int) = window.decorView.widgets().filterIsInstance<TextView>()
                        .single { it.text.toString() == getString(id) }
                    assertEquals(language, appLocale.language)
                    assertTrue(label(R.string.home_waiting).isShown)
                    openControls()
                    val badge = label(R.string.setup_waiting)
                    val hint = label(R.string.setup_access_waiting)
                    permissions()
                    val disclosure = ShadowAlertDialog.getLatestAlertDialog()
                    assertEquals(getString(R.string.access_title), shadowOf(disclosure).title.toString())
                    disclosure.getButton(DialogInterface.BUTTON_NEGATIVE).performClick()
                    shadowOf(Looper.getMainLooper()).idle()
                    assertFalse(Store.accessAccepted(this))
                    assertNull(shadowOf(this).nextStartedActivity)

                    service.connectForTest()
                    assertSame(badge, label(R.string.home_consent))
                    assertSame(hint, label(R.string.setup_consent_needed))
                    permissions()
                    ShadowAlertDialog.getLatestAlertDialog().confirm()
                    assertTrue(Store.accessAccepted(this))
                    assertNull(shadowOf(this).nextStartedActivity)
                    assertSame(badge, label(R.string.setup_enabled))
                    assertSame(hint, label(R.string.setup_access_ok))

                    openStatistics()
                    checkNotNull(statistics).show(emptyList())
                    val warning = label(R.string.stats_off)
                    assertEquals(View.GONE, warning.visibility)
                    service.onUnbind(Intent())
                    assertSame(warning, label(R.string.stats_off))
                    assertEquals(View.VISIBLE, warning.visibility)
                    service.connectForTest()
                    assertEquals(View.GONE, warning.visibility)
                }
            } finally {
                controller.pause().stop().destroy()
                service.onDestroy()
            }
        }
    }

    @Test
    @RoboConfig(shadows = [ServiceInfoShadow::class])
    fun lateServiceConnectionUpdatesOnlyTheVisibleHomeStatus() {
        val app = RuntimeEnvironment.getApplication()
        Store.acceptAccess(app)
        Settings.Secure.putString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ComponentName(app, LimitService::class.java).flattenToString())
        val listeners = LimitService.connectionListeners.size
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val service = Robolectric.setupService(LimitService::class.java)
        fun connect() = service.connectForTest()
        fun label(id: Int) = activity.window.decorView.widgets().filterIsInstance<TextView>()
            .single { it.text.toString() == activity.getString(id) }

        activity.save(Config(mapOf("sample" to Rule(session = 10))))
        assertFalse(ShadowAlertDialog.getLatestAlertDialog()?.isShowing == true)
        assertNull(shadowOf(activity).nextStartedActivity)
        val heading = label(R.string.home_waiting)
        val detail = label(R.string.home_limits_pending)
        val restOfHome = label(R.string.stats_open)
        connect()
        assertSame(heading, label(R.string.home_active))
        assertSame(detail, label(R.string.setup_banner))
        assertSame(restOfHome, label(R.string.stats_open))
        service.onUnbind(Intent())
        assertSame(heading, label(R.string.home_waiting))

        fun tapRow(view: View) {
            val row = generateSequence(view) { it.parent as? View }.first { it.isClickable }
            assertTrue(row.performClick())
        }
        tapRow(heading)
        assertTrue(label(R.string.setup_waiting).isShown)
        connect()
        assertTrue(label(R.string.setup_enabled).isShown)
        service.onUnbind(Intent())
        assertTrue(label(R.string.setup_waiting).isShown)
        tapRow(label(R.string.setup_access))
        assertFalse(ShadowAlertDialog.getLatestAlertDialog()?.isShowing == true)
        assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, shadowOf(activity).nextStartedActivity.action)

        activity.editRule("sample")
        val draft = activity.fields().first()
        draft.setText("25")
        connect()
        assertSame(draft, activity.fields().first())
        assertEquals("25", draft.text.toString())
        assertEquals(activity.getString(R.string.home_waiting), heading.text.toString())

        activity.home()
        val visible = label(R.string.home_active)
        controller.pause().stop()
        assertEquals(listeners, LimitService.connectionListeners.size)
        service.onDestroy()
        assertEquals(activity.getString(R.string.home_active), visible.text.toString())
        controller.destroy()
    }

    @Test fun consentIsExplicitAndPrivacyPolicyIsAvailableOffline() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        with(controller.get()) {
            preferencesPage()
            press(getString(R.string.privacy_title))
            val privacy = ShadowAlertDialog.getLatestAlertDialog()
            assertEquals(getString(R.string.privacy_message), shadowOf(privacy).message.toString())
            privacy.dismiss()
            openControls()
            fun tapAccess() {
                val text = window.decorView.widgets().filterIsInstance<TextView>()
                    .single { it.text.toString() == getString(R.string.setup_access) }
                generateSequence<View>(text) { it.parent as? View }.first { it.isClickable }.performClick()
            }
            tapAccess()
            ShadowAlertDialog.getLatestAlertDialog().getButton(DialogInterface.BUTTON_NEGATIVE).performClick()
            assertFalse(Store.accessAccepted(this))
            assertNull(shadowOf(this).nextStartedActivity)
            tapAccess()
            ShadowAlertDialog.getLatestAlertDialog().confirm()
            assertTrue(Store.accessAccepted(this))
            assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, shadowOf(this).nextStartedActivity.action)
            // The user left the service off. Prior consent alone must not skip the disclosure.
            tapAccess()
            assertTrue(ShadowAlertDialog.getLatestAlertDialog().isShowing)
            assertNull(shadowOf(this).nextStartedActivity)
            ShadowAlertDialog.getLatestAlertDialog().dismiss()
        }
        controller.pause().stop().destroy()
    }

    @Test fun editorPreviewDoesNotConsumeOpeningsAndSavePersistsTheRule() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        activity.editRule("sample")
        listOf("45", "3", "20", "5", "30").zip(activity.fields()).forEach { (text, input) -> input.setText(text) }
        val schedule = activity.addSchedule()
        schedule.day(8).performClick()
        schedule.window!!.decorView.press(activity.getString(R.string.schedule_add_time))
        schedule.confirm()
        activity.press(activity.getString(R.string.rule_try))
        assertTrue(Store.usage(activity).isEmpty())
        assertTrue(Store.config(activity).rules.isEmpty())
        val simulation = ShadowAlertDialog.getLatestAlertDialog()
        assertTrue(simulation.window!!.decorView.widgets().filterIsInstance<TextView>().any {
            it.text.contains(activity.getString(R.string.preview_limits_inactive))
        })
        simulation.dismiss()
        activity.press("Salva")
        assertEquals(Rule(schedules = listOf(Schedule(slots = listOf(Slot(600, 720), Slot(840, 960)))),
            daily = 45, opens = 3, session = 20, pause = 5), Store.config(activity).rules["sample"])
        assertTrue(ShadowAlertDialog.getLatestAlertDialog().isShowing)
        controller.pause().stop().destroy()
    }

    @Test fun schedulesAreIndependentAndCanBeEditedOrRemovedBeforeSaving() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val draft = activity.scheduleEditor(activity.page(), emptyList())
        val first = activity.addSchedule()
        first.confirm()
        assertTrue(first.isShowing)
        assertTrue(draft.isEmpty())
        first.day(1).performClick()
        first.confirm()
        val second = activity.addSchedule()
        second.window!!.decorView.press(activity.getString(R.string.schedule_block))
        second.day(2).performClick()
        second.day(5).performClick()
        second.window!!.decorView.press(activity.getString(R.string.schedule_all_day))
        second.confirm()
        val monday = Schedule(days = setOf(1), slots = listOf(Slot(600, 720)))
        assertEquals(listOf(monday, Schedule(false, setOf(2, 5), listOf(Slot(0, 1440)))), draft)
        fun editFirst(): AlertDialog {
            val label = activity.window.decorView.widgets().filterIsInstance<TextView>()
                .single { it.text == activity.getString(R.string.schedule_allowed) }
            (((label.parent as View).parent as View).parent as View).performClick()
            return ShadowAlertDialog.getLatestAlertDialog()
        }
        editFirst().apply {
            day(3).performClick()
            cancel()
        }
        assertEquals(monday, draft.first())
        editFirst().apply {
            day(3).performClick()
            confirm()
        }
        assertEquals(setOf(1, 3), draft.first().days)
        editFirst().window!!.decorView.press(activity.getString(R.string.schedule_remove))
        ShadowAlertDialog.getLatestAlertDialog().confirm()
        assertFalse(draft.single().allow)
        assertTrue(Store.config(activity).rules.isEmpty())
        controller.pause().stop().destroy()
    }

    @Test fun invalidPauseDoesNotOverwriteExistingSettings() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val stored = Config(mapOf("sample" to Rule(enabled = false, daily = 10)))
        activity.save(stored)
        activity.editRule("sample")
        activity.fields()[3].setText("10")
        activity.press("Salva")
        assertEquals(stored, Store.config(activity))
        controller.pause().stop().destroy()
    }

    @Test fun userMayRenameAGroupWithoutLosingMembers() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val group = Group("Social", 45, setOf("a", "b"))
        activity.save(Config(groups = listOf(group)))
        ShadowAlertDialog.getLatestAlertDialog().dismiss()
        activity.picker(0)
        activity.fields().first().setText("Svago")
        activity.press("Salva")
        assertEquals(listOf(group.copy(name = "Svago")), Store.config(activity).groups)
        controller.pause().stop().destroy()
    }

    @Test fun groupEditorSharesLimitsValidationAndScheduleWithIndividualRules() {
        val original = Group("Social", 45, setOf("a", "b"))
        Store.save(RuntimeEnvironment.getApplication(), Config(groups = listOf(original)))
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            with(controller.get()) {
                picker(0)
                press(getString(R.string.group_limits))
                val amounts = fields().filter { it.isShown }
                assertEquals(listOf("45", "", "", "", "30"), amounts.map { it.text.toString() })
                amounts[3].setText("5")
                press(getString(R.string.rule_save))
                assertEquals(getString(R.string.rule_session_required), amounts[3].error.toString())
                assertEquals(original, Store.config(this).groups.single())
                listOf("", "3", "20", "5", "10").zip(amounts).forEach { (text, input) -> input.setText(text) }
                addSchedule().apply {
                    day(1).performClick()
                    confirm()
                }
                press(getString(R.string.group_apps))
                assertFalse(amounts.first().isShown)
                press(getString(R.string.group_limits))
                press(getString(R.string.group_try))
                val preview = ShadowAlertDialog.getLatestAlertDialog()
                assertTrue(preview.isShowing)
                preview.dismiss()
                assertTrue(Store.usage(this).isEmpty())
                assertEquals(original, Store.config(this).groups.single())
                press(getString(R.string.rule_save))
                val shared = Rule(opens = 3, session = 20, pause = 5, grace = 10,
                    schedules = listOf(Schedule(days = setOf(1), slots = listOf(Slot(600, 720)))))
                assertEquals(original.copy(rule = shared), Store.config(this).groups.single())
                picker(0)
                press(getString(R.string.group_limits))
                press(getString(R.string.group_enabled))
                press(getString(R.string.rule_save))
                assertEquals(original.copy(rule = shared.copy(enabled = false)), Store.config(this).groups.single())
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun changingPriorityUpdatesPreviewAndRequiresSave() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val allow = Schedule(true, setOf(1), listOf(Slot(480, 720)))
        val block = Schedule(false, setOf(1), listOf(Slot(600, 660)))
        val original = Config(mapOf("sample" to Rule(schedules = listOf(allow, block))))
        activity.save(original)
        ShadowAlertDialog.getLatestAlertDialog().dismiss()
        fun firstCard(): View {
            val priority = activity.getString(R.string.schedule_position, 1, 2)
            return activity.window.decorView.widgets().single { it.contentDescription?.startsWith(priority) == true }
        }
        fun checkWeek(expected: String) {
            activity.press("Anteprima")
            val dialog = ShadowAlertDialog.getLatestAlertDialog()
            val labels = dialog.window!!.decorView.widgets().filterIsInstance<TextView>()
            assertTrue(labels.any { it.text.toString() == expected })
            dialog.dismiss()
        }
        activity.editRule("sample")
        checkWeek("08:00 – 12:00")
        val card = firstCard()
        val actions = card.createAccessibilityNodeInfo().actionList.map { it.id }
        assertTrue(R.string.schedule_move_down in actions)
        assertFalse(R.string.schedule_move_up in actions)
        assertTrue(card.performAccessibilityAction(R.string.schedule_move_down, null))
        checkWeek("08:00 – 10:00  ·  11:00 – 12:00")
        assertEquals(original, Store.config(activity))
        val back = activity.window.decorView.widgets().single { it.contentDescription == activity.getString(R.string.stats_back) }
        assertTrue(back.performClick())
        activity.editRule("sample")
        checkWeek("08:00 – 12:00")
        assertTrue(firstCard().performAccessibilityAction(R.string.schedule_move_down, null))
        activity.press("Salva")
        assertEquals(listOf(block, allow), Store.config(activity).rules.getValue("sample").schedules)
        activity.editRule("sample")
        activity.press("Rimuovi")
        ShadowAlertDialog.getLatestAlertDialog().cancel()
        assertTrue("sample" in Store.config(activity).rules)
        activity.press("Rimuovi")
        ShadowAlertDialog.getLatestAlertDialog().confirm()
        assertTrue(Store.config(activity).rules.isEmpty())
        controller.pause().stop().destroy()
    }

    @Test @RoboConfig(sdk = [35])
    fun individualPreviewIncludesFocusWhileTheGroupTestUsesDraftMembersOnly() {
        val app = RuntimeEnvironment.getApplication()
        val group = Group("Social", Rule(opens = 1), setOf("first", "removed"))
        val current = Config(groups = listOf(group), focus = Focus(timer = Store.startTimer(app, FocusTarget(), 10)))
        val counters = mapOf(group.usageKey to Usage(java.time.LocalDate.now().toEpochDay(),
            opens = 1, lastPackage = "removed"))
        Store.save(app, current)
        Store.saveUsage(app, counters)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            with(controller.get()) {
                fun closePreviewContaining(text: String) {
                    val dialog = ShadowAlertDialog.getLatestAlertDialog()
                    assertTrue(dialog.window!!.decorView.widgets().filterIsInstance<TextView>().any {
                        it.text.contains(text)
                    })
                    dialog.dismiss()
                }
                previewRule(current, "first")
                closePreviewContaining(getString(R.string.focus_blocked))
                previewRule(Config(groups = listOf(group.copy(apps = setOf("first")))))
                closePreviewContaining(getString(R.string.rule_midnight))
                assertEquals(counters, Store.usage(this))
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
