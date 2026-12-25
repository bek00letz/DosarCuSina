package com.ar.dosarcusina.app.security

import android.app.Activity
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import com.ar.dosarcusina.app.R
import com.ar.dosarcusina.ui.locks.KeyAnswer
import com.ar.dosarcusina.ui.locks.KeyPrompt
import com.ar.dosarcusina.ui.locks.LockPrompt
import com.ar.dosarcusina.ui.locks.UnlockResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import javax.crypto.Cipher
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

    /**
     * What a key that opens only through the phone's unlock accepts (the codes' phone key): a strong
     * fingerprint or face, or the phone's code, on every Android the app runs on; never a weak one.
     */
    val keyCandidates: List<Int> = listOf(
        Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL,
        Authenticators.DEVICE_CREDENTIAL,
    )

    fun select(sdkInt: Int, canAuthenticate: (Int) -> Int): Int? = firstAvailable(candidates(sdkInt), canAuthenticate)

    fun selectForKey(canAuthenticate: (Int) -> Int): Int? = firstAvailable(keyCandidates, canAuthenticate)

    private fun firstAvailable(candidates: List<Int>, canAuthenticate: (Int) -> Int): Int? =
        candidates.firstOrNull { mask -> canAuthenticate(mask) == BiometricManager.BIOMETRIC_SUCCESS }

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
    override suspend fun confirm(reason: String): UnlockResult =
        PhonePrompt.ask(activityProvider(), reason, crypto = null) { manager ->
            AuthenticatorChoice.select(Build.VERSION.SDK_INT) { mask -> manager.canAuthenticateOrNone(mask) }
        }.result
}

/**
 * Platform [KeyPrompt]: the same question, with the key's cipher as its `CryptoObject`, so the phone lets
 * the key through once the person proves who they are; only what such a key accepts is offered
 * ([AuthenticatorChoice.keyCandidates]).
 */
class AndroidKeyPrompt(
    private val activityProvider: () -> Activity?,
) : KeyPrompt {
    override suspend fun authorize(reason: String, cipher: Cipher): KeyAnswer {
        val answer = PhonePrompt.ask(activityProvider(), reason, BiometricPrompt.CryptoObject(cipher)) { manager ->
            AuthenticatorChoice.selectForKey { mask -> manager.canAuthenticateOrNone(mask) }
        }
        val authorized = answer.crypto?.cipher?.takeIf { answer.result == UnlockResult.SUCCESS }
        return if (authorized != null) KeyAnswer.Authorized(authorized) else KeyAnswer.Refused(answer.result)
    }
}

private fun BiometricManager.canAuthenticateOrNone(mask: Int): Int =
    runCatching { canAuthenticate(mask) }.getOrDefault(BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED)

/** The one way the phone's unlock is asked, with or without a key's [BiometricPrompt.CryptoObject]. */
private object PhonePrompt {
    class Answer(val result: UnlockResult, val crypto: BiometricPrompt.CryptoObject? = null)

    suspend fun ask(
        activity: Activity?,
        reason: String,
        crypto: BiometricPrompt.CryptoObject?,
        authenticators: (BiometricManager) -> Int?,
    ): Answer = withContext(Dispatchers.Main.immediate) {
        val manager = activity?.takeUnless { it.isFinishing || it.isDestroyed }
            ?.getSystemService(BiometricManager::class.java)
        val allowed = manager?.let(authenticators)
        if (activity == null || allowed == null) {
            Answer(UnlockResult.FAILED)
        } else {
            show(activity, reason, crypto, allowed)
        }
    }

    private suspend fun show(
        activity: Activity,
        reason: String,
        crypto: BiometricPrompt.CryptoObject?,
        allowed: Int,
    ): Answer {
        val prompt = BiometricPrompt.Builder(activity)
            .setTitle(activity.getString(R.string.app_name))
            .setSubtitle(reason)
            .setAllowedAuthenticators(allowed)
            .build()
        return suspendCancellableCoroutine { continuation ->
            val signal = CancellationSignal()
            continuation.invokeOnCancellation { signal.cancel() }
            val callback = object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                    if (continuation.isActive) continuation.resume(Answer(UnlockResult.SUCCESS, result?.cryptoObject))
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    if (continuation.isActive) continuation.resume(Answer(AuthenticatorChoice.mapError(errorCode)))
                }

                override fun onAuthenticationFailed() {
                    // System prompt keeps showing and lets the person retry or use the PIN.
                }
            }
            if (crypto == null) {
                prompt.authenticate(signal, activity.mainExecutor, callback)
            } else {
                prompt.authenticate(crypto, signal, activity.mainExecutor, callback)
            }
        }
    }
}
