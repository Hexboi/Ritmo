package it.timeapp

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

// StatisticsPage supplies the actual series at construction. This view is never inflated from XML.
@SuppressLint("ViewConstructor")
class UsageChart(
    context: Context,
    private val values: List<Long?>,
    private val labels: List<String>,
    selected: Int,
    private val imported: List<Long>? = null,
    private val onSelect: (Int) -> Unit
) : View(context) {
    init {
        require(values.size == labels.size && selected in values.indices)
        require(imported == null || imported.size == values.size)
        // The accompanying summary and previous/next buttons expose every value to TalkBack.
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isClickable = true
    }

    private val dp = resources.displayMetrics.density
    private val accent = context.paletteColor(R.color.brand)
    private val tint = context.paletteColor(R.color.tint)
    private val muted = context.paletteColor(R.color.muted)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = .8f * dp
        textAlign = Paint.Align.CENTER
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, resources.displayMetrics)
        typeface = Typeface.DEFAULT_BOLD
    }
    // One repeating pattern for all Android data, clipped to the imported part of each bar.
    private val stripes = if (imported?.any { it > 0 } != true) null else Paint(Paint.ANTI_ALIAS_FLAG).apply {
        val panel = context.paletteColor(R.color.panel)
        val clear = panel and 0x00ffffff
        shader = LinearGradient(0f, 0f, 4 * dp, 4 * dp,
            intArrayOf(clear, panel, panel, clear, clear), floatArrayOf(0f, .09f, .25f, .34f, 1f),
            Shader.TileMode.REPEAT)
        alpha = 150
    }
    private val halfLabels = FloatArray(labels.size) { paint.measureText(labels[it]) * .5f + 6 * dp }
    private val labelSpan = halfLabels.max() * 2 + 2 * dp
    private val labelHeight = paint.descent() - paint.ascent()
    private val labelDescent = paint.descent()
    private val peak = values.maxOf { it ?: 0L }.coerceAtLeast(1L).toFloat()
    private var current = selected
    private var first = 0f
    private var step = 1f
    private var stride = 1
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = Float.NaN
    private var downY = 0f

    fun select(index: Int) {
        if (index !in values.indices || index == current) return
        current = index
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        // Reserve room for the first and last labels. Hit testing uses the same centres.
        first = maxOf(w.toFloat() / values.size, labelSpan.coerceAtMost(w * .5f)) / 2
        step = if (values.size == 1) w.toFloat() else (w - 2 * first) / values.lastIndex
        stride = ceil(labelSpan / step).toInt().coerceAtLeast(1)
    }

    override fun onDraw(canvas: Canvas) {
        val baseline = height - 6 * dp - labelDescent
        val bottom = height - 21 * dp - labelHeight
        val top = 8 * dp
        if (bottom <= top) return
        val half = minOf(16 * dp, step * .30f)
        val radius = minOf(7 * dp, half)
        paint.color = muted
        for (i in 0..4) {
            val y = top + (bottom - top) * i / 4
            paint.alpha = if (i == 4) 54 else 25
            canvas.drawLine(0f, y, width.toFloat(), y, paint)
        }
        for (i in values.indices) {
            val centre = first + i * step
            val active = i == current
            val value = values[i]
            paint.color = if (!active && value == null) muted else accent
            if (value == null) {
                if (!active) paint.alpha = 132
                val mark = minOf(4 * dp, half)
                canvas.drawRoundRect(centre - mark, bottom - 4 * dp, centre + mark, bottom - 2.5f * dp,
                    dp, dp, paint)
            } else if (value > 0) {
                if (!active) paint.alpha = 116
                val bar = maxOf(3 * dp, value / peak * (bottom - top))
                canvas.drawRoundRect(centre - half, bottom - bar, centre + half, bottom, radius, radius, paint)
                val android = imported?.get(i) ?: 0L
                if (stripes != null && android > 0) {
                    canvas.save()
                    canvas.clipRect(centre - half, bottom - bar * android / value, centre + half, bottom)
                    canvas.drawRoundRect(centre - half, bottom - bar, centre + half, bottom, radius, radius, stripes)
                    canvas.restore()
                }
            } else {
                if (!active) paint.alpha = 155
                canvas.drawCircle(centre, bottom - 3 * dp, minOf(2.5f * dp, half), paint)
            }
            val tick = i == values.lastIndex || (i % stride == 0 && values.lastIndex - i >= stride)
            if (active || (tick && abs(current - i) >= stride)) {
                val pad = halfLabels[i].coerceAtMost(width * .5f)
                val x = centre.coerceIn(pad, width - pad)
                if (active) {
                    paint.color = tint
                    canvas.drawRoundRect(x - pad, bottom + 11 * dp, x + pad, height - 2 * dp,
                        labelHeight, labelHeight, paint)
                }
                paint.color = if (active) accent else muted
                paint.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                canvas.drawText(labels[i], x, baseline, paint)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                if (abs(event.y - downY) > slop || abs(event.x - downX) > slop) downX = Float.NaN
                if (event.actionMasked == MotionEvent.ACTION_UP && !downX.isNaN()) {
                    select(((event.x - first) / step).roundToInt().coerceIn(values.indices))
                    downX = Float.NaN
                    performClick()
                }
            }
            else -> downX = Float.NaN
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        onSelect(current)
        return true
    }
}
