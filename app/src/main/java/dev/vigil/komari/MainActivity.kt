package dev.vigil.komari

import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.content.Intent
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
import dev.vigil.komari.ui.theme.ThemeMode
import dev.vigil.komari.ui.theme.VigilTheme
import org.koin.android.ext.android.inject

class MainActivity : AppCompatActivity() {

    private val prefsRepo: UserPreferencesRepository by inject()
    private val panelRepo: PanelRepository by inject()

    private val dutyDao: DutyDao by inject()
    private var pendingEvent by mutableStateOf<String?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        pendingEvent = intent.getStringExtra(AlertWorker.EVENT)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) pendingEvent = intent.getStringExtra(AlertWorker.EVENT)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
        )

        setContent {
            val prefs by prefsRepo.preferencesFlow.collectAsStateWithLifecycle(initialValue = UserPreferences())
            val themeMode = ThemeMode.fromKey(prefs.themeMode)
            val isDark = when (themeMode) {
                ThemeMode.LIGHT -> false
                ThemeMode.DARK, ThemeMode.OLED -> true
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
            }
            val view = LocalView.current
            SideEffect {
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
                val initial: VigilRoute = if (startIsDuty) {
                    VigilRoute.DutyHome(demoMode = startIsDemo)
                } else {
                    VigilRoute.Onboarding
                }
                val navController = rememberNavController()
                LaunchedEffect(pendingEvent) {
                    val eventId = pendingEvent ?: return@LaunchedEffect
                    // Only persisted events for the active panel may choose a destination.
                    val panel = panelRepo.getActivePanel()
                    val event = panel?.let { dutyDao.event(it.id, eventId) }
                    if (event != null && startIsDuty && !startIsDemo && !panel.isDemo) {
                        navController.popBackStack<VigilRoute.DutyHome>(inclusive = false)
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
                    composable<VigilRoute.DutyHome> { entry ->
                        val route = entry.toRoute<VigilRoute.DutyHome>()
                        DutyScreen(
                            demoMode = route.demoMode,
                            openTimeline = entry.savedStateHandle.get<Boolean>("timeline") == true,
                            onTimelineOpened = { entry.savedStateHandle.remove<Boolean>("timeline") },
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
                        )
                    }
                }
            }
        }
    }
}
