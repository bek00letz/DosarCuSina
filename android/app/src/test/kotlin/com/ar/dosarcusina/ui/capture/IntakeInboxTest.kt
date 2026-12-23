package com.ar.dosarcusina.ui.capture

import com.ar.dosarcusina.app.saving.BinderSaves
import com.ar.dosarcusina.app.share.InboxItem
import com.ar.dosarcusina.app.share.InboxPreview
import com.ar.dosarcusina.app.share.ShareInbox
import com.ar.dosarcusina.store.PersistenceLog
import com.ar.dosarcusina.ui.ds.DSToast
import com.ar.dosarcusina.ui.ds.DSUndo
import com.ar.dosarcusina.ui.shell.FormSaves
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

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
    fun `a filing finds its shared item by its id as it ends, and one gone meanwhile leaves the filing as it is`() {
        val item = commit("Contract.pdf")
        val intake = intake()
        intake.refresh()
        val filed = CaptureFlowResult.Filed(DSToast("Salvat"), assetId = null)

        assertSame(filed, intake.filed(filed, origin = null), "a capture of no shared item")
        intake.filed(filed, CaptureOrigin.Shared(item.id))
        assertEquals(emptyList<InboxItem>(), inbox.waitingItems())

        assertSame(filed, intake.filed(filed, CaptureOrigin.Shared(item.id)), "gone already: nothing to do")
        assertEquals(CaptureFlowResult.Dismissed, intake.removal(CaptureOrigin.Shared(item.id), "Contract"))
    }

    @Test
    fun `a filing that ends after its review went for good still takes its item out of De verificat`() {
        val item = commit("Factura.pdf")
        val intake = intake()
        intake.refresh()
        val main = Executors.newSingleThreadExecutor()
        val io = Executors.newCachedThreadPool()
        val scope = CoroutineScope(SupervisorJob() + io.asCoroutineDispatcher())
        try {
            val saves = BinderSaves(scope, main.asCoroutineDispatcher(), PersistenceLog { })
            val form = FormSaves<CaptureFlowResult>(saves)
            val filing = CountDownLatch(1)
            val ended = CountDownLatch(1)
            main.submit {
                form.through(
                    door = { it() },
                    save = { filing.await(WAIT_SECONDS, TimeUnit.SECONDS) },
                    toast = {
                        val result = CaptureFlowResult.Filed(DSToast("Salvat"), assetId = null)
                        (intake.filed(result, CaptureOrigin.Shared(item.id)) as CaptureFlowResult.Filed).toast
                    },
                    keep = { CaptureFlowResult.Dismissed },
                    ended = { ended.countDown() },
                )
            }.get(WAIT_SECONDS, TimeUnit.SECONDS)
            main.submit { form.onRetired() }.get(WAIT_SECONDS, TimeUnit.SECONDS)

            filing.countDown()
            assertTrue(ended.await(WAIT_SECONDS, TimeUnit.SECONDS), "the save ends")
            // The toast is made right after, on the main thread.
            main.submit { }.get(WAIT_SECONDS, TimeUnit.SECONDS)
            assertEquals(emptyList<InboxItem>(), inbox.waitingItems())
        } finally {
            scope.cancel()
            main.shutdownNow()
            io.shutdownNow()
        }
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

    @Test
    fun `an item that arrives as a reading finds nothing left is still read`() {
        val first = commit("Factura.pdf")
        val io = Executors.newSingleThreadExecutor()
        try {
            val read = CountDownLatch(2)
            val intake = IntakeInbox(
                inbox = inbox,
                scope = CoroutineScope(io.asCoroutineDispatcher()),
                previewer = { _, _ ->
                    read.countDown()
                    InboxPreview(kind = null, title = null, categoryKey = null, pageCount = 1) to null
                },
                clock = { now },
                io = io.asCoroutineDispatcher(),
            )
            var second: InboxItem? = null
            // Right after the reading found nothing left, before it ends: a share lands and refreshes.
            intake.onNothingLeft = {
                if (second == null) {
                    second = commit("Contract.pdf")
                    intake.refresh()
                }
            }
            intake.refresh()
            assertTrue(read.await(WAIT_SECONDS, TimeUnit.SECONDS), intake.describe())
            // The reading runs on the one thread without pausing: a task after it starts once it ended.
            io.submit {}.get(WAIT_SECONDS, TimeUnit.SECONDS)
            val previews = intake.state.value.previews.keys
            assertEquals(setOf(first.id, second?.id), previews)
        } finally {
            io.shutdownNow()
        }
    }

    /** Pauses the first read of the inbox between reading it and showing it, until [go]. */
    private class HeldRead {
        val reached = CountDownLatch(1)
        val go = CountDownLatch(1)
        private var first = true

        fun hold() {
            if (!first) return
            first = false
            reached.countDown()
            go.await(WAIT_SECONDS, TimeUnit.SECONDS)
        }
    }

    /** Waits until [ran], or until [thread] waits for the lock [IntakeInbox] holds while it reads. */
    private fun ranOrWaits(thread: Thread, ran: () -> Boolean = { !thread.isAlive }) {
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS)
        while (!ran() && thread.state != Thread.State.BLOCKED) {
            check(System.nanoTime() < until) { "never ran nor waited" }
            Thread.onSpinWait()
        }
    }

    @Test
    fun `a read of the inbox from before a share never shows after a later one`() {
        val intake = intake()
        val held = HeldRead()
        intake.onInboxRead = held::hold
        val older = Thread { intake.refresh() }.apply { start() }
        assertTrue(held.reached.await(WAIT_SECONDS, TimeUnit.SECONDS))
        // Read before the share landed, not shown yet: the share lands and a refresh reads it.
        val item = commit("Factura.pdf")
        val newer = Thread { intake.refresh() }.apply { start() }
        ranOrWaits(newer)
        held.go.countDown()
        older.join()
        newer.join()
        assertEquals(listOf(item.id), intake.state.value.items.map { it.id })
    }

    @Test
    fun `a read of the inbox from before a removal never brings the item back`() {
        val item = commit("Factura.pdf")
        val io = Executors.newSingleThreadExecutor()
        try {
            val dispatcher = io.asCoroutineDispatcher()
            val intake = IntakeInbox(inbox, CoroutineScope(dispatcher), clock = { now }, io = dispatcher)
            intake.refresh()
            val held = HeldRead()
            intake.onInboxRead = held::hold
            val older = Thread { intake.refresh() }.apply { start() }
            assertTrue(held.reached.await(WAIT_SECONDS, TimeUnit.SECONDS))
            // Read with the item still there, not shown yet: the person files it and it is removed.
            var removing: Thread? = null
            io.submit { removing = Thread.currentThread() }.get(WAIT_SECONDS, TimeUnit.SECONDS)
            intake.remove(item)
            // The removal ran when a task after it on the same thread did.
            val after = io.submit {}
            ranOrWaits(checkNotNull(removing)) { after.isDone }
            held.go.countDown()
            older.join()
            io.submit {}.get(WAIT_SECONDS, TimeUnit.SECONDS)
            assertEquals(emptyList<InboxItem>(), intake.state.value.items)
            assertEquals(emptyList<InboxItem>(), inbox.waitingItems())
        } finally {
            io.shutdownNow()
        }
    }

    private companion object {
        const val WAIT_SECONDS = 5L
    }
}
