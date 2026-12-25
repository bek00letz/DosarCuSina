package com.ar.dosarcusina.app.drafts

import com.ar.dosarcusina.app.drafts.FormDrafts.Form
import com.ar.dosarcusina.app.drafts.FormDrafts.Found
import com.ar.dosarcusina.app.drafts.FormDrafts.Key
import com.ar.dosarcusina.app.drafts.FormDrafts.RecordKind
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.store.PersistenceLog
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * Drafts are kept one per form and record, seven days from their last change, and go with their record;
 * one that can't be read never stands in a form's way. As the iOS app's `FormDraftsTests`.
 */
class FormDraftsTest {
    @TempDir
    lateinit var folder: File

    private val directory by lazy { File(folder, "drafts") }
    private var now = Instant.parse("2026-12-20T10:00:00Z")
    private val drafts by lazy { FormDrafts(directory, PersistenceLog {}) { now } }

    /** The least a form keeps: one text. */
    private val words = DraftCodec<String>(
        write = { text -> buildJsonObject { put("text", text) } },
        read = { it.text("text") },
    )

    private val section = UUID.randomUUID()
    private val key = Key(Form.SECTION_EDIT, section)

    private fun keep(key: Key, text: String = "Golf", startedAt: Instant? = null) =
        drafts.write(key, words, DraftKept(text), startedAt)

    private fun kept(key: Key): String? = (drafts.read(key, words) as? Found.Draft)?.saved?.value

    private fun file(name: String) = File(directory, "$name.json")

    @Test
    fun `a draft is read back with when it was started, and a later keep takes its place`() {
        assertEquals(Found.None, drafts.read(key, words))
        val startedAt = keep(key)
        now = now.plusSeconds(60)
        drafts.write(key, words, DraftKept("VW Golf 2018", leftOutCode = true), startedAt)

        val found = drafts.read(key, words)
        assertEquals(Found.Draft(FormDrafts.Saved(startedAt, leftOutCode = true, value = "VW Golf 2018")), found)
        assertEquals(1, directory.listFiles().orEmpty().size)
    }

    @Test
    fun `each form, record and cycle has a draft of its own`() {
        val deadline = UUID.randomUUID()
        val keys = listOf(
            key,
            Key(Form.VISIT, section),
            Key(Form.SECTION_EDIT, UUID.randomUUID()),
            Key(Form.COMPLETION, deadline, CalendarDay(2026, 5, 14)),
            Key(Form.COMPLETION, deadline, CalendarDay(2027, 5, 14)),
        )
        keys.forEachIndexed { index, each -> keep(each, "ciorna $index") }
        assertEquals(keys.indices.map { "ciorna $it" }, keys.map(::kept))
        drafts.remove(keys[3])
        assertNull(kept(keys[3]))
        assertEquals("ciorna 4", kept(keys[4]))
    }

    @Test
    fun `a draft goes seven days after its last change, not after it was started`() {
        val started = keep(key)
        val other = Key(Form.VISIT, section)
        keep(other)
        now = now.plus(Duration.ofDays(6))
        keep(key, "Golf", started)
        now = now.plus(Duration.ofDays(1))
        drafts.sweep()
        assertEquals("Golf", kept(key))
        assertNull(kept(other))
        now = now.plus(Duration.ofDays(6))
        drafts.sweep()
        assertNull(kept(key))
    }

    @Test
    fun `a draft goes with its record, and stays while its records can't be told`() {
        val deadline = Key(Form.COMPLETION, UUID.randomUUID(), CalendarDay(2027, 5, 14))
        val gone = Key(Form.VISIT, UUID.randomUUID())
        val paper = Key(Form.CAPTURE_REVIEW, UUID.randomUUID())
        for (each in listOf(key, deadline, gone, paper)) keep(each)
        file("notAForm-$section").writeText("{}")

        drafts.forgetMissing { kind ->
            when (kind) {
                RecordKind.SECTION -> setOf(section)
                RecordKind.DEADLINE -> emptySet()
                RecordKind.INBOX_ITEM -> null
            }
        }
        assertEquals("Golf", kept(key))
        assertNull(kept(deadline))
        assertNull(kept(gone))
        assertEquals("Golf", kept(paper))
        assertFalse(file("notAForm-$section").exists())
    }

    @Test
    fun `forgetting a record takes every draft made for it, and no other's`() {
        val review = Key(Form.CAPTURE_REVIEW, section)
        keep(key)
        keep(Key(Form.VISIT, section))
        keep(review)
        drafts.forget(RecordKind.INBOX_ITEM, section)
        assertNull(kept(review))
        assertEquals("Golf", kept(key))
        drafts.forget(RecordKind.SECTION, section)
        assertNull(kept(key))
        assertNull(kept(Key(Form.VISIT, section)))
    }

    @Test
    fun `a draft cut short, or of a newer version, is taken away and the form opens as usual`() {
        directory.mkdirs()
        val newer = """{"version":2,"startedAt":"2026-12-20T10:00:00Z","value":{"text":"x"}}"""
        for (text in listOf("{ nu e json", newer)) {
            file("sectionEdit-$section").writeText(text)
            assertEquals(Found.None, drafts.read(key, words))
            assertFalse(file("sectionEdit-$section").exists())
        }
    }

    @Test
    fun `a draft that can't be read just now stays where it is`() {
        // A folder in the file's place: there, and no read of it succeeds.
        file("sectionEdit-$section").mkdirs()
        assertEquals(Found.NotNow, drafts.read(key, words))
        assertTrue(file("sectionEdit-$section").exists())
    }

    @Test
    fun `a paper waits beside its draft, whole, and goes with it`() {
        keep(key)
        val paper = FormDrafts.Paper(File("factura.pdf"), "Factura service.pdf", "com.adobe.pdf", "abc")
        assertTrue(drafts.keepPaper(key, "prima".byteInputStream(), paper))
        assertTrue(drafts.keepPaper(key, "a doua".byteInputStream(), paper.copy(sha256 = "def")))

        val back = checkNotNull(drafts.paper(key))
        assertEquals("a doua", back.file.readText())
        val known = listOf(back.name, back.contentType, back.sha256)
        assertEquals(listOf("Factura service.pdf", "com.adobe.pdf", "def"), known)
        drafts.tidy { null }
        assertEquals("a doua", drafts.paper(key)?.file?.readText())

        drafts.remove(key)
        assertNull(drafts.paper(key))
        assertEquals(emptyList<File>(), directory.listFiles().orEmpty().toList())
    }

    @Test
    fun `a paper whose draft has gone is swept, and a new one is given time for its draft to come`() {
        val paper = FormDrafts.Paper(File("factura.pdf"), "Factura.pdf", "com.adobe.pdf", "abc")
        // The folder is dated by the phone, so the clock starts from there.
        now = Instant.now()
        drafts.keepPaper(key, "pagina".byteInputStream(), paper)
        drafts.tidy { null }
        assertEquals("pagina", drafts.paper(key)?.file?.readText())
        now = now.plus(Duration.ofHours(2))
        drafts.tidy { null }
        assertNull(drafts.paper(key))
    }

    @Test
    fun `starting again with an empty binder takes every draft`() {
        keep(key)
        keep(Key(Form.CAPTURE_REVIEW, UUID.randomUUID()))
        drafts.removeAll()
        assertFalse(directory.exists())
        assertEquals("Dacia", kept(key.also { keep(it, "Dacia") }))
    }
}
