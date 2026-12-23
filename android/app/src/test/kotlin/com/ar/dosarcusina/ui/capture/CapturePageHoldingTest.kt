package com.ar.dosarcusina.ui.capture

import com.ar.dosarcusina.core.capture.CapturedDocumentRef
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * A capture's staged pages have one owner: while a save reads them, nothing else lets go of them, not
 * the capture ending under it, not a newer reading. They go when the save says how it went.
 */
class CapturePageHoldingTest {
    private val released = mutableListOf<CapturedDocumentRef>()
    private val pages = CapturePageHolding { released += it }

    private fun document(name: String) =
        CapturedDocumentRef(storageKey = name, fileName = "$name.jpg", contentKind = "public.jpeg", pageCount = 1)

    @Test
    fun `the review going for good during a save keeps the pages the save reads, and they go when it fails`() {
        val front = document("front")
        pages.hold(front)
        pages.lend(front)

        pages.close()
        assertEquals(emptyList<CapturedDocumentRef>(), released, "the save still reads them")

        pages.giveBack(saved = false)
        assertEquals(listOf(front), released, "no review is left to save them again")
    }

    @Test
    fun `pages a save filed are never let go, even when the review went meanwhile`() {
        val front = document("front")
        pages.hold(front)
        pages.lend(front)
        pages.close()

        pages.giveBack(saved = true)
        assertEquals(emptyList<CapturedDocumentRef>(), released)
    }

    @Test
    fun `a save that failed while the review is there leaves its pages for the next save`() {
        val front = document("front")
        pages.hold(front)
        pages.lend(front)

        pages.giveBack(saved = false)
        assertEquals(emptyList<CapturedDocumentRef>(), released)

        pages.close()
        assertEquals(listOf(front), released, "the review ending lets go of them once")
    }

    @Test
    fun `a newer reading during a save lets the old pages go only when the save ends`() {
        val front = document("front")
        val withBack = document("front-and-back")
        pages.hold(front)
        pages.lend(front)

        pages.hold(withBack)
        assertEquals(emptyList<CapturedDocumentRef>(), released, "the save still reads the old ones")

        pages.giveBack(saved = false)
        assertEquals(listOf(front), released)

        pages.close()
        assertEquals(listOf(front, withBack), released)
    }

    @Test
    fun `with no save, a newer reading lets go of the pages before it`() {
        val front = document("front")
        val withBack = document("front-and-back")
        pages.hold(front)
        pages.hold(withBack)
        assertEquals(listOf(front), released)
    }
}
