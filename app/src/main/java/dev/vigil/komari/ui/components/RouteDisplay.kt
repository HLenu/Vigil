package dev.vigil.komari.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.vigil.komari.R
import dev.vigil.komari.domain.model.PingSummary

fun PingSummary.healthStates() = buckets.map {
    when {
        it.sampleCount == 0 -> HealthBucketState.NO_DATA
        it.lossRate >= 5.0 -> HealthBucketState.CRIT
        it.lossRate > 0.0 -> HealthBucketState.WARN
        else -> HealthBucketState.NORMAL
    }
}

fun PingSummary.bandPoints() = buckets.map {
    if (it.sampleCount == it.failCount) {
        BandPoint(it.startEpochMs, null, null, null, it.lossRate)
    } else {
        BandPoint(it.startEpochMs, it.p10Ms, it.p50Ms, it.p90Ms, it.lossRate)
    }
}

fun Double?.asMetric(): String = this?.let { "%.1f".format(it) } ?: "—"

@Composable
fun PingSummary.metricLine(): String = stringResource(
    R.string.routes_metrics, p50.asMetric(), p95.asMetric(), lossPercent.asMetric(),
)
