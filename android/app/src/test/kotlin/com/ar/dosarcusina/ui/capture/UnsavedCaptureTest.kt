package com.ar.dosarcusina.ui.capture

import com.ar.dosarcusina.app.drafts.DraftCodec
import com.ar.dosarcusina.app.drafts.DraftKept
import com.ar.dosarcusina.app.drafts.FormDrafts
import com.ar.dosarcusina.app.share.InboxItem
import com.ar.dosarcusina.app.share.InboxNotice
import com.ar.dosarcusina.app.share.InboxPreview
import com.ar.dosarcusina.app.share.ShareInbox
import com.ar.dosarcusina.store.PersistenceLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.Instant
import java.util.UUID

/**
 * A document being read waits in De verificat until it is saved: hidden while it is on screen, there once
 * its capture is gone without the person having ended it, gone once it is saved or closed. As the iOS
 * app's `UnsavedCaptureTests`.
 */
class UnsavedCaptureTest {
    @TempDir
    lateinit var folder: File

    private val now = Instant.parse("2026-12-20T10:00:00Z")
    private val inbox by lazy { ShareInbox(File(folder, "inbox")) }
    private val drafts by lazy { FormDrafts(File(folder, "drafts"), PersistenceLog {}) { now } }
    private val here = UnsavedCapture.Place(mayWait = true, categories = listOf("vehicle"))
    private val words = DraftCodec<String>(
        write = { text -> buildJsonObject { put("text", text) } },
        read = { it.text("text") },
    )

    /** De verificat as the app sees it; a new one is the app opened again. */
    private fun intake(previewer: InboxPreviewing = InboxPreviewing.NONE) = IntakeInbox(
        inbox = inbox,
        scope = CoroutineScope(Dispatchers.Unconfined),
        previewer = previewer,
        clock = { now },
        io = Dispatchers.Unconfined,
        forgetChanges = { drafts.forget(FormDrafts.RecordKind.INBOX_ITEM, it) },
    ).also { it.refresh() }

    private fun capture(
        intake: IntakeInbox,
        item: InboxItem? = null,
        input: CaptureFlowInput = CaptureFlowInput(
            payload = CapturePayload.Text("Poliță"),
            origin = item?.let { CaptureOrigin.Shared(it.id) },
        ),
        scope: CoroutineScope = CoroutineScope(Dispatchers.Unconfined),
    ) = UnsavedCapture(
        input = input,
        item = item,
        intake = intake,
        log = PersistenceLog {},
        pickedFile = { error("nothing was picked") },
        scope = scope,
        io = Dispatchers.Unconfined,
        now = now,
    )

    private fun pages(vararg contents: String) = CapturePayload.Images(
        contents.map { CapturePayload.Images.Page(it.toByteArray(), isPerspectiveCorrected = it.startsWith("scan")) },
    )

    private fun waiting(): List<InboxItem> = checkNotNull(inbox.waitingItems())

    @Test
    fun `kept from its first reading, hidden while it is on screen, there when the app opens again`() {
        val section = UUID.randomUUID()
        val intake = intake()
        val input = CaptureFlowInput(
            payload = pages("scan 1", "poza 2"),
            preferredAssetId = section,
            filesAsPersonalDocument = true,
        )
        val unsaved = capture(intake, input = input)
        assertFalse(unsaved.isWaiting)
        unsaved.keep(input.payload, here)
        assertTrue(unsaved.isWaiting)
        intake.refresh()
        assertEquals(listOf(unsaved.id), intake.state.value.items.map { it.id })
        assertEquals(0, intake.state.value.count, "it is on screen: not in the list")

        val again = intake()
        val item = again.state.value.waiting.single()
        assertEquals(now, item.receivedAt)
        val expected = InboxItem.Capture(section, true, item.files.take(1), listOf("vehicle"))
        assertEquals(expected, item.capture)
        val payload = again.payload(item) as CapturePayload.Images
        assertEquals(listOf(true, false), payload.pages.map { it.isPerspectiveCorrected })
        assertEquals("poza 2", payload.pages.last().bytes.decodeToString(), "a photo is kept as it was taken")
    }

    @Test
    fun `saved or closed, nothing of it stays, its changes included`() {
        val intake = intake()
        val unsaved = capture(intake)
        unsaved.keep(CapturePayload.Text("Poliță"), here)
        val key = checkNotNull(unsaved.draftKey(FormDrafts.Form.CAPTURE_REVIEW))
        drafts.write(key, words, DraftKept("RCA Golf"))
        unsaved.end()
        assertEquals(emptyList<InboxItem>(), waiting())
        assertEquals(emptySet<UUID>(), intake.state.value.openCaptures)
        assertEquals(FormDrafts.Found.None, drafts.read(key, words))

        unsaved.keep(pages("scan 1", "scan 2"), here)
        assertEquals(emptyList<InboxItem>(), waiting(), "ended, it keeps nothing more")
        unsaved.onRetired()
        assertEquals(0, intake.state.value.count)
    }

    @Test
    fun `gone without the person having ended it, it waits`() {
        val intake = intake()
        val unsaved = capture(intake)
        unsaved.keep(CapturePayload.Text("Poliță"), here)
        unsaved.onRetired()
        assertEquals(listOf(unsaved.id), intake.state.value.waiting.map { it.id })
    }

    @Test
    fun `more pages take the place of the first ones, in the same item`() {
        val unsaved = capture(intake())
        unsaved.keep(pages("scan 1"), here)
        unsaved.keep(pages("scan 1", "scan 2"), here)
        val item = waiting().single()
        assertEquals(unsaved.id, item.id)
        assertEquals(now, item.receivedAt)
        assertEquals(2, item.files.size)
        assertEquals(item.files, item.capture?.flattened)
    }

    @Test
    fun `another place chosen changes what the item says, not its pages`() {
        val unsaved = capture(intake())
        unsaved.keep(pages("scan 1"), here)
        val before = waiting().single()
        unsaved.keep(pages("scan 1"), here.copy(categories = listOf("health")))
        val after = waiting().single()
        assertEquals(listOf("health"), after.capture?.headedFor)
        assertEquals(before, after.copy(capture = before.capture))
        unsaved.keep(pages("scan 1"), here.copy(categories = null))
        assertNull(waiting().single().capture?.headedFor)
    }

    @Test
    fun `a paper that may not wait is never kept, and one found to be such is let go of`() {
        val intake = intake()
        val never = capture(intake)
        never.keep(pages("scan 1"), here.copy(mayWait = false))
        assertFalse(never.isWaiting)
        assertEquals(emptyList<InboxItem>(), waiting())

        val other = capture(intake)
        other.keep(pages("scan 1"), here)
        other.keep(pages("scan 1"), here.copy(mayWait = false))
        assertFalse(other.isWaiting)
        assertEquals(emptyList<InboxItem>(), waiting())
        other.keep(pages("scan 1"), here)
        assertTrue(other.isWaiting, "said not to be one after all, it is kept again")
        assertEquals(listOf(other.id), waiting().map { it.id })
    }

    @Test
    fun `what another app sent stays as it arrived, and a screenshot's capture keeps nothing`() {
        val shared = share("Contract.pdf")
        val intake = intake()
        val unsaved = capture(intake, shared)
        assertTrue(unsaved.isWaiting)
        assertEquals(shared.id, unsaved.id)
        unsaved.keep(pages("scan 1", "scan 2"), here)
        unsaved.end()
        unsaved.onRetired()
        assertEquals(listOf(shared), waiting())
        assertEquals(listOf(shared.id), intake.state.value.waiting.map { it.id })

        val payload = CapturePayload.Text("Poliță")
        val screenshot = capture(intake, input = CaptureFlowInput(payload = payload, keepsUnsaved = false))
        screenshot.keep(payload, here)
        assertNull(screenshot.draftKey(FormDrafts.Form.CAPTURE_REVIEW))
        assertEquals(listOf(shared), waiting())
    }

    @Test
    fun `opened again from De verificat, it takes the pages added and stays when it is closed`() {
        capture(intake()).apply { keep(pages("scan 1"), here) }
        val reads = mutableListOf<Int>()
        val intake = intake { item, _ ->
            reads += item.files.size
            InboxPreview("rcaPolicy", "Poliță RCA", "vehicle", item.files.size) to null
        }
        val item = intake.state.value.waiting.single()
        val unsaved = capture(intake, item)
        unsaved.keep(pages("scan 1", "scan 2"), here)
        assertEquals(2, intake.state.value.waiting.single().files.size, "its row follows")
        assertEquals(listOf(1, 2), reads, "and is read again")
        unsaved.end()
        unsaved.onRetired()
        assertEquals(1, intake.state.value.count)
    }

    @Test
    fun `taken out, it never comes back, whenever a write of it lands`() {
        val intake = intake()
        val unsaved = capture(intake)
        unsaved.keep(pages("scan 1"), here)
        unsaved.end()
        val staging = inbox.makeStagingFolder().also { File(it, "file-1.jpg").writeText("scan 1") }
        val capture = InboxItem.Capture(headedFor = listOf("vehicle"))
        inbox.commit(staging, InboxItem.Payload.IMAGES, listOf("file-1.jpg"), null, now, unsaved.id, capture = capture)
        intake.refresh()
        assertEquals(0, intake.state.value.count)
        assertEquals(emptyList<InboxItem>(), waiting())
    }

    @Test
    fun `a write its screen never let start keeps nothing and says nothing is waiting`() {
        val intake = intake()
        val scope = CoroutineScope(Dispatchers.Unconfined).also { it.cancel() }
        val unsaved = capture(intake, scope = scope)
        unsaved.keep(pages("scan 1"), here)
        assertFalse(unsaved.isWaiting)
        unsaved.onRetired()
        assertEquals(0, intake.state.value.count)
    }

    @Test
    fun `it comes first, above what other apps sent later, and the share's notice doesn't count it`() {
        val unsaved = capture(intake())
        unsaved.keep(pages("scan 1"), here)
        val older = share("Contract.pdf", now.plusSeconds(60))
        val newer = share("Factura.pdf", now.plusSeconds(120))
        val order = listOf(unsaved.id, newer.id, older.id)
        assertEquals(order, intake().state.value.waiting.map { it.id })
        assertEquals(order, waiting().map { it.id }, "one order, whoever reads")
        assertEquals("Am primit 2 acte", InboxNotice.content(waiting())?.title)
        assertNull(InboxNotice.content(waiting().filter { it.capture != null }))
    }

    @Test
    fun `starting again with an empty binder takes the app's own, and leaves what was sent`() {
        capture(intake()).keep(pages("scan 1"), here)
        val shared = share("Contract.pdf")
        val intake = intake()
        intake.removeCaptures()
        assertEquals(listOf(shared), waiting())
        assertEquals(listOf(shared.id), intake.state.value.waiting.map { it.id })
    }

    private fun share(name: String, at: Instant = now): InboxItem {
        val staging = inbox.makeStagingFolder().also { File(it, "file-1.pdf").writeText("%PDF-1.7") }
        return inbox.commit(staging, InboxItem.Payload.PDF, listOf("file-1.pdf"), name, at)
    }
}
