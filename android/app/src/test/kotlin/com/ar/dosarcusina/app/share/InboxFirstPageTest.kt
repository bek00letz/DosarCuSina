package com.ar.dosarcusina.app.share

import com.ar.dosarcusina.ui.capture.CapturePayload
import com.ar.dosarcusina.ui.capture.IntakeInbox
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.Instant
import java.util.UUID

/** De verificat reads only an item's first page, as iOS's `InboxPreviewer.firstPage`. */
class InboxFirstPageTest {
    @TempDir
    lateinit var dir: File

    private fun item(payload: InboxItem.Payload, files: List<File>) = InboxItem(
        id = UUID.randomUUID(),
        receivedAt = Instant.parse("2026-11-10T07:00:00Z"),
        payload = payload,
        files = files.map { it.name },
        sentName = null,
    )

    @Test
    fun `of several photos only the first is read`() {
        val first = File(dir, "1.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        // The others are never opened: one that can't be read changes nothing.
        val second = File(dir, "2.jpg")
        val page = IntakeInbox.firstPage(item(InboxItem.Payload.IMAGES, listOf(first, second)), listOf(first, second))
        val images = assertInstanceOf(CapturePayload.Images::class.java, page)
        assertEquals(1, images.pages.size)
        assertArrayEquals(byteArrayOf(1, 2, 3), images.pages.single().bytes)
    }

    @Test
    fun `of a PDF only the first page is read`() {
        val pdf = File(dir, "a.pdf").apply { writeBytes(byteArrayOf(4, 5)) }
        val page = IntakeInbox.firstPage(item(InboxItem.Payload.PDF, listOf(pdf)), listOf(pdf))
        assertEquals(1, assertInstanceOf(CapturePayload.Pdf::class.java, page).pageLimit)
    }
}
