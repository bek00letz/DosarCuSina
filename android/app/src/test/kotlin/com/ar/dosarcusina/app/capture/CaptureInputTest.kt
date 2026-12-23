package com.ar.dosarcusina.app.capture

import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.archive.DosarZipEngine
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream

/**
 * What capture reads from outside the binder stays within its limits, as the iPhone app's
 * `CaptureInputTests`: a picked file no larger than one file of a backup, refused before it is read
 * whole, and text no longer than text may be, read only as UTF-8, one file that isn't refusing all.
 */
class CaptureInputTest {
    @TempDir
    lateinit var folder: File

    /** [size] bytes, handed over a piece at a time, counting how many were asked for. */
    private class Bytes(private val size: Long) : InputStream() {
        var given = 0L

        override fun read(): Int = error("read one byte at a time")

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (given >= size) return -1
            val count = minOf(len.toLong(), size - given).toInt()
            b.fill('a'.code.toByte(), off, off + count)
            given += count
            return count
        }
    }

    private fun file(name: String, bytes: ByteArray): File = File(folder, name).apply { writeBytes(bytes) }

    private fun file(name: String, text: String): File = file(name, text.toByteArray(Charsets.UTF_8))

    @Test
    fun `a document is never larger than one file of a backup`() {
        assertEquals(DosarZipEngine.Limits.standard.maxEntryBytes, CaptureInput.LARGEST_FILE)
    }

    @Test
    fun `a file that says it is too large is refused before a byte is read`() {
        val input = Bytes(10)
        assertThrows(CaptureInput.InputError.TooLarge::class.java) {
            CaptureInput.copyBounded(input, ByteArrayOutputStream(), statedSize = 101, largest = 100)
        }
        assertEquals(0L, input.given)
    }

    @Test
    fun `a file that turns out too large stops just past the limit`() {
        val input = Bytes(10_000_000)
        assertThrows(CaptureInput.InputError.TooLarge::class.java) {
            CaptureInput.copyBounded(input, ByteArrayOutputStream(), statedSize = null, largest = 100_000)
        }
        assertTrue(input.given < 200_000, "read ${input.given}")
    }

    @Test
    fun `a file at the limit is copied whole, every piece seen`() {
        val out = ByteArrayOutputStream()
        var seen = 0L
        val copied = CaptureInput.copyBounded(Bytes(100_000), out, statedSize = 100_000, largest = 100_000) { _, n ->
            seen += n
        }
        assertEquals(100_000L, copied)
        assertEquals(100_000L, seen)
        assertEquals(100_000, out.size())
    }

    @Test
    fun `a file too large says how large a document may be and what to do`() {
        val message = CaptureInput.InputError.TooLarge().message.orEmpty()
        assertTrue(message.contains("cel mult 128 MB"), message)
        assertTrue(message.contains("rezoluție mai mică"), message)
        assertEquals(message, SaveFailureWording.message(CaptureInput.InputError.TooLarge(), formKept = true))
    }

    @Test
    fun `a picked file or photo that doesn't open says so in the person's words, never the system's`() {
        val photo = CaptureInput.InputError.PhotoDidNotOpen()
        val said = SaveFailureWording.message(photo, formKept = true)
        assertEquals("Poza nu s-a putut deschide. Încearcă din nou.", said)
        val file = CaptureInput.InputError.Unreadable()
        assertEquals(file.message, SaveFailureWording.domainMessage(file))
        assertTrue(file.message.orEmpty().startsWith("Fișierul nu se poate deschide."))
        // Anything else is no refusal: the screen says what it was doing in its own words.
        assertNull(SaveFailureWording.domainMessage(java.io.IOException("Could not open")))
    }

    @Test
    fun `text is read as UTF-8, with or without its mark`() {
        assertEquals("Factură nr. 12", CaptureInput.text(listOf(file("a.txt", "Factură nr. 12"))))
        val marked = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "Șină".toByteArray()
        assertEquals("Șină", CaptureInput.text(listOf(file("b.txt", marked))))
    }

    @Test
    fun `text in another encoding is refused, never shown with its letters replaced`() {
        val windows1250 = "Factură".toByteArray(charset("windows-1250"))
        assertNull(CaptureInput.utf8Text(windows1250))
        assertNull(CaptureInput.utf8Text("Factură".toByteArray(Charsets.UTF_16LE)))
        assertNull(CaptureInput.utf8Text("Factură".toByteArray(Charsets.UTF_16)))
        assertThrows(CaptureInput.InputError.Unreadable::class.java) {
            CaptureInput.text(listOf(file("c.txt", windows1250)))
        }
    }

    @Test
    fun `one file that isn't UTF-8 refuses the whole`() {
        val good = file("d.txt", "Contract")
        val bad = file("e.txt", "Anexă".toByteArray(charset("windows-1250")))
        assertThrows(CaptureInput.InputError.Unreadable::class.java) { CaptureInput.text(listOf(good, bad)) }
    }

    @Test
    fun `text that is only space, or a file that is gone, reads as nothing there`() {
        assertThrows(CaptureInput.InputError.Unreadable::class.java) {
            CaptureInput.text(listOf(file("f.txt", "  \n\t ")))
        }
        assertThrows(CaptureInput.InputError.Unreadable::class.java) {
            CaptureInput.text(listOf(File(folder, "nu-e.txt")))
        }
    }

    @Test
    fun `text's limit counts every file and the line between them`() {
        val a = file("g.txt", "a".repeat(5))
        val b = file("h.txt", "b".repeat(4))
        assertEquals("aaaaa\nbbbb", CaptureInput.text(listOf(a, b), longest = 10))
        assertThrows(CaptureInput.InputError.TextTooLong::class.java) { CaptureInput.text(listOf(a, b), longest = 9) }
        assertThrows(CaptureInput.InputError.TextTooLong::class.java) { CaptureInput.text(listOf(a), longest = 4) }
    }

    @Test
    fun `text past its limit says the limit and what to do`() {
        val long = file("i.txt", ByteArray(1024 * 1024 + 1) { 'a'.code.toByte() })
        val error = assertThrows(CaptureInput.InputError.TextTooLong::class.java) { CaptureInput.text(listOf(long)) }
        val message = error.message.orEmpty()
        assertTrue(message.contains("cel mult 1 MB de text"), message)
        val atTheLimit = file("j.txt", ByteArray(1024 * 1024) { 'a'.code.toByte() })
        assertEquals(1024 * 1024, CaptureInput.text(listOf(atTheLimit)).length)
    }

    @Test
    fun `a picked file's bytes in memory are held to the same limit`() {
        val three = CaptureInput.bytes(Bytes(3), statedSize = null, largest = 3)
        assertArrayEquals(ByteArray(3) { 'a'.code.toByte() }, three)
        assertThrows(CaptureInput.InputError.TooLarge::class.java) {
            CaptureInput.bytes(Bytes(4), statedSize = null, largest = 3)
        }
    }
}
