package com.ar.dosarcusina.app.security

import android.os.Build
import com.ar.dosarcusina.ui.locks.DeviceSecurity
import com.ar.dosarcusina.ui.locks.LockCover
import com.ar.dosarcusina.ui.locks.LockPrompt
import com.ar.dosarcusina.ui.locks.UnlockResult
import com.ar.dosarcusina.ui.locks.UnlockSession
import com.ar.dosarcusina.ui.locks.WindowPrivacyPolicy
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The app's locks are the phone's lock, never a second one: on a phone with no screen lock they don't lock, every
 * question the lock layer asks is answered yes without a prompt, and the person's choices stay for when one is set.
 */
class NoScreenLockTest {
    private class Phone(var hasScreenLock: Boolean) : DeviceSecurity {
        override fun hasScreenLock() = hasScreenLock
    }

    private class CountingPrompt(private val answer: UnlockResult) : LockPrompt {
        var asked = 0
        override suspend fun confirm(reason: String): UnlockResult {
            asked += 1
            return answer
        }
    }

    private fun session(phone: Phone, prompt: LockPrompt) =
        UnlockSession(prompt = prompt, monotonicClock = { 0L }, deviceSecurity = phone)

    @Test
    fun `without a screen lock everything is open and nothing is asked`() = runBlocking {
        // A phone without a lock can't answer a prompt: the system would fail it.
        val prompt = CountingPrompt(UnlockResult.FAILED)
        val session = session(Phone(hasScreenLock = false), prompt)
        assertTrue(session.isUnlocked)
        assertFalse(session.locksApply)
        assertEquals(UnlockResult.SUCCESS, session.unlock("Deschide"))
        assertEquals(UnlockResult.SUCCESS, session.confirmFresh("Arată codul"))
        assertEquals(
            UnlockResult.SUCCESS,
            session.confirmWholeBinder(appLockOn = true, anySectionLocked = true, reason = "Copie"),
        )
        assertEquals(UnlockResult.SUCCESS, session.confirmClosing("Termen"))
        assertNotNull(session.confirmLowering("Oprește protecția"))
        assertEquals(0, prompt.asked)
    }

    @Test
    fun `with a screen lock the locks ask as before`() = runBlocking {
        val prompt = CountingPrompt(UnlockResult.FAILED)
        val session = session(Phone(hasScreenLock = true), prompt)
        assertFalse(session.isUnlocked)
        assertEquals(UnlockResult.FAILED, session.unlock("Deschide"))
        assertEquals(UnlockResult.FAILED, session.confirmFresh("Arată codul"))
        assertNull(session.confirmLowering("Oprește protecția"))
        assertFalse(session.isUnlocked)
        assertEquals(3, prompt.asked)
    }

    @Test
    fun `a screen lock changed while the app stays in front is followed without leaving it`() = runBlocking {
        // Split screen: the lock is set in the other half, and the app never goes to the background.
        val phone = Phone(hasScreenLock = false)
        val session = session(phone, CountingPrompt(UnlockResult.SUCCESS))
        assertTrue(session.isUnlocked)
        phone.hasScreenLock = true
        session.onForegrounded()
        assertTrue(session.locksApply)
        assertFalse(session.isUnlocked)

        assertEquals(UnlockResult.SUCCESS, session.unlock("Deschide"))
        phone.hasScreenLock = false
        session.onForegrounded()
        assertFalse(session.locksApply)
        // The window getting the focus back was never time away: set again, the session opened with it is still open.
        phone.hasScreenLock = true
        session.onForegrounded()
        assertTrue(session.isUnlocked)
    }

    @Test
    fun `setting a screen lock brings the locks back by themselves, and taking it away opens them`() = runBlocking {
        val phone = Phone(hasScreenLock = false)
        val prompt = CountingPrompt(UnlockResult.SUCCESS)
        val session = session(phone, prompt)
        // Opened while the phone had no lock: nothing was asked, so nothing stays open once a lock is set.
        assertEquals(UnlockResult.SUCCESS, session.unlock("Deschide"))
        phone.hasScreenLock = true
        session.onForegrounded()
        assertTrue(session.locksApply)
        assertFalse(session.isUnlocked)
        assertEquals(UnlockResult.SUCCESS, session.unlock("Deschide"))
        assertEquals(1, prompt.asked)
        assertTrue(session.isUnlocked)

        session.lockNow()
        phone.hasScreenLock = false
        session.onForegrounded()
        assertTrue(session.isUnlocked)
    }

    @Test
    fun `without a screen lock nothing covers the app and its screenshots work`() {
        for (phase in LockCover.Phase.entries) {
            assertNull(
                LockCover.decide(
                    appLockEnabled = true,
                    anySectionLocked = true,
                    isSessionUnlocked = false,
                    phase = phase,
                    isAuthenticating = false,
                    hasScreenLock = false,
                ),
            )
        }
        for (sdk in listOf(Build.VERSION_CODES.R, Build.VERSION_CODES.TIRAMISU)) {
            val policy = WindowPrivacyPolicy.decide(
                sdkInt = sdk,
                appLockEnabled = true,
                anySectionLocked = true,
                isSessionUnlocked = false,
                isScreenShowingLockedGate = true,
                hasScreenLock = false,
            )
            assertTrue(policy.recentsScreenshotEnabled)
            assertFalse(policy.flagSecure)
        }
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
    }
}
