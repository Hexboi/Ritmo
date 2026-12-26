package it.timeapp

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.VectorDrawable
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config as RoboConfig
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LauncherIconTest {
    private val app get() = RuntimeEnvironment.getApplication()

    private fun render(name: String, icon: Drawable, size: Int = 512) {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        icon.setBounds(0, 0, size, size)
        icon.draw(Canvas(bitmap))
        val opaque = (0 until size).sumOf { y ->
            (0 until size).count { x -> Color.alpha(bitmap.getPixel(x, y)) > 240 }
        }
        assertTrue("$name has $opaque opaque pixels", opaque > size * size / 10)
        val file = File("build/screens/$name.png")
        file.parentFile?.mkdirs()
        file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
    }

    @Test @RoboConfig(sdk = [35])
    fun adaptiveAndThemedMarksFitManufacturerMasks() {
        val icon = app.getDrawable(R.mipmap.ic_launcher) as AdaptiveIconDrawable
        render("launcher-adaptive", icon)
        render("launcher-small", icon, 48)
        val mark = requireNotNull(icon.monochrome)
        mark.setTint(Color.WHITE)
        // Android displays the center 72 dp of the adaptive 108 dp canvas.
        val bitmap = Bitmap.createBitmap(432, 432, Bitmap.Config.ARGB_8888)
        mark.setBounds(0, 0, 432, 432)
        mark.draw(Canvas(bitmap))
        for (y in 0 until 432) for (x in 0 until 432) {
            if (Color.alpha(bitmap.getPixel(x, y)) > 0) {
                assertTrue((x - 216) * (x - 216) + (y - 216) * (y - 216) <= 132 * 132)
            }
        }
        bitmap.recycle()
        render("launcher-themed", mark)
        render("launcher", LayerDrawable(arrayOf(app.getDrawable(R.drawable.ic_launcher_background),
            app.getDrawable(R.drawable.ic_clock))))
    }

    @Test @RoboConfig(sdk = [23, 25])
    fun legacyLauncherUsesBothLayers() {
        // Native rasterization in Robolectric starts at API 26. Check the actual pre-O resources here.
        val icon = app.getDrawable(R.mipmap.ic_launcher) as LayerDrawable
        icon.setBounds(0, 0, 48, 48)
        assertTrue(icon.numberOfLayers == 2)
        assertTrue(icon.getDrawable(0) is GradientDrawable)
        assertTrue(icon.getDrawable(1) is VectorDrawable)
        for (i in 0..1) assertTrue(icon.getDrawable(i).bounds == icon.bounds)
    }
}
