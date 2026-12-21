package com.ar.dosarcusina.app.share

import com.ar.dosarcusina.app.share.OpenedFile.Destination
import com.ar.dosarcusina.archive.ArchiveEncryption
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

/**
 * Where a file another app opens or shares goes, by its first bytes: a backup to „Pune înapoi o
 * copie”, a photo, a PDF or text to De verificat, anything else to a plain message.
 */
class OpenedFileTest {
    private val zip = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00, 0x08, 0x08) + ByteArray(40)
    private val sealed = ArchiveEncryption.magic + byteArrayOf(1, 1) + ByteArray(40)
    private val pdf = "%PDF-1.7\n%âãÏÓ\n".toByteArray(Charsets.ISO_8859_1)
    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(20)
    private val word = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte()) + ByteArray(20)
    private val words = "Factura nr. 123 din 2 noiembrie".toByteArray()

    @Test
    fun `a backup goes to the restore, whatever its type and name say`() {
        for (header in listOf(zip, sealed)) {
            for (type in listOf(null, "application/octet-stream", "application/zip", "application/x-zip-compressed")) {
                for (name in listOf(null, "DosarCuSina-2026-11-02.dosar", "copie.zip", "fisier")) {
                    assertEquals(Destination.RESTORE, OpenedFile.destination(header, type, name), "$type $name")
                }
            }
        }
        // A type that says something else doesn't make a backup anything else.
        assertEquals(Destination.RESTORE, OpenedFile.destination(zip, "application/pdf", "Factura.pdf"))
    }

    @Test
    fun `a photo, a PDF or text goes to De verificat, as the share took them`() {
        assertEquals(Destination.INBOX, OpenedFile.destination(pdf, "application/pdf", "Factura.pdf"))
        assertEquals(Destination.INBOX, OpenedFile.destination(pdf, "application/octet-stream", null))
        assertEquals(Destination.INBOX, OpenedFile.destination(jpeg, null, "IMG_2041"))
        assertEquals(Destination.INBOX, OpenedFile.destination(jpeg, "image/jpeg", null))
        assertEquals(Destination.INBOX, OpenedFile.destination(words, "text/plain", null))
        // Bytes that say nothing, a name that does.
        assertEquals(Destination.INBOX, OpenedFile.destination(words, "application/octet-stream", "nota.txt"))
    }

    @Test
    fun `anything else is said plainly`() {
        assertEquals(Destination.CANNOT_OPEN, OpenedFile.destination(word, "application/msword", "Contract.doc"))
        assertEquals(Destination.CANNOT_OPEN, OpenedFile.destination(word, "application/octet-stream", "Contract.doc"))
        assertEquals(Destination.CANNOT_OPEN, OpenedFile.destination(words, "application/octet-stream", null))
        assertEquals(Destination.CANNOT_OPEN, OpenedFile.destination(words, "application/zip", "copie.zip"))
        // Named as a backup, but it isn't one.
        assertEquals(Destination.CANNOT_OPEN, OpenedFile.destination(words, null, "DosarCuSina-2026-11-02.dosar"))
        assertEquals(Destination.CANNOT_OPEN, OpenedFile.destination(ByteArray(0), null, null))
    }

    @Test
    fun `a file that couldn't be read is left to the way it came in`() {
        assertEquals(Destination.UNREAD, OpenedFile.destination(null, "application/octet-stream", "copie.dosar"))
    }

    @Test
    fun `only the first bytes are read, and the stream is closed`() {
        val long = zip + ByteArray(OpenedFile.headerLength * 4)
        var closed = false
        val stream = object : java.io.ByteArrayInputStream(long) {
            override fun close() {
                closed = true
                super.close()
            }
        }
        val header = OpenedFile.header { stream }
        assertArrayEquals(long.copyOf(OpenedFile.headerLength), header)
        assertTrue(closed)
        assertArrayEquals(pdf, OpenedFile.header { pdf.inputStream() })
        assertNull(OpenedFile.header { null })
        assertNull(OpenedFile.header { throw IOException("no access") })
    }

    @Test
    fun `the message says the file isn't a backup and what the app takes`() {
        assertEquals("Nu pot deschide fișierul", OpenedFile.title)
        assertTrue(OpenedFile.message.contains(".dosar"), OpenedFile.message)
        assertTrue(OpenedFile.message.contains("PDF"), OpenedFile.message)
    }

    @Test
    fun `a file shared alone that the app can't open says so in the share, with what it takes`() {
        val said = ShareConfirmation.from(ShareConfirmation.Phase.Unopenable)
        assertEquals("Nu pot primi asta", said.title)
        assertEquals(OpenedFile.message, said.message)
        assertEquals(ShareConfirmation.Action.CLOSE, said.action)
    }
}
