package dev.vigil.komari.domain.model

import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Horizontal geometry and pointer hit-testing share the same time scale. */
class ChartTimeAxis(private val times: List<Long>, private val count: Int = times.size) {
    private val byTime = count > 1 && times.size == count && times.last() > times.first() &&
        (1 until count).all { times[it] >= times[it - 1] }
    private val duration = if (byTime) times.last() - times.first() else 1L

    fun fraction(index: Int): Float = when {
        count < 2 -> 0.5f
        byTime -> timeFraction(times[index])
        else -> index.toFloat() / (count - 1)
    }

    private fun timeFraction(time: Long) =
        ((time.coerceIn(times.first(), times.last()) - times.first()).toDouble() / duration).toFloat()

    fun nearest(fraction: Float): Int? {
        if (count == 0) return null
        val position = fraction.coerceIn(0f, 1f)
        if (!byTime) return (position * (count - 1)).roundToInt()
        val target = times.first() + (duration.toDouble() * position).roundToLong()
        val result = times.binarySearch(target)
        if (result >= 0) return result
        val right = -result - 1
        if (right >= count) return count - 1
        if (right == 0) return 0
        return if (target - times[right - 1] < times[right] - target) right - 1 else right
    }

    fun highlight(range: LongRange): Pair<Float, Float>? {
        if (range.isEmpty() || times.isEmpty() || range.last < times.first() || range.first > times.last()) return null
        return if (byTime) timeFraction(range.first) to timeFraction(range.last) else 0.5f to 0.5f
    }
}
