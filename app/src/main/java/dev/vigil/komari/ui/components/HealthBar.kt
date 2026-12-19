package dev.vigil.komari.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.vigil.komari.ui.theme.VigilThemeTokens

enum class HealthBucketState {
    NORMAL,
    WARN,
    CRIT,
    RECOVERED,
    NO_DATA,
}

/**
 * 24-cell (or N-cell) Quiet Instrument health bar rendered in a single Canvas pass.
 * NO_DATA cells use diagonal hatching instead of interpolation.
 */
@Composable
fun HealthBar(
    buckets: List<HealthBucketState>,
    modifier: Modifier = Modifier,
    barHeight: Dp = 14.dp,
    gapDp: Dp = 2.dp,
) {
    val colors = VigilThemeTokens.colors
    Canvas(modifier = modifier.height(barHeight)) {
        val count = buckets.size
        if (count == 0) return@Canvas
        val gapPx = gapDp.toPx()
        val totalGap = gapPx * (count - 1).coerceAtLeast(0)
        val cellWidth = ((size.width - totalGap) / count).coerceAtLeast(1f)
        val radius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx())
        val hatchStep = 4.dp.toPx()
        val hatchStroke = 1.dp.toPx()

        buckets.forEachIndexed { index, state ->
            val left = index * (cellWidth + gapPx)
            val cellSize = Size(cellWidth, size.height)
            when (state) {
                HealthBucketState.NO_DATA -> {
                    val clip = Path().apply {
                        addRoundRect(
                            androidx.compose.ui.geometry.RoundRect(
                                left = left,
                                top = 0f,
                                right = left + cellWidth,
                                bottom = size.height,
                                cornerRadius = radius,
                            )
                        )
                    }
                    clipPath(clip) {
                        drawRect(
                            color = colors.line.copy(alpha = 0.25f),
                            topLeft = Offset(left, 0f),
                            size = cellSize,
                        )
                        var x = left - size.height
                        while (x < left + cellWidth + size.height) {
                            drawLine(
                                color = colors.noDataHatch,
                                start = Offset(x, size.height),
                                end = Offset(x + size.height, 0f),
                                strokeWidth = hatchStroke,
                            )
                            x += hatchStep
                        }
                    }
                }
                else -> {
                    val fill: Color = when (state) {
                        HealthBucketState.NORMAL -> colors.normalBar
                        HealthBucketState.WARN -> colors.warn
                        HealthBucketState.CRIT -> colors.crit
                        HealthBucketState.RECOVERED -> colors.recovered
                        HealthBucketState.NO_DATA -> colors.noDataHatch
                    }
                    drawRoundRect(
                        color = fill,
                        topLeft = Offset(left, 0f),
                        size = cellSize,
                        cornerRadius = radius,
                    )
                }
            }
        }
    }
}
