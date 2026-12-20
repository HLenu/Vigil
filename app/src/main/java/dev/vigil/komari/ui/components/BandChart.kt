package dev.vigil.komari.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.vigil.komari.ui.theme.VigilThemeTokens

data class BandPoint(
    val timestampMs: Long,
    val p10: Double?,
    val p50: Double?,
    val p90: Double?,
    val lossPercent: Double = 0.0,
)

/**
 * Quiet Instrument band chart:
 * - solid median line (p50)
 * - light p10..p90 envelope
 * - bottom-axis vermilion ticks for packet loss > 0%
 * - diagonal hatch vertical bands for missing segments (no interpolation)
 */
@Composable
fun BandChart(
    points: List<BandPoint>,
    modifier: Modifier = Modifier,
    height: Dp = 104.dp,
    lineColor: Color? = null,
    bandColor: Color? = null,
    sharedMaxMs: Double? = null,
) {
    val colors = VigilThemeTokens.colors
    val strokeColor = lineColor ?: colors.accent
    val envelopeColor = bandColor ?: colors.bandFill

    Canvas(modifier = modifier.height(height)) {
        val count = points.size
        if (count == 0) return@Canvas

        val axisBottom = size.height - 6.dp.toPx()
        val topPad = 6.dp.toPx()
        val plotHeight = (axisBottom - topPad).coerceAtLeast(1f)
        val validMax = points.mapNotNull { it.p90 ?: it.p50 }.maxOrNull()?.takeIf { it > 0 } ?: 100.0
        val yMax = (sharedMaxMs?.takeIf { it > 0.0 } ?: (validMax * 1.15)).coerceAtLeast(10.0)
        val stepX = if (count > 1) size.width / (count - 1).toFloat() else size.width

        // Subtle horizontal baseline and mid grid
        drawLine(
            color = colors.line,
            start = Offset(0f, axisBottom),
            end = Offset(size.width, axisBottom),
            strokeWidth = 1.dp.toPx(),
        )
        drawLine(
            color = colors.line.copy(alpha = 0.55f),
            start = Offset(0f, topPad + plotHeight / 2f),
            end = Offset(size.width, topPad + plotHeight / 2f),
            strokeWidth = 1.dp.toPx(),
        )

        fun yFor(value: Double): Float {
            val ratio = (value / yMax).coerceIn(0.0, 1.0).toFloat()
            return axisBottom - ratio * plotHeight
        }

        // Draw diagonal hatch for missing buckets and split contiguous valid segments
        val hatchStep = 6.dp.toPx()
        var segStart = -1
        for (i in 0..count) {
            val hasData = i < count && points[i].p50 != null
            if (i < count && !hasData && points[i].lossPercent == 0.0) {
                val x0 = (i - 0.5f).coerceAtLeast(0f) * stepX
                val x1 = (i + 0.5f).coerceAtMost((count - 1).coerceAtLeast(1).toFloat()) * stepX
                clipRect(left = x0, top = topPad, right = x1, bottom = axisBottom) {
                    var hx = x0 - plotHeight
                    while (hx < x1 + plotHeight) {
                        drawLine(
                            color = colors.noDataHatch.copy(alpha = 0.65f),
                            start = Offset(hx, axisBottom),
                            end = Offset(hx + plotHeight, topPad),
                            strokeWidth = 1.dp.toPx(),
                        )
                        hx += hatchStep
                    }
                }
            }

            if (hasData && segStart == -1) {
                segStart = i
            } else if (!hasData && segStart != -1) {
                drawBandSegment(points, segStart, i - 1, stepX, ::yFor, strokeColor, envelopeColor)
                segStart = -1
            }
        }

        // Bottom-axis packet loss ticks in vermilion
        val tickStroke = 2.dp.toPx()
        points.forEachIndexed { index, pt ->
            if (pt.lossPercent > 0.0) {
                val x = if (count > 1) index * stepX else size.width / 2f
                val tickH = (4.dp.toPx() + (pt.lossPercent.coerceIn(0.0, 100.0) / 100.0 * 10.dp.toPx()).toFloat())
                    .coerceAtMost(14.dp.toPx())
                drawLine(
                    color = colors.crit,
                    start = Offset(x, size.height),
                    end = Offset(x, size.height - tickH),
                    strokeWidth = tickStroke,
                    cap = StrokeCap.Butt,
                )
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawBandSegment(
    points: List<BandPoint>,
    start: Int,
    end: Int,
    stepX: Float,
    yFor: (Double) -> Float,
    strokeColor: Color,
    envelopeColor: Color,
) {
    if (start == end) {
        val pt = points[start]
        val x = if (points.size > 1) start * stepX else size.width / 2f
        pt.p50?.let {
            drawCircle(color = strokeColor, radius = 2.dp.toPx(), center = Offset(x, yFor(it)))
        }
        return
    }

    val bandPath = Path()
    for (i in start..end) {
        val pt = points[i]
        val high = pt.p90 ?: pt.p50 ?: continue
        val x = i * stepX
        val y = yFor(high)
        if (i == start) bandPath.moveTo(x, y) else bandPath.lineTo(x, y)
    }
    for (i in end downTo start) {
        val pt = points[i]
        val low = pt.p10 ?: pt.p50 ?: continue
        val x = i * stepX
        bandPath.lineTo(x, yFor(low))
    }
    bandPath.close()
    drawPath(path = bandPath, color = envelopeColor)

    val linePath = Path()
    for (i in start..end) {
        val median = points[i].p50 ?: continue
        val x = i * stepX
        val y = yFor(median)
        if (i == start) linePath.moveTo(x, y) else linePath.lineTo(x, y)
    }
    drawPath(
        path = linePath,
        color = strokeColor,
        style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
}
