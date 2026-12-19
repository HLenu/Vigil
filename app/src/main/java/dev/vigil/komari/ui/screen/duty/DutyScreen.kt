package dev.vigil.komari.ui.screen.duty

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.vigil.komari.R
import dev.vigil.komari.core.format.Formatters
import dev.vigil.komari.domain.model.DutyHomeMode
import dev.vigil.komari.ui.components.HairlineDivider
import dev.vigil.komari.ui.components.QuietBanner
import dev.vigil.komari.ui.screen.traffic.TrafficPane
import dev.vigil.komari.ui.screen.routes.RoutesPane
import dev.vigil.komari.ui.screen.routes.RoutesRequest
import dev.vigil.komari.ui.theme.VigilMetrics
import dev.vigil.komari.ui.theme.VigilTextStyles
import dev.vigil.komari.ui.theme.VigilThemeTokens
import kotlinx.coroutines.delay
import org.koin.compose.viewmodel.koinViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DutyScreen(
    demoMode: Boolean,
    openTimeline: Boolean,
    onTimelineOpened: () -> Unit,
    onOpenDetail: (nodeUuid: String, isDemo: Boolean, demoScenario: String, focusStartMs: Long, focusEndMs: Long) -> Unit,
    onNavigateOnboarding: () -> Unit,
    onConnectPanel: (Long) -> Unit,
    onReplaceHome: (String?) -> Unit,
    viewModel: DutyViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = VigilThemeTokens.colors
    val context = LocalContext.current
    val terminalProtoMsg = stringResource(R.string.duty_terminal_prototype_msg)

    LifecycleEventEffect(Lifecycle.Event.ON_START) { viewModel.setVisible(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.setVisible(false) }

    LaunchedEffect(openTimeline) {
        if (openTimeline) {
            viewModel.onEvent(DutyContract.Event.TabSelected(DutyTab.DUTY))
            viewModel.onEvent(DutyContract.Event.SetPanelSheetVisible(false))
            viewModel.onEvent(DutyContract.Event.SetTimeline(true))
            onTimelineOpened()
        }
    }

    LaunchedEffect(demoMode) {
        viewModel.init(demoMode)
    }

    LaunchedEffect(viewModel) {
        viewModel.effect.collect { effect ->
            when (effect) {
                is DutyContract.Effect.NavigateDetail -> {
                    onOpenDetail(
                        effect.nodeUuid,
                        effect.isDemo,
                        effect.demoScenario,
                        effect.focusStartMs,
                        effect.focusEndMs,
                    )
                }
                is DutyContract.Effect.ConnectPanel -> onConnectPanel(effect.id)
                is DutyContract.Effect.ReplaceHome -> onReplaceHome(effect.uuid)
                DutyContract.Effect.NavigateOnboarding -> onNavigateOnboarding()
                is DutyContract.Effect.ShowToast -> {
                    Toast.makeText(context, effect.message, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // Top header bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(horizontal = VigilMetrics.PagePadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = when (state.activeTab) {
                    DutyTab.DUTY -> stringResource(R.string.tab_duty)
                    DutyTab.ROUTES -> stringResource(R.string.tab_routes)
                    DutyTab.TRAFFIC -> stringResource(R.string.tab_traffic)
                },
                style = VigilTextStyles.PageTitle,
                color = colors.ink,
            )
            if (state.isDemo) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.duty_demo_badge),
                    style = VigilTextStyles.MonoSmall,
                    color = colors.warn,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(colors.warnTint)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            Spacer(Modifier.weight(1f))
            if (!state.showTimeline && state.activeTab == DutyTab.DUTY && state.homeMode == DutyHomeMode.SINGLE_NODE && state.nodes.isNotEmpty()) {
                Text(
                    text = "⌘ ${stringResource(R.string.duty_action_terminal)}",
                    style = VigilTextStyles.Caption,
                    color = colors.inkMuted,
                    modifier = Modifier
                        .clip(RoundedCornerShape(VigilMetrics.CornerRadius))
                        .clickable {
                            Toast.makeText(context, terminalProtoMsg, Toast.LENGTH_SHORT).show()
                        }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                )
                Spacer(Modifier.width(4.dp))
            }
            Text(
                text = "◎ ${stringResource(R.string.panel_menu)}",
                style = VigilTextStyles.Caption,
                color = colors.ink,
                modifier = Modifier
                    .clip(RoundedCornerShape(VigilMetrics.CornerRadius))
                    .clickable { viewModel.onEvent(DutyContract.Event.SetPanelSheetVisible(true)) }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }

        if (state.isLoading) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp),
                color = colors.ink,
                trackColor = colors.line,
            )
        }

        Box(modifier = Modifier.weight(1f)) {
            val now by produceState(System.currentTimeMillis(), state.isDemo) {
                if (!state.isDemo) {
                    while (true) {
                        value = System.currentTimeMillis()
                        delay(15_000L)
                    }
                }
            }
            val stale = !state.isDemo && (state.fromCache ||
                (state.lastUpdatedMs > 0 && now - state.lastUpdatedMs >= 30_000L))
            when (state.activeTab) {
                DutyTab.DUTY -> if (state.showTimeline) {
                    TimelinePane(state, viewModel::onEvent)
                } else {
                    val snapshot = if (stale) state.copy(fromCache = true) else state
                    Column(Modifier.fillMaxSize()) {
                        if (stale && state.lastUpdatedMs > 0L) {
                            QuietBanner(
                                text = stringResource(
                                    R.string.duty_offline_banner,
                                    Formatters.relativeMinutes(state.lastUpdatedMs, now, state.languageTag.startsWith("en")),
                                ),
                                accentColor = colors.warn,
                                tintColor = colors.warnTint,
                                actionLabel = stringResource(R.string.routes_refresh),
                                onAction = { viewModel.onEvent(DutyContract.Event.Refresh) },
                            )
                        }
                        PullToRefreshBox(
                            isRefreshing = state.isRefreshing,
                            onRefresh = { viewModel.onEvent(DutyContract.Event.Refresh) },
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            if (state.homeMode == DutyHomeMode.SINGLE_NODE && state.nodes.size == 1) {
                                DutySingleNodeView(
                                    state = snapshot,
                                    node = state.nodes.first(),
                                    onEvent = viewModel::onEvent,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                DutyMultiNodeView(
                                    state = snapshot,
                                    onEvent = viewModel::onEvent,
                                    onTerminalHint = {
                                        Toast.makeText(context, terminalProtoMsg, Toast.LENGTH_SHORT).show()
                                    },
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                    }
                }
                DutyTab.ROUTES -> state.panel?.let { panel ->
                    RoutesPane(
                        request = RoutesRequest(panel, state.demoScenario, state.nodes.associate { it.uuid to it.name }),
                        onOpenNode = { viewModel.onEvent(DutyContract.Event.OpenNode(it)) },
                        onRefreshNodes = { viewModel.onEvent(DutyContract.Event.Refresh) },
                    )
                }
                DutyTab.TRAFFIC -> state.panel?.let { panel ->
                    TrafficPane(
                        panel, state.nodes, stale,
                        onOpenNode = { viewModel.onEvent(DutyContract.Event.OpenNode(it)) },
                        onRefresh = { viewModel.onEvent(DutyContract.Event.Refresh) },
                    )
                }
            }
        }

        // Bottom 3-tab bar: [值班] [线路] [流量]
        HairlineDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface)
                .heightIn(min = 56.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TabItem(
                label = stringResource(R.string.tab_duty),
                selected = state.activeTab == DutyTab.DUTY,
                onClick = { viewModel.onEvent(DutyContract.Event.TabSelected(DutyTab.DUTY)) },
                modifier = Modifier.weight(1f),
            )
            TabItem(
                label = stringResource(R.string.tab_routes),
                selected = state.activeTab == DutyTab.ROUTES,
                onClick = { viewModel.onEvent(DutyContract.Event.TabSelected(DutyTab.ROUTES)) },
                modifier = Modifier.weight(1f),
            )
            TabItem(
                label = stringResource(R.string.tab_traffic),
                selected = state.activeTab == DutyTab.TRAFFIC,
                onClick = { viewModel.onEvent(DutyContract.Event.TabSelected(DutyTab.TRAFFIC)) },
                modifier = Modifier.weight(1f),
            )
        }
    }

    if (state.showPanelSheet) {
        PanelSheet(
            state = state,
            onEvent = viewModel::onEvent,
            onDismiss = { viewModel.onEvent(DutyContract.Event.SetPanelSheetVisible(false)) },
        )
    }
}

@Composable
private fun TabItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VigilThemeTokens.colors
    Row(
        modifier = modifier
            .heightIn(min = VigilMetrics.TouchMin)
            .clickable(onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (selected) "◉ $label" else "○ $label",
            style = if (selected) VigilTextStyles.BodyStrong else VigilTextStyles.Body,
            color = if (selected) colors.ink else colors.inkMuted,
        )
    }
}
