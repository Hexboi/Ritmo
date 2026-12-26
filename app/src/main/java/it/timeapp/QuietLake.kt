package it.timeapp

import android.animation.ArgbEvaluator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.View

// All shapes share one canvas. No bitmaps, animation clock or drawing while the screen is idle.
internal class QuietLake(context: Context, private val banner: Boolean) : View(context) {
    constructor(context: Context) : this(context, false)

    private val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
        Configuration.UI_MODE_NIGHT_YES
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val page = context.paletteColor(R.color.page)
    private val tint = context.paletteColor(R.color.tint)
    private val accent = context.paletteColor(R.color.brand)
    private val light = if (night) 0xfff1f5ee.toInt() else 0xfffff6ca.toInt()
    private val colors = ArgbEvaluator()
    private fun mix(from: Int, to: Int, amount: Float) = colors.evaluate(amount, from, to) as Int
    private val horizon = if (night) mix(tint, accent, .34f) else 0xffffe8cd.toInt()
    private val sky = LinearGradient(0f, 0f, 0f, 143f,
        if (night) mix(page, tint, .5f) else mix(tint, accent, .29f), horizon, Shader.TileMode.CLAMP)
    private val water = LinearGradient(0f, 145f, 0f, 219f, mix(horizon, light, .24f),
        if (night) tint else mix(tint, accent, .5f), Shader.TileMode.CLAMP)
    private val fade = if (banner) LinearGradient(138f, 0f, 260f, 0f,
        tint, tint and 0x00ffffff, Shader.TileMode.CLAMP) else null

    override fun onDraw(canvas: Canvas) = with(canvas) {
        val sx = this@QuietLake.width / 360f
        val sy = this@QuietLake.height / 230f
        if (sx <= 0f || sy <= 0f) return
        save()
        if (banner && !isHardwareAccelerated) {
            // Software canvases do not apply the parent outline.
            path.rewind()
            val r = context.dp(24).toFloat()
            path.addRoundRect(0f, 0f, this@QuietLake.width.toFloat(), this@QuietLake.height.toFloat(),
                r, r, Path.Direction.CW)
            clipPath(path)
        }
        scale(sx, sy)
        ink.shader = sky
        drawRect(0f, 0f, 360f, 230f, ink)
        ink.shader = null
        val sun = if (banner) 258f else 228f
        val radius = 26f * minOf(sx, sy)
        for (i in 3 downTo 0) {
            ink.color = if (i == 0) light else 0x22fff8db
            val r = radius * (1f + .41f * i)
            drawOval(sun - r / sx, 107f - r / sy, sun + r / sx, 107f + r / sy, ink)
        }
        if (night) {
            for (i in 1..36) {
                ink.color = if (i % 3 == 0) light else 0x88ffffff.toInt()
                drawCircle((i * 73 % 353).toFloat(), 22f + i * 31 % 94, .55f + (i % 4) * .17f, ink)
            }
        } else {
            ink.color = mix(accent, page, .3f)
            for (i in 0..2) {
                val x = 81f + i * 19f
                val y = if (i == 1) 76f else 84f - i
                path.rewind()
                path.moveTo(x - 7, y - 2)
                path.quadTo(x - 3, y - 3, x, y)
                path.quadTo(x + 2, y - 4, x + 7, y - 4)
                path.quadTo(x + 3, y - 3, x, y + 2)
                path.close()
                drawPath(path, ink)
            }
        }

        fun hill(color: Int, ridge: Path.() -> Unit) {
            ink.color = color
            path.rewind()
            path.moveTo(0f, 230f)
            path.ridge()
            path.lineTo(360f, 230f)
            path.close()
            drawPath(path, ink)
        }
        val near = if (night) mix(tint, page, .35f) else mix(accent, 0xff0f2430.toInt(), .25f)
        hill(mix(horizon, near, .25f)) {
            lineTo(0f, 126f)
            cubicTo(68f, 150f, 103f, 91f, 149f, 107f)
            cubicTo(204f, 127f, 219f, 138f, 274f, 107f)
            quadTo(308f, 87f, 360f, 101f)
        }
        hill(mix(horizon, near, .50f)) {
            lineTo(0f, 104f)
            cubicTo(78f, 84f, 110f, 137f, 178f, 140f)
            cubicTo(246f, 141f, 305f, 102f, 360f, 128f)
        }
        ink.shader = water
        drawRect(0f, 145f, 360f, 230f, ink)
        ink.shader = null
        for (i in 0..12) {
            val x = sun - 2f + i * 17 % 31 - 15
            val y = 147f + i * 3f
            val half = 4f + (i * 7 % 13)
            ink.color = if (night) 0x66ffffff else 0x99fffbdc.toInt()
            drawRoundRect(x - half, y, x + half, y + 1.1f, 1f, 1f, ink)
        }
        hill(mix(horizon, near, .72f)) {
            lineTo(0f, 113f)
            cubicTo(84f, 109f, 69f, 146f, 180f, 156f)
            quadTo(138f, 161f, 48f, 164f)
            lineTo(48f, 208f)
            lineTo(308f, 208f)
            lineTo(308f, 156f)
            lineTo(248f, 152f)
            cubicTo(289f, 148f, 310f, 115f, 360f, 110f)
        }
        hill(near) {
            lineTo(0f, 140f)
            cubicTo(74f, 142f, 97f, 192f, 189f, 197f)
            cubicTo(240f, 184f, 302f, 130f, 360f, 136f)
        }
        for (i in 0..18) {
            val x = if (i < 9) 4f + i * 8 else 360f - (i - 9) * 8
            val y = 146f + minOf(x, 360f - x) * .36f
            val size = 10f + (i * 17 % 19) + if (x < 27 || x > 340) 13f else 0f
            path.rewind()
            path.moveTo(x, y - size)
            for (side in -1..1 step 2) {
                path.lineTo(x + size * .14f * side, y - size * .48f)
                path.lineTo(x + size * .08f * side, y - size * .50f)
                path.lineTo(x + size * .23f * side, y + 2)
                path.lineTo(x, y + 2)
                path.moveTo(x, y - size)
            }
            drawPath(path, ink)
        }
        if (fade != null) {
            ink.shader = fade
            drawRect(0f, 0f, 360f, 230f, ink)
        } else hill(page) {
            lineTo(0f, 186f)
            cubicTo(103f, 219f, 257f, 219f, 360f, 186f)
        }
        restore()
    }
}
