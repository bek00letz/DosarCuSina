@file:Suppress("MatchingDeclarationName") // UnlockResult, LockPrompt, and UnlockSession live together.

package com.ar.dosarcusina.ui.locks

import android.os.SystemClock
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.locks.LockLowering
import javax.crypto.Cipher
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
 * Whether the phone has a screen lock of its own (a PIN, pattern or password): the app's locks are the phone's
 * lock, never a second one, so without it they don't lock (docs/DECISIONS.md, 2026-12-14).
 */
fun interface DeviceSecurity {
    fun hasScreenLock(): Boolean

    companion object {
        /** A phone with a screen lock: the locks ask as chosen. */
        val Locked: DeviceSecurity = DeviceSecurity { true }
    }
}

/**
 * The one unlock session for the app lock and category locks, matching the iOS app's
 * `BiometricVaultManager` timing rules: tracks time away using [monotonicClock] (never wall-clock
 * time, so changing the clock can't stretch a session) and closes after [AWAY_GRACE_MILLIS] away
 * ([away], which leaves out the time in a picker the app opened).
 */
@Stable
class UnlockSession(
    private val prompt: LockPrompt = LockPrompt.Direct,
    private val monotonicClock: () -> Long = SystemClock::elapsedRealtime,
    private val deviceSecurity: DeviceSecurity = DeviceSecurity.Locked,
    private val keyPrompt: KeyPrompt = KeyPrompt.Direct,
) {
    private val mutex = Mutex()

    /** How long the app was away; pickers the app opens tell it when they start and answer. */
    val away = AwayTime(monotonicClock)
    private val lowering = object : LockLowering.Confirmation() {
        override suspend fun confirmed(reason: String): Boolean = ask(reason) == UnlockResult.SUCCESS
    }

    /** Whether the session was opened with the phone's lock. */
    private var isOpen: Boolean by mutableStateOf(false)

    /**
     * Whether the phone has a screen lock, read again whenever the app comes to the front or its window
     * gets the focus back ([onForegrounded]), and before every question. Without one, the locks don't
     * lock: the person's choices stay, and apply again by themselves once a screen lock is set.
     */
    var locksApply: Boolean by mutableStateOf(deviceSecurity.hasScreenLock())
        private set

    /**
     * How many times the app came to the front or its window got the focus back ([onForegrounded]) since
     * it started: what follows the phone's own settings (the codes' keys) reads them again each time.
     */
    var timesInFront: Int by mutableIntStateOf(0)
        private set

    /** Whether locked parts show: the session is open, or the phone has no screen lock to ask with. */
    val isUnlocked: Boolean get() = isOpen || !locksApply

    /**
     * Asks the phone's lock, or answers yes at once on a phone without one: the one place every question
     * goes. A yes from the phone's lock ends any stay away under way, which the question itself may have
     * caused by covering the app (a PIN or pattern can): the person just proved who they are, so the time
     * spent proving it isn't time away. It neither opens nor closes the session; a no or a cancel leaves
     * the stay counting.
     */
    private suspend fun ask(reason: String): UnlockResult {
        locksApply = deviceSecurity.hasScreenLock()
        if (!locksApply) return UnlockResult.SUCCESS
        val result = prompt.confirm(reason)
        if (result == UnlockResult.SUCCESS) away.forget()
        return result
    }

    var isAuthenticating: Boolean by mutableStateOf(false)
        private set

    /** Opens the unlock session for the app or a locked category. */
    suspend fun unlock(reason: String): UnlockResult = mutex.withLock {
        isAuthenticating = true
        try {
            val result = ask(reason)
            // Only the phone's lock opens the session: a yes without one keeps nothing open once a lock is set.
            if (result == UnlockResult.SUCCESS && locksApply) isOpen = true
            result
        } finally {
            isAuthenticating = false
        }
    }

    /**
     * Asks for a fresh biometric or device-PIN check every time, even when the session is already open,
     * whenever a lock covers what is asked for ([whenLocked]); otherwise it goes without asking. It
     * never opens or closes the session: the answer is for this one step only. iOS's
     * `BiometricVaultManager`, one rule for three of its questions:
     * - revealing or copying a sealed code (`authenticateForReveal`, `SecretReveal`): always;
     * - the whole binder leaving the app or brought in over it, a backup's export or either way of
     *   bringing one in (`confirmWholeBinder`): whenever the app lock or any section lock is on;
     * - a document of a locked category leaving the phone, „Trimite” (`confirmSharing`): only then.
     */
    suspend fun confirmFresh(reason: String, whenLocked: Boolean = true): UnlockResult = mutex.withLock {
        if (!whenLocked) return@withLock UnlockResult.SUCCESS
        isAuthenticating = true
        try {
            ask(reason)
        } finally {
            isAuthenticating = false
        }
    }

    /**
     * Asks the phone's unlock for a key that opens only through it ([cipher], the codes' phone key),
     * every time, as [confirmFresh] asks for a code: the one question for the step, never opening or
     * closing the session. It asks even on a phone without a screen lock now, since only the unlock
     * lets such a key through; a yes ends any stay away under way, as [ask]'s does.
     */
    suspend fun confirmWithKey(reason: String, cipher: Cipher): KeyAnswer = mutex.withLock {
        isAuthenticating = true
        try {
            locksApply = deviceSecurity.hasScreenLock()
            keyPrompt.authorize(reason, cipher).also { answer ->
                if (answer is KeyAnswer.Authorized) away.forget()
            }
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
     * Asks before a locked category's deadline is closed, when the session isn't open, and opens it, as
     * opening the section would; with the session open, nothing is asked. The caller asks only where
     * [com.ar.dosarcusina.core.deadlines.DeadlineChange] says closing asks. iOS's
     * `BiometricVaultManager.confirmClosing` (its `unlock`).
     */
    suspend fun confirmClosing(reason: String): UnlockResult =
        if (isUnlocked) UnlockResult.SUCCESS else unlock(reason)

    /**
     * Before [confirmFresh] for the whole binder and [confirmClosing]: one answer for a backup and a locked deadline,
     * which let a backup through without asking while the session was open and never opened the session
     * for a deadline. No longer called; kept as the way back.
     */
    suspend fun confirmAction(reason: String): UnlockResult = mutex.withLock {
        if (isUnlocked) return@withLock UnlockResult.SUCCESS
        isAuthenticating = true
        try {
            ask(reason)
        } finally {
            isAuthenticating = false
        }
    }

    /**
     * Notes when the app leaves the foreground, only while the session is open: a closed session has
     * nothing to close, and the phone's lock question covering the app (a PIN or pattern can) must not
     * count against the session its yes opens.
     */
    fun onBackgrounded() {
        if (isOpen) away.left()
    }

    /**
     * The screen went off ([AwayTime.screenOff]); [screenIsOn] says whether it is on again by the time
     * the app is told. Word of it that comes late, for a stay already settled, closes the session now.
     */
    fun onScreenOff(screenIsOn: Boolean) {
        if (away.screenOff(screenIsOn)) isOpen = false
    }

    /**
     * The app is in front again, or its window has the focus back: in split screen the app stays in
     * front while the phone's screen lock is changed in the other half, so the lock is read again here
     * either way. Time away counts only after [onBackgrounded]; a window that only lost the focus was
     * never away.
     */
    fun onForegrounded() {
        locksApply = deviceSecurity.hasScreenLock()
        timesInFront += 1
        if (away.cameBack()) isOpen = false
    }

    fun lockNow() {
        away.forget()
        isOpen = false
    }

    companion object {
        /** One minute away before the session closes, matching iOS `BiometricVaultManager`. */
        const val AWAY_GRACE_MILLIS: Long = AwayTime.AWAY_GRACE_MILLIS
    }
}

val LocalUnlockSession = staticCompositionLocalOf<UnlockSession> {
    error("No UnlockSession: provided by AppRoot")
}
