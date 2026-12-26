package it.timeapp

import android.graphics.text.LineBreaker
import android.os.Build
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import java.io.IOException
import java.util.Locale

internal enum class AboutSection(val title: Int, val file: String? = null) {
    OVERVIEW(R.string.about_title),
    LICENSE(R.string.about_license, "LICENSE"),
    NOTICE(R.string.about_notice, "NOTICE"),
    THIRD_PARTY(R.string.about_third_party, "THIRD-PARTY-NOTICES.md"),
    APACHE(R.string.about_apache, "LICENSE-APACHE-2.0.txt"),
    DESUGAR(R.string.about_desugar, "LICENSE-DESUGAR.txt")
}

internal fun MainActivity.aboutPage(section: AboutSection = AboutSection.OVERVIEW) {
    val body = page()
    aboutSection = section
    val title = getString(section.title)
    pageHeader(body, title)
    if (Build.VERSION.SDK_INT >= 28) body.accessibilityPaneTitle = title

    if (section.file != null) {
        // Keep the original text intact, including URLs, without launching external apps.
        val text = try {
            assets.open("licenses/${section.file}").bufferedReader().use { it.readText() }
        } catch (_: IOException) {
            body.panel().label(getString(R.string.about_unavailable), color = R.color.warning)
            return
        }
        body.panel().label(text, 16).apply {
            textLocale = Locale.ENGLISH
            if (Build.VERSION.SDK_INT >= 29) breakStrategy = LineBreaker.BREAK_STRATEGY_SIMPLE
            setLineSpacing(0f, 1.16f)
            setTextIsSelectable(true)
        }
        body.put(action(getString(R.string.stats_back)) { navigateBack() }, 12)
        return
    }

    val info = body.panel(top = 16)
    val brand = info.put(stack(row = true))
    brand.put(ImageView(this).apply {
        displayIcon(getDrawable(R.mipmap.ic_launcher))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }, width = dp(50), height = dp(50))
    val heading = brand.put(stack(), width = 0, weight = 1f, left = 12)
    heading.label(getString(R.string.app_name), 21, bold = true)
    installedVersion()?.let { heading.label(getString(R.string.about_version, it), 15, 2, R.color.muted) }
    info.label(getString(R.string.about_summary), 15, 14)
    body.label(getString(R.string.about_originals), 18, 20, bold = true).apply {
        if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
    }
    for (document in AboutSection.entries) {
        if (document.file == null) continue
        body.put(action(getString(document.title)) { aboutPage(document) }.apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            rounded(R.color.panel, 16, true)
            pad(14, 12)
            val arrow = getDrawable(R.drawable.ic_chevron)?.mutate()
            arrow?.setTint(currentTextColor)
            setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, arrow, null)
            compoundDrawablePadding = dp(8)
        }, 10)
    }
}
