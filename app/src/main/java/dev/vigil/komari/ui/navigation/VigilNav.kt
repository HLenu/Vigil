package dev.vigil.komari.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
sealed interface VigilRoute {
    @Serializable
    data object Onboarding : VigilRoute

    @Serializable
    data class ConnectPanel(val panelId: Long) : VigilRoute

    @Serializable
    data class DutyHome(val demoMode: Boolean = false) : VigilRoute

    @Serializable
    data class NodeDetail(
        val nodeUuid: String,
        val isDemo: Boolean = false,
        val demoScenario: String = "MULTI_ANOMALY",
        val focusStartMs: Long = 0L,
        val focusEndMs: Long = 0L,
    ) : VigilRoute

    @Serializable
    data class Terminal(
        val nodeUuid: String,
        val nodeName: String = "",
        val isDemo: Boolean = false,
        val openSnippets: Boolean = false,
    ) : VigilRoute
}
