package com.stealthtranslate.app

import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

/**
 * Launch-gate biometrics (spec §12). Uses the system BiometricPrompt — no
 * biometric data ever touches the app; the result is a local boolean that
 * only unlocks the UI (the PIN record remains the source of truth).
 */
object Biometrics {

    fun canAuthenticate(context: Context): Boolean {
        return try {
            BiometricManager.from(context)
                .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) ==
                BiometricManager.BIOMETRIC_SUCCESS
        } catch (_: Throwable) {
            false
        }
    }

    fun prompt(
        activity: FragmentActivity,
        onSucceeded: () -> Unit,
        onFailed: (String) -> Unit,
    ) {
        try {
            val executor = ContextCompat.getMainExecutor(activity)
            val callback = object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    onSucceeded()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                        errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON
                    ) {
                        onFailed(errString.toString())
                    }
                }

                override fun onAuthenticationFailed() {
                    // Keep the prompt open; the system shows its own hint.
                }
            }
            val prompt = BiometricPrompt(activity, executor, callback)
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitleText("Desbloquear StealthTranslate")
                .setSubtitleText("Confirma tu identidad para abrir la app")
                .setNegativeButtonText("Usar PIN")
                .build()
            prompt.authenticate(info)
        } catch (e: Exception) {
            onFailed(e.message ?: "No se pudo iniciar la biometría")
        }
    }
}
