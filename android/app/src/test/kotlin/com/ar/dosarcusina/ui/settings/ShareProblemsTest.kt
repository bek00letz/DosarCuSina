package com.ar.dosarcusina.ui.settings

import com.ar.dosarcusina.app.share.ShareFailure
import com.ar.dosarcusina.app.share.ShareFailureLog
import com.ar.dosarcusina.app.share.ShareInbox
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.Instant
import java.time.ZoneId

/** Setări › Despre › „Probleme la primire”: what it lists, counts and shows, and „Golește lista” with its undo. */
class ShareProblemsTest {
    @TempDir
    lateinit var folder: File

    private val now = Instant.parse("2026-11-02T10:15:00Z")

    @Test
    fun `Probleme la primire lists the latest first, counts files, and shows its row only while there is something`() {
        assertFalse(ShareProblems.showsRow(emptyList()))
        assertTrue(ShareProblems.showsRow(emptyList(), pageIsOpen = true))
        val older = ShareFailureLog.Entry(
            at = now.minusSeconds(3600),
            failure = ShareFailure.OFFLINE,
            attempts = emptyList(),
        )
        val newer = ShareFailureLog.Entry(
            at = now,
            failure = ShareFailure.OVER_FILE_LIMIT,
            attempts = emptyList(),
            files = 3,
        )
        val rows = ShareProblems.rows(listOf(older, newer), now = now, zone = ZoneId.of("Europe/Bucharest"))
        assertEquals(listOf("Azi la 12:15", "Azi la 11:15"), rows.map { it.whenText })
        assertEquals(4, ShareProblems.files(listOf(older, newer)))
        assertEquals("4 fișiere nu au ajuns", ShareProblems.status(4))
        assertEquals("Un fișier nu a ajuns", ShareProblems.status(1))
        assertEquals("Nicio problemă la primire.", ShareProblems.status(0))
    }

    @Test
    fun `Golește lista takes the list away and Anulează puts back exactly what it took`() {
        val inbox = ShareInbox(File(folder, "inbox"))
        val taken = listOf(
            ShareFailureLog.Entry(at = now, failure = ShareFailure.NO_ROOM, attempts = emptyList()),
            ShareFailureLog.Entry(at = now, failure = ShareFailure.TOO_LARGE, attempts = emptyList(), files = 2),
        )
        taken.forEach { ShareFailureLog.record(it, inbox) }

        val removed = ShareProblems.clear(inbox)
        assertEquals(emptyList<ShareFailureLog.Entry>(), ShareProblems.read(inbox))
        assertTrue(ShareProblems.showsRow(ShareProblems.read(inbox), pageIsOpen = true))
        assertFalse(ShareProblems.showsRow(ShareProblems.read(inbox)))

        ShareProblems.putBack(removed, inbox)
        assertEquals(taken, ShareProblems.read(inbox))
    }
}
