package dev.vigil.komari.ui.screen.onboarding

import androidx.lifecycle.viewModelScope
import dev.vigil.komari.core.mvi.MviViewModel
import dev.vigil.komari.data.local.preferences.UserPreferencesRepository
import dev.vigil.komari.data.repository.PanelRepositoryImpl
import dev.vigil.komari.domain.model.AuthType
import dev.vigil.komari.domain.repository.PanelAuthResult
import dev.vigil.komari.domain.repository.PanelRepository
import dev.vigil.komari.domain.repository.ProbeResult
import dev.vigil.komari.ui.theme.ThemeMode
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first

class OnboardingViewModel(
    private val panelRepository: PanelRepository,
    private val prefsRepository: UserPreferencesRepository,
    private val connectId: Long = -1L,
) : MviViewModel<OnboardingContract.State, OnboardingContract.Event, OnboardingContract.Effect>(
    OnboardingContract.State(additional = connectId >= 0, reconnect = connectId > 0, isLoading = connectId > 0)
) {
    private var activeJob: Job? = null

    init {
        viewModelScope.launch {
            prefsRepository.preferencesFlow.collect { prefs ->
                setState { copy(themeMode = ThemeMode.fromKey(prefs.themeMode)) }
            }
        }
        if (connectId > 0) viewModelScope.launch {
            val panel = panelRepository.observePanels().first().firstOrNull { it.id == connectId }
            if (panel == null) {
                setState { copy(isLoading = false, reconnect = false) }
                return@launch
            }
            setState { copy(urlInput = panel.baseUrl, displayName = panel.displayName,
                selectedAuthType = panel.authType, username = panel.username, isLoading = false) }
            runProbe()
        }
    }

    override fun onEvent(event: OnboardingContract.Event) {
        if (event == OnboardingContract.Event.CancelLoading) {
            activeJob?.cancel()
            activeJob = null
            setState { copy(isLoading = false) }
            return
        }
        if (event is OnboardingContract.Event.SetThemeMode) {
            viewModelScope.launch { prefsRepository.setThemeMode(event.mode) }
            return
        }
        if (currentState.isLoading) return
        when (event) {
            is OnboardingContract.Event.UrlChanged -> changeUrl(event.value)
            is OnboardingContract.Event.ClipboardDetected -> {
                if (!currentState.reconnect && currentState.urlInput.isBlank()) {
                    val url = PanelRepositoryImpl.normalizeUrl(event.url.orEmpty())
                    if (url.startsWith("https://")) setState { copy(clipboardUrl = url) }
                }
            }
            OnboardingContract.Event.UseClipboardUrl -> {
                val url = currentState.clipboardUrl ?: return
                changeUrl(url)
            }
            OnboardingContract.Event.ProbeClicked -> runProbe()
            is OnboardingContract.Event.AuthTypeSelected -> {
                if (currentState.reconnect) return
                if (event.authType == AuthType.GUEST && currentState.capabilities?.privateSite == true) return
                setState { copy(selectedAuthType = event.authType, errorMessage = null) }
            }
            OnboardingContract.Event.ProceedToLogin -> {
                val normalized = PanelRepositoryImpl.normalizeUrl(currentState.urlInput)
                val defaultName = currentState.capabilities?.siteName?.ifBlank {
                    PanelRepositoryImpl.extractHost(normalized)
                } ?: PanelRepositoryImpl.extractHost(normalized)
                setState {
                    copy(
                        step = 3,
                        displayName = displayName.ifBlank { defaultName },
                        errorMessage = null,
                    )
                }
            }
            is OnboardingContract.Event.UsernameChanged -> setState { copy(username = event.value, errorMessage = null) }
            is OnboardingContract.Event.PasswordChanged -> setState { copy(password = event.value, errorMessage = null) }
            is OnboardingContract.Event.TwoFaChanged -> setState { copy(twoFaCode = event.value.filter(Char::isDigit).take(6), errorMessage = null) }
            is OnboardingContract.Event.ApiKeyChanged -> setState { copy(apiKey = event.value, errorMessage = null) }
            is OnboardingContract.Event.DisplayNameChanged -> setState { copy(displayName = event.value) }
            OnboardingContract.Event.SubmitAuth -> submitAuth()
            is OnboardingContract.Event.AlertOfflineToggled -> setState { copy(alertOfflineEnabled = event.enabled) }
            is OnboardingContract.Event.AlertOfflineMinutesChanged -> setState { copy(alertOfflineMinutes = event.minutes.coerceIn(1, 60)) }
            is OnboardingContract.Event.AlertTrafficToggled -> setState { copy(alertTrafficEnabled = event.enabled) }
            is OnboardingContract.Event.AlertHighLoadToggled -> setState { copy(alertHighLoadEnabled = event.enabled) }
            is OnboardingContract.Event.FinishOnboarding -> finishOnboarding(event.allowNotifications)
            OnboardingContract.Event.BackClicked -> {
                val target = (currentState.step - 1).coerceAtLeast(1)
                setState { copy(step = target, errorMessage = null) }
            }
            OnboardingContract.Event.EnterDemo -> {
                sendEffect(OnboardingContract.Effect.NavigateHome(demoMode = true))
            }
        }
    }

    private fun changeUrl(url: String) {
        setState {
            copy(urlInput = url, clipboardUrl = null, capabilities = null, errorMessage = null,
                username = "", password = "", twoFaCode = "", apiKey = "", displayName = "", showTwoFaField = false)
        }
    }

    private fun runProbe() {
        val raw = currentState.urlInput.trim()
        if (raw.isBlank()) {
            setState { copy(errorMessage = "请输入 Komari 面板地址") }
            return
        }
        val normalized = PanelRepositoryImpl.normalizeUrl(raw)
        if (normalized.isEmpty()) {
            setState { copy(errorMessage = "面板地址格式无效，请移除账号、查询参数和片段") }
            return
        }
        setState { copy(isLoading = true, errorMessage = null, urlInput = normalized) }
        activeJob?.cancel()
        activeJob = viewModelScope.launch {
            when (val result = panelRepository.probePanel(normalized)) {
                is ProbeResult.Success -> {
                    val caps = result.capabilities
                    val nextAuth = if (caps.privateSite && currentState.selectedAuthType == AuthType.GUEST) {
                        AuthType.PASSWORD
                    } else {
                        currentState.selectedAuthType
                    }
                    setState {
                        copy(
                            isLoading = false,
                            capabilities = caps,
                            selectedAuthType = nextAuth,
                            step = 2,
                            errorMessage = null,
                        )
                    }
                }
                is ProbeResult.Error -> {
                    setState { copy(isLoading = false, errorMessage = result.message) }
                }
            }
        }
    }

    private fun submitAuth() {
        val s = currentState
        val caps = s.capabilities ?: return
        val cleanUrl = PanelRepositoryImpl.normalizeUrl(s.urlInput)
        val display = s.displayName.trim().ifBlank { PanelRepositoryImpl.extractHost(cleanUrl) }

        if (s.selectedAuthType == AuthType.PASSWORD && (s.username.isBlank() || s.password.isBlank())) {
            setState { copy(errorMessage = "请输入用户名和密码") }
            return
        }
        if (s.selectedAuthType == AuthType.API_KEY && s.apiKey.isBlank()) {
            setState { copy(errorMessage = "请输入 API Key") }
            return
        }

        setState { copy(isLoading = true, errorMessage = null) }
        activeJob?.cancel()
        activeJob = viewModelScope.launch {
            val result = try {
                when (s.selectedAuthType) {
                    AuthType.PASSWORD -> panelRepository.connectPassword(
                        baseUrl = cleanUrl,
                        displayName = display,
                        username = s.username,
                        password = s.password,
                        twoFaCode = s.twoFaCode.takeIf { it.isNotBlank() },
                        capabilities = caps,
                    )
                    AuthType.API_KEY -> panelRepository.connectApiKey(
                        baseUrl = cleanUrl,
                        displayName = display,
                        apiKey = s.apiKey,
                        capabilities = caps,
                    )
                    AuthType.GUEST -> panelRepository.connectGuest(
                        baseUrl = cleanUrl,
                        displayName = display,
                        capabilities = caps,
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                PanelAuthResult.Error("无法保存面板，请检查设备存储和安全设置")
            }
            when (result) {
                is PanelAuthResult.Success -> {
                    // Never keep raw password or 2FA code in memory longer than necessary
                    setState {
                        copy(
                            isLoading = false,
                            password = "",
                            twoFaCode = "",
                            apiKey = "",
                            step = if (s.additional) 3 else 4,
                            errorMessage = null,
                        )
                    }
                    if (s.additional) sendEffect(OnboardingContract.Effect.NavigateHome(demoMode = false))
                }
                is PanelAuthResult.Requires2FA -> {
                    setState {
                        copy(
                            isLoading = false,
                            showTwoFaField = true,
                            errorMessage = result.message,
                        )
                    }
                }
                is PanelAuthResult.Error -> {
                    setState { copy(isLoading = false, errorMessage = result.message) }
                }
            }
        }
    }

    private fun finishOnboarding(allowed: Boolean) {
        val s = currentState
        viewModelScope.launch {
            prefsRepository.setAlertDefaults(
                notificationsEnabled = allowed,
                offlineEnabled = s.alertOfflineEnabled,
                offlineMinutes = s.alertOfflineMinutes,
                trafficEnabled = s.alertTrafficEnabled,
                highLoadEnabled = s.alertHighLoadEnabled,
            )
            sendEffect(OnboardingContract.Effect.NavigateHome(demoMode = false))
        }
    }
}
