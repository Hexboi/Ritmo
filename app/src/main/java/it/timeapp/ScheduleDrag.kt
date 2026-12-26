package it.timeapp

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView

// Keep native tap, long press and ScrollView interception until a drag starts.
@SuppressLint("ClickableViewAccessibility")
fun View.enableScheduleDrag(onMove: (from: Int, to: Int) -> Unit) {
    var downY = Float.NaN
    var drag: ScheduleDrag? = null
    setOnLongClickListener {
        if (downY.isNaN()) return@setOnLongClickListener false
        drag = ScheduleDrag(this, downY)
        true
    }
    setOnTouchListener { _, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> downY = event.rawY
            MotionEvent.ACTION_MOVE -> drag?.move(event.rawY)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                downY = Float.NaN
                val active = drag ?: return@setOnTouchListener false
                drag = null
                active.finish()
                if (event.actionMasked == MotionEvent.ACTION_UP && active.from != active.to) {
                    // Finish dispatch before the editor replaces the rows.
                    post { if (isAttachedToWindow) onMove(active.from, active.to) }
                }
            }
        }
        false
    }
}

private class ScheduleDrag(val row: View, val downY: Float) : Runnable {
    private val list = row.parent as LinearLayout
    private val scroll = generateSequence(list.parent) { it.parent }.filterIsInstance<ScrollView>().firstOrNull()
    private val startScroll = scroll?.scrollY ?: 0
    private val screen = IntArray(2)
    private val gap = (row.layoutParams as LinearLayout.LayoutParams).let {
        (row.height + it.topMargin + it.bottomMargin).toFloat()
    }
    private var fingerY = downY
    val from = list.indexOfChild(row)
    var to = from
        private set

    init {
        list.requestDisallowInterceptTouchEvent(true)
        row.translationZ = row.context.dp(8).toFloat()
        row.alpha = .9f
        scroll?.getLocationOnScreen(screen)
    }

    fun move(y: Float) {
        fingerY = y
        row.removeCallbacks(this)
        val delta = y - downY + ((scroll?.scrollY ?: 0) - startScroll)
        row.translationY = delta.coerceIn((list.getChildAt(0).top - row.top).toFloat(),
            (list.getChildAt(list.childCount - 1).bottom - row.bottom).toFloat())

        // Cross the next card's midpoint with the leading edge, even for unequal heights.
        val direction = if (delta < 0) -1 else 1
        val edge = row.y + if (direction > 0) row.height else 0
        var index = from
        while (true) {
            val next = list.getChildAt(index + direction) ?: break
            if ((edge - next.top - next.height / 2f) * direction < 0) break
            index += direction
        }
        if (index != to) {
            to = index
            for (i in 0 until list.childCount) {
                if (i != from) list.getChildAt(i).translationY = when {
                    i in (from + 1)..to -> -gap
                    i in to until from -> gap
                    else -> 0f
                }
            }
        }
        if (scroll != null && delta == row.translationY) {
            val local = y - screen[1]
            val margin = row.context.dp(48)
            if (local < margin || local > scroll.height - margin) row.postOnAnimation(this)
        }
    }

    override fun run() {
        if (scroll == null || !row.isAttachedToWindow) return
        val step = row.context.dp(6)
        val before = scroll.scrollY
        scroll.scrollBy(0, if (fingerY < screen[1] + scroll.height / 2) -step else step)
        if (before != scroll.scrollY) move(fingerY)
    }

    fun finish() {
        row.removeCallbacks(this)
        row.translationZ = 0f
        row.alpha = 1f
        row.isPressed = false
        for (i in 0 until list.childCount) list.getChildAt(i).translationY = 0f
        list.requestDisallowInterceptTouchEvent(false)
    }
}
