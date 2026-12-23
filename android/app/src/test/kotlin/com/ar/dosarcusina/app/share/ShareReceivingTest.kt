package com.ar.dosarcusina.app.share

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.time.Instant
import java.util.UUID

/**
 * A share, from the items another app hands over to the inbox: copied a piece at a time, stopped
 * cleanly by „Renunță”, the files past the limit counted and never opened, and the log keeping why
 * without a name or a path.
 */
class ShareReceivingTest {
    @TempDir
    lateinit var folder: File

    private val inbox get() = ShareInbox(File(folder, "inbox"))
    private val now = Instant.parse("2026-11-02T10:15:00Z")

    /** A file of [size] bytes that never hands over more than it is asked for, and counts each piece. */
    private class Pieces(
        private val size: Long,
        private val onPiece: (Int) -> Unit = {},
    ) : InputStream() {
        var given = 0L
        var pieces = 0
        var largestAsked = 0
        var closed = false

        override fun read(): Int = error("read one byte at a time")

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            check(!closed) { "read after closing" }
            if (given >= size) return -1
            largestAsked = maxOf(largestAsked, len)
            val count = minOf(len.toLong(), size - given).toInt()
            b.fill('%'.code.toByte(), off, off + count)
            given += count
            pieces += 1
            onPiece(pieces)
            return count
        }

        override fun readAllBytes(): ByteArray = error("the whole file in memory")

        override fun readNBytes(len: Int): ByteArray = error("a whole file's worth in memory")

        override fun close() {
            closed = true
        }
    }

    private class Shared(
        override val mimeType: String?,
        override val name: String?,
        override val statedSize: Long? = null,
        private val opening: () -> InputStream?,
    ) : IncomingItem.Stream {
        var opened = 0

        override fun open(): InputStream? {
            opened += 1
            return opening()
        }
    }

    private fun pdf(name: String = "Factura.pdf", size: Long = 1024, onPiece: (Int) -> Unit = {}) =
        Shared("application/pdf", name) { Pieces(size, onPiece) }

    @Test
    fun `a file is copied a piece at a time, never asked for whole`() {
        val source = Pieces(size = 10L * 1024 + 7)
        val target = File(folder, "copy.pdf")
        val copied = ShareInbox.copyStreaming(source, target, limit = ShareInbox.MAX_FILE_BYTES, chunk = 1024)
        assertEquals(10L * 1024 + 7, copied)
        assertEquals(10L * 1024 + 7, target.length())
        assertEquals(1024, source.largestAsked)
        assertEquals(11, source.pieces)
    }

    @Test
    fun `the share's own copy reads in pieces of at most one chunk`() {
        val source = Pieces(size = ShareInbox.CHUNK_LENGTH * 3L)
        val item = Shared("application/pdf", "Factura.pdf") { source }
        val holding = inbox.makeStagingFolder()
        val outcome = ShareReceiving.receive(item, holding, index = 0, room = ShareInbox.MAX_FILE_BYTES)
        assertTrue(outcome is ShareReceiving.Outcome.Arrived)
        assertTrue(source.largestAsked <= ShareInbox.CHUNK_LENGTH)
        assertTrue(source.pieces >= 3)
        assertTrue(source.closed)
    }

    @Test
    fun `a file that says it is too large is refused before a byte is read`() {
        val item = Shared("application/pdf", "Contract.pdf", statedSize = ShareInbox.MAX_FILE_BYTES + 1) {
            Pieces(1) { error("read") }
        }
        val holding = inbox.makeStagingFolder()
        val outcome = ShareReceiving.receive(item, holding, index = 0, room = ShareInbox.MAX_FILE_BYTES)
        assertEquals(ShareFailure.TOO_LARGE, (outcome as ShareReceiving.Outcome.Failed).failure)
        assertTrue(holding.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `a text too large for the room left is refused before a copy of it is made`() {
        val holding = inbox.makeStagingFolder()
        val text = "Factură ".repeat(600)
        val outcome = ShareReceiving.receive(IncomingItem.Text(text), holding, index = 0, room = 4096)
        assertEquals(ShareFailure.TOO_LARGE, (outcome as ShareReceiving.Outcome.Failed).failure)
        assertTrue(holding.listFiles().orEmpty().isEmpty())
        val fits = ShareReceiving.receive(IncomingItem.Text("Factură"), holding, index = 1, room = 4096)
        assertTrue(fits is ShareReceiving.Outcome.Arrived)
    }

    @Test
    fun `text longer than text may be is refused as too long, however much room the share has`() {
        val holding = inbox.makeStagingFolder()
        val long = "a".repeat(ShareInbox.MAX_TEXT_BYTES.toInt() + 1)
        val room = ShareInbox.MAX_FILE_BYTES
        val outcome = ShareReceiving.receive(IncomingItem.Text(long), holding, index = 0, room = room)
        assertEquals(ShareFailure.TEXT_TOO_LONG, (outcome as ShareReceiving.Outcome.Failed).failure)
        assertTrue(holding.listFiles().orEmpty().isEmpty())
        val atTheLimit = "a".repeat(ShareInbox.MAX_TEXT_BYTES.toInt())
        val fits = ShareReceiving.receive(IncomingItem.Text(atTheLimit), holding, index = 1, room = room)
        assertEquals(ShareInbox.MAX_TEXT_BYTES, (fits as ShareReceiving.Outcome.Arrived).item.bytes)
    }

    @Test
    fun `text past a share that has less room than text's limit is refused as too large`() {
        val holding = inbox.makeStagingFolder()
        val text = "a".repeat(5000)
        val outcome = ShareReceiving.receive(IncomingItem.Text(text), holding, index = 0, room = 4096)
        assertEquals(ShareFailure.TOO_LARGE, (outcome as ShareReceiving.Outcome.Failed).failure)
        val file = Shared("text/plain", "Notă.txt") { Pieces(5000) }
        val stream = ShareReceiving.receive(file, holding, index = 1, room = 4096)
        assertEquals(ShareFailure.TOO_LARGE, (stream as ShareReceiving.Outcome.Failed).failure)
    }

    @Test
    fun `a text file longer than text may be stops at the limit and leaves nothing`() {
        val holding = inbox.makeStagingFolder()
        val pieces = Pieces(ShareInbox.MAX_TEXT_BYTES * 3)
        val item = Shared("text/plain", "Contract.txt") { pieces }
        val outcome = ShareReceiving.receive(item, holding, index = 0, room = ShareInbox.MAX_FILE_BYTES)
        assertEquals(ShareFailure.TEXT_TOO_LONG, (outcome as ShareReceiving.Outcome.Failed).failure)
        assertTrue(pieces.given <= ShareInbox.MAX_TEXT_BYTES + ShareInbox.CHUNK_LENGTH)
        assertTrue(holding.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `a file only its name shows to be text is held to text's limit once it is known`() {
        val holding = inbox.makeStagingFolder()
        val size = ShareInbox.MAX_TEXT_BYTES + 10
        val item = Shared("application/octet-stream", "Notă.txt") { Pieces(size) }
        val outcome = ShareReceiving.receive(item, holding, index = 0, room = ShareInbox.MAX_FILE_BYTES)
        assertEquals(ShareFailure.TEXT_TOO_LONG, (outcome as ShareReceiving.Outcome.Failed).failure)
        assertTrue(holding.listFiles().orEmpty().isEmpty())
        val short = Shared("application/octet-stream", "Notă.txt") { "Factură".byteInputStream() }
        val arrived = ShareReceiving.receive(short, holding, index = 1, room = ShareInbox.MAX_FILE_BYTES)
        assertEquals(ShareInbox.IncomingKind.TEXT, (arrived as ShareReceiving.Outcome.Arrived).item.kind)
    }

    @Test
    fun `the text limit reads as the iPhone says it`() {
        assertEquals("1 MB", ShareInbox.textLimitWords)
    }

    @Test
    fun `a text's size is counted as UTF-8 writes it`() {
        for (text in listOf("", "abc", "ăîșțâ", "€ 120", "\uD83D\uDC08 PawPaw", "\uD83D")) {
            assertEquals(text.toByteArray(Charsets.UTF_8).size.toLong(), ShareReceiving.utf8Size(text), text)
        }
    }

    @Test
    fun `a file that turns out too large stops at the limit and leaves nothing`() {
        val holding = inbox.makeStagingFolder()
        val outcome = ShareReceiving.receive(pdf(size = 5000), holding, index = 0, room = 4096)
        assertEquals(ShareFailure.TOO_LARGE, (outcome as ShareReceiving.Outcome.Failed).failure)
        assertTrue(holding.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `Renunță stops the copy between two pieces and leaves nothing staged or in the inbox`() {
        val stop = ShareCancellation()
        val source = Pieces(size = ShareInbox.CHUNK_LENGTH * 8L) { piece -> if (piece == 2) stop.stop() }
        val items = listOf(pdf("Prima.pdf"), Shared("application/pdf", "A doua.pdf") { source }, pdf("A treia.pdf"))
        val third = items[2]

        val phase = deliver(items, inbox, RecordingCenter(), stop = stop)

        assertNull(phase)
        assertEquals(2, source.pieces)
        assertTrue(source.closed)
        assertEquals(0, third.opened)
        val left = inbox.directory.listFiles().orEmpty().filter { it.name != ".lock" }
        assertEquals(emptyList<File>(), left)
        assertEquals(emptyList<ShareFailureLog.Entry>(), inbox.failureLog())
    }

    @Test
    fun `stopped once everything is copied, what was committed is taken out again and no notice is posted`() {
        val stop = ShareCancellation()
        val center = object : RecordingCenter() {
            override fun isAllowed(): Boolean {
                stop.stop()
                return true
            }
        }
        val phase = deliver(listOf(pdf()), inbox, center, stop = stop)
        assertNull(phase)
        assertEquals(emptyList<InboxItem>(), inbox.waitingItems())
        assertTrue(center.posted.isEmpty())
    }

    @Test
    fun `past the files one share takes, the rest are counted and never opened`() {
        val opened = List(ShareInbox.MAX_FILES) { index -> pdf("Pagina $index.pdf") }
        val past = List(5) { index ->
            Shared("application/pdf", "Prea multe $index.pdf") { error("opened past the limit") }
        }
        val holding = inbox.makeStagingFolder()

        val share = ShareReceiving.receiveAll(opened + past, holding, inbox) { now }

        assertEquals(ShareInbox.MAX_FILES, share.received.size)
        assertTrue(past.all { it.opened == 0 })
        val missed = share.missed.missed
        assertNotNull(missed)
        assertNull(missed!!.failed)
        assertEquals(listOf(ShareFailure.Missed.Part(5, ShareFailure.OVER_FILE_LIMIT)), missed.left)
        val entry = inbox.failureLog().single()
        assertEquals(ShareFailure.OVER_FILE_LIMIT, entry.failure)
        assertEquals(5, entry.files)
    }

    @Test
    fun `the share log keeps why a file didn't arrive, never its name or path`() {
        val name = "Factura ENGIE B-123-ABC.pdf"
        val item = Shared("application/pdf", name) {
            throw FileNotFoundException("/storage/emulated/0/Download/$name: open failed: EACCES (Permission denied)")
        }
        val phase = deliver(listOf(item), inbox, RecordingCenter())

        assertEquals(ShareConfirmation.Phase.Failed(ShareFailure.NO_ACCESS, 1), phase)
        val entry = inbox.failureLog().single()
        assertEquals(ShareFailure.NO_ACCESS, entry.failure)
        assertEquals(listOf("java.io.FileNotFoundException"), entry.attempts.map { it.domain })
        val kept = File(inbox.directory, ShareInbox.FAILURE_LOG_NAME).readText()
        for (forbidden in listOf("Factura", "ENGIE", "B-123-ABC", "storage", "Download", "/", "Permission")) {
            assertFalse(forbidden in kept, "the log keeps „$forbidden”")
        }
    }

    @Test
    fun `an error that isn't the system's own keeps no kind`() {
        class SendersOwn : RuntimeException("Factura B-123-ABC.pdf")
        val attempt = ShareFailureLog.Attempt.of("file", SendersOwn())
        assertEquals("other", attempt.domain)
        assertEquals(0, attempt.code)
        assertEquals(ShareFailure.COULD_NOT_COPY, attempt.failure)
    }

    @Test
    fun `a share saves photos together, each PDF alone, and says so`() {
        val photo = { name: String -> Shared("image/jpeg", name) { Pieces(2048) } }
        val zip = Shared("application/zip", "Arhiva.zip") { error("opened") }
        val items = listOf(photo("IMG_1.jpg"), pdf("Factura.pdf"), photo("IMG_2.jpg"), zip)
        val center = RecordingCenter(allowed = true)
        val phase = deliver(items, inbox, center)

        val saved = phase as ShareConfirmation.Phase.Saved
        assertEquals(2, saved.count)
        assertEquals(InboxNotice.NextStep.TAP_NOTICE, saved.next)
        assertEquals(listOf(ShareFailure.Missed.Part(1, ShareFailure.UNSUPPORTED_TYPE)), saved.notArrived?.left)
        val waiting = inbox.waitingItems().orEmpty()
        assertEquals(setOf(InboxItem.Payload.IMAGES, InboxItem.Payload.PDF), waiting.map { it.payload }.toSet())
        assertEquals(2, waiting.single { it.payload == InboxItem.Payload.IMAGES }.files.size)
        assertEquals(waiting.map { it.id }.toSet(), center.posted.single().itemIds.toSet())
        // Nothing staged stays behind.
        assertTrue(inbox.directory.listFiles().orEmpty().none { it.name.startsWith(ShareInbox.STAGING_PREFIX) })
    }

    @Test
    fun `a share run again under its own name lands once, even after the person filed it`() {
        val photo = { name: String -> Shared("image/jpeg", name) { Pieces(2048) } }
        val items = { listOf(photo("IMG_1.jpg"), pdf("Factura.pdf")) }
        val share = UUID.fromString("66666666-6666-6666-6666-666666666666")
        val center = RecordingCenter(allowed = true)

        val first = deliver(items(), inbox, center, share = share) as ShareConfirmation.Phase.Saved
        val waiting = inbox.waitingItems().orEmpty()
        assertEquals(2, waiting.size)
        // Android closed the app under the confirmation and opened the screen again.
        val again = deliver(items(), inbox, center, share = share) as ShareConfirmation.Phase.Saved
        assertEquals(first.count, again.count)
        assertEquals(waiting.map { it.id }.toSet(), inbox.waitingItems().orEmpty().map { it.id }.toSet())

        // The person filed the PDF meanwhile: it doesn't come back, and the photo still waits once.
        inbox.remove(waiting.single { it.payload == InboxItem.Payload.PDF }.id)
        val afterFiling = deliver(items(), inbox, center, share = share) as ShareConfirmation.Phase.Saved
        assertEquals(first.count, afterFiling.count)
        assertEquals(listOf(InboxItem.Payload.IMAGES), inbox.waitingItems().orEmpty().map { it.payload })
        assertTrue(inbox.directory.listFiles().orEmpty().none { it.name.startsWith(ShareInbox.STAGING_PREFIX) })
    }

    @Test
    fun `the same files shared twice on purpose land twice`() {
        val center = RecordingCenter(allowed = true)
        deliver(listOf(pdf()), inbox, center)
        deliver(listOf(pdf()), inbox, center)
        assertEquals(2, inbox.waitingItems().orEmpty().size)
    }

    @Test
    fun `a delivered mark goes once a share's screen can no longer come back`() {
        val share = UUID.fromString("77777777-7777-7777-7777-777777777777")
        deliver(listOf(pdf()), inbox, RecordingCenter(allowed = true), share = share)
        val id = ShareDelivery.itemId(share, 0)
        inbox.remove(id)
        assertTrue(inbox.wasDelivered(id))
        inbox.removeAbandonedStaging(Instant.now().plus(ShareInbox.DELIVERED_KEPT).plusSeconds(60))
        assertFalse(inbox.wasDelivered(id))
    }

    @Test
    fun `no notice without the person's leave, and the confirmation says to open the app`() {
        val center = RecordingCenter(allowed = false)
        val phase = deliver(listOf(pdf()), inbox, center)
        assertEquals(InboxNotice.NextStep.OPEN_APP, (phase as ShareConfirmation.Phase.Saved).next)
        assertTrue(center.posted.isEmpty())

        val off = RecordingCenter(allowed = true)
        deliver(listOf(pdf()), inbox, off, notificationsOn = false)
        assertTrue(off.posted.isEmpty())
    }

    @Test
    fun `nothing the inbox takes is never copied`() {
        val zip = Shared("application/zip", "Arhiva.zip") { error("opened") }
        val phase = deliver(listOf(zip), inbox, RecordingCenter())
        assertEquals(ShareConfirmation.Phase.Unsupported, phase)
        assertEquals(0, zip.opened)
    }

    @Test
    fun `a file whose type says nothing is known by its first bytes`() {
        val pdfBytes = "%PDF-1.7\n".toByteArray() + ByteArray(100)
        val item = Shared("application/octet-stream", "fara-tip") { pdfBytes.inputStream() }
        val holding = inbox.makeStagingFolder()
        val outcome = ShareReceiving.receive(item, holding, index = 0, room = ShareInbox.MAX_FILE_BYTES)
        val arrived = (outcome as ShareReceiving.Outcome.Arrived).item
        assertEquals(ShareInbox.IncomingKind.PDF, arrived.kind)
        assertEquals("pdf", arrived.file.extension)

        val unknown = Shared(null, "nimic") { ByteArray(64) { 7 }.inputStream() }
        val outcome2 = ShareReceiving.receive(unknown, holding, index = 1, room = 1024)
        assertEquals(ShareReceiving.Outcome.Unsupported, outcome2)
        assertFalse(File(holding, "received-2").exists())
    }

    @Test
    fun `the share's stop runs what it registered once, and at once when already stopped`() {
        val stop = ShareCancellation()
        var runs = 0
        stop.onStop { runs += 1 }
        stop.stop()
        stop.stop()
        assertEquals(1, runs)
        stop.onStop { runs += 1 }
        assertEquals(2, runs)
        assertThrows(ShareCancellation.Stopped::class.java) { stop.check() }
    }

    @Test
    fun `the room left shrinks with the share and never goes below nothing`() {
        assertEquals(ShareInbox.MAX_FILE_BYTES, ShareInbox.room(0))
        assertEquals(10L, ShareInbox.room(ShareInbox.MAX_SHARE_BYTES - 10))
        assertEquals(0L, ShareInbox.room(ShareInbox.MAX_SHARE_BYTES + 10))
    }

    private fun deliver(
        items: List<IncomingItem>,
        inbox: ShareInbox,
        center: InboxNoticeCenter,
        notificationsOn: Boolean = true,
        stop: ShareCancellation = ShareCancellation(),
        share: UUID = UUID.randomUUID(),
    ) = ShareDelivery.deliver(items, inbox, center, notificationsOn, stop, share) { now }

    /** A notice center that keeps what it was asked to post. */
    private open class RecordingCenter(private val allowed: Boolean = true) : InboxNoticeCenter {
        val posted = mutableListOf<InboxNotice.Content>()

        override fun isAllowed(): Boolean = allowed

        override fun post(content: InboxNotice.Content): Boolean {
            posted += content
            return true
        }

        override fun announced(): List<UUID>? = posted.lastOrNull()?.itemIds

        override fun withdraw() {
            posted.clear()
        }
    }
}
