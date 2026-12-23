package com.ar.dosarcusina.app.share

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.Instant

/**
 * The share log: emptied with „Golește lista” and put back whole by „Anulează”, merged by each entry's
 * id with what came meanwhile, the latest twenty only; and the reasons told the way the iPhone tells them.
 */
class ShareFailureLogTest {
    @TempDir
    lateinit var folder: File

    private val inbox get() = ShareInbox(File(folder, "inbox"))
    private val start = Instant.parse("2026-11-02T10:15:00Z")

    private fun entry(
        minutes: Long,
        failure: ShareFailure = ShareFailure.OFFLINE,
        files: Int = 1,
    ) = ShareFailureLog.Entry(
        at = start.plusSeconds(minutes * 60),
        failure = failure,
        attempts = listOf(ShareFailureLog.Attempt.of("file", failure)),
        files = files,
    )

    @Test
    fun `emptying the list and undoing it puts back exactly what was taken`() {
        val taken = listOf(entry(1), entry(2, ShareFailure.TOO_LARGE, files = 3), entry(2, ShareFailure.NO_ROOM))
        taken.forEach { ShareFailureLog.record(it, inbox) }
        assertEquals(taken, inbox.failureLog())

        val removed = ShareFailureLog.clear(inbox)
        assertEquals(taken, removed)
        assertEquals(emptyList<ShareFailureLog.Entry>(), inbox.failureLog())
        assertFalse(File(inbox.directory, ShareInbox.FAILURE_LOG_NAME).exists())

        ShareFailureLog.putBack(removed, inbox)
        assertEquals(taken, inbox.failureLog())
    }

    @Test
    fun `what a share kept meanwhile stays beside what comes back, each once`() {
        val taken = listOf(entry(1), entry(3))
        taken.forEach { ShareFailureLog.record(it, inbox) }
        val removed = ShareFailureLog.clear(inbox)
        val meanwhile = entry(2, ShareFailure.STILL_IN_CLOUD)
        ShareFailureLog.record(meanwhile, inbox)

        ShareFailureLog.putBack(removed, inbox)
        ShareFailureLog.putBack(removed, inbox)

        assertEquals(listOf(taken[0], meanwhile, taken[1]), inbox.failureLog())
    }

    @Test
    fun `two failures alike in the same moment stay two`() {
        val one = entry(1)
        val other = one.copy(id = java.util.UUID.randomUUID())
        assertEquals(listOf(one, other), ShareFailureLog.merged(listOf(one), listOf(other)))
    }

    @Test
    fun `only the latest twenty are kept`() {
        repeat(ShareFailureLog.KEPT + 5) { ShareFailureLog.record(entry(it.toLong()), inbox) }
        val kept = inbox.failureLog()
        assertEquals(ShareFailureLog.KEPT, kept.size)
        assertEquals(start.plusSeconds(5 * 60L), kept.first().at)
    }

    @Test
    fun `files tried in vain are told under the most telling reason, counted by those that had it`() {
        val tally = ShareFailure.Tally()
        tally.add(ShareFailure.COULD_NOT_COPY)
        tally.add(ShareFailure.NO_ROOM, files = 2)
        tally.add(ShareFailure.UNSUPPORTED_TYPE)
        tally.add(ShareFailure.OVER_FILE_LIMIT, files = 4)
        val missed = tally.missed!!
        val failed = missed.failed!!
        assertEquals(3, failed.files)
        assertEquals(ShareFailure.NO_ROOM, failed.failure)
        assertEquals(2, failed.ofReason)
        assertTrue(failed.isMixed)
        assertEquals(
            listOf(
                ShareFailure.Missed.Part(1, ShareFailure.UNSUPPORTED_TYPE),
                ShareFailure.Missed.Part(4, ShareFailure.OVER_FILE_LIMIT),
            ),
            missed.left,
        )
    }

    @Test
    fun `a confirmation of files that failed differently says only what is true of all of them`() {
        val phase = ShareConfirmation.Phase.nothingSaved(
            ShareFailure.Missed(ShareFailure.Missed.Part(3, ShareFailure.NO_ROOM, 2)),
        )
        assertEquals(ShareConfirmation.Phase.Failed(ShareFailure.NO_ROOM, 3, 2), phase)
        val confirmation = ShareConfirmation.from(phase)
        assertEquals(ShareFailureWording.title(ShareFailure.COULD_NOT_COPY, 3), confirmation.title)
        assertEquals(ShareConfirmation.Action.CLOSE, confirmation.action)

        val working = ShareConfirmation.from(ShareConfirmation.Phase.Working)
        assertEquals(ShareConfirmation.Action.CANCEL, working.action)
        assertEquals("Renunță", working.action.title)
    }

    @Test
    fun `text too long is its own reason, told after a file too large and said with text's limit`() {
        assertEquals(ShareFailure.TEXT_TOO_LONG, ShareFailure.of(ShareInbox.TextTooLong()))
        assertEquals(ShareFailure.TEXT_TOO_LONG, ShareFailure.of("textTooLong"))
        val order = ShareFailure.MOST_TELLING_FIRST
        assertEquals(order.indexOf(ShareFailure.TOO_LARGE) + 1, order.indexOf(ShareFailure.TEXT_TOO_LONG))
        assertEquals("Textul e prea lung", ShareFailureWording.title(ShareFailure.TEXT_TOO_LONG, 1))
        assertEquals("Textele sunt prea lungi", ShareFailureWording.title(ShareFailure.TEXT_TOO_LONG, 2))
        val advice = ShareFailureWording.advice(ShareFailure.TEXT_TOO_LONG)
        assertTrue(advice.contains("cel mult 1 MB de text"), advice)
    }

    @Test
    fun `an error's kind is read from the system's own words, never kept`() {
        val noSpace = java.io.IOException("write failed: ENOSPC (No space left on device)")
        assertEquals(ShareFailure.NO_ROOM, ShareFailure.of(noSpace))
        assertEquals(ShareFailure.OFFLINE, ShareFailure.of(java.io.IOException(java.net.UnknownHostException("drive"))))
        assertEquals(ShareFailure.NO_ACCESS, ShareFailure.of(SecurityException("Permission Denial")))
        val gone = java.io.FileNotFoundException("No content provider")
        assertEquals(ShareFailure.NOT_HANDED_OVER, ShareFailure.of(gone))
        assertEquals(ShareFailure.COULD_NOT_COPY, ShareFailure.of(IllegalStateException("?")))
    }
}
