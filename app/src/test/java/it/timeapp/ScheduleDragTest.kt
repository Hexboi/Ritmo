package it.timeapp

import android.app.Activity
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.ScrollView
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config as RoboConfig

@RunWith(RobolectricTestRunner::class)
@RoboConfig(sdk = [35], qualifiers = "w360dp-h720dp-mdpi")
class ScheduleDragTest {
    private val controller = Robolectric.buildActivity(Activity::class.java).setup()
    private val activity = controller.get()
    private val scroll = ScrollView(activity)
    private val list = activity.stack()
    private val moves = mutableListOf<Pair<Int, Int>>()
    private var taps = 0
    private var down = 0L
    private val main = shadowOf(Looper.getMainLooper())

    @Before fun setUp() {
        scroll.addView(list)
        activity.setContentView(scroll, ViewGroup.LayoutParams(320, 360))
        for (height in listOf(80, 140, 80, 120, 100, 100, 100)) {
            val row = list.put(activity.stack(), top = 10, height = height)
            row.setOnClickListener { taps++ }
            row.enableScheduleDrag { from, to -> moves.add(from to to) }
        }
        main.idle()
    }

    @After fun close() { controller.pause().stop().destroy() }

    private fun touch(action: Int, y: Int) {
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) down = now
        val pos = IntArray(2)
        scroll.getLocationOnScreen(pos)
        val event = MotionEvent.obtain(down, now, action, 50f, pos[1] + y.toFloat(), 0)
        event.offsetLocation(0f, -pos[1].toFloat())
        scroll.dispatchTouchEvent(event)
        event.recycle()
        main.idle()
    }

    private fun hold(y: Int) {
        touch(MotionEvent.ACTION_DOWN, y)
        main.idleFor(ViewConfiguration.getLongPressTimeout() + 100L, TimeUnit.MILLISECONDS)
    }

    @Test fun tapAndOrdinaryScrollingDoNotReorder() {
        assertFalse(list.getChildAt(0).performLongClick())
        touch(MotionEvent.ACTION_DOWN, 50)
        touch(MotionEvent.ACTION_UP, 50)
        assertEquals(1, taps)
        touch(MotionEvent.ACTION_DOWN, 200)
        touch(MotionEvent.ACTION_MOVE, 120)
        touch(MotionEvent.ACTION_MOVE, 70)
        touch(MotionEvent.ACTION_CANCEL, 70)
        assertTrue(scroll.scrollY > 0)
        assertTrue(moves.isEmpty())
    }

    @Test fun moveAcrossUnequalRowsCommitsOnceOnRelease() {
        hold(50)
        touch(MotionEvent.ACTION_MOVE, 280)
        assertEquals(-90f, list.getChildAt(2).translationY)
        assertTrue(moves.isEmpty())
        touch(MotionEvent.ACTION_UP, 280)
        assertEquals(listOf(0 to 2), moves)
        assertEquals(0, taps)
        assertEquals(0f, list.getChildAt(2).translationY)
    }

    @Test fun cancelRestoresPositionsAndNextDragCanMoveUp() {
        hold(280)
        touch(MotionEvent.ACTION_MOVE, 60)
        assertEquals(90f, list.getChildAt(0).translationY)
        touch(MotionEvent.ACTION_CANCEL, 60)
        assertTrue(moves.isEmpty())
        assertEquals(0f, list.getChildAt(0).translationY)
        hold(280)
        touch(MotionEvent.ACTION_MOVE, 60)
        touch(MotionEvent.ACTION_UP, 60)
        assertEquals(listOf(2 to 0), moves)
    }

    @Test fun edgeScrollingStopsOnRelease() {
        hold(170)
        touch(MotionEvent.ACTION_MOVE, 355)
        main.idleFor(200, TimeUnit.MILLISECONDS)
        assertTrue(scroll.scrollY > 0)
        touch(MotionEvent.ACTION_UP, 355)
        val stopped = scroll.scrollY
        main.idleFor(200, TimeUnit.MILLISECONDS)
        assertEquals(stopped, scroll.scrollY)
        assertEquals(1, moves.size)
    }
}
