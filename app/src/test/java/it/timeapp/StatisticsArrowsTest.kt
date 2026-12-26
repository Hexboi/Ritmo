package it.timeapp

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.view.View
import android.widget.ImageButton
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config as RoboConfig
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@RoboConfig(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StatisticsArrowsTest {
    @Test fun allFiveArrowsAreCenteredInsideTheirButtons() {
        val today = LocalDate.of(2026, 12, 20)
        Store.save(RuntimeEnvironment.getApplication(), Config(mapOf(
            "example.video" to Rule(daily = 30), "example.musica" to Rule(daily = 60)
        )))
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            with(controller.get()) {
                StatisticsPage(this, page(), today).show(listOf(
                    DailyUsage("example.video", today.minusDays(1), 840_000L, 1),
                    DailyUsage("example.musica", today, 180_000L, 2)
                ))
                val root = window.decorView
                fun exact(px: Int) = View.MeasureSpec.makeMeasureSpec(px, View.MeasureSpec.EXACTLY)
                root.measure(exact(720), exact(1600))
                root.layout(0, 0, 720, 1600)
                for (id in listOf(R.string.stats_back, R.string.stats_prev, R.string.stats_next,
                    R.string.stats_prev_bar, R.string.stats_next_bar)) {
                    val label = getString(id)
                    val views = arrayListOf<View>()
                    root.findViewsWithText(views, label, View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
                    val button = views.filterIsInstance<ImageButton>().single { it.contentDescription == label }
                    button.checkCenter(label, dp(48))
                }
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun ImageButton.checkCenter(label: String, size: Int) {
        assertEquals(label, size, width)
        assertEquals(label, size, height)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        draw(canvas)
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        // Compare the rendered button to its background to isolate even a disabled arrow.
        bitmap.eraseColor(Color.TRANSPARENT)
        requireNotNull(background).draw(canvas)
        val bubble = Rect()
        val arrow = Rect()
        for (y in 0 until height) for (x in 0 until width) {
            val base = bitmap.getPixel(x, y)
            if (Color.alpha(base) > 0) bubble.union(x, y, x + 1, y + 1)
            if (pixels[y * width + x] != base) arrow.union(x, y, x + 1, y + 1)
        }
        bitmap.recycle()
        assertTrue("$label $arrow", !arrow.isEmpty && bubble.contains(arrow) && arrow.width() < bubble.width())
        assertEquals(label, bubble.exactCenterX(), arrow.exactCenterX(), 1.5f)
        assertEquals(label, bubble.exactCenterY(), arrow.exactCenterY(), 1.5f)
    }
}
