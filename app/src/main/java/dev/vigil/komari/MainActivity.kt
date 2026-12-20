package dev.vigil.komari

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.core.graphics.drawable.toDrawable
import android.view.WindowManager
import androidx.activity.viewModels
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import dev.vigil.komari.ui.privacy.*
import android.content.Intent
import kotlinx.coroutines.flow.first
import dev.vigil.komari.data.work.AlertWorker
import dev.vigil.komari.data.local.dao.DutyDao
import dev.vigil.komari.domain.model.HOUR_MS
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import dev.vigil.komari.data.local.preferences.UserPreferences
import dev.vigil.komari.data.local.preferences.UserPreferencesRepository
import dev.vigil.komari.domain.repository.PanelRepository
import dev.vigil.komari.ui.navigation.VigilRoute
import dev.vigil.komari.ui.screen.detail.NodeDetailScreen
import dev.vigil.komari.ui.screen.duty.DutyScreen
import dev.vigil.komari.ui.screen.onboarding.OnboardingScreen
import dev.vigil.komari.ui.screen.terminal.TerminalScreen
import dev.vigil.komari.ui.theme.DarkVigilColors
import dev.vigil.komari.ui.theme.LightVigilColors
import dev.vigil.komari.ui.theme.OledVigilColors
import dev.vigil.komari.ui.theme.ThemeMode
import dev.vigil.komari.ui.theme.VigilTheme
import org.koin.android.ext.android.inject

class MainActivity : AppCompatActivity() {

    val gate: ScreenGate by viewModels()
    private lateinit var devicePrompt: DevicePrompt
    fun requestLockChange(enable: Boolean) {
        devicePrompt.request(if (enable) GateAction.ENABLE else GateAction.DISABLE)
    }

    override fun onStop() {
        if (!isChangingConfigurations) gate.background()
        super.onStop()
    }

    private val prefsRepo: UserPreferencesRepository by inject()
    private val panelRepo: PanelRepository by inject()

    private val dutyDao: DutyDao by inject()
    private var openWidget by mutableStateOf(false)
    private var pendingEvent by mutableStateOf<String?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openWidget = intent.action == dev.vigil.komari.ui.widget.WIDGET_OPEN
        pendingEvent = intent.getStringExtra(AlertWorker.EVENT)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        devicePrompt = DevicePrompt(this, gate) { enabled ->
            lifecycleScope.launch {
                prefsRepo.setAppLock(enabled)
                if (enabled) getSystemService(android.app.NotificationManager::class.java).cancelAll()
            }
        }
        if (savedInstanceState == null) pendingEvent = intent.getStringExtra(AlertWorker.EVENT)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
        )

        setContent {
            val loaded by prefsRepo.preferencesFlow.collectAsStateWithLifecycle<UserPreferences?>(initialValue = null)
            val prefs = loaded ?: return@setContent
            val themeMode = ThemeMode.fromKey(prefs.themeMode)
            val isDark = when (themeMode) {
                ThemeMode.LIGHT -> false
                ThemeMode.DARK, ThemeMode.OLED -> true
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
            }
            val windowBgArgb = when (themeMode) {
                ThemeMode.LIGHT -> LightVigilColors.bg.toArgb()
                ThemeMode.DARK -> DarkVigilColors.bg.toArgb()
                ThemeMode.OLED -> OledVigilColors.bg.toArgb()
                ThemeMode.SYSTEM -> if (isDark) DarkVigilColors.bg.toArgb() else LightVigilColors.bg.toArgb()
            }
            val view = LocalView.current
            SideEffect {
                if (prefs.appLock) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                window.setBackgroundDrawable(windowBgArgb.toDrawable())
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !isDark
                controller.isAppearanceLightNavigationBars = !isDark
            }

            var startResolved by rememberSaveable { mutableStateOf(false) }
            var startIsDuty by rememberSaveable { mutableStateOf(false) }
            var startIsDemo by rememberSaveable { mutableStateOf(false) }
            LaunchedEffect(startResolved) {
                if (!startResolved) {
                    val active = panelRepo.getActivePanel()
                    startIsDuty = active != null
                    startIsDemo = false
                    startResolved = true
                }
            }

            VigilTheme(themeMode = themeMode) {
                if (!startResolved) return@VigilTheme
                val navController = rememberNavController()
                val unlocked = !prefs.appLock || gate.granted
                if (!unlocked) {
                    LockScreen(gate) { devicePrompt.request(GateAction.UNLOCK) }
                    return@VigilTheme
                }
                val initial: VigilRoute = if (startIsDuty) {
                    VigilRoute.DutyHome(demoMode = startIsDemo)
                } else {
                    VigilRoute.Onboarding
                }
                fun replaceHome(uuid: String? = null) {
                    startIsDuty = true
                    startIsDemo = false
                    navController.navigate(VigilRoute.DutyHome()) { popUpTo(0) { inclusive = true } }
                    if (uuid != null) navController.navigate(VigilRoute.NodeDetail(nodeUuid = uuid))
                }
                LaunchedEffect(openWidget, unlocked, startResolved) {
                    if (openWidget && startIsDuty && !startIsDemo) replaceHome()
                    openWidget = false
                }
                LaunchedEffect(pendingEvent, unlocked, startResolved) {
                    if (!unlocked || !startResolved) return@LaunchedEffect
                    val eventId = pendingEvent ?: return@LaunchedEffect
                    // The launcher is exported. Only a persisted random notification ID
                    // may select another panel. Never use an incoming node name or URL.
                    val id = eventId.substringBefore(':').toLongOrNull()
                    val event = id?.takeIf { eventId.length < 512 }?.let { dutyDao.event(it, eventId) }
                    val prefsNow = prefsRepo.preferencesFlow.first()
                    val activeId = panelRepo.getActivePanel()?.id
                    if (event != null && startIsDuty && !startIsDemo && prefsNow.notificationsEnabled &&
                        event.id.startsWith("${event.panelId}:${event.nodeUuid}:alert:") &&
                        runCatching { java.util.UUID.fromString(event.id.substringAfterLast(':')) }.isSuccess) {
                        if (activeId != event.panelId) {
                            if (!prefsNow.monitorAllPanels || !panelRepo.activatePanel(event.panelId)) {
                                pendingEvent = null
                                return@LaunchedEffect
                            }
                            replaceHome()
                        } else navController.popBackStack<VigilRoute.DutyHome>(inclusive = false)
                        navController.currentBackStackEntry?.savedStateHandle?.set("timeline", true)
                        if (System.currentTimeMillis() - event.startMs in 0..24 * HOUR_MS) {
                            navController.navigate(VigilRoute.NodeDetail(nodeUuid = event.nodeUuid,
                                focusStartMs = event.startMs - 60_000L,
                                focusEndMs = event.endMs ?: event.startMs + 60_000L))
                        }
                    }
                    pendingEvent = null
                }
                NavHost(
                    navController = navController,
                    startDestination = initial,
                ) {
                    composable<VigilRoute.Onboarding> {
                        OnboardingScreen(
                            onNavigateHome = { demoMode ->
                                startIsDuty = true
                                startIsDemo = demoMode
                                navController.navigate(VigilRoute.DutyHome(demoMode = demoMode)) {
                                    popUpTo<VigilRoute.Onboarding> { inclusive = true }
                                }
                            },
                        )
                    }
                    composable<VigilRoute.ConnectPanel> { entry ->
                        val route = entry.toRoute<VigilRoute.ConnectPanel>()
                        OnboardingScreen(
                            connectId = route.panelId,
                            cancel = { navController.popBackStack() },
                            onNavigateHome = { replaceHome() },
                        )
                    }
                    composable<VigilRoute.DutyHome> { entry ->
                        val route = entry.toRoute<VigilRoute.DutyHome>()
                        val timeline by entry.savedStateHandle.getStateFlow("timeline", false).collectAsStateWithLifecycle()
                        val routeJumpTask by entry.savedStateHandle.getStateFlow<String?>("routeJumpTask", null).collectAsStateWithLifecycle()
                        val routeJumpNode by entry.savedStateHandle.getStateFlow<String?>("routeJumpNode", null).collectAsStateWithLifecycle()
                        DutyScreen(
                            demoMode = route.demoMode,
                            openTimeline = timeline,
                            onTimelineOpened = { entry.savedStateHandle["timeline"] = false },
                            routeJump = routeJumpTask?.let { it to routeJumpNode },
                            onRouteJumpConsumed = {
                                entry.savedStateHandle["routeJumpTask"] = null
                                entry.savedStateHandle["routeJumpNode"] = null
                            },
                            onOpenDetail = { uuid, isDemo, demoScenario, focusStartMs, focusEndMs ->
                                navController.navigate(
                                    VigilRoute.NodeDetail(
                                        nodeUuid = uuid,
                                        isDemo = isDemo,
                                        demoScenario = demoScenario,
                                        focusStartMs = focusStartMs,
                                        focusEndMs = focusEndMs,
                                    )
                                )
                            },
                            onConnectPanel = { navController.navigate(VigilRoute.ConnectPanel(it)) },
                            onReplaceHome = { replaceHome(it) },
                            onOpenTerminal = { uuid, name, demo, openSnippets ->
                                navController.navigate(
                                    VigilRoute.Terminal(
                                        nodeUuid = uuid,
                                        nodeName = name,
                                        isDemo = demo,
                                        openSnippets = openSnippets,
                                    )
                                )
                            },
                            onNavigateOnboarding = {
                                startIsDuty = false
                                startIsDemo = false
                                navController.navigate(VigilRoute.Onboarding) {
                                    popUpTo(0) { inclusive = true }
                                }
                            },
                        )
                    }
                    composable<VigilRoute.NodeDetail> { entry ->
                        val route = entry.toRoute<VigilRoute.NodeDetail>()
                        NodeDetailScreen(
                            nodeUuid = route.nodeUuid,
                            isDemo = route.isDemo,
                            demoScenarioKey = route.demoScenario,
                            focusStartMs = route.focusStartMs,
                            focusEndMs = route.focusEndMs,
                            onBack = { navController.popBackStack() },
                            onCompareRoute = { taskName, uuid ->
                                navController.previousBackStackEntry?.savedStateHandle?.set("routeJumpTask", taskName)
                                navController.previousBackStackEntry?.savedStateHandle?.set("routeJumpNode", uuid)
                                navController.popBackStack()
                            },
                            onOpenTerminal = { uuid, name, demo, openSnippets ->
                                navController.navigate(
                                    VigilRoute.Terminal(
                                        nodeUuid = uuid,
                                        nodeName = name,
                                        isDemo = demo,
                                        openSnippets = openSnippets,
                                    )
                                )
                            },
                        )
                    }
                    composable<VigilRoute.Terminal> { entry ->
                        val route = entry.toRoute<VigilRoute.Terminal>()
                        TerminalScreen(
                            nodeUuid = route.nodeUuid,
                            nodeName = route.nodeName,
                            isDemo = route.isDemo,
                            openSnippetsInitially = route.openSnippets,
                            onBack = { navController.popBackStack() },
                        )
                    }
                }
            }
        }
    }
}
