package com.ar.dosarcusina.app.security

import android.app.Activity
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import com.ar.dosarcusina.app.R
import com.ar.dosarcusina.ui.locks.LockPrompt
import com.ar.dosarcusina.ui.locks.UnlockResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * Pure authenticator selection rule across Android 11 (API 30) and Android 12+ (API 31+), kept
 * testable on the JVM without Android framework stubs.
 *
 * On API 30, `BIOMETRIC_WEAK or DEVICE_CREDENTIAL` is rejected by `BiometricPrompt`, so only
 * `BIOMETRIC_STRONG or DEVICE_CREDENTIAL` and `DEVICE_CREDENTIAL` are tried.
 */
object AuthenticatorChoice {
    fun candidates(sdkInt: Int): List<Int> = if (sdkInt >= Build.VERSION_CODES.S) {
        listOf(
            Authenticators.BIOMETRIC_STRONG or Authenticators.BIOMETRIC_WEAK or Authenticators.DEVICE_CREDENTIAL,
            Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL,
            Authenticators.DEVICE_CREDENTIAL,
        )
    } else {
        listOf(
            Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL,
            Authenticators.DEVICE_CREDENTIAL,
        )
    }

    fun select(sdkInt: Int, canAuthenticate: (Int) -> Int): Int? =
        candidates(sdkInt).firstOrNull { mask ->
            canAuthenticate(mask) == BiometricManager.BIOMETRIC_SUCCESS
        }

    fun mapError(errorCode: Int): UnlockResult = when (errorCode) {
        BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED,
        BiometricPrompt.BIOMETRIC_ERROR_CANCELED,
        -> UnlockResult.CANCELLED
        else -> UnlockResult.FAILED
    }
}

/**
 * Platform [LockPrompt] using Android's [BiometricPrompt] with device-credential fallback (no
 * `setNegativeButton`, since `DEVICE_CREDENTIAL` provides the system's PIN/pattern/password option).
 */
class AndroidLockPrompt(
    private val activityProvider: () -> Activity?,
) : LockPrompt {
    override suspend fun confirm(reason: String): UnlockResult = withContext(Dispatchers.Main.immediate) {
        val activity = activityProvider() ?: return@withContext UnlockResult.FAILED
        if (activity.isFinishing || activity.isDestroyed) return@withContext UnlockResult.FAILED
        val manager = activity.getSystemService(BiometricManager::class.java)
            ?: return@withContext UnlockResult.FAILED
        val authenticators = AuthenticatorChoice.select(Build.VERSION.SDK_INT) { mask ->
            runCatching { manager.canAuthenticate(mask) }.getOrDefault(BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED)
        } ?: return@withContext UnlockResult.FAILED

        val title = activity.getString(R.string.app_name)
        val prompt = BiometricPrompt.Builder(activity)
            .setTitle(title)
            .setSubtitle(reason)
            .setAllowedAuthenticators(authenticators)
            .build()

        suspendCancellableCoroutine { continuation ->
            val signal = CancellationSignal()
            continuation.invokeOnCancellation { signal.cancel() }
            prompt.authenticate(
                signal,
                activity.mainExecutor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                        if (continuation.isActive) continuation.resume(UnlockResult.SUCCESS)
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                        if (continuation.isActive) continuation.resume(AuthenticatorChoice.mapError(errorCode))
                    }

                    override fun onAuthenticationFailed() {
                        // System prompt keeps showing and lets the person retry or use the PIN.
                    }
                },
            )
        }
    }
}
