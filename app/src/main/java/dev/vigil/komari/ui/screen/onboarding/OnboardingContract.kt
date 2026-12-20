package dev.vigil.komari.ui.screen.onboarding

import dev.vigil.komari.core.mvi.UiEffect
import dev.vigil.komari.core.mvi.UiEvent
import dev.vigil.komari.core.mvi.UiState
import dev.vigil.komari.domain.model.AuthType
import dev.vigil.komari.domain.model.PanelCapabilities
import dev.vigil.komari.ui.theme.ThemeMode

object OnboardingContract {

    data class State(
        val step: Int = 1,
        val additional: Boolean = false,
        val reconnect: Boolean = false,
        val urlInput: String = "",
        val clipboardUrl: String? = null,
        val isLoading: Boolean = false,
        val errorMessage: String? = null,
        val capabilities: PanelCapabilities? = null,
        val selectedAuthType: AuthType = AuthType.PASSWORD,
        val username: String = "",
        val password: String = "",
        val twoFaCode: String = "",
        val showTwoFaField: Boolean = false,
        val apiKey: String = "",
        val displayName: String = "",
        val alertOfflineEnabled: Boolean = true,
        val alertOfflineMinutes: Int = 3,
        val alertTrafficEnabled: Boolean = true,
        val alertHighLoadEnabled: Boolean = false,
        val themeMode: ThemeMode = ThemeMode.SYSTEM,
    ) : UiState

    sealed interface Event : UiEvent {
        data class UrlChanged(val value: String) : Event
        data class ClipboardDetected(val url: String?) : Event
        data object UseClipboardUrl : Event
        data object ProbeClicked : Event
        data class AuthTypeSelected(val authType: AuthType) : Event
        data object ProceedToLogin : Event
        data class UsernameChanged(val value: String) : Event
        data class PasswordChanged(val value: String) : Event
        data class TwoFaChanged(val value: String) : Event
        data class ApiKeyChanged(val value: String) : Event
        data class DisplayNameChanged(val value: String) : Event
        data object SubmitAuth : Event
        data class AlertOfflineToggled(val enabled: Boolean) : Event
        data class AlertOfflineMinutesChanged(val minutes: Int) : Event
        data class AlertTrafficToggled(val enabled: Boolean) : Event
        data class AlertHighLoadToggled(val enabled: Boolean) : Event
        data class SetThemeMode(val mode: ThemeMode) : Event
        data class FinishOnboarding(val allowNotifications: Boolean) : Event
        data object BackClicked : Event
        data object CancelLoading : Event
        data object EnterDemo : Event
    }

    sealed interface Effect : UiEffect {
        data class NavigateHome(val demoMode: Boolean) : Effect
    }
}
