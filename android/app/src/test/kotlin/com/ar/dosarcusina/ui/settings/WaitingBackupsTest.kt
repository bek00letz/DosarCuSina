package com.ar.dosarcusina.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import com.ar.dosarcusina.ui.shell.AppNavigator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** A backup another app opened waits with the navigator until Setări's backup page can take it. */
class WaitingBackupsTest {
    /** The page's state as the rule reads it: work under way, a password asked, a backup offered. */
    private class Page {
        var working by mutableStateOf(false)
        var askingPassword by mutableStateOf(false)
        val isBusy: Boolean get() = working || askingPassword
    }

    private fun takes(
        appLocked: () -> Boolean = { false },
        scenario: suspend (AppNavigator, Page, Channel<String>) -> Unit,
    ) = runBlocking {
        val navigator = AppNavigator(appLocked)
        val page = Page()
        val taken = Channel<String>(Channel.UNLIMITED)
        val collecting = launch(Dispatchers.Default) {
            WaitingBackups.arrivals(navigator) { page.isBusy }.collect { taken.send(it) }
        }
        try {
            scenario(navigator, page, taken)
        } finally {
            collecting.cancel()
        }
    }

    private fun changed() = Snapshot.sendApplyNotifications()

    /** Nothing handed out within a moment the collector has to react: what waits stays waiting. */
    private suspend fun nothingTaken(taken: Channel<String>) =
        assertNull(withTimeoutOrNull(REACTS_WITHIN) { taken.receive() })

    private suspend fun next(taken: Channel<String>) = withTimeout(ARRIVES_WITHIN) { taken.receive() }

    @Test
    fun `a backup that arrives while a copy is being made is offered once it is made`() {
        takes { navigator, page, taken -> whileACopyIsMade(navigator, page, taken) }
    }

    private suspend fun whileACopyIsMade(navigator: AppNavigator, page: Page, taken: Channel<String>) {
        page.working = true
        changed()
        navigator.openBackup("content://backup/a")
        changed()
        nothingTaken(taken)
        assertEquals("content://backup/a", navigator.pendingBackup, "Still waiting, never dropped")

        page.working = false
        changed()
        assertEquals("content://backup/a", next(taken))
        assertNull(navigator.pendingBackup, "Handed out once")
    }

    @Test
    fun `a backup that arrives behind the password prompt waits for the prompt`() = takes { navigator, page, taken ->
        page.askingPassword = true
        changed()
        navigator.openBackup("content://backup/b")
        changed()
        nothingTaken(taken)

        page.askingPassword = false
        changed()
        assertEquals("content://backup/b", next(taken))
    }

    @Test
    fun `a backup waits while the app lock is closed`() {
        takes(appLocked = { true }) { navigator, _, taken ->
            navigator.openBackup("content://backup/c")
            changed()
            nothingTaken(taken)
            assertEquals("content://backup/c", navigator.pendingBackup)
        }
    }

    @Test
    fun `a backup with nothing else under way is taken at once`() = takes { navigator, _, taken ->
        navigator.openBackup("content://backup/d")
        changed()
        assertEquals("content://backup/d", next(taken))
    }

    private companion object {
        /** Long enough for the collector to have reacted, were it going to. */
        const val REACTS_WITHIN = 300L

        /** The bound on a hand-over that must come. */
        const val ARRIVES_WITHIN = 5_000L
    }
}
