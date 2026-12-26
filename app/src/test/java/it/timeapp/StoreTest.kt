package it.timeapp

import android.content.Context
import android.provider.Settings
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config as RoboConfig

@RunWith(RobolectricTestRunner::class)
@RoboConfig(sdk = [28, 36])
class StoreTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Test fun rulesAndGroupsRoundTrip() {
        val rule = Rule(
            schedules = listOf(
                Schedule(false, setOf(1, 3, 5), listOf(Slot(600, 720), Slot(1320, 120))),
                Schedule(true, setOf(6, 7), listOf(Slot(540, 960)))
            ),
            opens = 3, session = 20, pause = 5, grace = 15, daily = 45
        )
        val config = Config(
            rules = mapOf("a" to rule, "b" to Rule(enabled = false)),
            groups = listOf(Group("Attività social", 60, setOf("a", "c")))
        )
        assertEquals(setOf("a", "b", "c"), Store.save(app, config))
        val restored = Store.config(app)
        assertEquals(config, restored)
        assertEquals(setOf("a", "c"), restored.monitored())
        assertTrue(restored.hasActiveLimits())
        assertTrue(Store.save(app, restored).isEmpty())
    }

    @Test fun richGroupsSurviveRenameButRemovalCancelsBothFocusTargets() {
        val night = Schedule(false, setOf(1, 5), listOf(Slot(1320, 60)))
        val rule = Rule(schedules = listOf(night), opens = 2, daily = 45, grace = 5, session = 10, pause = 2)
        val group = Group("Social", rule, setOf("a", "b"))
        val timer = Store.startTimer(app, FocusTarget(group.id, true, true), 30)
        val focus = Focus(timer, FocusPlan(FocusTarget(group.id), listOf(night)))
        val c = Config(groups = listOf(group), focus = focus)
        Store.save(app, c)
        val counter = Usage(sessionMs = 2000, lastPackage = "a")
        Store.saveUsage(app, mapOf(group.usageKey to counter))
        assertEquals(c, Store.config(app))
        val renamed = c.copy(groups = listOf(group.copy(name = "New")))
        Store.save(app, renamed)
        assertEquals(renamed, Store.config(app))
        assertEquals(counter, Store.usage(app)[group.usageKey])
        Store.save(app, c.copy(groups = listOf(group.copy(apps = setOf("b")))))
        assertTrue(Store.usage(app).isEmpty())
        Store.save(app, c.copy(groups = emptyList()))
        assertEquals(Config(), Store.config(app))
    }

    @Test fun changingGroupsImportsOnlyNewAppsAndKeepsPausedRules() {
        val paused = Config(rules = mapOf("a" to Rule(enabled = false)))
        assertFalse(paused.hasActiveLimits())
        Store.save(app, paused)
        val group = Group("Social", 45, setOf("a", "b"))
        val grouped = paused.copy(groups = listOf(group))
        assertTrue(grouped.hasActiveLimits())
        assertEquals(setOf("b"), Store.save(app, grouped))
        val changed = paused.copy(groups = listOf(group.copy(apps = setOf("c"))))
        assertEquals(setOf("c"), Store.save(app, changed))
        assertEquals(setOf("a", "c"), Store.config(app).trackedApps())
    }

    @Test fun singleScheduleRulesMigrateOnNextSaveWithoutChangingUsage() {
        val prefs = app.getSharedPreferences("limits", Context.MODE_PRIVATE)
        val old = """
            {
                "apps": {
                    "a": {"enabled": true, "allow": false, "days": [1,5], "slots": [[600,720],[1320,120]],
                          "opens": 3, "session": 20, "pause": 5, "grace": 15, "daily": 45},
                    "b": {"enabled": false, "allow": true, "days": [4], "slots": [],
                          "opens": 2, "session": 0, "pause": 0, "grace": 30, "daily": 0}
                },
                "groups": [{"name": "Social", "minutes": 60, "apps": ["a","c"]}]
            }
        """.trimIndent()
        prefs.edit().putString("rules", old).apply()
        val usage = mapOf("a" to Usage(date = 20_000, opens = 2, millis = 125_000))
        Store.saveUsage(app, usage)
        val expected = Config(
            rules = mapOf(
                "a" to Rule(
                    schedules = listOf(Schedule(false, setOf(1, 5), listOf(Slot(600, 720), Slot(1320, 120)))),
                    opens = 3, session = 20, pause = 5, grace = 15, daily = 45
                ),
                "b" to Rule(enabled = false, opens = 2)
            ),
            groups = listOf(Group("Social", 60, setOf("a", "c")))
        )
        val migrated = Store.config(app)
        assertEquals(expected, migrated)
        Store.save(app, migrated)
        val apps = JSONObject(prefs.getString("rules", null)!!).getJSONObject("apps")
        assertEquals(1, apps.getJSONObject("a").getJSONArray("schedules").length())
        assertEquals(0, apps.getJSONObject("b").getJSONArray("schedules").length())
        assertEquals(expected, Store.config(app))
        assertEquals(usage, Store.usage(app))
    }

    @Test fun unorderedSchedulesPreserveAccessUntilUserReordersAndSaves() {
        val prefs = app.getSharedPreferences("limits", Context.MODE_PRIVATE)
        val old = """
            {
                "apps": {
                    "a": {"enabled": true, "schedules": [
                        {"allow": true, "days": [1], "slots": [[0,120]]},
                        {"allow": false, "days": [7], "slots": [[1380,60]]}
                    ], "opens": 3, "session": 0, "pause": 0, "grace": 30, "daily": 0},
                    "b": {"enabled": true, "schedules": [
                        {"allow": true, "days": [1], "slots": [[60,120]]},
                        {"allow": false, "days": [7], "slots": [[1380,60]]}
                    ], "opens": 0, "session": 0, "pause": 0, "grace": 30, "daily": 0}
                },
                "groups": []
            }
        """.trimIndent()
        prefs.edit().putString("rules", old).apply()
        val migrated = Store.config(app)
        assertEquals(old, prefs.getString("rules", null))
        val a = migrated.rules.getValue("a")
        val b = migrated.rules.getValue("b")
        assertFalse(a.schedules.first().allow)
        assertTrue(b.schedules.first().allow)
        assertEquals(listOf(Slot(60, 120)), a.week.intervals(1))
        assertEquals(listOf(Slot(60, 120)), b.week.intervals(1))

        val reordered = a.copy(schedules = a.schedules.reversed())
        val edited = migrated.copy(rules = migrated.rules + ("a" to reordered))
        Store.save(app, edited)
        val restored = Store.config(app)
        assertEquals(edited, restored)
        assertEquals(listOf(Slot(0, 120)), restored.rules.getValue("a").week.intervals(1))
    }

    @Test fun rebootDropsMonotonicSessionButKeepsDailyTotalsAndPause() {
        val usage = Usage(
            date = 20_000, opens = 2, millis = 125_000,
            sessionMs = 45_000, leftAt = 900_000, pauseUntil = 1_728_000_100_000
        )
        Settings.Global.putInt(app.contentResolver, Settings.Global.BOOT_COUNT, 7)
        Store.saveUsage(app, mapOf("a" to usage))
        assertEquals(usage, Store.usage(app)["a"])

        Settings.Global.putInt(app.contentResolver, Settings.Global.BOOT_COUNT, 8)
        assertEquals(usage.copy(sessionMs = 0, leftAt = -1), Store.usage(app)["a"])
    }

    @Test
    @RoboConfig(sdk = [23, 24, 28, 36])
    fun timeAppCannotRestrictItself() {
        assertTrue(protectedApps(app).containsAll(listOf("android", "com.android.phone", "com.android.settings")))
        assertTrue(protectedApps(app).containsAll(listOf("com.android.emergency", "com.android.server.telecom")))
        assertTrue(app.packageName in protectedApps(app))
        assertFalse(selectableApps(app).any { it.pkg == app.packageName })
    }
}
