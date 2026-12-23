package com.ar.dosarcusina.ui.locks

import com.ar.dosarcusina.ui.ds.OtherAppTask
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Time in a picker the app opened isn't time away, as on the iPhone, where pickers open inside the
 * app: up to [AwayTime.PICKER_GRACE_MILLIS], once per opening, never once the screen went off.
 * Anything else away for a minute closes the session, as before.
 */
class PickerTimeTest {
    private var now = 0L

    private fun openSession(): UnlockSession = runBlocking {
        val phone = object : DeviceSecurity {
            override fun hasScreenLock() = true
        }
        val prompt = object : LockPrompt {
            override suspend fun confirm(reason: String) = UnlockResult.SUCCESS
        }
        val session = UnlockSession(prompt = prompt, monotonicClock = { now }, deviceSecurity = phone)
        assertEquals(UnlockResult.SUCCESS, session.unlock("Deschide"))
        session
    }

    /** The app leaves for [millis] and comes back. */
    private fun UnlockSession.leaveFor(millis: Long, then: UnlockSession.() -> Unit = {}) {
        onBackgrounded()
        now += millis
        then()
        onForegrounded()
    }

    private val minute = 60_000L

    @Test
    fun `a few minutes choosing a file keep the section open`() {
        val session = openSession()
        session.away.pickerOpened()
        session.leaveFor(4 * minute)
        session.away.pickerAnswered()
        assertTrue(session.isUnlocked)
    }

    @Test
    fun `an answer that comes before the app is back in front still counts the stay as the picker's`() {
        val session = openSession()
        session.away.pickerOpened()
        session.leaveFor(4 * minute) { away.pickerAnswered() }
        assertTrue(session.isUnlocked)
    }

    @Test
    fun `past the picker's limit the whole stay counts, and the session closes`() {
        val session = openSession()
        session.away.pickerOpened()
        session.leaveFor(AwayTime.PICKER_GRACE_MILLIS)
        assertFalse(session.isUnlocked)
    }

    @Test
    fun `the screen going off in a picker counts as away`() {
        val session = openSession()
        session.away.pickerOpened()
        session.leaveFor(2 * minute) { away.screenOff() }
        assertFalse(session.isUnlocked)
    }

    @Test
    fun `a picker excuses only its own stay, once`() {
        val session = openSession()
        session.away.pickerOpened()
        session.leaveFor(2 * minute)
        // Left again without a picker: a minute away closes it, as always.
        session.leaveFor(minute)
        assertFalse(session.isUnlocked)
    }

    @Test
    fun `a minute away without a picker closes the session, as before`() {
        val session = openSession()
        session.leaveFor(minute - 1)
        assertTrue(session.isUnlocked)
        session.leaveFor(minute)
        assertFalse(session.isUnlocked)
    }

    @Test
    fun `a picker answered while the app stayed in front leaves nothing for a later stay`() {
        val session = openSession()
        // A permission's question shows over the app, which never leaves the front.
        session.away.pickerOpened()
        session.away.pickerAnswered()
        session.leaveFor(2 * minute)
        assertFalse(session.isUnlocked)
    }

    @Test
    fun `two pickers one after the other each get their own opening`() {
        val session = openSession()
        session.away.pickerOpened()
        session.leaveFor(4 * minute)
        session.away.pickerAnswered()
        // The second starts afresh: four more minutes, not the one left of the first one's five.
        session.away.pickerOpened()
        session.leaveFor(4 * minute)
        session.away.pickerAnswered()
        assertTrue(session.isUnlocked)
    }

    @Test
    fun `a picker's answer reaching an app Android closed meanwhile finds a session that starts closed`() {
        openSession().away.pickerOpened()
        // Android closed the app while the picker was open: it comes back as a new session.
        val phone = object : DeviceSecurity {
            override fun hasScreenLock() = true
        }
        val reopened = UnlockSession(monotonicClock = { now }, deviceSecurity = phone)
        reopened.away.pickerAnswered()
        reopened.onForegrounded()
        assertFalse(reopened.isUnlocked)
    }

    @Test
    fun `the window getting the focus back while a picker is open neither ends its time nor counts it twice`() {
        val session = openSession()
        session.away.pickerOpened()
        // Split screen: the app's window gets the focus back while the picker is still open.
        session.onForegrounded()
        session.leaveFor(4 * minute)
        assertTrue(session.isUnlocked)
        // Back in front and focused again: the picker's stay was settled once, so the next minute away counts.
        session.onForegrounded()
        session.away.pickerAnswered()
        session.leaveFor(minute)
        assertFalse(session.isUnlocked)
    }

    @Test
    fun `only the pickers whose answer comes back count, never a call, a page or the share sheet`() {
        val pickers = OtherAppTask.entries.filter { it.isPicker }.toSet()
        assertEquals(
            setOf(
                OtherAppTask.CAMERA,
                OtherAppTask.PHOTOS,
                OtherAppTask.FILES,
                OtherAppTask.CONTACTS,
                OtherAppTask.PERMISSION,
            ),
            pickers,
        )
    }
}
