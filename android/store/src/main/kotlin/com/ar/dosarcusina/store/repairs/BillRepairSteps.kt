package com.ar.dosarcusina.store.repairs

import com.ar.dosarcusina.catalog.SubscriptionFields
import com.ar.dosarcusina.core.capture.CaptureAnalyzer
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.deadlines.HistoryKind
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.MeasurementUnit
import com.ar.dosarcusina.store.BinderView
import com.ar.dosarcusina.store.Step
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.history.HistoryRecords
import com.ar.dosarcusina.store.history.PaperIdentity
import com.ar.dosarcusina.store.history.isCompletion
import com.ar.dosarcusina.store.readings.HeroMetric
import com.ar.dosarcusina.store.readings.HouseholdReadings
import com.ar.dosarcusina.store.readings.measurementUnit
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.HistoryEntry
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/**
 * Backfills missing invoice numbers (`HistoryEntry.reference`) on bill history entries whose
 * attached bill carries recognized text (`BillReader` / `CaptureAnalyzer`). Runs automatically.
 */
object BillNumbersStep : DataRepairStep {
    override val id = DataRepairStepId.BILL_NUMBERS
    override val group = DataRepairGroup.BILL_NUMBERS
    override val runsByItself = true

    override fun runByItself(step: Step, context: DataRepairContext): Int {
        val bills = step.all(Tables.history).filter {
            !it.isExample && it.kindRaw == HistoryKind.PAYMENT.raw && !it.isCompletion && it.reference.isNullOrBlank()
        }
        if (bills.isEmpty()) return 0
        val analyzer = CaptureAnalyzer.standard()
        var updated = 0
        for (bill in bills) {
            val papers = HistoryRecords.papers(step, bill)
            val number = papers.firstNotNullOfOrNull { paper ->
                val text = paper.extractedText?.takeIf { it.isNotBlank() } ?: return@firstNotNullOfOrNull null
                analyzer.analyze(text, emptyList(), paper.createdAt, asKind = CaptureDocumentKind.UTILITY_INVOICE)
                    .fields
                    .firstOrNull { it.key == CaptureFieldKeys.INVOICE_NUMBER }
                    ?.value?.text?.trim()?.takeIf { it.isNotEmpty() }
            }
            if (number != null) {
                step.update(bill.copy(reference = number))
                updated += 1
            }
        }
        return updated
    }
}

/**
 * The same utility bill logged more than once on a subscription. Joins duplicates into the entry
 * whose paper came last, preserves every attached paper (archiving older copies), deduplicates
 * duplicate meter readings and duplicate `"Factura de plătit"` deadlines.
 */
object SameBillTwiceStep : DataRepairStep {
    override val id = DataRepairStepId.SAME_BILL_TWICE
    override val group = DataRepairGroup.BILLS_LOGGED_TWICE

    private data class Group(val keep: UUID, val merge: List<UUID>)

    private val sure = setOf(PaperIdentity.Match.NUMBER, PaperIdentity.Match.DAY_AND_TOTAL)

    override fun findings(scan: DataRepairScan): List<DataRepairFinding> {
        val entries = scan.view.all(Tables.history).reversed().associateBy { it.id }
        return groups(scan.view, scan.context.zone).mapNotNull { group ->
            val kept = entries[group.keep] ?: return@mapNotNull null
            val section = kept.asset?.let { scan.view.row(Tables.assets, it) }?.name.orEmpty()
            val day = CalendarDay.of(kept.occurredAt, scan.context.zone)
            val merged = group.merge.joinToString(",", transform = RepairReading::key)
            DataRepairFinding(
                DataRepairFinding.id(id, RepairReading.key(group.keep), merged),
                id,
                DataRepairSubject.SameBill(group.keep, group.merge, section, day),
            )
        }
    }

    override fun apply(findings: List<DataRepairFinding>, step: Step, context: DataRepairContext) {
        val approved = findings.mapNotNull { finding ->
            (finding.subject as? DataRepairSubject.SameBill)?.let { Group(it.keep, it.merge) }
        }
        if (approved.isEmpty()) return
        val current = groups(step, context.zone).toSet()
        val entries = step.all(Tables.history).reversed().associateBy { it.id }
        for (group in approved.filter { it in current }) {
            applyGroup(step, group, entries, context.zone)
        }
    }

    private fun applyGroup(step: Step, group: Group, entries: Map<UUID, HistoryEntry>, zone: ZoneId) {
        val kept = entries[group.keep] ?: return
        val section = kept.asset?.let { step.row(Tables.assets, it) } ?: return
        val extra = group.merge.mapNotNull { entries[it] }
        joinEntries(step, extra, kept)
        keepPapers(step, listOf(kept) + extra, kept)
        deduplicateBillReadings(step, extra, kept, section, zone)
        deduplicateBillDeadlines(step, section)
        for (entry in extra) step.row(Tables.history, entry.pk)?.let(step::delete)
    }

    private fun groups(view: BinderView, zone: ZoneId): List<Group> =
        view.all(Tables.assets).filter { !it.isExample }.flatMap { groups(view, it, zone) }

    private fun groups(view: BinderView, subscription: Asset, zone: ZoneId): List<Group> {
        val bills = PaperIdentity.bills(view, subscription)
            .filter { !it.isExample && HistoryRecords.papers(view, it).isNotEmpty() }
            .sortedWith(compareBy<HistoryEntry> { it.occurredAt }.thenBy { RepairReading.key(it.id) })
        val placed = HashSet<UUID>()
        val groups = ArrayList<Group>()
        for ((index, bill) in bills.withIndex()) {
            if (bill.id in placed) continue
            val identity = PaperIdentity.of(view, bill, zone)
            val same = listOf(bill) + bills.drop(index + 1).filter { other ->
                other.id !in placed && identity.match(PaperIdentity.of(view, other, zone)) in sure
            }
            group(view, same)?.let { group ->
                placed += same.map { it.id }
                groups += group
            }
        }
        return groups
    }

    private fun group(view: BinderView, same: List<HistoryEntry>): Group? {
        if (same.size < 2) return null
        val keep = same.maxBy { lastPaper(view, it) }
        return Group(keep.id, same.map { it.id }.filter { it != keep.id }.sortedBy(RepairReading::key))
    }

    private fun lastPaper(view: BinderView, entry: HistoryEntry): Instant =
        HistoryRecords.papers(view, entry).maxOfOrNull { it.createdAt } ?: Instant.MIN

    private fun keepPapers(step: Step, entries: List<HistoryEntry>, kept: HistoryEntry) {
        val papers = entries.flatMap { HistoryRecords.papers(step, it) }
        for (paper in papers) step.update(paper.copy(historyEntry = kept.pk))
        val current = papers.mapNotNull { step.row(Tables.attachments, it.pk) }.filter { !it.isArchived }
        val newest = current.maxByOrNull { it.createdAt } ?: return
        for (older in current) {
            if (older.pk != newest.pk) step.update(older.copy(supersededBy = newest.pk, isArchived = true))
        }
    }

    private fun joinEntries(step: Step, extra: List<HistoryEntry>, kept: HistoryEntry) {
        for (entry in extra) {
            val row = requireNotNull(step.row(Tables.history, kept.pk))
            val cost = if (row.totalCostAmount == null) entry else row
            step.update(
                row.copy(
                    reference = filled(row.reference) ?: filled(entry.reference) ?: row.reference,
                    totalCostAmount = cost.totalCostAmount,
                    totalCostCurrency = cost.totalCostCurrency,
                    note = filled(row.note) ?: filled(entry.note) ?: row.note,
                    obligation = row.obligation ?: entry.obligation,
                ),
            )
            val firms = step.linked(Tables.entryProviders, entry.pk)
            if (step.linked(Tables.entryProviders, kept.pk).isEmpty() && firms.isNotEmpty()) {
                step.setLinked(Tables.entryProviders, kept.pk, firms)
            }
        }
    }

    private fun deduplicateBillReadings(
        step: Step,
        extra: List<HistoryEntry>,
        kept: HistoryEntry,
        section: Asset,
        zone: ZoneId,
    ) {
        val days = (listOf(kept) + extra).map { CalendarDay.of(it.occurredAt, zone) }.toSet()
        val logs = HouseholdReadings.readings(step, section.pk)
            .filter { CalendarDay.of(it.recordedAt, zone) in days }
        val seen = HashSet<Triple<CalendarDay, Double, MeasurementUnit?>>()
        for (log in logs.sortedBy { it.recordedAt }) {
            val key = Triple(CalendarDay.of(log.recordedAt, zone), log.value, log.measurementUnit)
            if (!seen.add(key)) {
                HouseholdReadings.deleteReading(step, log)
            }
        }
        HeroMetric.sync(step, section.pk)
    }

    private fun deduplicateBillDeadlines(step: Step, section: Asset) {
        val billObligations = step.pointingAt(Tables.obligations, "asset", section.pk)
            .mapNotNull { step.row(Tables.obligations, it) }
            .filter { it.blueprintKey == SubscriptionFields.BILL_BLUEPRINT }
        if (billObligations.size < 2) return
        val grouped = billObligations.groupBy { it.dueDayISO }
        for (sameDay in grouped.values) {
            if (sameDay.size < 2) continue
            val keep = sameDay.maxBy { it.updatedAt }
            for (other in sameDay) {
                if (other.pk != keep.pk) step.delete(other)
            }
        }
    }
}

private fun filled(text: String?): String? = text?.takeIf { it.isNotEmpty() }
