package com.ar.dosarcusina.app.share

import com.ar.dosarcusina.core.values.MachineText
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.FileTime
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** The inbox's folder: items appear whole in one rename, damaged ones are set aside, abandoned staging goes. */
class ShareInboxTest {
    @TempDir
    lateinit var folder: File

    private val inbox get() = ShareInbox(File(folder, "inbox"))
    private val now = Instant.parse("2026-11-02T10:15:00Z")

    private fun commitPdf(name: String? = "Factura.pdf"): InboxItem {
        val staging = inbox.makeStagingFolder()
        val file = File(staging, "file-1.pdf").apply { writeText("%PDF-1.7") }
        return inbox.commit(staging, InboxItem.Payload.PDF, listOf(file.name), name, now)
    }

    @Test
    fun `a committed item is read back whole, newest first`() {
        val first = commitPdf("Prima.pdf")
        val second = inbox.commit(
            inbox.makeStagingFolder().also { File(it, "file-1.jpg").writeText("x") },
            InboxItem.Payload.IMAGES,
            listOf("file-1.jpg"),
            "IMG_2041.jpg",
            now.plusSeconds(60),
        )
        val contents = inbox.contents(now.plusSeconds(120))
        assertEquals(listOf(second.id, first.id), contents.items.map { it.id })
        assertEquals("Prima.pdf", contents.items.last().originalName)
        assertEquals(contents.items, inbox.waitingItems())
    }

    @Test
    fun `a paper captured in the app is read back as it was kept, and one kept without its place counts as unknown`() {
        val capture = InboxItem.Capture(UUID.randomUUID(), true, listOf("file-1.jpg"), listOf("vehicle"))
        val staging = inbox.makeStagingFolder().also { File(it, "file-1.jpg").writeText("x") }
        val files = listOf("file-1.jpg")
        val item = inbox.commit(staging, InboxItem.Payload.IMAGES, files, null, now, capture = capture)
        assertEquals(listOf(item), inbox.waitingItems())
        assertEquals(capture, inbox.waitingItems()?.single()?.capture)

        val manifest = File(inbox.folder(item.id), ShareInbox.MANIFEST_NAME)
        val obj = MachineText.parse(manifest.readText()) as JsonObject
        manifest.writeText(MachineText.json(JsonObject(obj + ("capture" to JsonObject(emptyMap())))))
        assertEquals(InboxItem.Capture(), inbox.waitingItems()?.single()?.capture)
    }

    @Test
    fun `a name with a card number in it is never kept whole`() {
        val item = commitPdf("Card 4111 1111 1111 1111.pdf")
        assertFalse("4111 1111 1111 1111" in (item.originalName ?: ""))
        val kept = File(inbox.folder(item.id), ShareInbox.MANIFEST_NAME).readText()
        assertFalse("1111 1111 1111" in kept)
    }

    @Test
    fun `an item that can't be read is set aside, once, and listed`() {
        val good = commitPdf()
        val damaged = commitPdf()
        File(inbox.folder(damaged.id), ShareInbox.MANIFEST_NAME).writeText("{ nu e json")
        val newer = commitPdf()
        val manifest = File(inbox.folder(newer.id), ShareInbox.MANIFEST_NAME)
        val obj = MachineText.parse(manifest.readText()) as JsonObject
        val newerVersion = JsonPrimitive(InboxItem.CURRENT_VERSION + 1)
        manifest.writeText(MachineText.json(JsonObject(obj + ("version" to newerVersion))))
        val missing = commitPdf()
        File(inbox.folder(missing.id), "file-1.pdf").delete()

        // Only looking changes nothing.
        assertEquals(listOf(good.id), inbox.waitingItems()?.map { it.id })
        assertTrue(inbox.folder(damaged.id).exists())

        val contents = inbox.contents(now)
        assertEquals(listOf(good.id), contents.items.map { it.id })
        assertEquals(3, contents.unreadable.size)
        assertFalse(inbox.folder(damaged.id).exists())
        assertEquals(3, inbox.contents(now).unreadable.size)

        inbox.removeUnreadable(contents.unreadable.first().id)
        assertEquals(2, inbox.unreadable().size)
    }

    @Test
    fun `staging no share owns any more goes, a share under way keeps its own`() {
        // Both made now, as the file system dates them (a creation date can't be set everywhere: Linux keeps
        // its own); the clock then moves past the longest share, and only the running share touches its own.
        val madeAt = Instant.now()
        val abandoned = inbox.makeStagingFolder()
        File(abandoned, "received-1.pdf").writeText("%PDF")
        Files.setLastModifiedTime(abandoned.toPath(), FileTime.from(madeAt))
        val running = inbox.makeStagingFolder()
        val later = madeAt.plus(ShareInbox.LONGEST_SHARE).plus(Duration.ofMinutes(2))
        Files.setLastModifiedTime(running.toPath(), FileTime.from(later))

        inbox.removeAbandonedStaging(later)

        assertFalse(abandoned.exists())
        assertTrue(running.exists())
    }

    @Test
    fun `an item leaves the inbox once removed, and removing it twice is fine`() {
        val item = commitPdf()
        inbox.remove(item.id)
        inbox.remove(item.id)
        assertEquals(emptyList<InboxItem>(), inbox.contents(now).items)
    }

    @Test
    fun `a preview is kept beside its item and read back`() {
        val item = commitPdf()
        assertNull(inbox.preview(item))
        val read = InboxPreview("utilityInvoice", "Factură ENGIE", "subscriptions", 2)
        inbox.savePreview(read, byteArrayOf(1, 2, 3), item)
        val kept = inbox.preview(item)
        assertEquals(InboxPreview("utilityInvoice", "Factură ENGIE", "subscriptions", 2, hasThumbnail = true), kept)
        assertTrue(inbox.thumbnail(item)?.isFile == true)
    }

    @Test
    fun `one share's files become items, photos together and each PDF alone, at most the limit`() {
        val kinds = listOf(
            ShareInbox.IncomingKind.IMAGE,
            ShareInbox.IncomingKind.PDF,
            ShareInbox.IncomingKind.TEXT,
            ShareInbox.IncomingKind.IMAGE,
            ShareInbox.IncomingKind.PDF,
        )
        assertEquals(
            listOf(
                ShareInbox.PlannedItem(InboxItem.Payload.IMAGES, listOf(0, 3)),
                ShareInbox.PlannedItem(InboxItem.Payload.PDF, listOf(1)),
                ShareInbox.PlannedItem(InboxItem.Payload.TEXT, listOf(2)),
                ShareInbox.PlannedItem(InboxItem.Payload.PDF, listOf(4)),
            ),
            ShareInbox.plan(kinds),
        )
        val many = List(ShareInbox.MAX_FILES + 3) { ShareInbox.IncomingKind.PDF }
        assertEquals(ShareInbox.MAX_FILES, ShareInbox.plan(many).size)
    }

    @Test
    fun `a file is known by its first bytes, text never guessed`() {
        fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
        assertEquals("image/jpeg", ShareInbox.typeBySniffing(bytes(0xFF, 0xD8, 0xFF, 0xE0)))
        assertEquals("image/png", ShareInbox.typeBySniffing(bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)))
        assertEquals("application/pdf", ShareInbox.typeBySniffing("junk%PDF-1.4".toByteArray()))
        val heic = ByteArray(4) + "ftypheic".toByteArray()
        assertEquals("image/heic", ShareInbox.typeBySniffing(heic))
        assertNull(ShareInbox.typeBySniffing("Plata facturii până pe 12".toByteArray()))
    }

    @Test
    fun `a file's names are the inbox's own`() {
        assertEquals("file-1.pdf", ShareInbox.safeName(0, "PDF"))
        assertEquals("file-3.jpeg", ShareInbox.safeName(2, "j/p.e*g"))
        assertEquals("file-2", ShareInbox.safeName(1, ""))
    }
}
