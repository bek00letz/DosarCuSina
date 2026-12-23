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

    /** The answer the phone's lock gives next. */
    private var answer = UnlockResult.SUCCESS

    /** A session not opened yet, on a phone with a screen lock whose question says [answer]. */
    private fun closedSession(): UnlockSession {
        val phone = object : DeviceSecurity {
            override fun hasScreenLock() = true
        }
        val prompt = object : LockPrompt {
            override suspend fun confirm(reason: String) = answer
        }
        return UnlockSession(prompt = prompt, monotonicClock = { now }, deviceSecurity = phone)
    }

    private fun openSession(): UnlockSession = closedSession().also { session ->
        assertEquals(UnlockResult.SUCCESS, runBlocking { session.unlock("Deschide") })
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
        session.leaveFor(2 * minute) { onScreenOff(screenIsOn = false) }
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

    /** Two minutes in a picker, excused, and back in front with the section open. */
    private fun UnlockSession.excusedStay(millis: Long = 2 * minute) {
        away.pickerOpened()
        leaveFor(millis)
        away.pickerAnswered()
        assertTrue(isUnlocked)
    }

    @Test
    fun `word of the screen going off that comes as the app is back closes a stay a picker excused`() {
        val session = openSession()
        session.excusedStay()
        now += 1_000L
        session.onScreenOff(screenIsOn = true)
        assertFalse(session.isUnlocked)
    }

    @Test
    fun `late word of the screen going off leaves a picker's stay under a minute open`() {
        val session = openSession()
        session.excusedStay(30_000L)
        now += 1_000L
        session.onScreenOff(screenIsOn = true)
        assertTrue(session.isUnlocked)
    }

    @Test
    fun `the screen going off long after the return isn't time away`() {
        val session = openSession()
        session.excusedStay()
        now += AwayTime.LATE_SCREEN_OFF_MILLIS + 1
        session.onScreenOff(screenIsOn = true)
        assertTrue(session.isUnlocked)
    }

    @Test
    fun `the screen going off now with the app in front is no late word of the stay`() {
        val session = openSession()
        session.excusedStay()
        now += 1_000L
        session.onScreenOff(screenIsOn = false)
        assertTrue(session.isUnlocked)
    }

    @Test
    fun `a minute over the phone's lock question, answered yes before the return, keeps the session open`() {
        val session = closedSession()
        // The question covers the app with a screen of its own: the app goes to the back, closed.
        session.onBackgrounded()
        now += 2 * minute
        assertEquals(UnlockResult.SUCCESS, runBlocking { session.unlock("Deschide") })
        session.onForegrounded()
        assertTrue(session.isUnlocked)
    }

    @Test
    fun `a minute over the phone's lock question, answered yes after the return, keeps the session open`() {
        val session = closedSession()
        session.onBackgrounded()
        now += 2 * minute
        session.onForegrounded()
        assertEquals(UnlockResult.SUCCESS, runBlocking { session.unlock("Deschide") })
        assertTrue(session.isUnlocked)
    }

    @Test
    fun `a yes from the phone's lock settles a stay away already under way`() {
        val session = openSession()
        session.onBackgrounded()
        now += 2 * minute
        assertEquals(UnlockResult.SUCCESS, runBlocking { session.unlock("Deschide") })
        session.onForegrounded()
        assertTrue(session.isUnlocked)
    }

    @Test
    fun `two minutes over a reveal's question, answered yes, keep the session open`() {
        val session = openSession()
        session.onBackgrounded()
        now += 2 * minute
        assertEquals(UnlockResult.SUCCESS, runBlocking { session.confirmFresh("Arată codul") })
        session.onForegrounded()
        assertTrue(session.isUnlocked)
    }

    @Test
    fun `two minutes over a reveal's question, cancelled, close the session`() {
        val session = openSession()
        session.onBackgrounded()
        now += 2 * minute
        answer = UnlockResult.CANCELLED
        assertEquals(UnlockResult.CANCELLED, runBlocking { session.confirmFresh("Arată codul") })
        session.onForegrounded()
        assertFalse(session.isUnlocked)
    }

    @Test
    fun `a reveal's yes never opens a closed session`() {
        val session = closedSession()
        assertEquals(UnlockResult.SUCCESS, runBlocking { session.confirmFresh("Arată codul") })
        assertFalse(session.isUnlocked)
    }
}
