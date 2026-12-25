package com.ar.dosarcusina.ui.drafts

import com.ar.dosarcusina.app.drafts.DraftCodec
import com.ar.dosarcusina.app.drafts.DraftKept
import com.ar.dosarcusina.app.drafts.FormDrafts
import com.ar.dosarcusina.store.PersistenceLog
import com.ar.dosarcusina.ui.add.PickedDocument
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.Instant
import java.util.UUID

/**
 * What a form does with its draft: one that waits stays until the person answers it, whatever they do in
 * the form meanwhile; what they type is kept as they go, and goes once it is saved or given up. As the iOS
 * app's `FormDraftsTests` and `PaperDraftsTests`.
 */
class FormDraftTest {
    @TempDir
    lateinit var folder: File

    private val now = Instant.parse("2026-12-20T10:00:00Z")
    private val store by lazy { FormDrafts(File(folder, "drafts"), PersistenceLog {}) { now } }
    private val key = FormDrafts.Key(FormDrafts.Form.VISIT, UUID.randomUUID())
    private val words = DraftCodec<String>(
        write = { text -> buildJsonObject { put("text", text) } },
        read = { it.text("text") },
    )

    /** A form with one field and a paper, as it opened empty. */
    private inner class Form(key: FormDrafts.Key? = this@FormDraftTest.key) {
        var text = ""
        var paper: PickedDocument? = null
        var leavesCodeOut = false
        val draft = FormDraft(
            store = store,
            key = key,
            codec = words,
            copies = File(folder, "copies").apply { mkdirs() },
            scope = CoroutineScope(Dispatchers.Unconfined),
            io = Dispatchers.Unconfined,
        )

        init {
            shows()
        }

        fun shows() = draft.shows(
            FormDraft.Shown(
                value = text,
                hasChanges = text.isNotEmpty() || paper != null,
                kept = { DraftKept(it, leavesCodeOut) },
                putBack = { text = it },
                paper = paper,
                takePaper = { paper = it },
                hadPaper = { "factura" in it },
            ),
        )

        /** Types [value] and lets the pause after it pass. */
        fun type(value: String) {
            text = value
            shows()
            draft.keep()
        }
    }

    private fun kept(): String? = (store.read(key, words) as? FormDrafts.Found.Draft)?.saved?.value

    private fun picked(words: String): PickedDocument {
        val file = File(folder, "picat-${UUID.randomUUID()}.part").apply { writeText(words) }
        return PickedDocument("Factura.pdf", "com.adobe.pdf", file.length(), file, sha256 = "sha-$words")
    }

    @Test
    fun `what is typed is kept, taken away when nothing differs, and gone after a save`() {
        val form = Form()
        assertNull(form.draft.waitingSince)
        form.type("Ulei schimbat")
        assertEquals("Ulei schimbat", kept())
        form.type("")
        assertNull(kept())
        form.type("Plăcuțe")
        form.draft.finish()
        assertNull(kept())
        form.type("Plăcuțe față")
        assertNull(kept(), "a form that saved keeps nothing more")
    }

    @Test
    fun `giving up what was typed takes its draft away`() {
        val form = Form()
        form.type("Ulei schimbat")
        form.draft.discard()
        assertNull(kept())
    }

    @Test
    fun `a form left without an answer is opened with its draft waiting, and Continuă puts it back`() {
        Form().type("Ulei schimbat")
        val again = Form()
        assertEquals(now, again.draft.waitingSince)
        assertEquals("", again.text, "nothing is put back unasked")
        again.draft.continueDraft()
        assertEquals("Ulei schimbat", again.text)
        assertNull(again.draft.waitingSince)
        assertFalse(again.draft.asksToReplace)
    }

    @Test
    fun `only an answer takes a waiting draft away`() {
        Form().type("Ulei schimbat")
        val typed = Form()
        typed.type("Altceva")
        assertEquals("Ulei schimbat", kept(), "nothing is kept over it")
        typed.draft.finish()
        assertEquals("Ulei schimbat", kept(), "a save leaves it")
        val left = Form()
        left.draft.discard()
        assertEquals("Ulei schimbat", kept(), "giving up what was typed leaves it")

        val dropped = Form()
        dropped.draft.dropWaiting()
        assertNull(kept())
        dropped.type("De la capăt")
        assertEquals("De la capăt", kept())
    }

    @Test
    fun `Continuă after typing asks first, and each answer does what it says`() {
        Form().type("Ulei schimbat")
        val closed = Form().apply { type("Altceva") }
        closed.draft.continueDraft()
        assertTrue(closed.draft.asksToReplace)
        closed.draft.closeQuestion()
        assertEquals("Altceva", closed.text)
        assertNotNull(closed.draft.waitingSince, "closed without an answer, nothing changes")

        val replaced = Form().apply { type("Altceva") }
        replaced.draft.continueDraft()
        replaced.draft.replaceTyped()
        assertEquals("Ulei schimbat", replaced.text)
        assertFalse(replaced.draft.asksToReplace)

        val stays = Form().apply { type("Altceva") }
        stays.draft.continueDraft()
        stays.draft.keepTyped()
        assertEquals("Altceva", stays.text)
        assertNull(stays.draft.waitingSince)
        stays.draft.keep()
        assertEquals("Altceva", kept())
    }

    @Test
    fun `a draft that left a code out says so once it is back`() {
        Form().apply { leavesCodeOut = true }.type("PIN")
        val again = Form()
        assertFalse(again.draft.saysCodeLeftOut)
        again.draft.continueDraft()
        assertTrue(again.draft.saysCodeLeftOut)
    }

    @Test
    fun `the paper comes back with its draft`() {
        val form = Form()
        form.paper = picked("pagina 1")
        form.type("cu factura")
        val again = Form()
        again.draft.continueDraft()
        assertEquals("pagina 1", again.paper?.tempFile?.readText())
        assertEquals("Factura.pdf", again.paper?.displayName)
        assertFalse(again.draft.isPuttingPaperBack)
        assertFalse(again.draft.saysPaperLeftOut)
    }

    @Test
    fun `a paper taken off goes from the draft, and one not kept is asked for again`() {
        val form = Form()
        form.paper = picked("pagina 1")
        form.type("cu factura")
        form.paper = null
        form.type("cu factura lipsă")
        assertNull(store.paper(key))

        val again = Form()
        again.draft.continueDraft()
        assertTrue(again.draft.saysPaperLeftOut)
        assertNull(again.paper)
        again.paper = picked("pagina nouă")
        again.shows()
        assertFalse(again.draft.saysPaperLeftOut, "adding it answers")
    }

    @Test
    fun `a draft that can't be read as the form opens is left alone`() {
        val file = File(folder, "drafts/${key.form.raw}-${key.id}.json").apply { mkdirs() }
        val form = Form()
        assertNull(form.draft.waitingSince)
        form.type("Altceva")
        form.draft.finish()
        assertTrue(file.isDirectory)
    }

    @Test
    fun `an example's form keeps nothing`() {
        Form(key = null).type("Ulei schimbat")
        assertFalse(File(folder, "drafts").exists())
    }
}
