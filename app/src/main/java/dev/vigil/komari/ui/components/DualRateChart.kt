package dev.vigil.komari.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.vigil.komari.domain.model.DailyTrafficPoint
import dev.vigil.komari.domain.model.RateBucketPoint
import dev.vigil.komari.ui.theme.VigilThemeTokens

/**
 * SniffSniff-inspired dual-line throughput trend chart matching the uplink/downlink text colors.
 * Missing buckets (null) stay uninterpolated and render with diagonal gray hatching.
 */
@Composable
fun DualRateChart(
    points: List<RateBucketPoint>,
    modifier: Modifier = Modifier,
    height: Dp = 132.dp,
    yMaxOverride: Double? = null,
) {
    val colors = VigilThemeTokens.colors
    val downColor = colors.downlink
    val upColor = colors.uplink

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height),
    ) {
        val topPad = 8.dp.toPx()
        val bottomPad = 6.dp.toPx()
        val plotH = (size.height - topPad - bottomPad).coerceAtLeast(1f)
        val axisBottom = size.height - bottomPad
        val count = points.size

        drawLine(
            color = colors.line,
            start = Offset(0f, axisBottom),
            end = Offset(size.width, axisBottom),
            strokeWidth = 1.dp.toPx(),
        )
        drawLine(
            color = colors.line.copy(alpha = 0.55f),
            start = Offset(0f, topPad + plotH / 2f),
            end = Offset(size.width, topPad + plotH / 2f),
            strokeWidth = 1.dp.toPx(),
        )

        if (count == 0) {
            drawDiagonalHatch(0f, size.width, topPad, axisBottom, colors.noDataHatch.copy(alpha = 0.65f))
            return@Canvas
        }

        val maxRaw = points.flatMap { listOfNotNull(it.downBytesPerSec, it.upBytesPerSec) }.maxOrNull() ?: 1.0
        val yMax = (yMaxOverride?.takeIf { it > 0.0 } ?: (maxRaw * 1.15)).coerceAtLeast(1024.0)
        val stepX = if (count > 1) size.width / (count - 1).toFloat() else size.width

        fun yFor(value: Double): Float {
            val ratio = (value / yMax).coerceIn(0.0, 1.0).toFloat()
            return axisBottom - ratio * plotH
        }

        // Hatch missing gaps
        var gapStart = -1
        for (i in 0..count) {
            val missing = i < count && points[i].downBytesPerSec == null && points[i].upBytesPerSec == null
            if (missing && gapStart == -1) {
                gapStart = i
            } else if (!missing && gapStart != -1) {
                val x0 = if (count > 1) (gapStart - 0.35f).coerceAtLeast(0f) * stepX else 0f
                val x1 = if (count > 1) (i - 0.65f).coerceAtMost((count - 1).toFloat()) * stepX else size.width
                drawDiagonalHatch(x0, x1, topPad, axisBottom, colors.noDataHatch.copy(alpha = 0.65f))
                gapStart = -1
            }
        }

        drawSegmentedAreaAndLine(
            values = points.map { it.downBytesPerSec },
            stepX = stepX,
            axisBottom = axisBottom,
            yFor = ::yFor,
            lineColor = downColor,
            fillAlpha = 0.14f,
            strokeWidth = 1.9.dp.toPx(),
        )
        drawSegmentedAreaAndLine(
            values = points.map { it.upBytesPerSec },
            stepX = stepX,
            axisBottom = axisBottom,
            yFor = ::yFor,
            lineColor = upColor,
            fillAlpha = 0.10f,
            strokeWidth = 1.7.dp.toPx(),
        )
    }
}

/**
 * Cycle daily upload/download chart rendered in the same twin colors as live rates.
 * Used when live rate series is absent or explicitly toggled to cycle view.
 */
@Composable
fun CycleDailyDualChart(
    points: List<DailyTrafficPoint>,
    modifier: Modifier = Modifier,
    height: Dp = 132.dp,
) {
    val colors = VigilThemeTokens.colors
    val downColor = colors.downlink
    val upColor = colors.uplink

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height),
    ) {
        val topPad = 8.dp.toPx()
        val bottomPad = 6.dp.toPx()
        val plotH = (size.height - topPad - bottomPad).coerceAtLeast(1f)
        val axisBottom = size.height - bottomPad

        drawLine(
            color = colors.line,
            start = Offset(0f, axisBottom),
            end = Offset(size.width, axisBottom),
            strokeWidth = 1.dp.toPx(),
        )

        if (points.isEmpty()) {
            drawDiagonalHatch(0f, size.width, topPad, axisBottom, colors.noDataHatch.copy(alpha = 0.65f))
            return@Canvas
        }

        val maxTotal = points.maxOfOrNull { it.totalBytes }?.coerceAtLeast(1L) ?: 1L
        val slot = size.width / points.size.coerceAtLeast(1)
        val barWidth = (slot * 0.56f).coerceIn(6.dp.toPx(), 24.dp.toPx())
        val radius = CornerRadius(2.dp.toPx(), 2.dp.toPx())

        points.forEachIndexed { idx, pt ->
            val x = idx * slot + (slot - barWidth) / 2f
            val downH = (pt.downloadBytes.toDouble() / maxTotal * plotH).toFloat()
            val upH = (pt.uploadBytes.toDouble() / maxTotal * plotH).toFloat()
            if (downH > 1f) {
                drawRoundRect(
                    color = downColor,
                    topLeft = Offset(x, axisBottom - downH),
                    size = Size(barWidth, downH),
                    cornerRadius = radius,
                )
            }
            if (upH > 1f) {
                drawRoundRect(
                    color = upColor,
                    topLeft = Offset(x, axisBottom - downH - upH),
                    size = Size(barWidth, upH),
                    cornerRadius = radius,
                )
            }
        }
    }
}

private fun DrawScope.drawSegmentedAreaAndLine(
    values: List<Double?>,
    stepX: Float,
    axisBottom: Float,
    yFor: (Double) -> Float,
    lineColor: Color,
    fillAlpha: Float,
    strokeWidth: Float,
) {
    val count = values.size
    var segStart = -1
    for (i in 0..count) {
        val valid = i < count && values[i] != null
        if (valid && segStart == -1) {
            segStart = i
        } else if (!valid && segStart != -1) {
            val end = i - 1
            if (segStart == end) {
                val x = if (count > 1) segStart * stepX else size.width / 2f
                drawCircle(color = lineColor, radius = 2.5.dp.toPx(), center = Offset(x, yFor(values[segStart]!!)))
            } else {
                val linePath = Path()
                val fillPath = Path()
                for (j in segStart..end) {
                    val x = j * stepX
                    val y = yFor(values[j]!!)
                    if (j == segStart) {
                        linePath.moveTo(x, y)
                        fillPath.moveTo(x, axisBottom)
                        fillPath.lineTo(x, y)
                    } else {
                        linePath.lineTo(x, y)
                        fillPath.lineTo(x, y)
                    }
                }
                fillPath.lineTo(end * stepX, axisBottom)
                fillPath.close()
                drawPath(path = fillPath, color = lineColor.copy(alpha = fillAlpha))
                drawPath(
                    path = linePath,
                    color = lineColor,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
            segStart = -1
        }
    }
}

private fun DrawScope.drawDiagonalHatch(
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
