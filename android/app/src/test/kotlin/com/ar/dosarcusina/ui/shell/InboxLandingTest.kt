package com.ar.dosarcusina.ui.shell

import com.ar.dosarcusina.app.graph.PhoneLog
import com.ar.dosarcusina.app.phone.PhonePreferences
import com.ar.dosarcusina.app.share.InboxItem
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Executor

/**
 * Opening the app with something new from another app lands on De verificat once per arrival,
 * through the navigator, which hands nothing out while the app is locked; a route the person is
 * opening, or something open over the tabs, wins.
 */
class InboxLandingTest {
    @TempDir
    lateinit var folder: File

    private val now = Instant.parse("2026-11-02T10:15:00Z")
    private val preferences by lazy {
        PhonePreferences(File(folder, "prefs.json"), Executor { it.run() }, PhoneLog {})
    }

    private fun shared(at: Instant = now, practice: Boolean = false) = InboxItem(
        id = UUID.randomUUID(),
        receivedAt = at,
        payload = InboxItem.Payload.PDF,
        files = listOf("file-1.pdf"),
        sentName = "Factura.pdf",
        isPractice = practice,
    )

    @Test
    fun `it lands once per arrival, and again only for a newer one`() {
        val landing = InboxLanding(preferences)
        val navigator = AppNavigator()
        var waiting = listOf(shared())

        assertTrue(landing.didBecomeActive({ waiting }, navigator, isBusy = { false }))
        assertEquals(AppRoute.Intake, navigator.consume())
        // De verificat showed it.
        landing.markSeen(waiting)

        // Back in front with nothing new: it stays where the person is.
        landing.didEnterBackground(navigator)
        assertFalse(landing.didBecomeActive({ waiting }, navigator, isBusy = { false }))
        assertNull(navigator.consume())

        // Becoming active again without leaving (a prompt closing) never lands twice.
        waiting = waiting + shared(now.plusSeconds(60))
        assertFalse(landing.didBecomeActive({ waiting }, navigator, isBusy = { false }))

        landing.didEnterBackground(navigator)
        assertTrue(landing.didBecomeActive({ waiting }, navigator, isBusy = { false }))
        assertEquals(AppRoute.Intake, navigator.consume())

        // What was seen is kept on the phone: a new start doesn't land for it again.
        landing.markSeen(waiting)
        assertFalse(InboxLanding(preferences).didBecomeActive({ waiting }, AppNavigator(), isBusy = { false }))
    }

    @Test
    fun `while the app is locked the navigator hands nothing out, and the landing waits for unlocking`() {
        var locked = true
        val navigator = AppNavigator { locked }
        val landing = InboxLanding(preferences)

        assertTrue(landing.didBecomeActive({ listOf(shared()) }, navigator, isBusy = { false }))
        assertNull(navigator.consume())
        assertNull(navigator.consume())

        locked = false
        assertEquals(AppRoute.Intake, navigator.consume())
        assertNull(navigator.consume())
    }

    @Test
    fun `a route the person is opening wins, and so does anything open over the tabs`() {
        val navigator = AppNavigator()
        val landing = InboxLanding(preferences)
        landing.didEnterBackground(navigator)
        navigator.open(AppRoute.Upcoming)
        assertFalse(landing.didBecomeActive({ listOf(shared()) }, navigator, isBusy = { false }))
        assertEquals(AppRoute.Upcoming, navigator.consume())

        landing.didEnterBackground(navigator)
        assertFalse(landing.didBecomeActive({ listOf(shared()) }, navigator, isBusy = { true }))
        assertNull(navigator.consume())
    }

    @Test
    fun `a practice item never lands`() {
        assertFalse(InboxLanding.owesLanding(listOf(shared(practice = true)), seenThrough = null))
        assertTrue(InboxLanding.owesLanding(listOf(shared()), seenThrough = now.minusSeconds(1)))
        assertFalse(InboxLanding.owesLanding(listOf(shared()), seenThrough = now))
    }
}
