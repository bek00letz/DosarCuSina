package com.ar.dosarcusina.app.phone

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** What an earlier run left of the pages it was working on goes at launch, and only that. */
class PageCopiesTest {
    @TempDir
    lateinit var cache: File

    @Test
    fun `every kind of page copy an earlier run left goes, and nothing else in the cache`() {
        val copies = PageCopies.Kind.entries.map { PageCopies.create(cache, it, ".part").apply { writeText("pagina") } }
        val undo = File(cache, "Anulare").apply { mkdirs() }
        val undone = File(undo, "picked-1.part").apply { writeText("pagina") }
        val other = File(cache, "image_manager_disk_cache").apply { writeText("x") }

        PageCopies.removeLeftovers(cache)

        copies.forEach { assertFalse(it.exists(), it.name) }
        assertTrue(undone.isFile, "a folder's files are its own to keep")
        assertTrue(other.isFile)
    }

    @Test
    fun `each copy is known by its name`() {
        PageCopies.Kind.entries.forEach { kind ->
            assertTrue(PageCopies.isCopy(PageCopies.create(cache, kind, ".pdf").name), kind.name)
        }
        assertFalse(PageCopies.isCopy("preferences.json"))
    }
}
