package com.ar.dosarcusina.store.capture

import com.ar.dosarcusina.archive.v3.Digests
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.TestBinderStore
import com.ar.dosarcusina.store.documents.AttachmentActions
import com.ar.dosarcusina.store.documents.DocumentDraft
import com.ar.dosarcusina.store.documents.DocumentKind
import com.ar.dosarcusina.store.documents.DocumentPages
import com.ar.dosarcusina.store.noon
import com.ar.dosarcusina.store.scratchFolder
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CaptureDocumentStoreTest {
    @Test
    fun `stores pages with sha256 dedup and claim refcounting`() {
        val folder = scratchFolder("capture-store-")
        val store = CaptureDocumentStore(clock = { noon("2026-11-26") }, backingFolder = folder)
        val page1 = EncodedPage(byteArrayOf(1, 2, 3, 4))
        val page2 = EncodedPage(byteArrayOf(5, 6, 7, 8))

        val first = store.store(listOf(page1, page2), fileName = "factura.jpg") as StoreDocumentRef.Pending
        val second = store.store(listOf(page1, page2), fileName = "copie.jpg") as StoreDocumentRef.Pending

        assertEquals(first.id, second.id, "Identical bytes share one pending document")
        assertNotEquals(first.claim, second.claim, "Each caller receives its own claim")
        assertEquals(1, store.pendingCount)
        assertNotNull(store.processed(first))

        val digest1 = Digests.sha256(page1.data)
        assertTrue(folder.resolve(digest1).isFile, "Disk backing keeps the page bytes")

        // Releasing first claim keeps the document alive for the second holder
        store.release(first)
        assertEquals(1, store.pendingCount)
        assertNull(store.processed(first))
        assertNotNull(store.processed(second))

        // Releasing last claim removes both memory state and backing bytes
        store.release(second)
        assertEquals(0, store.pendingCount)
        assertNull(store.processed(second))
        assertTrue(!folder.resolve(digest1).exists(), "Last release prunes unreferenced bytes")
    }

    @Test
    fun `deduplicates against existing unarchived binder attachment and resolves round-trip`() {
        val binder = TestBinderStore()
        val attachments = AttachmentActions(binder.unit)
        val pdfBytes = "%PDF-1.4\nFactura ENGIE Romania S.A.".toByteArray()
        val draft = DocumentDraft(
            title = "Factură gaze",
            fileName = "engie.pdf",
            kind = DocumentKind.INVOICE,
            contentType = DocumentDraft.CONTENT_PDF,
            fileData = pdfBytes,
            documentDay = CalendarDay.valid(2026, 11, 20),
        )
        val filed = attachments.file(draft)

        val captureStore = CaptureDocumentStore()
        val ref = captureStore.store(
            pages = listOf(EncodedPage(byteArrayOf(9, 8, 7))),
            originalPdf = pdfBytes,
            existingInBinder = attachments::attachmentIdWithFingerprint,
        )

        assertTrue(ref is StoreDocumentRef.Kept)
        assertEquals(filed.id, (ref as StoreDocumentRef.Kept).attachmentId)
        assertEquals(0, captureStore.pendingCount)

        val coreRef = ref.toCore("engie.pdf", "pdf", 1)
        val resolved = CapturedDocumentFiling.resolve(coreRef, captureStore, binder.snapshot())
        assertTrue(resolved is CapturedDocument.Kept)
        assertEquals(filed.id, (resolved as CapturedDocument.Kept).attachment.id)
    }

    @Test
    fun `resolve throws PagesGone once claims expire and DocumentPages reads kept sources`() {
        val binder = TestBinderStore()
        val captureStore = CaptureDocumentStore()
        val pageBytes = byteArrayOf(10, 20, 30)
        val pending = captureStore.store(listOf(EncodedPage(pageBytes))) as StoreDocumentRef.Pending
        val coreRef = pending.toCore("act.jpg", "image", 1)

        val processed = captureStore.processed(pending)!!
        val draft = processed.draft(CaptureDocumentKind.IDENTITY_CARD, title = "CI Exemplu")
        val savedAttachment = AttachmentActions(binder.unit).file(draft)
        captureStore.release(pending)

        assertThrows(CapturedDocumentError.PagesGone::class.java) {
            CapturedDocumentFiling.resolve(coreRef, captureStore, binder.snapshot())
        }

        val sources = DocumentPages.sources(savedAttachment, binder.snapshot(), binder.store.files)
        assertNull(sources.file)
        assertEquals(1, sources.pages.size)
        assertArrayEquals(pageBytes, sources.pages.single().open().use { it.readBytes() })
        assertEquals(1, binder.snapshot().all(Tables.pages).size)
    }
}
