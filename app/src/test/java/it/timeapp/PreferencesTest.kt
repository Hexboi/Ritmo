package it.timeapp

import android.app.LocaleManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.LocaleList
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.RadioButton
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale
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

@RunWith(RobolectricTestRunner::class)
@RoboConfig(sdk = [23, 28, 36], qualifiers = "it-rIT")
class PreferencesTest {
    private fun View.widgets(): List<View> = if (this is ViewGroup)
        (0 until childCount).flatMap { getChildAt(it).widgets() } else listOf(this)

    private fun MainActivity.gears() = window.decorView.widgets().filterIsInstance<ImageButton>()
        .filter { it.contentDescription == getString(R.string.pref_title) }

    private fun MainActivity.backArrow() = window.decorView.widgets().filterIsInstance<ImageButton>().single {
        it.contentDescription == getString(R.string.stats_back)
    }

    private fun MainActivity.texts() = window.decorView.widgets().filterIsInstance<TextView>().filter { it.isShown }

    private fun MainActivity.label(id: Int) = texts().single { it.text.toString() == getString(id) }

    private fun MainActivity.option(id: Int): RadioButton {
        val name = getString(id)
        return window.decorView.widgets().filterIsInstance<RadioButton>().single {
            it.text.toString() == name || it.contentDescription == name
        }
    }

    private fun launch(test: MainActivity.() -> Unit) {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            controller.get().test()
            shadowOf(Looper.getMainLooper()).idle()
        } finally {
            if (!controller.get().isDestroyed) controller.pause().stop().destroy()
        }
    }

    @Test fun defaultsAndSettingsShortcutOnHomeOnly() = launch {
        assertEquals("it", appLocale.language)
        assertEquals("14:05", timeLabel(845))
        gears().single().performClick()
        assertTrue(gears().isEmpty())
        assertTrue(option(R.string.pref_system).isChecked)
        assertTrue(option(R.string.pref_jade).isChecked)
        assertTrue(option(R.string.pref_long).isChecked)
        assertTrue(backArrow().performClick())
        assertEquals(1, gears().size)
        editRule("sample")
        assertTrue(gears().isEmpty())
    }

    @Test fun aboutAndLicenseDocumentsOpenFromSettingsInEveryLanguage() {
        val app = RuntimeEnvironment.getApplication()
        val documents = listOf(
            Triple(R.string.about_license, "LICENSE", "PolyForm Noncommercial License 1.0.0"),
            Triple(R.string.about_notice, "NOTICE", "Required Notice:"),
            Triple(R.string.about_third_party, "THIRD-PARTY-NOTICES.md", "Apache"),
            Triple(R.string.about_apache, "LICENSE-APACHE-2.0.txt", "Apache License"),
            Triple(R.string.about_desugar, "LICENSE-DESUGAR.txt", "CLASSPATH")
        )
        for (language in supportedLanguages) {
            app.setLanguage(language)
            launch {
                assertEquals(language, appLocale.language)
                assertTrue(gears().single().performClick())
                assertTrue(label(R.string.about_title).performClick())
                @Suppress("DEPRECATION")
                val version = requireNotNull(packageManager.getPackageInfo(packageName, 0).versionName)
                assertTrue(version.isNotBlank())
                val captions = texts().map { it.text.toString() }
                for (id in listOf(R.string.about_title, R.string.app_name,
                    R.string.about_summary, R.string.about_originals)) {
                    assertTrue(getString(id), getString(id) in captions)
                }
                assertTrue(getString(R.string.about_version, version) in captions)
                for ((id, file, marker) in documents) {
                    val original = assets.open("licenses/$file").bufferedReader(Charsets.UTF_8).use { it.readText() }
                    assertTrue(file, marker in original)
                    assertTrue(label(id).performClick())
                    assertFalse(label(id).isClickable)
                    val body = texts().single { it.isTextSelectable }
                    assertEquals("$language · $file", original, body.text.toString())
                    assertTrue(generateSequence(body.parent) { it.parent }.any { it is ScrollView })
                    val back = if (id == R.string.about_desugar) label(R.string.stats_back) else backArrow()
                    assertTrue(back.performClick())
                    assertTrue(label(R.string.about_summary).isShown)
                }
                assertTrue(backArrow().performClick())
                assertTrue(label(R.string.about_title).isClickable)
                assertTrue(option(R.string.pref_system).isChecked)
                assertTrue(backArrow().performClick())
                assertEquals(1, gears().size)
            }
        }
    }

    @Test
    @Suppress("DEPRECATION")
    fun restoredDocumentKeepsSystemBackPathToSettingsAndHome() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            with(controller.get()) {
                gears().single().performClick()
                label(R.string.about_title).performClick()
                label(R.string.about_notice).performClick()
            }
            controller.recreate()
            with(controller.get()) {
                assertTrue(texts().any { it.isTextSelectable && "Required Notice:" in it.text })
                onBackPressed()
                assertTrue(label(R.string.about_notice).isClickable)
                onBackPressed()
                assertTrue(label(R.string.about_title).isClickable)
                onBackPressed()
                assertEquals(1, gears().size)
                assertFalse(isFinishing)
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    @RoboConfig(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun swatchesStayRoundAndCenteredAcrossWidths() = launch {
        preferencesPage()
        val screen = window.decorView
        fun exact(size: Int) = View.MeasureSpec.makeMeasureSpec(dp(size), View.MeasureSpec.EXACTLY)
        for (width in listOf(320, 420)) {
            screen.measure(exact(width), exact(800))
            screen.layout(0, 0, dp(width), dp(800))
            for (id in listOf(R.string.pref_jade, R.string.pref_blue, R.string.pref_red,
                R.string.pref_gold, R.string.pref_violet)) {
                val button = option(id)
                assertTrue(button.width >= dp(48) && button.height >= dp(48))
                val bitmap = Bitmap.createBitmap(button.width, button.height, Bitmap.Config.ARGB_8888)
                button.draw(Canvas(bitmap))
                val circle = Rect()
                var checkVisible = false
                val mark = paletteColor(R.color.on_brand)
                for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) {
                    val pixel = bitmap.getPixel(x, y)
                    if (pixel ushr 24 > 128) circle.union(x, y, x + 1, y + 1)
                    if (pixel == mark) checkVisible = true
                }
                bitmap.recycle()
                assertEquals(button.isChecked, checkVisible)
                assertTrue(circle.width() >= dp(34))
                assertEquals(circle.width(), circle.height())
                assertEquals(button.width / 2f, circle.exactCenterX(), 1f)
                assertEquals(button.height / 2f, circle.exactCenterY(), 1f)
            }
        }
    }

    @Test fun xiaomiSettingsGearDoesNotDuplicateBackgroundControls() {
        ShadowBuild.setManufacturer("Xiaomi")
        launch {
            assertTrue(gears().single().performClick())
            val labels = window.decorView.widgets().filterIsInstance<TextView>().map { it.text.toString() }
            assertTrue(getString(R.string.pref_language) in labels)
            assertFalse(getString(R.string.access_open) in labels)
            assertFalse(getString(R.string.background_xiaomi) in labels)
            assertFalse(getString(R.string.background_close) in labels)
        }
    }

    @Test fun themeColorAndClockSurviveFreshActivities() {
        launch {
            preferencesPage()
            option(R.string.pref_dark).performClick()
        }
        launch {
            assertEquals(Configuration.UI_MODE_NIGHT_YES,
                resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)
            preferencesPage()
            assertTrue(option(R.string.pref_dark).isChecked)
            option(R.string.pref_short).performClick()
        }
        launch {
            assertTrue(timeLabel(845).contains("2:05"))
            preferencesPage()
            assertTrue(option(R.string.pref_short).isChecked)
            option(R.string.pref_light).performClick()
        }
        launch {
            preferencesPage()
            option(R.string.pref_blue).performClick()
        }
        launch {
            assertEquals(Configuration.UI_MODE_NIGHT_NO,
                resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)
            assertEquals(getColor(R.color.swatch_blue), paletteColor(R.color.brand))
            preferencesPage()
            assertTrue(option(R.string.pref_light).isChecked)
            assertTrue(option(R.string.pref_short).isChecked)
            assertTrue(option(R.string.pref_blue).isChecked)
        }
    }

    @Test fun followsRegionalLanguageAndFallsBackToEnglish() {
        val app = RuntimeEnvironment.getApplication()
        for ((tag, label) in mapOf("fr-CA" to "Réglages", "es-MX" to "Ajustes",
            "it-CH" to "Impostazioni", "en-GB" to "Settings", "ar-EG" to "Settings")) {
            val region = Locale.forLanguageTag(tag)
            val ui = app.createConfigurationContext(Configuration().apply { setLocale(region) }).withPreferences()
            assertEquals(label, ui.getString(R.string.pref_title))
            assertEquals(if (region.language in supportedLanguages) region else Locale.ENGLISH, ui.appLocale)
            assertEquals(View.LAYOUT_DIRECTION_LTR, ui.resources.configuration.layoutDirection)
        }
    }

    @Test @RoboConfig(sdk = [28, 36])
    fun firstAvailableLanguageWinsWhenPrimaryLanguageIsMissing() {
        val app = RuntimeEnvironment.getApplication()
        val ui = app.createConfigurationContext(Configuration().apply {
            setLocales(LocaleList.forLanguageTags("de-DE,es-MX,fr-CA"))
        }).withPreferences()
        assertEquals("es-MX", ui.appLocale.toLanguageTag())
        assertEquals("Ajustes", ui.getString(R.string.pref_title))
    }

    @Test fun savedChoicesSurviveAnUpgradeAndCanReturnToDeviceLanguage() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("appearance", 0).edit().putString("language", "es").apply()
        launch { assertEquals("Ajustes", getString(R.string.pref_title)) }
        app.setLanguage("")
        launch { assertEquals("Impostazioni", getString(R.string.pref_title)) }
    }

    @Test @RoboConfig(sdk = [33, 36])
    fun migrationHandsOffOnceAndRespectsChangesInAndroidSettings() {
        val app = RuntimeEnvironment.getApplication()
        val manager = checkNotNull(app.getSystemService(LocaleManager::class.java))
        val saved = app.getSharedPreferences("appearance", 0)
        saved.edit().putString("language", "fr").apply()
        assertEquals("fr", app.withPreferences().appLocale.language)
        assertEquals("fr", manager.applicationLocales.toLanguageTags())
        assertFalse(saved.contains("language"))
        manager.applicationLocales = LocaleList.forLanguageTags("es")
        saved.edit().putString("language", "fr").apply()
        assertEquals("es", app.withPreferences().appLocale.language)
        assertFalse(saved.contains("language"))
        manager.applicationLocales = LocaleList.getEmptyLocaleList()
        assertEquals("it", app.withPreferences().appLocale.language)
    }

    @Test fun choosingEnglishTranslatesHomeAndSettings() {
        launch {
            preferencesPage()
            window.decorView.widgets().filterIsInstance<TextView>()
                .single { it.text.toString() == getString(R.string.pref_device_language) && it.isClickable }.performClick()
            val list = ShadowAlertDialog.getLatestAlertDialog().listView
            assertEquals(listOf("Lingua del dispositivo", "Italiano", "English", "Français", "Español"),
                (0 until list.count).map { list.getItemAtPosition(it).toString() })
            list.performItemClick(list.adapter.getView(2, null, list), 2, list.adapter.getItemId(2))
        }
        launch {
            assertEquals("en", appLocale.language)
            val labels = window.decorView.widgets().filterIsInstance<TextView>().map { it.text.toString() }
            assertTrue(labels.containsAll(listOf("Get your time back", "My apps", "My groups", "Statistics")))
            assertEquals("Settings", gears().single().contentDescription)
        }
    }
}
