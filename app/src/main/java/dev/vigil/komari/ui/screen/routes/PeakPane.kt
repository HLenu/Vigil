package dev.vigil.komari.ui.screen.routes

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.vigil.komari.R
import dev.vigil.komari.data.local.ArchiveDao
import dev.vigil.komari.data.local.preferences.UserPreferencesRepository
import dev.vigil.komari.domain.model.*
import dev.vigil.komari.ui.components.*
import dev.vigil.komari.ui.theme.VigilMetrics
import dev.vigil.komari.ui.theme.VigilTextStyles
import dev.vigil.komari.ui.theme.VigilThemeTokens
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.koin.compose.koinInject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@Composable
internal fun PeakPane(
    request: RoutesRequest,
    row: RouteRow,
    back: () -> Unit,
    bottomClearance: Dp = 96.dp,
    archive: ArchiveDao = koinInject(),
    prefsRepo: UserPreferencesRepository = koinInject(),
) {
    BackHandler(onBack = back)
    val colors = VigilThemeTokens.colors
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val panel = request.panel
    val task = row.route.taskId
    val prefs by prefsRepo.preferencesFlow.collectAsStateWithLifecycle(initialValue = null)
    val english = prefs?.languageTag?.startsWith("en") == true
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sharing by remember { mutableStateOf(false) }
    var error by remember(request, row.key) { mutableStateOf(false) }
    val data by produceState<PeakReport?>(null, request, row.key, today, zone) {
        value = null
        val start = today.minusDays(7).atStartOfDay(zone).toInstant().toEpochMilli()
        val intervals = if (panel.isDemo) {
            flow {
                val end = today.atStartOfDay(zone).toInstant().toEpochMilli()
                val degraded = request.scenario == DemoScenario.MULTI_ANOMALY && row.uuid == "hk-cn2" && task == 1
                val ms = if (task == 1) 38.0 else 52.0
                emit((start until end step QUARTER).map { at ->
                    val t = Instant.ofEpochMilli(at).atZone(zone)
                    val spike = degraded && t.hour in 20..22
                    val delay = if (spike) 30.0 + (t.dayOfYear % 7) * 12 else 0.0
                    val losses = if (spike) t.dayOfYear % 4 else 0
                    ProbeInterval(at, mapOf(ms to 8, ms + 5 + delay to 7 - losses), losses, false)
                })
            }
        } else {
            archive.intervals(panel.id, row.uuid, task, start).distinctUntilChanged()
                .map { list -> list.mapNotNull { it.decode() } }
        }
        intervals.map { peakReport(it, today, zone) }
            .flowOn(Dispatchers.Default)
            .catch { error = true }
            .collect { value = it }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = VigilMetrics.PagePadding)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            QuietOutlinedButton("‹ " + stringResource(R.string.peak_back), back)
            Spacer(Modifier.width(12.dp))
            Text(stringResource(R.string.peak_title), color = colors.ink, style = VigilTextStyles.BodyStrong)
        }
        Text("${row.nodeName} → ${row.route.target}", color = colors.ink,
            style = VigilTextStyles.BodyStrong, modifier = Modifier.padding(vertical = 10.dp))
        HairlineDivider()
        val report = data
        if (report == null || error) {
            Text(stringResource(if (error) R.string.peak_failed else R.string.peak_loading),
                style = VigilTextStyles.Body, color = colors.inkMuted)
            return@Column
        }
        val lines = remember(report, task, panel.isDemo, english) { report.summaryLines(task, panel.isDemo, english) }
        val coverageStates = remember(report) {
            report.nights.map {
                when {
                    it.peak.covered == 0 || it.other.covered == 0 -> HealthBucketState.NO_DATA
                    !it.peak.full || !it.other.full -> HealthBucketState.WARN
                    else -> HealthBucketState.NORMAL
                }
            }
        }
        fun export(image: Boolean) {
            if (sharing) return
            sharing = true
            scope.launch {
                try {
                    shareReport(context, lines, image, coverageStates)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    Toast.makeText(context, R.string.peak_share_failed, Toast.LENGTH_SHORT).show()
                } finally {
                    sharing = false
                }
            }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Spacer(Modifier.height(8.dp))
            Text(lines[1], color = colors.inkMuted, style = VigilTextStyles.MonoSmall)
            Text(stringResource(R.string.peak_coverage), color = colors.inkMuted, style = VigilTextStyles.Caption)
            HealthBar(coverageStates, Modifier.fillMaxWidth())
            if (!report.ready) {
                Text(stringResource(R.string.peak_collecting, report.days), color = colors.warn, style = VigilTextStyles.BodyStrong)
            } else {
                lines.drop(3).forEachIndexed { index, line ->
                    val header = index in listOf(0, 2, 4, 12)
                    if (header) Spacer(Modifier.height(4.dp))
                    Text(line, style = when {
                        header -> VigilTextStyles.BodyStrong
                        index > 12 -> VigilTextStyles.Caption
                        else -> VigilTextStyles.MonoSmall
                    }, color = if (index > 12) colors.inkMuted else colors.ink)
                }
            }
            Text(stringResource(R.string.peak_help), color = colors.inkMuted, style = VigilTextStyles.Caption)
            if (report.ready) {
                Text(stringResource(R.string.peak_mask), color = colors.inkMuted, style = VigilTextStyles.Caption)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    QuietOutlinedButton(stringResource(R.string.peak_share_png), { export(true) }, Modifier.weight(1f), !sharing)
                    QuietOutlinedButton(stringResource(R.string.peak_share_text), { export(false) }, Modifier.weight(1f), !sharing)
                }
            }
            Spacer(Modifier.height(bottomClearance))
        }
    }
}
