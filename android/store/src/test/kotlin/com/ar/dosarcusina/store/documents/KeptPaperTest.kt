package com.ar.dosarcusina.store.documents

import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.archive.v3.MemoryFile
import com.ar.dosarcusina.core.deadlines.HistoryKind
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.TestBinderStore
import com.ar.dosarcusina.store.bucharest
import com.ar.dosarcusina.store.capture.testHistoryWording
import com.ar.dosarcusina.store.history.EntryTitle
import com.ar.dosarcusina.store.history.HistoryActions
import com.ar.dosarcusina.store.history.VisitFiling
import com.ar.dosarcusina.store.noon
import com.ar.dosarcusina.store.obligations.ObligationActionError
import com.ar.dosarcusina.store.obligations.ObligationActions
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.store.schema.keptFraming
import com.ar.dosarcusina.store.sections.AssetActions
import com.ar.dosarcusina.store.sections.DocumentFiling
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * A paper the person adds to what they save („Am rezolvat”, a visit, a new document) is kept in the
 * same step as its record: both are saved or neither, and one „Anulează” takes both back. Before, the
 * screen kept it in a second save of its own, so a failure or an undo left half behind.
 */
class KeptPaperTest {
    private val today = noon("2026-11-26")
    private val binder = TestBinderStore(now = today).also { it.launch.installBuiltIns(today) }
    private val obligations = ObligationActions(binder.unit, now = { today }, zone = { bucharest })
    private val paper = KeptPaper(MemoryFile(byteArrayOf(1, 2, 3, 4)), "chitanta.jpg", "public.jpeg")

    private lateinit var car: Asset
    private lateinit var kit: Obligation

    init {
        binder.unit.perform(now = today) { step ->
            car = step.insert(Asset(name = "VW Golf 2018", templateKey = "vehicle"))
            kit = step.insert(
                Obligation(title = "Trusă medicală", kindRaw = "legal", dueDayISO = "2026-12-01", asset = car.pk),
            )
        }
    }

    private fun papers() = binder.snapshot().all(Tables.attachments)

    @Test
    fun `a completion keeps its paper in its own step and one undo takes both back`() {
        val done = obligations.complete(kit, paper = paper)
        val kept = papers().single()
        assertEquals(done.value.pk, kept.historyEntry, "the paper is the record's")
        assertEquals(car.pk, kept.asset)
        assertEquals("chitanta", kept.title)

        done.receipt.undo()
        assertTrue(papers().isEmpty(), "the paper goes with the completion")
        assertEquals("2026-12-01", binder.stored(kit).dueDayISO, "the deadline is back on its day")
    }

    @Test
    fun `a visit keeps its invoice in its own step`() {
        val history = HistoryActions(binder.unit, testHistoryWording, now = { today })
        val title = EntryTitle.Names(listOf("Plăcuțe frână"))
        val visit = VisitFiling(car, HistoryKind.REPAIR, title, today, emptyList())
        val filed = history.file(visit, paper = paper)
        assertEquals(filed.value.pk, papers().single().historyEntry)

        filed.receipt.undo()
        assertTrue(papers().isEmpty())
        assertTrue(binder.snapshot().all(Tables.history).isEmpty())
    }

    @Test
    fun `a new document whose renewal was closed meanwhile files nothing`() {
        val assets = AssetActions(binder.unit, now = { today }, zone = { bucharest })
        val documents = binder.snapshot().all(Tables.templates).first { it.key == "documents" }
        val shownCycle = CalendarDay(2026, 12, 1)
        obligations.complete(kit) // closed from a reminder while the form was open
        val sectionsBefore = binder.snapshot().all(Tables.assets).size

        assertThrows<ObligationActionError.CycleClosed> {
            DocumentFiling(binder.unit, assets, obligations).file(
                DocumentFiling.NewDocument(
                    "Carte de identitate", documents, FieldValues(), null, emptyList(), null, null,
                ),
                paper,
                DocumentFiling.Closing(binder.stored(kit), shownCycle),
            )
        }
        assertEquals(sectionsBefore, binder.snapshot().all(Tables.assets).size, "no document")
        assertTrue(papers().isEmpty(), "no paper")
    }

    @Test
    fun `a document is renamed and turned through the store, each one undoable step`() {
        val attachments = AttachmentActions(binder.unit, now = { today })
        val kept = obligations.complete(kit, paper = paper).let { papers().single() }

        val renamed = attachments.rename(kept, "  Chitanță trusă  ")
        assertEquals("Chitanță trusă", binder.stored(kept).title)
        val turned = attachments.turnPage(kept, pageIndex = 0)
        assertEquals(1, binder.stored(kept).keptFraming?.value?.pages?.first()?.quarterTurns)

        turned.undo()
        renamed.undo()
        assertEquals("chitanta", binder.stored(kept).title)
        assertEquals(0, binder.stored(kept).keptFraming?.value?.pages?.firstOrNull()?.quarterTurns ?: 0)
    }
}
