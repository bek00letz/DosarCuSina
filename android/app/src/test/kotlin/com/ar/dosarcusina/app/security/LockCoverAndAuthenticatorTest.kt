package com.ar.dosarcusina.app.security

import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import com.ar.dosarcusina.ui.locks.LockCover
import com.ar.dosarcusina.ui.locks.LockPrompt
import com.ar.dosarcusina.ui.locks.UnlockResult
import com.ar.dosarcusina.ui.locks.UnlockSession
import com.ar.dosarcusina.ui.locks.WindowPrivacyPolicy
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LockCoverAndAuthenticatorTest {
    @Test
    fun `API 30 never requests BIOMETRIC_WEAK combined with DEVICE_CREDENTIAL`() {
        val api30 = AuthenticatorChoice.candidates(Build.VERSION_CODES.R)
        val forbidden = Authenticators.BIOMETRIC_WEAK or Authenticators.DEVICE_CREDENTIAL
        assertFalse(forbidden in api30)
        assertFalse(api30.any { (it and Authenticators.BIOMETRIC_WEAK) == Authenticators.BIOMETRIC_WEAK })
        assertEquals(
            listOf(
                Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL,
                Authenticators.DEVICE_CREDENTIAL,
            ),
            api30,
        )
        val picked = AuthenticatorChoice.select(Build.VERSION_CODES.R) { mask ->
            if (mask == forbidden) BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE
            else if (mask == Authenticators.DEVICE_CREDENTIAL) BiometricManager.BIOMETRIC_SUCCESS
            else BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED
        }
        assertEquals(Authenticators.DEVICE_CREDENTIAL, picked)
    }

    @Test
    fun `API 31+ prefers strong or weak biometric with device credential and falls back cleanly`() {
        val api31 = AuthenticatorChoice.candidates(Build.VERSION_CODES.S)
        assertEquals(
            Authenticators.BIOMETRIC_STRONG or Authenticators.BIOMETRIC_WEAK or Authenticators.DEVICE_CREDENTIAL,
            api31.first(),
        )
        assertNull(AuthenticatorChoice.select(Build.VERSION_CODES.S) { BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE })
        assertEquals(
            UnlockResult.CANCELLED,
            AuthenticatorChoice.mapError(BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED),
        )
        assertEquals(UnlockResult.FAILED, AuthenticatorChoice.mapError(BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT))
    }

    @Test
    fun `a key the unlock opens is offered a strong biometric or the phone's code, never a weak one`() {
        val forKey = AuthenticatorChoice.keyCandidates
        assertEquals(
            listOf(
                Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL,
                Authenticators.DEVICE_CREDENTIAL,
            ),
            forKey,
        )
        assertFalse(forKey.any { (it and Authenticators.BIOMETRIC_WEAK) == Authenticators.BIOMETRIC_WEAK })
        val picked = AuthenticatorChoice.selectForKey { mask ->
            if (mask == Authenticators.DEVICE_CREDENTIAL) BiometricManager.BIOMETRIC_SUCCESS
            else BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED
        }
        assertEquals(Authenticators.DEVICE_CREDENTIAL, picked)
    }

    @Test
    fun `confirmFresh always invokes prompt even when session is already unlocked`() = runBlocking {
        var calls = 0
        val session = UnlockSession(
            prompt = LockPrompt {
                calls += 1
                UnlockResult.SUCCESS
            },
            monotonicClock = { 0L },
        )
        assertEquals(UnlockResult.SUCCESS, session.unlock("Open"))
        assertEquals(1, calls)
        assertEquals(UnlockResult.SUCCESS, session.confirmFresh("PIN"))
        assertEquals(2, calls)
    }

    @Test
    fun `revealing a code never opens the session`() = runBlocking {
        val session = UnlockSession(prompt = LockPrompt { UnlockResult.SUCCESS }, monotonicClock = { 0L })
        assertEquals(UnlockResult.SUCCESS, session.confirmFresh("PIN"))
        assertFalse(session.isUnlocked)

        session.unlock("Open")
        session.confirmFresh("PIN")
        assertTrue(session.isUnlocked)
    }

    @Test
    fun `the whole binder asks every time while any lock is on and leaves the session as it is`() = runBlocking {
        var calls = 0
        var answer = UnlockResult.SUCCESS
        val session = UnlockSession(
            prompt = LockPrompt {
                calls += 1
                answer
            },
            monotonicClock = { 0L },
        )
        // No lock on: nothing is asked.
        assertEquals(UnlockResult.SUCCESS, session.confirmFresh("Copie", whenLocked = false))
        assertEquals(0, calls)

        // A lock on, session closed: asked, and the session stays closed.
        assertEquals(UnlockResult.SUCCESS, session.confirmFresh("Copie", whenLocked = true))
        assertEquals(1, calls)
        assertFalse(session.isUnlocked)

        // With the session open it still asks every time.
        session.unlock("Open")
        calls = 0
        assertEquals(UnlockResult.SUCCESS, session.confirmFresh("Copie", whenLocked = true))
        assertEquals(UnlockResult.SUCCESS, session.confirmFresh("Copie", whenLocked = true))
        assertEquals(2, calls)
        assertTrue(session.isUnlocked)

        // Refused: no backup, and the open session isn't closed by it.
        answer = UnlockResult.CANCELLED
        assertEquals(UnlockResult.CANCELLED, session.confirmFresh("Copie", whenLocked = true))
        assertTrue(session.isUnlocked)
    }

    @Test
    fun `sending a locked category's document asks every time, an open one's never`() = runBlocking {
        var calls = 0
        var answer = UnlockResult.SUCCESS
        val session = UnlockSession(
            prompt = LockPrompt {
                calls += 1
                answer
            },
            monotonicClock = { 0L },
        )
        assertEquals(UnlockResult.SUCCESS, session.confirmFresh("Trimite", whenLocked = false))
        assertEquals(0, calls, "An open category's document goes without asking")

        session.unlock("Open")
        calls = 0
        assertEquals(UnlockResult.SUCCESS, session.confirmFresh("Trimite", whenLocked = true))
        assertEquals(1, calls, "With the session open it still asks")

        answer = UnlockResult.CANCELLED
        assertEquals(UnlockResult.CANCELLED, session.confirmFresh("Trimite", whenLocked = true))
        assertTrue(session.isUnlocked, "A refusal sends nothing and leaves the session as it was")
    }

    @Test
    fun `closing a locked deadline opens the session, and asks nothing once it is open`() = runBlocking {
        var calls = 0
        val session = UnlockSession(
            prompt = LockPrompt {
                calls += 1
                UnlockResult.SUCCESS
            },
            monotonicClock = { 0L },
        )
        assertEquals(UnlockResult.SUCCESS, session.confirmClosing("Termen"))
        assertEquals(1, calls)
        assertTrue(session.isUnlocked)
        assertEquals(UnlockResult.SUCCESS, session.confirmClosing("Termen"))
        assertEquals(1, calls)
    }

    @Test
    fun `LockCover matches iOS rules for app lock, authenticating, and background`() {
        assertEquals(
            LockCover.LOCK,
            LockCover.decide(
                appLockEnabled = true,
                anySectionLocked = false,
                isSessionUnlocked = false,
                phase = LockCover.Phase.ACTIVE,
                isAuthenticating = false,
                hasScreenLock = true,
            ),
        )
        assertNull(
            LockCover.decide(
                appLockEnabled = true,
                anySectionLocked = false,
                isSessionUnlocked = true,
                phase = LockCover.Phase.INACTIVE,
                isAuthenticating = true,
                hasScreenLock = true,
            ),
        )
        assertEquals(
            LockCover.PRIVACY,
            LockCover.decide(
                appLockEnabled = false,
                anySectionLocked = true,
                isSessionUnlocked = true,
                phase = LockCover.Phase.BACKGROUND,
                isAuthenticating = false,
                hasScreenLock = true,
            ),
        )
        assertNull(
            LockCover.decide(
                appLockEnabled = false,
                anySectionLocked = true,
                isSessionUnlocked = false,
                phase = LockCover.Phase.BACKGROUND,
                isAuthenticating = false,
                hasScreenLock = true,
            ),
        )
    }

    @Test
    fun `WindowPrivacyPolicy hides recents on API 33+ without blocking unlocked screenshots`() {
        val unlockedWithLockedCategory = WindowPrivacyPolicy.decide(
            sdkInt = Build.VERSION_CODES.TIRAMISU,
            appLockEnabled = false,
            anySectionLocked = true,
            isSessionUnlocked = true,
            isScreenShowingLockedGate = false,
            hasScreenLock = true,
        )
        assertFalse(unlockedWithLockedCategory.recentsScreenshotEnabled)
        assertFalse(unlockedWithLockedCategory.flagSecure)

        val lockedGateVisible = WindowPrivacyPolicy.decide(
            sdkInt = Build.VERSION_CODES.TIRAMISU,
            appLockEnabled = false,
            anySectionLocked = true,
            isSessionUnlocked = false,
            isScreenShowingLockedGate = true,
            hasScreenLock = true,
        )
        assertFalse(lockedGateVisible.recentsScreenshotEnabled)
        assertTrue(lockedGateVisible.flagSecure)

        val noLocks = WindowPrivacyPolicy.decide(
            sdkInt = Build.VERSION_CODES.TIRAMISU,
            appLockEnabled = false,
            anySectionLocked = false,
            isSessionUnlocked = false,
            isScreenShowingLockedGate = false,
            hasScreenLock = true,
        )
        assertTrue(noLocks.recentsScreenshotEnabled)
        assertFalse(noLocks.flagSecure)
    }
}
