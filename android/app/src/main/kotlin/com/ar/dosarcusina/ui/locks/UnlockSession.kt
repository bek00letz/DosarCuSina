@file:Suppress("MatchingDeclarationName") // UnlockResult, LockPrompt, and UnlockSession live together.

package com.ar.dosarcusina.ui.locks

import android.os.SystemClock
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.locks.LockLowering
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Result of an unlock or confirmation prompt. */
enum class UnlockResult {
    SUCCESS,
    CANCELLED,
    FAILED,
    ;

    val feedbackMessage: String?
        get() = when (this) {
            SUCCESS -> null
            CANCELLED -> Word.app("Ai anulat. Restul aplicației merge normal; aici intri când vrei.").written()
            FAILED -> Word.app("Nu te-am recunoscut. Încearcă din nou sau folosește codul telefonului.").written()
        }
}

/**
 * Seam for confirming with the phone's lock (fingerprint, face or PIN). Phase 6 plugs Android's
 * `BiometricPrompt` here; until then [Direct] grants confirmation cleanly so every flow works.
 */
fun interface LockPrompt {
    suspend fun confirm(reason: String): UnlockResult

    companion object {
        val Direct: LockPrompt = LockPrompt { UnlockResult.SUCCESS }
    }
}

/**
 * The one unlock session for the app lock and category locks, matching the iOS app's
 * `BiometricVaultManager` timing rules: tracks time away using [monotonicClock] (never wall-clock
 * time, so changing the clock can't stretch a session) and closes after [AWAY_GRACE_MILLIS] away.
 */
@Stable
class UnlockSession(
    private val prompt: LockPrompt = LockPrompt.Direct,
    private val monotonicClock: () -> Long = SystemClock::elapsedRealtime,
) {
    private val mutex = Mutex()
    private var backgroundedAt: Long? = null
    private val lowering = object : LockLowering.Confirmation() {
        override suspend fun confirmed(reason: String): Boolean = prompt.confirm(reason) == UnlockResult.SUCCESS
    }

    var isUnlocked: Boolean by mutableStateOf(false)
        private set

    var isAuthenticating: Boolean by mutableStateOf(false)
        private set

    /** Opens the unlock session for the app or a locked category. */
    suspend fun unlock(reason: String): UnlockResult = mutex.withLock {
        isAuthenticating = true
        try {
            val result = prompt.confirm(reason)
            if (result == UnlockResult.SUCCESS) isUnlocked = true
            result
        } finally {
            isAuthenticating = false
        }
    }

    /**
     * Always asks for a fresh biometric or device-PIN check even when the session is already open
     * (used before revealing or copying a sealed PIN/secret code, matching iOS `SecretReveal`). It never
     * opens or closes the session: the answer is for this one reveal only, as iOS's
     * `BiometricVaultManager.authenticateForReveal`.
     */
    suspend fun confirmFresh(reason: String): UnlockResult = mutex.withLock {
        isAuthenticating = true
        try {
            prompt.confirm(reason)
        } finally {
            isAuthenticating = false
        }
    }

    /**
     * Confirms lowering a lock (turning off app lock or a category lock, or keeping locks after an
     * unreadable file) every time, even when the session is already open.
     */
    suspend fun confirmLowering(reason: String): LockLowering? = mutex.withLock {
        isAuthenticating = true
        try {
            lowering.confirmLowering(reason)
        } finally {
            isAuthenticating = false
        }
    }

    /**
     * Asks before the whole binder leaves the app or is brought in over it (a backup's export, either
     * way of bringing one in), whenever any lock is on ([appLockOn] or [anySectionLocked]): every time,
     * even with the session open, and never opening or closing it. With no lock on, nothing is asked.
     * iOS's `BiometricVaultManager.confirmWholeBinder`.
     */
    suspend fun confirmWholeBinder(appLockOn: Boolean, anySectionLocked: Boolean, reason: String): UnlockResult =
        if (appLockOn || anySectionLocked) confirmFresh(reason) else UnlockResult.SUCCESS

    /**
     * Asks before a document of a locked category leaves the phone („Trimite”): every time, even with
     * the session open, never opening or closing it. A document no locked section holds goes without
     * asking. iOS's `BiometricVaultManager.confirmSharing(fromLockedCategory:reason:)`.
     */
    suspend fun confirmSharing(fromLockedCategory: Boolean, reason: String): UnlockResult =
        if (fromLockedCategory) confirmFresh(reason) else UnlockResult.SUCCESS

    /**
     * Asks before a locked category's deadline is closed, when the session isn't open, and opens it, as
     * opening the section would; with the session open, nothing is asked. The caller asks only where
     * [com.ar.dosarcusina.core.deadlines.DeadlineChange] says closing asks. iOS's
     * `BiometricVaultManager.confirmClosing` (its `unlock`).
     */
    suspend fun confirmClosing(reason: String): UnlockResult =
        if (isUnlocked) UnlockResult.SUCCESS else unlock(reason)

    /**
     * Before [confirmWholeBinder] and [confirmClosing]: one answer for a backup and a locked deadline,
     * which let a backup through without asking while the session was open and never opened the session
     * for a deadline. No longer called; kept as the way back.
     */
    suspend fun confirmAction(reason: String): UnlockResult = mutex.withLock {
        if (isUnlocked) return@withLock UnlockResult.SUCCESS
        isAuthenticating = true
        try {
            prompt.confirm(reason)
        } finally {
            isAuthenticating = false
        }
    }

    /** Notes when the app leaves the foreground; closes the session if away beyond [AWAY_GRACE_MILLIS]. */
    fun onBackgrounded() {
        if (isUnlocked && backgroundedAt == null) backgroundedAt = monotonicClock()
    }

    fun onForegrounded() {
        val awaySince = backgroundedAt ?: return
        backgroundedAt = null
        if (monotonicClock() - awaySince >= AWAY_GRACE_MILLIS) {
            isUnlocked = false
        }
    }

    fun lockNow() {
        backgroundedAt = null
        isUnlocked = false
    }

    companion object {
        /** One minute away before the session closes, matching iOS `BiometricVaultManager`. */
        const val AWAY_GRACE_MILLIS: Long = 60_000L
    }
}

val LocalUnlockSession = staticCompositionLocalOf<UnlockSession> {
    error("No UnlockSession: provided by AppRoot")
}
