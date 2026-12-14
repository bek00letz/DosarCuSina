package com.ar.dosarcusina.store.repairs

import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.catalog.Catalog
import com.ar.dosarcusina.catalog.SubscriptionFields
import com.ar.dosarcusina.core.deadlines.HistoryKind
import com.ar.dosarcusina.core.readings.MeasurementKind
import com.ar.dosarcusina.core.values.MeasurementUnit
import com.ar.dosarcusina.core.values.ObligationKind
import com.ar.dosarcusina.core.values.ObligationStatus
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.TestBinderStore
import com.ar.dosarcusina.store.bucharest
import com.ar.dosarcusina.store.documents.DocumentKind
import com.ar.dosarcusina.store.history.HistoryRecords
import com.ar.dosarcusina.store.history.PaperIdentity
import com.ar.dosarcusina.store.noon
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Attachment
import com.ar.dosarcusina.store.schema.HistoryEntry
import com.ar.dosarcusina.store.schema.MeasurementLog
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.store.sections.AssetActions
import com.ar.dosarcusina.store.templates.byKey
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.math.BigDecimal

/**
 * Bills filed before version 7, as the iOS app's `BillRepairTests`: the number kept in the note moves to its place by
 * itself, and the same bill logged twice is joined only with the owner's OK, idempotently. Placeholder data only.
 */
class BillRepairStepsTest {
    private val binder = TestBinderStore()

    private fun subscription(): Asset {
        binder.launch.installBuiltIns(binder.now)
        val template = binder.snapshot().all(Tables.templates).byKey().getValue(BuiltInTemplates.Key.SUBSCRIPTION)
        return AssetActions(binder.unit).create(
            name = "Gaze – ENGIE Romania S.A.",
            template = template,
            values = FieldValues(
                mapOf(
                    SubscriptionFields.PROVIDER to FieldValue.Text("ENGIE Romania S.A."),
                    SubscriptionFields.SERVICE to FieldValue.Text("service.gas"),
                ),
            ),
        )
    }

    /** A bill as an earlier version logged it: its number only in the note it wrote, with a paper filed on [filed]. */
    private fun oldBill(
        gas: Asset,
        note: String?,
        day: String,
        total: String,
        filed: String? = null,
        extra: (HistoryEntry) -> HistoryEntry = { it },
    ): HistoryEntry {
        val entry = binder.unit.perform { step ->
            step.insert(
                extra(
                    HistoryEntry(
                        kindRaw = HistoryKind.PAYMENT.raw,
                        title = "Factură ENGIE Romania S.A.",
                        occurredAt = noon(day),
                        totalCostAmount = BigDecimal(total),
                        totalCostCurrency = "RON",
                        note = note,
                        asset = gas.pk,
                    ),
                ),
            )
        }
        if (filed != null) paper(gas, entry, filed)
        return entry
    }

    private fun paper(gas: Asset, entry: HistoryEntry, filed: String): Attachment {
        val before = binder.now
        binder.now = noon(filed)
        val paper = binder.unit.perform { step ->
            step.insert(
                Attachment(
                    fileName = "Factură.heic",
                    contentType = "public.heic",
                    kindRaw = DocumentKind.INVOICE.raw,
                    createdAt = noon(filed),
                    asset = gas.pk,
                    historyEntry = entry.pk,
                ),
            )
        }
        binder.now = before
        return paper
    }

    private fun papers(entry: HistoryEntry): List<Attachment> = HistoryRecords.papers(binder.snapshot(), entry)

    private fun index(value: Double, gas: Asset, day: String, paper: Attachment?): MeasurementLog =
        binder.unit.perform { step ->
            val log = step.insert(
                MeasurementLog(
                    kindRaw = MeasurementKind.GAS.raw,
                    value = value,
                    unit = MeasurementUnit.CUBIC_METRES.key,
                    recordedAt = noon(day),
                    asset = gas.pk,
                ),
            )
            paper?.let { step.row(Tables.attachments, it.pk) }?.let { step.update(it.copy(measurement = log.pk)) }
            log
        }

    private fun reminder(gas: Asset, made: String, paid: Boolean, papers: List<Attachment>): Obligation {
        val before = binder.now
        binder.now = noon(made)
        val bill = binder.unit.perform { step ->
            val bill = step.insert(
                Obligation(
                    title = "Factura de plătit",
                    kindRaw = ObligationKind.PAYMENT.raw,
                    dueDayISO = "2026-11-20",
                    blueprintKey = SubscriptionFields.BILL_BLUEPRINT,
                    createdAt = noon(made),
                    statusRaw = if (paid) ObligationStatus.DONE.raw else ObligationStatus.ACTIVE.raw,
                    asset = gas.pk,
                ),
            )
            for (paper in papers) {
                step.row(Tables.attachments, paper.pk)?.let { step.update(it.copy(obligation = bill.pk)) }
            }
            bill
        }
        binder.now = before
        return bill
    }

    private fun bills(gas: Asset): List<HistoryEntry> = PaperIdentity.bills(binder.snapshot(), gas)

    private fun readings(gas: Asset): List<Double> {
        val snapshot = binder.snapshot()
        return snapshot.pointingAt(Tables.readings, "asset", gas.pk)
            .mapNotNull { snapshot.row(Tables.readings, it) }
            .sortedWith(compareBy<MeasurementLog> { it.recordedAt }.thenBy { it.value })
            .map { it.value }
    }

    private fun billReminders(gas: Asset): List<Obligation> {
        val snapshot = binder.snapshot()
        return snapshot.pointingAt(Tables.obligations, "asset", gas.pk)
            .mapNotNull { snapshot.row(Tables.obligations, it) }
            .filter { it.blueprintKey == SubscriptionFields.BILL_BLUEPRINT }
    }

    private fun sameBills(list: DataRepairs = repairs(binder)) =
        list.detect().filter { it.step == DataRepairStepId.SAME_BILL_TWICE }

    // The number in the note

    @Test
    fun `the number moves from the note to its place by itself`() {
        val gas = subscription()
        val bill = oldBill(gas, note = "Factura nr. EXM 0000001", day = "2026-10-05", total = "245")
        val mine = oldBill(gas, note = "Plătită la ghișeu", day = "2026-09-05", total = "199")

        val found = repairs(binder).detect()
        assertTrue(found.none { it.step == DataRepairStepId.BILL_NUMBERS }, "It changes only where the number is kept")
        assertEquals("EXM 0000001", binder.stored(bill).reference)
        assertNull(binder.stored(bill).note, "The note the app wrote goes; the page says the number as before")
        assertNull(binder.stored(mine).reference)
        assertEquals("Plătită la ghișeu", binder.stored(mine).note, "A note of the person's stays as it is")

        val again = binder.unit.perform { step -> BillNumbersStep.runByItself(step, contextNow()) }
        assertEquals(0, again, "A second run changes nothing")
    }

    @Test
    fun `nothing is read from a bill's papers`() {
        val gas = subscription()
        val bill = oldBill(gas, note = null, day = "2026-10-05", total = "245")
        binder.unit.perform { step ->
            step.insert(
                Attachment(
                    fileName = "factura.pdf",
                    kindRaw = DocumentKind.INVOICE.raw,
                    extractedText = "ENGIE Romania S.A.\nFactura seria EXM nr. 0000001",
                    asset = gas.pk,
                    historyEntry = bill.pk,
                ),
            )
        }
        repairs(binder).detect()
        assertNull(binder.stored(bill).reference, "Only the note the app wrote says the number")
    }

    @ParameterizedTest
    @CsvSource(
        value = [
            "'Factura nr. EXM 0000001', 'EXM 0000001'",
            "'Factura nr.   EXM-1  ', 'EXM-1'",
            "'Factura nr. ', ",
            "'Factura EXM 0000001', ",
            "'Plătită', ",
        ],
    )
    fun `the note the app wrote`(note: String, number: String?) {
        assertEquals(number, BillNumbersStep.number(note), note)
    }

    @Test
    fun `a number with a line under it is the person's note`() {
        assertNull(BillNumbersStep.number("Factura nr. EXM 1\nplătită"))
    }

    // The same bill twice

    @Test
    fun `the same bill logged twice is joined only with the owner's OK`() {
        val gas = subscription()
        val first = oldBill(gas, "Factura nr. EXM 0000001", "2026-10-05", "245", filed = "2026-10-06")
        val second = oldBill(gas, "Factura nr. EXM 0000001", "2026-10-05", "245", filed = "2026-10-20")
        oldBill(gas, "Factura nr. EXM 0000002", "2026-11-05", "245")
        val older = papers(first).single()
        val newer = papers(second).single()
        val list = repairs(binder)

        val found = sameBills(list)
        assertEquals(1, found.size, "Another number is another bill")
        val subject = found.single().subject as DataRepairSubject.SameBill
        assertEquals(second.id, subject.keep, "The one whose paper came last stays")
        assertEquals(listOf(first.id), subject.merge)
        assertEquals(
            "same-bill-twice:${RepairReading.key(second.id)}:${RepairReading.key(first.id)}",
            found.single().id,
        )
        assertEquals(3, bills(gas).size, "Nothing changes before the OK")

        list.apply(found)
        assertEquals(2, bills(gas).size)
        assertTrue(bills(gas).any { it.id == second.id })
        assertEquals(second.pk, binder.stored(newer).historyEntry)
        assertFalse(binder.stored(newer).isArchived, "The newest paper is the bill's copy")
        assertEquals(second.pk, binder.stored(older).historyEntry, "The first paper stays with the bill")
        assertTrue(binder.stored(older).isArchived, "Archived beside it, never lost")
        assertEquals(newer.pk, binder.stored(older).supersededBy)
        assertTrue(sameBills(list).isEmpty(), "Found nothing once applied")
    }

    @Test
    fun `the join keeps only the bill's number from the extra record`() {
        val gas = subscription()
        oldBill(gas, null, "2026-10-05", "245", filed = "2026-10-06") {
            it.copy(reference = "EXM 0000001", note = "Plătită la ghișeu")
        }
        val kept = oldBill(gas, null, "2026-10-05", "245", filed = "2026-10-20")
        val list = repairs(binder)
        val found = sameBills(list)
        assertEquals(kept.id, (found.single().subject as DataRepairSubject.SameBill).keep)

        list.apply(found)
        val joined = binder.stored(kept)
        assertEquals("EXM 0000001", joined.reference, "The number the bill is known by")
        assertNull(joined.note, "Nothing else of the extra record")
    }

    @Test
    fun `without numbers the day and total decide`() {
        val gas = subscription()
        oldBill(gas, null, "2026-10-05", "245")
        oldBill(gas, null, "2026-10-05", "245")
        oldBill(gas, null, "2026-10-05", "99")
        oldBill(gas, null, "2026-11-05", "245")
        val found = sameBills()
        assertEquals(1, found.size)
        assertEquals(1, (found.single().subject as DataRepairSubject.SameBill).merge.size)
    }

    @Test
    fun `a bill no longer logged twice changes nothing`() {
        val gas = subscription()
        oldBill(gas, "Factura nr. EXM 0000001", "2026-10-05", "245")
        val extra = oldBill(gas, "Factura nr. EXM 0000001", "2026-10-05", "245")
        val list = repairs(binder)
        val found = sameBills(list)
        assertEquals(1, found.size)
        binder.unit.perform { step -> step.row(Tables.history, extra.pk)?.let(step::delete) }
        list.apply(found)
        assertEquals(1, bills(gas).size, "The finding no longer holds, so it changes nothing")
    }

    // What the extra photo made

    /** Two photos of one bill, logged twice, each with the index it made. */
    private fun billTwice(first: Double, second: Double): Triple<Asset, HistoryEntry, List<Attachment>> {
        val gas = subscription()
        val one = oldBill(gas, "Factura nr. EXM 0000001", "2026-10-05", "245", filed = "2026-10-06")
        val two = oldBill(gas, "Factura nr. EXM 0000001", "2026-10-05", "245", filed = "2026-10-20")
        val papers = listOf(papers(one).single(), papers(two).single())
        index(first, gas, "2026-10-05", papers[0])
        index(second, gas, "2026-10-05", papers[1])
        return Triple(gas, two, papers)
    }

    @Test
    fun `the join keeps one index, the first filed`() {
        val (gas, kept, papers) = billTwice(12_345.0, 12_354.0)
        val list = repairs(binder)
        list.apply(sameBills(list))

        assertEquals(listOf(kept.id), bills(gas).map { it.id })
        assertEquals(listOf(12_345.0), readings(gas), "One index: the one filed first, as filing the bill once records")
        val log = binder.snapshot().pointingAt(Tables.readings, "asset", gas.pk).single()
        assertTrue(papers.all { binder.stored(it).measurement == log }, "Both copies point at it")
        assertTrue(sameBills(list).isEmpty(), "Idempotent")
    }

    @Test
    fun `the join keeps one reminder, paid stays paid`() {
        val (gas, _, papers) = billTwice(12_345.0, 12_345.0)
        val paid = reminder(gas, "2026-10-06", paid = true, papers = listOf(papers[0]))
        // The extra photo, after paying, asked to pay it again.
        reminder(gas, "2026-10-20", paid = false, papers = listOf(papers[1]))
        val list = repairs(binder)
        list.apply(sameBills(list))

        assertEquals(listOf(paid.id), billReminders(gas).map { it.id }, "One „Factura de plătit”")
        assertEquals(ObligationStatus.DONE.raw, binder.stored(paid).statusRaw, "Still paid")
        assertTrue(papers.all { binder.stored(it).obligation == paid.pk })
    }

    @Test
    fun `a reminder another bill shares stays`() {
        val (gas, _, papers) = billTwice(12_345.0, 12_345.0)
        val next = oldBill(gas, "Factura nr. EXM 0000002", "2026-11-05", "199", filed = "2026-11-06")
        reminder(gas, "2026-10-06", paid = false, papers = listOf(papers[0]))
        // The next bill moved the extra photo's reminder on, so it is that bill's reminder now.
        val shared = reminder(gas, "2026-10-20", paid = false, papers = listOf(papers[1], papers(next).single()))
        val list = repairs(binder)
        list.apply(sameBills(list))
        assertEquals(listOf(shared.id), billReminders(gas).map { it.id }, "The one the next bill uses stays")
        assertTrue(papers.all { binder.stored(it).obligation == shared.pk })
    }

    @Test
    fun `a bill logged once with one index is not offered`() {
        val gas = subscription()
        val entry = oldBill(gas, "Factura nr. EXM 0000001", "2026-10-05", "245", filed = "2026-10-06")
        val paper = papers(entry).single()
        index(12_345.0, gas, "2026-10-05", paper)
        reminder(gas, "2026-10-06", paid = false, papers = listOf(paper))
        assertTrue(sameBills().isEmpty())
    }

    private fun contextNow(): DataRepairContext =
        DataRepairContext(bucharest, binder.now, Catalog.builtIn, binder.unit.locks)
}
