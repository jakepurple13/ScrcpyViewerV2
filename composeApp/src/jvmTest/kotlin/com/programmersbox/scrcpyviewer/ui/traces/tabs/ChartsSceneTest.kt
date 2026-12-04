package com.programmersbox.scrcpyviewer.ui.traces.tabs

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.programmersbox.scrcpyviewer.ui.traces.tabs.common.ChartMinHeight
import com.programmersbox.scrcpyviewer.ui.traces.tabs.common.ChartPlotTag
import com.programmersbox.scrcpyviewer.ui.traces.tabs.common.ChartSeries
import com.programmersbox.scrcpyviewer.ui.traces.tabs.common.Histogram
import com.programmersbox.scrcpyviewer.ui.traces.tabs.common.HistogramBucket
import com.programmersbox.scrcpyviewer.ui.traces.tabs.common.LineChart
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertTrue

class ChartsSceneTest {
    private val ms = 1_000_000L

    /** Frame times: 0–40 ms in 8 buckets of 5 ms. */
    private val buckets = (0 until 8).map { i -> HistogramBucket(i * 5 * ms, (i + 1) * 5 * ms, listOf(40, 120, 300, 80, 20, 8, 3, 1)[i]) }

    private fun near(a: Color, b: Color) = abs(a.red - b.red) < 0.08f && abs(a.green - b.green) < 0.08f && abs(a.blue - b.blue) < 0.08f

    /** The budget line is drawn where its value falls on the time axis, in the error color, with its label. */
    @Test
    fun histogramMarkerDrawn() {
        val budget = 16.67 * ms
        for (marker in listOf(budget, null)) {
            var error = Color.Unspecified
            tabScene(
                520,
                content = {
                    error = MaterialTheme.colorScheme.error
                    Histogram(buckets, marker = marker, markerLabel = marker?.let { "16.7 ms budget" }, modifier = Modifier.fillMaxWidth())
                },
            ) {
                val plot = tagged(ChartPlotTag).single().bounds()
                val x = (plot.left + plot.width * (budget / (40.0 * ms))).roundToInt()
                // Any red pixel in a column or two around the budget's x, down the plot.
                val ys = (plot.top.roundToInt() + 2 until plot.bottom.roundToInt() - 2 step 6)
                val px = snapshot()
                val red = ys.any { y -> (x - 1..x + 1).any { near(px[it, y], error) } }
                if (marker != null) {
                    assertTrue(red, "budget line at x=$x in $plot")
                    assertTrue(text("16.7 ms budget").isNotEmpty(), "budget label")
                } else {
                    assertTrue(!red, "no line without a marker")
                }
            }
        }
    }

    @Test
    fun lineChartAt360KeepsMinHeight() {
        val series = listOf(
            ChartSeries("com.example.app", (0..10).map { it * 100 * ms to 100.0 + it * 12 }),
            ChartSeries("system_server", (0..10).map { it * 100 * ms to 220.0 - it * 4 }),
        )
        for (w in TabWidths) {
            tabScene(w, content = {
                Column(Modifier.fillMaxWidth()) {
                    LineChart(series, 0L..1_000 * ms, yLabel = { "${it.roundToInt()} MB" }, modifier = Modifier.fillMaxWidth())
                }
            }) {
                val plot = tagged(ChartPlotTag).single().bounds()
                assertTrue(plot.height >= ChartMinHeight.value - 0.5f, "$w: plot keeps its minimum height (${plot.height})")
                assertTrue(plot.width > 0f && plot.right <= w + 0.5f, "$w: inside ($plot)")
                assertTrue(text("com.example.app").isNotEmpty() && text("system_server").isNotEmpty(), "$w: legend")
                assertTextsFit(w, 700)
            }
        }
    }
}
