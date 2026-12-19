package dev.vigil.komari.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.vigil.komari.ui.theme.VigilThemeTokens

/**
 * Compact inline 60×16dp sparkline for the worst metric on each node row.
 * Never interpolates across nulls; draws a subtle dashed baseline if no data.
 */
@Composable
fun MicroSparkline(
    values: List<Double?>,
    modifier: Modifier = Modifier,
    width: Dp = 60.dp,
    height: Dp = 16.dp,
    strokeColor: Color? = null,
    fixedMax: Double? = 100.0,
) {
    val colors = VigilThemeTokens.colors
    val lineColor = strokeColor ?: colors.ink

    Canvas(modifier = modifier.size(width, height)) {
        val valid = values.filterNotNull()
        if (valid.size < 2) {
            // Subtle baseline for missing data
            drawLine(
                color = colors.noDataHatch,
                start = Offset(0f, size.height - 2.dp.toPx()),
                end = Offset(size.width, size.height - 2.dp.toPx()),
                strokeWidth = 1.dp.toPx(),
            )
            return@Canvas
        }

        val maxVal = (fixedMax ?: valid.maxOrNull()?.takeIf { it > 0 } ?: 100.0)
            .coerceAtLeast(valid.maxOrNull() ?: 1.0)
        val minVal = if (fixedMax != null) 0.0 else (valid.minOrNull() ?: 0.0).coerceAtLeast(0.0)
        val span = (maxVal - minVal).coerceAtLeast(1e-3)
        val stepX = size.width / (values.size - 1).coerceAtLeast(1).toFloat()
        val pad = 1.5.dp.toPx()
        val usableH = (size.height - pad * 2).coerceAtLeast(1f)

        val path = Path()
        var started = false
        values.forEachIndexed { idx, v ->
            if (v == null) {
                started = false
            } else {
                val x = idx * stepX
                val ratio = ((v - minVal) / span).coerceIn(0.0, 1.0).toFloat()
                val y = size.height - pad - ratio * usableH
                if (!started) {
                    path.moveTo(x, y)
                    started = true
                } else {
                    path.lineTo(x, y)
                }
            }
        }

        drawPath(
            path = path,
            color = lineColor,
            style = Stroke(width = 1.3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}
