package it.timeapp

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager.LayoutParams
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config as RoboConfig
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@RoboConfig(sdk = [35], qualifiers = "w320dp-h640dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BlockOverlayTest {
    @Test fun landscapeFitsItsViewOnALargerScreen() {
        val service = Robolectric.setupService(LimitService::class.java)
        val ui = android.view.ContextThemeWrapper(service, R.style.AppTheme).apply { applyPalette() }
        val art = QuietLake(ui)
        art.layout(0, 0, 360, 230)
        val screen = Bitmap.createBitmap(360, 800, Bitmap.Config.ARGB_8888)
        art.draw(Canvas(screen))
        assertEquals(ui.paletteColor(R.color.page), screen.getPixel(180, 226))
        assertNotEquals(screen.getPixel(228, 107), screen.getPixel(55, 107))
        assertEquals(0, screen.getPixel(180, 240))
        screen.recycle()
        service.onDestroy()
    }

    private fun View.tree(): List<View> = if (this is ViewGroup)
        listOf(this) + (0 until childCount).flatMap { getChildAt(it).tree() } else listOf(this)

    private fun View.layoutOverlay() {
        shadowOf(Looper.getMainLooper()).idle()
        fun exact(dp: Int) = View.MeasureSpec.makeMeasureSpec(context.dp(dp), View.MeasureSpec.EXACTLY)
        measure(exact(320), exact(640))
        layout(0, 0, measuredWidth, measuredHeight)
    }

    @Test fun adaptiveIconFitsInsidePaddingAndMissingIconUsesTintedFallback() {
        val service = Robolectric.setupService(LimitService::class.java)
        val overlay = BlockOverlay(service) { it.run() }
        val now = ZonedDateTime.parse("2026-07-14T17:00:00Z")
        fun iconFor(pkg: String): ImageView {
            assertTrue(overlay.show(pkg, Block(BlockReason.SESSION, now, null), Rule(session = 10), {}, {}))
            val screen = requireNotNull(ShadowDialog.getLatestDialog().window).decorView
            screen.layoutOverlay()
            return screen.tree().filterIsInstance<ImageView>().single { it.paddingLeft > 0 }
        }
        try {
            val large = GradientDrawable().apply { setSize(3072, 3072) }
            shadowOf(service.packageManager).setApplicationIcon("example.large",
                AdaptiveIconDrawable(ColorDrawable(Color.RED), large))
            val icon = iconFor("example.large")
            val width = icon.width - icon.paddingLeft - icon.paddingRight
            val height = icon.height - icon.paddingTop - icon.paddingBottom
            assertTrue(width > 0 && height > 0)
            assertTrue(icon.drawable is AdaptiveIconDrawable && icon.drawable.intrinsicWidth > width)
            assertEquals(Rect(0, 0, width, height), icon.drawable.bounds)

            val fallback = iconFor("example.missing")
            assertNotNull(fallback.drawable)
            assertNotNull(fallback.colorFilter)
        } finally {
            overlay.hide()
            service.onDestroy()
        }
    }

    @Test fun anOldIconCannotReplaceTheNextBlockedApp() {
        val service = Robolectric.setupService(LimitService::class.java)
        val pending = mutableListOf<Runnable>()
        val overlay = BlockOverlay(service) { pending.add(it) }
        val block = Block(BlockReason.OPENS, ZonedDateTime.now(), null)
        fun show(pkg: String): ImageView {
            assertTrue(overlay.show(pkg, block, null, {}, {}))
            val screen = requireNotNull(ShadowDialog.getLatestDialog().window).decorView
            screen.layoutOverlay()
            return screen.tree().filterIsInstance<ImageView>().single { it.paddingLeft > 0 }
        }
        try {
            shadowOf(service.packageManager).setApplicationIcon("example.old", ColorDrawable(Color.RED))
            val first = show("example.old")
            assertNotNull(first.colorFilter)
            assertTrue(overlay.showing)
            val second = show("example.missing")
            pending.first().run()
            shadowOf(Looper.getMainLooper()).idle()
            assertNotNull(first.colorFilter)
            assertNotNull(second.colorFilter)
        } finally {
            overlay.hide()
            service.onDestroy()
        }
    }

    @Test fun modalPromptFollowsLanguageAndKeepsBothButtonsOnNarrowScreens() {
        val service = Robolectric.setupService(LimitService::class.java)
        val overlay = BlockOverlay(service)
        val pkg = "example.video"
        shadowOf(service.packageManager).installPackage(PackageInfo().apply {
            packageName = pkg
            applicationInfo = ApplicationInfo().apply {
                packageName = pkg
                nonLocalizedLabel = "Video"
            }
        })
        val now = ZonedDateTime.parse("2026-07-14T17:00:00Z")
        val block = Block(BlockReason.SESSION, now, now.plusMinutes(5))
        var closed = 0
        var allowed = 0
        for (language in supportedLanguages) {
            service.setLanguage(language)
            service.getSharedPreferences("appearance", 0).edit()
                .putString("theme", if (language == "en") "dark" else "light").apply()
            assertTrue(overlay.show(pkg, block, Rule(session = 10),
                { closed++; overlay.hide() }, { allowed++; overlay.hide() }))
            val dialog = ShadowDialog.getLatestDialog()
            val window = requireNotNull(dialog.window)
            assertTrue(overlay.showing)
            assertEquals(LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, window.attributes.type)
            assertEquals(0, window.attributes.flags and (LayoutParams.FLAG_NOT_TOUCHABLE or
                LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCH_MODAL))
            val ui = dialog.context
            assertEquals(language, ui.appLocale.language)
            val screen = window.decorView
            screen.layoutOverlay()
            val labels = screen.tree().filterIsInstance<TextView>()
            assertTrue(labels.any { it.text.toString() == "Video" })
            assertTrue(labels.any { it.text == ui.blockReason(block, Rule(session = 10)) })
            assertTrue(labels.any { it.text.toString() == ui.getString(R.string.overlay_today, ui.timeLabel(17 * 60 + 5)) })
            val close = labels.filterIsInstance<Button>().single { it.text == ui.getString(R.string.overlay_close) }
            val allow = labels.filterIsInstance<Button>().single { it.text == ui.getString(R.string.overlay_emergency) }
            assertSame(close.parent, allow.parent)
            assertTrue(close.width > 0 && allow.width > 0 && (close.right < allow.left || allow.right < close.left))
            assertTrue(close.height >= ui.dp(48) && close.height == allow.height)
            if (language in listOf("it", "en")) {
                val bitmap = Bitmap.createBitmap(screen.width, screen.height, Bitmap.Config.ARGB_8888)
                screen.draw(Canvas(bitmap))
                val file = File("build/screens/overlay-$language.png")
                file.parentFile?.mkdirs()
                file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                bitmap.recycle()
            }
            when (language) {
                "it" -> close.performClick()
                "en" -> allow.performClick()
                "fr" -> dialog.cancel()
                else -> overlay.hide()
            }
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(overlay.showing)
            allow.performClick()
        }
        assertEquals(2, closed)
        assertEquals(1, allowed)
        service.onDestroy()
    }
}
