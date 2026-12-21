package com.ar.dosarcusina.archive

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** How a file starts tells a backup, a zip or one sealed with a password, from anything else. */
class ArchiveStartTest {
    private fun head(bytes: ByteArray) = bytes.copyOf(minOf(bytes.size, DosarArchiveFormat.headerLength))

    @Test
    fun `an archive the writer makes starts as a zip`() {
        val archive = createArchive(listOf(Entry("manifest.json", "{}".toByteArray())))
        assertEquals(DosarArchiveFormat.Start.ZIP, DosarArchiveFormat.start(head(archive)))
    }

    @Test
    fun `a zip with nothing in it starts as a zip`() {
        assertEquals(DosarArchiveFormat.Start.ZIP, DosarArchiveFormat.start(head(createArchive(emptyList()))))
    }

    @Test
    fun `an archive sealed with a password starts as one`() {
        val archive = createArchive(listOf(Entry("manifest.json", "{}".toByteArray())))
        val sealed = encrypt(archive, "parola-exemplu", iterations = 1_000, chunkSize = 1_024)
        assertEquals(DosarArchiveFormat.Start.SEALED, DosarArchiveFormat.start(head(sealed)))
    }

    @Test
    fun `anything else starts as nothing of the two`() {
        val others = listOf(
            "%PDF-1.7\n".toByteArray(),
            byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()),
            "Factura nr. 123".toByteArray(),
            "PK".toByteArray(),
            "DOSAREN".toByteArray(),
            ByteArray(0),
        )
        for (bytes in others) assertNull(DosarArchiveFormat.start(head(bytes)), String(bytes))
    }

    @Test
    fun `the largest backup file is the largest archive, sealed`() {
        val plain = DosarZipEngine.Limits.standard.maxArchiveBytes
        assertTrue(DosarArchiveFormat.largestFile > plain)
        // A sealed archive the app writes adds a header and a tag per chunk, far less than a chunk in all.
        assertTrue(DosarArchiveFormat.largestFile - plain < ArchiveEncryption.DEFAULT_CHUNK_SIZE)
    }
}
