package it.timeapp

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.MotionEvent
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config as RoboConfig
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@RoboConfig(sdk = [35], qualifiers = "w360dp-h720dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UsageChartTest {
    private val context = RuntimeEnvironment.getApplication()
    private val selected = mutableListOf<Int>()

    private fun chart(values: List<Long?>, labels: List<String>) =
        UsageChart(context, values, labels, 0) { selected.add(it) }.apply {
            layout(0, 0, 300, 185)
        }

    private fun UsageChart.image(): Bitmap =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { draw(Canvas(it)) }

    private fun UsageChart.touch(action: Int, x: Int, y: Int = 90) {
        val event = MotionEvent.obtain(0, 0, action, x.toFloat(), y.toFloat(), 0)
        dispatchTouchEvent(event)
        event.recycle()
    }

    private fun UsageChart.tap(x: Int) {
        touch(MotionEvent.ACTION_DOWN, x)
        touch(MotionEvent.ACTION_UP, x)
    }

    @Test fun tapAndProgrammaticSelectionRedrawOnlyTheChosenBarInFullColour() {
        val chart = chart(listOf(4L, 3L, 2L), listOf("Lun", "Mar", "Mer"))
        val accent = context.paletteColor(R.color.brand)
        assertEquals(accent, chart.image().getPixel(50, 100))
        chart.tap(155)
        val tapped = chart.image()
        assertEquals(accent, tapped.getPixel(150, 100))
        assertNotEquals(accent, tapped.getPixel(50, 100))
        chart.select(2)
        assertEquals(accent, chart.image().getPixel(250, 100))
        assertEquals(listOf(1), selected)
    }

    @Test fun verticalScrollAndCancelLeaveSelectionAlone() {
        val chart = chart(listOf(100L, 200L), listOf("12", "13"))
        chart.touch(MotionEvent.ACTION_DOWN, 225)
        chart.touch(MotionEvent.ACTION_MOVE, 225, 15)
        chart.touch(MotionEvent.ACTION_UP, 225)
        chart.touch(MotionEvent.ACTION_DOWN, 225)
        chart.touch(MotionEvent.ACTION_CANCEL, 225)
        assertTrue(selected.isEmpty())
    }

    @Test fun onlyImportedPortionIsStripedAndMissingValuesStaySelectable() {
        val values = listOf(100L, null, 0L)
        val labels = listOf("1", "2", "3")
        val local = chart(values, labels).image()
        val mixed = UsageChart(context, values, labels, 0, listOf(50L, 0L, 0L)) { selected.add(it) }
        mixed.layout(0, 0, 300, 185)
        val marked = mixed.image()
        assertTrue((10..70).all { y -> local.getPixel(50, y) == marked.getPixel(50, y) })
        assertTrue((95..140).any { y -> local.getPixel(50, y) != marked.getPixel(50, y) })
        assertTrue((95..140).all { y -> local.getPixel(33, y) == marked.getPixel(33, y) })
        mixed.tap(150)
        assertEquals(listOf(1), selected)
    }

    @Test fun measuredZeroIsADotAndMissingDataIsAShortDashEvenWhenNotSelected() {
        val chart = chart(listOf(0L, null), listOf("1", "2"))
        fun Bitmap.markHeight(x: Int) = (115..155).count { Color.alpha(getPixel(x, it)) >= 90 }
        repeat(2) { index ->
            chart.select(index)
            val bitmap = chart.image()
            assertTrue(bitmap.markHeight(225) > 0)
            assertTrue(bitmap.markHeight(75) > bitmap.markHeight(225))
        }
    }

    @Test fun narrowChartWithLargeTextKeepsBothEndsReachableAndLabelsInsideTheView() {
        val large = context.createConfigurationContext(Configuration().apply { fontScale = 2f })
        val dense = UsageChart(large, List(180) { 1L }, List(180) { (1847 + it).toString() }, 0) {
            selected.add(it)
        }
        dense.layout(0, 0, 160, 185)
        for (x in listOf(159, 0)) {
            dense.tap(x)
            val bitmap = dense.image()
            assertTrue((155 until 185).all { bitmap.getPixel(x, it) == Color.TRANSPARENT })
        }
        assertEquals(listOf(179, 0), selected)
    }

    @Test @RoboConfig(qualifiers = "+night")
    fun denseEmptyChartAndSinglePeriodKeepTheEdgesSelectable() {
        val dense = chart(List(36) { 0L }, List(36) { (1991 + it).toString() })
        dense.tap(299)
        dense.image()
        dense.tap(0)
        dense.image()
        val one = chart(listOf(86_400_000L), listOf("2026"))
        one.tap(299)
        assertEquals(context.paletteColor(R.color.brand), one.image().getPixel(150, 90))
        assertEquals(listOf(35, 0, 0), selected)
    }
}
