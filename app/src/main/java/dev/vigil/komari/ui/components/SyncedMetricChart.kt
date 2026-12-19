package dev.vigil.komari.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.vigil.komari.domain.model.ChartTimeAxis
import dev.vigil.komari.ui.theme.VigilThemeTokens

/**
 * Synchronized time-axis chart for Node Detail.
 * Touch/drag on any chart updates the shared scrubIndex across all metric rows.
 * Gaps (null values) are hatched without interpolation.
 */
@Composable
fun SyncedMetricChart(
    primaryValues: List<Double?>,
    timestampsMs: List<Long>,
    modifier: Modifier = Modifier,
    secondaryValues: List<Double?>? = null,
    height: Dp = 56.dp,
    fixedMax: Double? = 100.0,
    primaryColor: Color? = null,
    secondaryColor: Color? = null,
    scrubIndex: Int? = null,
    highlightRangeMs: LongRange? = null,
    onScrubIndexChange: (Int?) -> Unit = {},
) {
    val colors = VigilThemeTokens.colors
    val pColor = primaryColor ?: colors.ink
    val sColor = secondaryColor ?: colors.inkMuted
    val currentScrubIndex = rememberUpdatedState(scrubIndex)
    var widthPx by remember { mutableFloatStateOf(1f) }
    val count = primaryValues.size
    val axis = remember(timestampsMs, count) { ChartTimeAxis(timestampsMs, count) }

    fun indexForX(x: Float): Int? {
        if (count <= 0 || widthPx <= 0f) return null
        if (count == 1) return 0
        val ratio = (x / widthPx).coerceIn(0f, 1f)
        return axis.nearest(ratio)
    }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(axis) {
                detectTapGestures { offset ->
                    val idx = indexForX(offset.x)
                    onScrubIndexChange(if (idx == currentScrubIndex.value) null else idx)
                }
            }
            .pointerInput(axis) {
                detectHorizontalDragGestures(
                    onDragStart = { offset -> onScrubIndexChange(indexForX(offset.x)) },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        onScrubIndexChange(indexForX(change.position.x))
                    },
                    onDragEnd = {},
                    onDragCancel = {},
                )
            },
    ) {
        val topPad = 4.dp.toPx()
        val bottomPad = 4.dp.toPx()
        val plotH = (size.height - topPad - bottomPad).coerceAtLeast(1f)
        val bottomY = size.height - bottomPad

        // Hairline baseline
        drawLine(
            color = colors.line,
            start = Offset(0f, bottomY),
            end = Offset(size.width, bottomY),
            strokeWidth = 1.dp.toPx(),
        )

        if (count == 0) {
            drawHatchRegion(0f, size.width, topPad, bottomY, colors.noDataHatch.copy(alpha = 0.6f))
            return@Canvas
        }

        fun xFor(index: Int) = axis.fraction(index) * size.width

        highlightRangeMs?.let(axis::highlight)?.let { (start, end) ->
            val minimum = 4.dp.toPx().coerceAtMost(size.width)
            val left = (start * size.width).coerceAtMost(size.width - minimum)
            val right = (end * size.width).coerceAtLeast(left + minimum)
            drawRect(colors.warnTint, Offset(left, topPad), Size(right - left, plotH))
        }

        // Compute scale
        val maxData = buildList {
            primaryValues.filterNotNull().maxOrNull()?.let(::add)
            secondaryValues?.filterNotNull()?.maxOrNull()?.let(::add)
        }.maxOrNull() ?: 1.0
        val yMax = (fixedMax ?: (maxData * 1.15)).coerceAtLeast(1.0)

        fun yFor(value: Double): Float {
            val ratio = (value / yMax).coerceIn(0.0, 1.0).toFloat()
            return bottomY - ratio * plotH
        }

        // Hatch missing gaps
        var gapStart = -1
        for (i in 0..count) {
            val missing = i < count && primaryValues[i] == null
            if (missing && gapStart == -1) {
                gapStart = i
            } else if (!missing && gapStart != -1) {
                val x0 = if (gapStart > 0) xFor(gapStart - 1) else 0f
                val x1 = if (i < count) xFor(i) else size.width
                drawHatchRegion(x0, x1, topPad, bottomY, colors.noDataHatch.copy(alpha = 0.5f))
                gapStart = -1
            }
        }

        // Secondary series (e.g. upload)
        secondaryValues?.let { sec ->
            drawSeriesPath(sec, ::xFor, ::yFor, sColor, 1.2.dp.toPx())
        }
        // Primary series
        drawSeriesPath(primaryValues, ::xFor, ::yFor, pColor, 1.6.dp.toPx())

        // Crosshair scrub indicator
        if (scrubIndex != null && scrubIndex in 0 until count) {
            val sx = xFor(scrubIndex)
            drawLine(
                color = colors.inkMuted,
                start = Offset(sx, 0f),
                end = Offset(sx, size.height),
                strokeWidth = 1.dp.toPx(),
            )
            primaryValues[scrubIndex]?.let { v ->
                drawCircle(
                    color = pColor,
                    radius = 3.dp.toPx(),
                    center = Offset(sx, yFor(v)),
                )
            }
            secondaryValues?.getOrNull(scrubIndex)?.let { v ->
                drawCircle(
                    color = sColor,
                    radius = 2.5.dp.toPx(),
                    center = Offset(sx, yFor(v)),
                )
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSeriesPath(
    values: List<Double?>,
    xFor: (Int) -> Float,
    yFor: (Double) -> Float,
    color: Color,
    strokeWidth: Float,
) {
    val path = Path()
    var started = false
    var lastValidIdx = -1
    var validInRun = 0
    values.forEachIndexed { idx, value ->
        if (value == null) {
            if (validInRun == 1 && lastValidIdx >= 0) {
                val x = xFor(lastValidIdx)
                drawCircle(color = color, radius = 2.dp.toPx(), center = Offset(x, yFor(values[lastValidIdx]!!)))
            }
            started = false
            validInRun = 0
        } else {
            val x = xFor(idx)
            val y = yFor(value)
            if (!started) {
                path.moveTo(x, y)
                started = true
            } else {
                path.lineTo(x, y)
            }
            lastValidIdx = idx
            validInRun++
        }
    }
    if (validInRun == 1 && lastValidIdx >= 0) {
        val x = xFor(lastValidIdx)
        drawCircle(color = color, radius = 2.dp.toPx(), center = Offset(x, yFor(values[lastValidIdx]!!)))
    }
    drawPath(
        path = path,
        color = color,
        style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawHatchRegion(
    left: Float,
    right: Float,
    top: Float,
    bottom: Float,
    color: Color,
) {
    if (right <= left) return
    val height = bottom - top
    val step = 6.dp.toPx()
    clipRect(left = left, top = top, right = right, bottom = bottom) {
        var hx = left - height
        while (hx < right + height) {
            drawLine(
                color = color,
                start = Offset(hx, bottom),
                end = Offset(hx + height, top),
                strokeWidth = 1.dp.toPx(),
            )
            hx += step
        }
    }
}
