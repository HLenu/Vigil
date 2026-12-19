package dev.vigil.komari.ui.screen.duty

import dev.vigil.komari.ui.components.HealthBucketState

/** Only hours with live observations have a colour. Preserve the worst state in that hour. */
internal class ObservedHealth {
    private val hours = mutableMapOf<Long, HealthBucketState>()

    fun snapshot(nowMs: Long, sample: HealthBucketState?): List<HealthBucketState> {
        val hour = nowMs / 3_600_000L
        hours.keys.retainAll { it in (hour - 23)..hour }
        if (sample != null) {
            hours[hour] = when {
                sample == HealthBucketState.CRIT || hours[hour] == HealthBucketState.CRIT -> HealthBucketState.CRIT
                sample == HealthBucketState.WARN || hours[hour] == HealthBucketState.WARN -> HealthBucketState.WARN
                else -> sample
            }
        }
        return List(24) { hours[hour - 23 + it] ?: HealthBucketState.NO_DATA }
    }
}
