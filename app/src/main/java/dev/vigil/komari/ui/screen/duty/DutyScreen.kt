package dev.vigil.komari.ui.screen.duty

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.vigil.komari.R
import dev.vigil.komari.core.format.Formatters
import dev.vigil.komari.domain.model.DutyHomeMode
import dev.vigil.komari.ui.components.FloatingPillTabBar
import dev.vigil.komari.ui.components.FloatingTabItem
import dev.vigil.komari.ui.components.VigilLargeHeader
import dev.vigil.komari.ui.components.defaultTabIcons
import dev.vigil.komari.ui.screen.routes.RoutesPane
import dev.vigil.komari.ui.screen.routes.RoutesRequest
import dev.vigil.komari.ui.screen.traffic.TrafficPane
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
    onOpenTerminal: (nodeUuid: String, nodeName: String, isDemo: Boolean, openSnippets: Boolean) -> Unit = { _, _, _, _ -> },
    routeJump: Pair<String, String?>? = null,
    onRouteJumpConsumed: () -> Unit = {},
    viewModel: DutyViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = VigilThemeTokens.colors
    val context = LocalContext.current
    val density = LocalDensity.current
    val english = state.languageTag.startsWith("en")
    val terminalOfflineMsg = stringResource(R.string.detail_action_disabled_offline)
    val terminalGuestMsg = stringResource(R.string.detail_action_disabled_guest)
    val terminalUnsupportedMsg = stringResource(R.string.term_disabled_not_16x)

    // Measure actual floating pill bar height so last row always clears it even under large font / 3-button nav.
    var bottomBarHeightPx by remember { mutableIntStateOf(0) }
    val bottomClearance = with(density) {
        if (bottomBarHeightPx > 0) bottomBarHeightPx.toDp() + 14.dp else 96.dp
    }

    val dutyListState = rememberLazyListState()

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

    LaunchedEffect(routeJump) {
        if (routeJump != null) {
            viewModel.onEvent(DutyContract.Event.OpenRouteFromSummary(routeJump.first, routeJump.second))
            onRouteJumpConsumed()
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
    val snapshot = if (stale) state.copy(fromCache = true) else state

    val (headerTitle, headerSubtitle) = when (state.activeTab) {
        DutyTab.DUTY -> {
            val age = if (state.lastUpdatedMs > 0L) {
                Formatters.relativeMinutes(state.lastUpdatedMs, now, english = english)
            } else ""
            val sub = buildList {
                state.panel?.displayName?.takeIf { it.isNotBlank() }?.let(::add)
                if (state.nodes.isNotEmpty()) {
                    add(if (english) "${state.nodes.size} nodes" else "${state.nodes.size} 台")
                }
                if (snapshot.fromCache && age.isNotEmpty()) {
                    add(if (english) "Cached $age" else "缓存 $age")
                } else if (age.isNotEmpty()) {
                    add(if (english) "Updated $age" else "$age 更新")
                }
            }.joinToString(" · ")
            stringResource(R.string.tab_duty) to sub
        }
        DutyTab.ROUTES -> {
            val sub = if (english) "Node → target · shared scale" else "节点 → 目标 · 同尺度比较"
            stringResource(R.string.tab_routes) to sub
        }
        DutyTab.TRAFFIC -> {
            val sub = if (snapshot.fromCache) {
                if (english) "Billing cycle · cached" else "本周期 · 缓存"
            } else {
                if (english) "Billing cycle & live rate" else "周期额度与实时速率"
            }
            stringResource(R.string.tab_traffic) to sub
        }
    }

    val (dutyIcon, routesIcon, trafficIcon) = defaultTabIcons()
    val tabItems = listOf(
        FloatingTabItem(
            label = stringResource(R.string.tab_duty),
            icon = dutyIcon,
            badgeCount = state.attentionCount,
        ),
        FloatingTabItem(
            label = stringResource(R.string.tab_routes),
            icon = routesIcon,
        ),
        FloatingTabItem(
            label = stringResource(R.string.tab_traffic),
            icon = trafficIcon,
        ),
    )

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
            .statusBarsPadding(),
    ) {
        val useRail = maxWidth >= 600.dp
        val useDualPane = maxWidth >= 840.dp
        val effectiveBottomClearance = if (useRail) 24.dp else bottomClearance

        Row(modifier = Modifier.fillMaxSize()) {
            if (useRail) {
                NavigationRail(
                    containerColor = colors.surface,
                    contentColor = colors.ink,
                    modifier = Modifier.fillMaxHeight().navigationBarsPadding(),
                ) {
                    tabItems.forEachIndexed { idx, item ->
                        NavigationRailItem(
                            selected = state.activeTab.ordinal == idx,
                            onClick = { viewModel.onEvent(DutyContract.Event.TabSelected(DutyTab.entries[idx])) },
                            icon = { Icon(item.icon, contentDescription = item.label) },
                            label = { Text(item.label, maxLines = 1) },
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = colors.accent,
                                selectedTextColor = colors.accent,
                                indicatorColor = colors.accentTint,
                                unselectedIconColor = colors.inkMuted,
                                unselectedTextColor = colors.inkMuted,
                            ),
                        )
                    }
                }
                VerticalDivider(thickness = 1.dp, color = colors.line)
            }

            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                Column(modifier = Modifier.fillMaxSize()) {
                    VigilLargeHeader(
                        title = headerTitle,
                        subtitle = headerSubtitle,
                        panelLabel = stringResource(R.string.panel_menu),
                        onOpenPanel = { viewModel.onEvent(DutyContract.Event.SetPanelSheetVisible(true)) },
                        badgeText = if (state.isDemo) stringResource(R.string.duty_demo_badge) else null,
                        badgeColor = colors.warn,
                        badgeTint = colors.warnTint,
                        showTerminalButton = !state.showTimeline &&
                            state.activeTab == DutyTab.DUTY &&
                            state.homeMode == DutyHomeMode.SINGLE_NODE &&
                            state.nodes.isNotEmpty(),
                        onTerminalClick = {
                            val node = state.nodes.firstOrNull() ?: return@VigilLargeHeader
                            when {
                                !node.isOnline -> Toast.makeText(context, terminalOfflineMsg, Toast.LENGTH_SHORT).show()
                                !state.isDemo && state.panel?.authType == dev.vigil.komari.domain.model.AuthType.GUEST ->
                                    Toast.makeText(context, terminalGuestMsg, Toast.LENGTH_SHORT).show()
                                !state.isDemo && state.panel?.capabilities?.canTerminal != true ->
                                    Toast.makeText(context, terminalUnsupportedMsg, Toast.LENGTH_SHORT).show()
                                else -> onOpenTerminal(node.uuid, node.name, state.isDemo, false)
                            }
                        },
                    )

                    if (state.isLoading) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp),
                            color = colors.accent,
                            trackColor = colors.line,
                        )
                    }

                    AnimatedContent(
                        targetState = state.activeTab,
                        transitionSpec = {
                            fadeIn(animationSpec = tween(150)) togetherWith fadeOut(animationSpec = tween(100))
                        },
                        label = "duty-tab-switch",
                        modifier = Modifier.weight(1f),
                    ) { tab ->
                        when (tab) {
                            DutyTab.DUTY -> if (state.showTimeline && !useDualPane) {
                                TimelinePane(
                                    state = state,
                                    onEvent = viewModel::onEvent,
                                    bottomClearance = effectiveBottomClearance,
                                )
                            } else {
                                Row(modifier = Modifier.fillMaxSize()) {
                                    PullToRefreshBox(
                                        isRefreshing = state.isRefreshing,
                                        onRefresh = { viewModel.onEvent(DutyContract.Event.Refresh) },
                                        modifier = Modifier.weight(1f).fillMaxHeight(),
                                    ) {
                                        if (state.homeMode == DutyHomeMode.SINGLE_NODE && state.nodes.size == 1) {
                                            DutySingleNodeView(
                                                state = snapshot,
                                                node = state.nodes.first(),
                                                bottomClearance = effectiveBottomClearance,
                                                listState = dutyListState,
                                                nowMs = now,
                                                onEvent = viewModel::onEvent,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        } else {
                                            DutyMultiNodeView(
                                                state = snapshot,
                                                bottomClearance = effectiveBottomClearance,
                                                listState = dutyListState,
                                                nowMs = now,
                                                onEvent = viewModel::onEvent,
                                                onOpenTerminal = { node ->
                                                    onOpenTerminal(node.uuid, node.name, state.isDemo, false)
                                                },
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        }
                                    }
                                    if (useDualPane) {
                                        VerticalDivider(thickness = 1.dp, color = colors.line)
                                        Box(modifier = Modifier.weight(0.85f).fillMaxHeight().padding(top = 4.dp)) {
                                            TimelinePane(
                                                state = state,
                                                onEvent = viewModel::onEvent,
                                                bottomClearance = effectiveBottomClearance,
                                                embedded = true,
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
                                    bottomClearance = effectiveBottomClearance,
                                    pendingJump = state.pendingRouteJump,
                                    onJumpConsumed = { viewModel.onEvent(DutyContract.Event.ConsumeRouteJump) },
                                )
                            }
                            DutyTab.TRAFFIC -> state.panel?.let { panel ->
                                TrafficPane(
                                    panel = panel,
                                    nodes = state.nodes,
                                    stale = stale,
                                    onOpenNode = { viewModel.onEvent(DutyContract.Event.OpenNode(it)) },
                                    onRefresh = { viewModel.onEvent(DutyContract.Event.Refresh) },
                                    bottomClearance = effectiveBottomClearance,
                                    demoScenario = state.demoScenario,
                                )
                            }
                        }
                    }
                }

                if (!useRail) {
                    // Solid page-bg scrim under the floating pill bar so scrolled rows fade cleanly without peeking artifacts.
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(bottomClearance + 20.dp)
                            .background(
                                Brush.verticalGradient(
                                    0f to Color.Transparent,
                                    0.22f to colors.bg.copy(alpha = 0.88f),
                                    0.38f to colors.bg,
                                    1f to colors.bg,
                                )
                            ),
                    )

                    FloatingPillTabBar(
                        items = tabItems,
                        selectedIndex = state.activeTab.ordinal,
                        onSelect = { idx ->
                            viewModel.onEvent(DutyContract.Event.TabSelected(DutyTab.entries[idx]))
                        },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .testTag("floating-tab-bar")
                            .onSizeChanged { bottomBarHeightPx = it.height },
                    )
                }
            }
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
