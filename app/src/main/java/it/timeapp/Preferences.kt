package it.timeapp

import android.app.AlertDialog
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.os.LocaleList
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.RadioButton
import android.widget.RadioGroup
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val Context.appearance get() = getSharedPreferences("appearance", Context.MODE_PRIVATE)

internal val supportedLanguages = listOf("it", "en", "fr", "es")

@Suppress("DEPRECATION")
internal val Context.appLocale: Locale
    get() = if (Build.VERSION.SDK_INT >= 24) resources.configuration.locales[0]
        else resources.configuration.locale

private fun Context.selectedLanguage(): String {
    val saved = appearance.getString("language", null)?.takeIf { it in supportedLanguages }.orEmpty()
    if (Build.VERSION.SDK_INT < 33) return saved
    return try {
        val manager = getSystemService(LocaleManager::class.java) ?: return saved
        val current = manager.applicationLocales[0]?.language
        // Migrate once. A choice already made in Android settings takes precedence.
        if (saved.isNotEmpty()) {
            if (current == null) manager.applicationLocales = LocaleList.forLanguageTags(saved)
            appearance.edit().remove("language").apply()
        }
        current ?: saved
    } catch (_: RuntimeException) {
        saved
    }
}

// Android 13+ handles activity recreation. Earlier releases use our local preference.
internal fun Context.setLanguage(tag: String): Boolean {
    if (Build.VERSION.SDK_INT >= 33) {
        try {
            val manager = getSystemService(LocaleManager::class.java)
            if (manager != null) {
                manager.applicationLocales = LocaleList.forLanguageTags(tag)
                appearance.edit().remove("language").apply()
                return true
            }
        } catch (_: RuntimeException) {
            // Keep the in-app picker usable if the device's language service is unavailable.
        }
    }
    appearance.edit().putString("language", tag).apply()
    return false
}

private fun Context.preferredLocale(): Locale {
    val language = selectedLanguage()
    fun matches(locale: Locale) = if (language.isEmpty()) locale.language in supportedLanguages
        else locale.language == language
    if (matches(appLocale)) return appLocale
    if (Build.VERSION.SDK_INT >= 24) {
        val locales = resources.configuration.locales
        for (i in 1 until locales.size()) if (matches(locales[i])) return locales[i]
    }
    return if (language in supportedLanguages) Locale.forLanguageTag(language) else Locale.ENGLISH
}

fun Context.withPreferences(): Context {
    val prefs = appearance
    val change = Configuration()
    val locale = preferredLocale()
    if (locale != appLocale) change.setLocale(locale)
    change.uiMode = when (prefs.getString("theme", "system")) {
        "light" -> Configuration.UI_MODE_NIGHT_NO
        "dark" -> Configuration.UI_MODE_NIGHT_YES
        else -> 0
    }
    return if (locale == appLocale && change.uiMode == 0) this else createConfigurationContext(change)
}

private enum class Palette(val title: Int, val swatch: Int, val style: Int) {
    JADE(R.string.pref_jade, R.color.swatch_jade, R.style.PaletteJade),
    BLUE(R.string.pref_blue, R.color.swatch_blue, R.style.PaletteBlue),
    CHERRY(R.string.pref_red, R.color.swatch_cherry, R.style.PaletteCherry),
    HONEY(R.string.pref_gold, R.color.swatch_honey, R.style.PaletteHoney),
    IRIS(R.string.pref_violet, R.color.swatch_iris, R.style.PaletteIris)
}

private fun Context.palette(): Palette {
    val name = appearance.getString("palette", null)
    return Palette.entries.firstOrNull { it.name == name } ?: Palette.JADE
}

fun Context.paletteColor(id: Int): Int {
    val attr = when (id) {
        R.color.brand -> android.R.attr.colorAccent
        R.color.tint -> R.attr.softAccent
        R.color.page -> R.attr.pageColor
        else -> return getColor(id)
    }
    val color = TypedValue()
    return if (theme.resolveAttribute(attr, color, true)) color.data else getColor(id)
}

internal fun Context.applyPalette() {
    theme.applyStyle(palette().style, true)
}

@Suppress("DEPRECATION")
fun MainActivity.applyAppearance() {
    applyPalette()
    val color = paletteColor(R.color.page)
    window.setBackgroundDrawable(ColorDrawable(color))
    window.statusBarColor = color
    if (Build.VERSION.SDK_INT >= 26) window.navigationBarColor = color
    val light = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK != Configuration.UI_MODE_NIGHT_YES
    var flags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
    if (Build.VERSION.SDK_INT >= 26) flags = flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
    val old = window.decorView.systemUiVisibility
    window.decorView.systemUiVisibility = if (light) old or flags else old and flags.inv()
}

val Context.use24Hours get() = appearance.getString("clock", "24") != "12"

private fun Context.timeFormat(seconds: Boolean): DateTimeFormatter {
    val full = use24Hours
    val pattern = (if (full) "HH:mm" else "h:mm") +
        (if (seconds) ":ss" else "") + (if (full) "" else " a")
    return DateTimeFormatter.ofPattern(pattern, appLocale)
}

fun Context.timeLabel(minutes: Int) =
    LocalTime.ofSecondOfDay(minutes % DAY_MINUTES * 60L).format(timeFormat(false))

fun Context.clockLabel(time: ZonedDateTime, seconds: Boolean = true): String =
    time.format(timeFormat(seconds))

fun MainActivity.settingsButton() = ImageButton(this).apply {
    setImageResource(R.drawable.ic_settings)
    setColorFilter(paletteColor(R.color.brand))
    scaleType = ImageView.ScaleType.CENTER
    backgroundTintList = null
    contentDescription = getString(R.string.pref_title)
    if (Build.VERSION.SDK_INT >= 26) tooltipText = contentDescription
    rounded(R.color.panel, 24, true)
    pad(0)
    setOnClickListener { preferencesPage() }
}

private fun MainActivity.choose(key: String, value: String) {
    if (appearance.getString(key, null) == value) return
    appearance.edit().putString(key, value).apply()
    recreate()
}

// Keep the circles and checkmark centred even when each touch target is wider than it is tall.
private fun Context.swatch(color: Int, checked: Boolean): LayerDrawable {
    val dot = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setSize(dp(36), dp(36))
        setColor(color)
    }
    val layers = if (checked) {
        val ring = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setSize(dp(46), dp(46))
            setColor(Color.TRANSPARENT)
            setStroke(dp(2), color)
        }
        val check = requireNotNull(getDrawable(R.drawable.ic_swatch_check))
        LayerDrawable(arrayOf(ring, dot, check))
    } else LayerDrawable(arrayOf(dot))
    for (i in 0 until layers.numberOfLayers) layers.setLayerGravity(i, Gravity.CENTER)
    return layers
}

fun MainActivity.preferencesPage() {
    val body = page(settings = true)
    pageHeader(body, getString(R.string.pref_title))
    body.label(getString(R.string.pref_auto), 14, 10, R.color.muted)
    val display = body.panel(top = 16)
    display.sectionTitle(R.drawable.ic_pref_theme, getString(R.string.pref_theme))
    val modes = listOf("system", "light", "dark")
    display.put(choices(listOf(R.string.pref_system, R.string.pref_light, R.string.pref_dark),
        modes.indexOf(appearance.getString("theme", "system")), surface = R.color.page) {
        choose("theme", modes[it])
    }, 10)
    val selected = palette()
    val caption = display.put(stack(row = true), 16)
    caption.label(getString(R.string.pref_color), 16, bold = true)
    caption.put(stack(), width = 0, weight = 1f, left = 8)
        .label(getString(selected.title), 14, color = R.color.brand, bold = true).gravity = Gravity.END
    val swatches = display.put(RadioGroup(this).apply {
        orientation = RadioGroup.HORIZONTAL
        isBaselineAligned = false
    }, 8)
    for (color in Palette.entries) {
        val button = RadioButton(this).apply {
            id = View.generateViewId()
            buttonDrawable = null
            backgroundTintList = null
            gravity = Gravity.CENTER
            contentDescription = getString(color.title)
            if (Build.VERSION.SDK_INT >= 26) tooltipText = contentDescription
            isChecked = color == selected
            minWidth = 0
            pad(0)
            background = swatch(getColor(color.swatch), isChecked)
            setOnClickListener { if (color != selected) choose("palette", color.name) }
        }
        swatches.addView(button, RadioGroup.LayoutParams(0, dp(50), 1f))
    }
    val language = body.panel()
    language.sectionTitle(R.drawable.ic_language, getString(R.string.pref_language))
    val languages = listOf("") + supportedLanguages
    val names = languages.map { tag ->
        if (tag.isEmpty()) getString(R.string.pref_device_language)
        else Locale.forLanguageTag(tag).let { locale ->
            locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }
        }
    }.toTypedArray()
    var index = languages.indexOf(selectedLanguage()).coerceAtLeast(0)
    lateinit var languageButton: android.widget.Button
    languageButton = language.put(action(names[index]) {
        AlertDialog.Builder(this).setTitle(R.string.pref_language)
            .setSingleChoiceItems(names, index) { dialog, which ->
                dialog.dismiss()
                if (which != index) {
                    index = which
                    languageButton.text = names[which]
                    if (!setLanguage(languages[which])) recreate()
                }
            }
            .setNegativeButton(R.string.action_cancel, null).showPanel()
    }.apply {
        expandIcon(8)
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        rounded(R.color.page, 14, true)
        pad(14, 9)
    }, 10)
    val clock = body.panel()
    clock.sectionTitle(R.drawable.ic_pref_time, getString(R.string.pref_clock))
    clock.put(choices(listOf(R.string.pref_long, R.string.pref_short), if (use24Hours) 0 else 1,
        surface = R.color.page) {
        choose("clock", if (it == 0) "24" else "12")
    }, 10)
    body.put(action(getString(R.string.privacy_title)) { privacyPolicy() }, 16)
    body.put(action(getString(R.string.about_title)) { aboutPage() }, 10)
}
