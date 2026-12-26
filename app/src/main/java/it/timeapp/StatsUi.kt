package it.timeapp

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.ceil

internal fun LinearLayout.statsEmpty(message: Int) = with(context) {
    val card = panel()
    card.pad(18, 24)
    card.gravity = Gravity.CENTER_HORIZONTAL
    card.put(ImageView(context).apply {
        setImageResource(R.drawable.ic_stats)
        setColorFilter(paletteColor(R.color.brand))
        rounded(R.color.tint, 26)
        pad(13)
    }, width = dp(52), height = dp(52))
    card.label(getString(R.string.stats_empty_title), 19, 10, bold = true).gravity = Gravity.CENTER
    card.label(getString(message), 15, 5, R.color.muted).gravity = Gravity.CENTER
}

// Draw only when the page is visible. Long counts and enlarged text can use the full column.
internal fun LinearLayout.activeDays(active: Int, days: Int) = with(context) {
    val column = put(stack(), width = 0, weight = 1f, left = 6)
    column.gravity = Gravity.CENTER_HORIZONTAL
    val count = "$active / $days"
    val ring = object : TextView(context) {
        private val track = paletteColor(R.color.tint)
        private val brand = paletteColor(R.color.brand)
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = dp(5).toFloat()
        }

        override fun onDraw(canvas: Canvas) {
            val radius = (minOf(width, height) - stroke.strokeWidth) / 2f
            if (paint.measureText(count) + dp(12) <= 2 * radius) {
                val x = width / 2f
                val y = height / 2f
                stroke.color = track
                canvas.drawCircle(x, y, radius, stroke)
                stroke.color = brand
                canvas.drawArc(x - radius, y - radius, x + radius, y + radius,
                    -90f, 360f * active / days, false, stroke)
            }
            super.onDraw(canvas)
        }
    }
    column.put(ring.apply {
        text = count
        textSize = 15f
        typeface = Typeface.DEFAULT_BOLD
        includeFontPadding = false
        setTextColor(paletteColor(R.color.brand))
        gravity = Gravity.CENTER
        val diameter = (ceil(paint.measureText(count)).toInt() + dp(18)).coerceIn(dp(76), dp(96))
        minimumHeight = diameter
        minimumWidth = diameter
    }, width = WRAP_CONTENT)
    column.label(getString(R.string.stats_active_days), 13, 5, R.color.muted).gravity = Gravity.CENTER
}
