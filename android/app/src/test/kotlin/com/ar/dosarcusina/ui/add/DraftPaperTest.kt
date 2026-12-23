package com.ar.dosarcusina.ui.add

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * A form's picked paper lives while the form needs it: through a save that asks or fails, until the
 * paper is replaced or taken off, or the form goes for good; a save still holding it deletes it then.
 */
class DraftPaperTest {
    @TempDir
    lateinit var tempDir: File

    private var made = 0

    private fun paper(): PickedDocument {
        made += 1
        val file = File(tempDir, "picked-$made.part").apply { writeText("factura $made") }
        return PickedDocument("factura.pdf", "com.adobe.pdf", file.length(), file, "0".repeat(DIGEST_LENGTH))
    }

    @Test
    fun `a save that asks or fails gives the paper back, and a save that keeps it deletes its copy`() {
        val form = DraftPaper()
        val picked = paper()
        form.put(picked)
        assertThrows<IllegalStateException> { form.savingWith { error("the counter is lower") }() }
        assertTrue(picked.tempFile.isFile)
        assertSame(picked, form.picked)

        val read = form.savingWith { it?.tempFile?.readText() }()
        assertEquals("factura 1", read)
        assertFalse(picked.tempFile.exists())
    }

    @Test
    fun `a paper replaced or taken off goes, unless a save still holds it`() {
        val form = DraftPaper()
        val first = paper()
        form.put(first)
        val second = paper()
        form.put(second)
        assertFalse(first.tempFile.exists(), "replaced, the first goes")

        val save = form.savingWith { it }
        form.put(null)
        assertTrue(second.tempFile.isFile, "the save that runs still holds it")
        assertNull(form.picked)
        save()
        assertFalse(second.tempFile.exists(), "and it goes once that save ends")
    }

    @Test
    fun `a paper the save didn't keep goes when the form has gone for good`() {
        val form = DraftPaper()
        val picked = paper()
        form.put(picked)
        val save = form.savingWith<Unit> { error("the counter is lower") }
        form.onRetired()
        assertTrue(picked.tempFile.isFile, "not while the save runs")
        assertThrows<IllegalStateException> { save() }
        assertFalse(picked.tempFile.exists())
    }

    @Test
    fun `a form that goes for good takes its paper with it`() {
        val form = DraftPaper()
        val picked = paper()
        form.put(picked)
        form.onRetired()
        assertFalse(picked.tempFile.exists())
    }

    private companion object {
        const val DIGEST_LENGTH = 64
    }
}
