package dev.vigil.komari.ui.privacy

import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModel
import dev.vigil.komari.R

enum class GateAction { ENABLE, DISABLE, UNLOCK }

/** Survives rotation, never process death. Only a pending platform prompt may grant access. */
class ScreenGate : ViewModel() {
    var granted by mutableStateOf(false)
        private set
    var pending by mutableStateOf<GateAction?>(null)
        private set
    var message by mutableStateOf<String?>(null)
        private set

    fun begin(action: GateAction): Boolean {
        if (pending != null) return false
        pending = action
        message = null
        return true
    }

    fun cancel(error: String?) {
        pending = null
        message = error
    }

    fun success(): GateAction? {
        val action = pending ?: return null
        pending = null
        message = null
        granted = true
        return action
    }

    fun background() {
        granted = false
    }
}

class DevicePrompt(
    private val activity: FragmentActivity,
    private val gate: ScreenGate,
    private val changeSetting: (Boolean) -> Unit,
) {
    private val methods = if (Build.VERSION.SDK_INT >= 30) BIOMETRIC_STRONG or DEVICE_CREDENTIAL
        else BIOMETRIC_WEAK or DEVICE_CREDENTIAL

    private val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity),
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                when (gate.success()) {
                    GateAction.ENABLE -> changeSetting(true)
                    GateAction.DISABLE -> changeSetting(false)
                    else -> Unit
                }
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                gate.cancel(errString.toString())
            }
        })

    fun request(action: GateAction) {
        if (!gate.begin(action)) return
        val error = activity.getString(R.string.lock_unavailable)
        if (BiometricManager.from(activity).canAuthenticate(methods) != BiometricManager.BIOMETRIC_SUCCESS) {
            gate.cancel(error)
            return
        }
        try {
            val title = when (action) {
                GateAction.ENABLE -> R.string.lock_enable
                GateAction.DISABLE -> R.string.lock_disable
                GateAction.UNLOCK -> R.string.lock_open
            }
            prompt.authenticate(BiometricPrompt.PromptInfo.Builder()
                .setTitle(activity.getString(title))
                .setAllowedAuthenticators(methods)
                .build())
        } catch (_: IllegalStateException) {
            gate.cancel(error)
        }
    }
}
