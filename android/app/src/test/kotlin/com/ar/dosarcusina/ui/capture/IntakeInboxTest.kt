package com.ar.dosarcusina.ui.capture

import com.ar.dosarcusina.app.share.InboxItem
import com.ar.dosarcusina.app.share.InboxPreview
import com.ar.dosarcusina.app.share.ShareInbox
import com.ar.dosarcusina.ui.ds.DSToast
import com.ar.dosarcusina.ui.ds.DSUndo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.Instant

/**
 * De verificat reads the share's inbox: an item leaves it only once its toast can't take that back,
 * and comes back with „Anulează”; its first page is read once and kept.
 */
class IntakeInboxTest {
    @TempDir
    lateinit var folder: File

    private val now = Instant.parse("2026-11-02T10:15:00Z")
    private val inbox by lazy { ShareInbox(File(folder, "inbox")) }

    private fun intake(previewer: InboxPreviewing = InboxPreviewing.NONE) = IntakeInbox(
        inbox = inbox,
        scope = CoroutineScope(Dispatchers.Unconfined),
        previewer = previewer,
        clock = { now },
        io = Dispatchers.Unconfined,
    )

    private fun commit(name: String): InboxItem {
        val staging = inbox.makeStagingFolder()
        File(staging, "file-1.pdf").writeText("%PDF-1.7")
        return inbox.commit(staging, InboxItem.Payload.PDF, listOf("file-1.pdf"), name, now)
    }

    @Test
    fun `a dismissed item hides at once, comes back with Anulează, and leaves the inbox only when the toast goes`() {
        val item = commit("Factura.pdf")
        val intake = intake()
        intake.refresh()
        assertEquals(listOf(item.id), intake.state.value.waiting.map { it.id })

        val toast = intake.dismissal(item, "Factura")
        assertEquals("Am scos „Factura” din De verificat.", toast.title)
        assertEquals(emptyList<InboxItem>(), intake.state.value.waiting)
        assertTrue(toast.offersUndo)
        toast.undo!!.undo()
        assertEquals(listOf(item.id), intake.state.value.waiting.map { it.id })
        // Undone: the toast leaving takes nothing away.
        toast.whenGone!!.invoke()
        assertEquals(listOf(item.id), inbox.waitingItems()?.map { it.id })

        val again = intake.dismissal(item, "Factura")
        again.whenGone!!.invoke()
        assertEquals(emptyList<InboxItem>(), inbox.waitingItems())
        assertEquals(0, intake.state.value.count)
    }

    @Test
    fun `filed with a toast that can take it back, the item waits hidden until the toast goes`() {
        val item = commit("Contract.pdf")
        val intake = intake()
        intake.refresh()
        var undone = false
        val receipt = object : DSUndo {
            override val canUndo: Boolean get() = !undone
            override fun undo() {
                undone = true
            }
        }
        val filed = CaptureFlowResult.Filed(DSToast("Salvat", undo = receipt), assetId = null)

        val shown = intake.leaving(filed, item) as CaptureFlowResult.Filed
        assertEquals(0, intake.state.value.waiting.size)
        shown.toast.afterUndo!!.invoke()
        assertEquals(1, intake.state.value.waiting.size)

        val filedForGood = CaptureFlowResult.Filed(DSToast("Salvat"), assetId = null)
        intake.leaving(filedForGood, item)
        assertEquals(emptyList<InboxItem>(), inbox.waitingItems())
    }

    @Test
    fun `closed without saving, the item stays`() {
        val item = commit("Contract.pdf")
        val intake = intake()
        intake.refresh()
        assertEquals(CaptureFlowResult.Dismissed, intake.leaving(CaptureFlowResult.Dismissed, item))
        assertEquals(1, intake.state.value.waiting.size)
    }

    @Test
    fun `each item's first page is read once and kept beside it`() {
        val item = commit("Factura.pdf")
        var reads = 0
        val previewer = InboxPreviewing { _, _ ->
            reads += 1
            InboxPreview("utilityInvoice", "Factură ENGIE Romania S.A.", "subscriptions", 1) to null
        }
        intake(previewer).refresh()
        assertEquals(1, reads)
        val again = intake(previewer)
        again.refresh()
        assertEquals(1, reads)
        assertEquals("Factură ENGIE Romania S.A.", again.state.value.previews[item.id]?.title)
    }
}
