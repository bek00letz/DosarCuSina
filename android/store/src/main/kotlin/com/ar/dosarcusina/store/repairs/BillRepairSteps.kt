package com.ar.dosarcusina.store.repairs

import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.catalog.SubscriptionFields
import com.ar.dosarcusina.core.deadlines.HistoryKind
import com.ar.dosarcusina.core.readings.Reading
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.ObligationStatus
import com.ar.dosarcusina.store.BinderView
import com.ar.dosarcusina.store.Step
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.history.HistoryRecords
import com.ar.dosarcusina.store.history.PaperIdentity
import com.ar.dosarcusina.store.history.isCompletion
import com.ar.dosarcusina.store.obligations.status
import com.ar.dosarcusina.store.readings.HeroMetric
import com.ar.dosarcusina.store.readings.HouseholdReadings
import com.ar.dosarcusina.store.readings.measurementUnit
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Attachment
import com.ar.dosarcusina.store.schema.HistoryEntry
import com.ar.dosarcusina.store.schema.MeasurementLog
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.store.templates.behavior
import com.ar.dosarcusina.store.templates.byKey
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/**
 * A bill's number kept in its note, as the iOS app's `BillNumbersStep`: before version 7, a bill filed from capture
 * kept its invoice number only in its entry's note, written by the app as "Factura nr. EXM 0000001". The number moves
 * to its own place (`HistoryEntry.reference`), where a bill is known by it (`PaperIdentity`), and the note the app
 * wrote goes. The bill's page says the same as before, so it runs without asking. A note the person changed is left
 * alone, and nothing is read again from the bill's papers.
 */
object BillNumbersStep : DataRepairStep {
    override val id = DataRepairStepId.BILL_NUMBERS
    override val group = DataRepairGroup.BILL_NUMBERS
    override val runsByItself = true

    /** What earlier versions wrote before the number, in the source language they wrote it in. */
    const val NOTE_PREFIX = "Factura nr. "

    /** The number an earlier version wrote in a bill's note; null for any other note. */
    fun number(note: String?): String? {
        if (note == null || !note.startsWith(NOTE_PREFIX)) return null
        val number = note.substring(NOTE_PREFIX.length).trim()
        return number.takeIf { it.isNotEmpty() && it.codePoints().noneMatch(::isNewline) }
    }

    override fun runByItself(step: Step, context: DataRepairContext): Int {
        var changed = 0
        for (entry in step.all(Tables.history).filter(::isBillWithoutNumber)) {
            val number = number(entry.note) ?: continue
            step.update(entry.copy(reference = number, note = null))
            changed += 1
        }
        return changed
    }

    private fun isBillWithoutNumber(entry: HistoryEntry): Boolean =
        entry.kindRaw == HistoryKind.PAYMENT.raw && !entry.isCompletion && entry.reference.isNullOrEmpty()

    /** Swift's `Character.isNewline`: U+000A–U+000D, U+0085, U+2028 and U+2029. */
    private fun isNewline(codePoint: Int): Boolean =
        codePoint in LINE_FEED..CARRIAGE_RETURN || codePoint == NEXT_LINE || codePoint == LINE_SEPARATOR ||
            codePoint == PARAGRAPH_SEPARATOR

    private const val LINE_FEED = 0x0A
    private const val CARRIAGE_RETURN = 0x0D
    private const val NEXT_LINE = 0x85
    private const val LINE_SEPARATOR = 0x2028
    private const val PARAGRAPH_SEPARATOR = 0x2029
}

/**
 * The same utility bill logged more than once on a subscription, or whose papers made more than one
 * index or reminder, as the iOS app's `SameBillTwiceStep`: the entry whose paper came last stays, the
 * others join it (their papers too, the older ones archived beside the newest), the papers share one
 * index and one „Factura de plătit”, and only the extra reminders the papers themselves are filed with
 * go: never a paid one, never one another bill's papers are filed with.
 */
object SameBillTwiceStep : DataRepairStep {
    override val id = DataRepairStepId.SAME_BILL_TWICE
    override val group = DataRepairGroup.BILLS_LOGGED_TWICE

    private data class Group(val keep: UUID, val merge: List<UUID>)

    /** What one bill's papers made, and what of it stays once they are joined (iOS `Join`). */
    private class Join(view: BinderView, papers: List<Attachment>, subscription: Asset) {
        /** The meter readings the papers recorded on the subscription, the first filed first. */
        val readings: List<MeasurementLog>

        /**
         * The reading that stays: the first filed that counts in the subscription's series (the person's
         * answer to a lower index decided which one counts), else the first filed.
         */
        val reading: MeasurementLog?

        /** The bill's „Factura de plătit” deadlines the papers are filed with. */
        val deadlines: List<Obligation>

        /**
         * The one that stays: a paid one (paid stays paid), else one another bill's papers are filed with
         * too, else the first made.
         */
        val deadline: Obligation?

        /** The ones that go: the others still running that no other bill's papers are filed with. */
        val extraDeadlines: List<Obligation>

        /** Whether the papers made more than filing the bill once would. */
        val hasLeftovers: Boolean get() = readings.size > 1 || extraDeadlines.isNotEmpty()

        init {
            val byFiling = papers.sortedWith(compareBy<Attachment> { it.createdAt }.thenBy { it.id.toString() })
            val readings = ArrayList<MeasurementLog>()
            val deadlines = ArrayList<Obligation>()
            for (paper in byFiling) {
                paper.measurement?.let { view.row(Tables.readings, it) }
                    ?.takeIf { log -> log.asset == subscription.pk && readings.none { it.id == log.id } }
                    ?.let(readings::add)
                paper.obligation?.let { view.row(Tables.obligations, it) }
                    ?.takeIf { bill ->
                        bill.asset == subscription.pk && bill.blueprintKey == SubscriptionFields.BILL_BLUEPRINT &&
                            deadlines.none { it.id == bill.id }
                    }
                    ?.let(deadlines::add)
            }
            this.readings = readings
            reading = readings.firstOrNull { log ->
                HouseholdReadings.readingSeries(view, subscription.pk, log.measurementUnit).readings
                    .any { it.isSameReading(Reading(log.recordedAt, log.value)) }
            } ?: readings.firstOrNull()
            this.deadlines = deadlines
            val mine = papers.map { it.pk }.toSet()
            fun isShared(bill: Obligation): Boolean =
                view.pointingAt(Tables.attachments, "obligation", bill.pk).any { it !in mine }
            val byMaking = deadlines.sortedWith(compareBy<Obligation> { it.createdAt }.thenBy { it.id.toString() })
            val kept = byMaking.firstOrNull { it.status == ObligationStatus.DONE }
                ?: byMaking.firstOrNull(::isShared)
                ?: byMaking.firstOrNull()
            deadline = kept
            extraDeadlines = byMaking.filter { it.id != kept?.id }
                .filter { it.status != ObligationStatus.DONE && !isShared(it) }
        }
    }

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
        // Only what still holds: the same groups found again now.
        val current = groups(step, context.zone).toSet()
        val entries = step.all(Tables.history).reversed().associateBy { it.id }
        for (group in approved.filter { it in current }) {
            applyGroup(step, group, entries)
        }
    }

    private fun applyGroup(step: Step, group: Group, entries: Map<UUID, HistoryEntry>) {
        val kept = entries[group.keep] ?: return
        val subscription = kept.asset?.let { step.row(Tables.assets, it) } ?: return
        val extra = group.merge.mapNotNull { entries[it] }
        val papers = (listOf(kept) + extra).flatMap { HistoryRecords.papers(step, it) }
        // What the papers made, read before anything moves.
        val join = Join(step, papers, subscription)
        joinReference(step, extra, kept)
        keepPapers(step, papers, kept)
        joinReadings(step, join, papers, subscription)
        joinDeadlines(step, join, papers)
        for (entry in extra) step.row(Tables.history, entry.pk)?.let(step::delete)
    }

    /** One index: the papers share the one that stays, and the others go. */
    private fun joinReadings(step: Step, join: Join, papers: List<Attachment>, subscription: Asset) {
        val reading = join.reading ?: return
        val recorded = join.readings.map { it.pk }.toSet()
        papers.mapNotNull { step.row(Tables.attachments, it.pk) }
            .filter { it.measurement in recorded }
            .forEach { step.update(it.copy(measurement = reading.pk)) }
        join.readings.filter { it.pk != reading.pk }
            .forEach { HouseholdReadings.removeReading(step, it, subscription.pk) }
        HeroMetric.sync(step, subscription.pk)
    }

    /**
     * One „Factura de plătit”: the papers are filed with the one that stays, and the extra ones still
     * running go, with what they hold ([Step.delete]).
     */
    private fun joinDeadlines(step: Step, join: Join, papers: List<Attachment>) {
        val deadline = join.deadline ?: return
        val joined = join.deadlines.map { it.pk }.toSet()
        papers.mapNotNull { step.row(Tables.attachments, it.pk) }
            .filter { it.obligation in joined }
            .forEach { step.update(it.copy(obligation = deadline.pk)) }
        join.extraDeadlines.mapNotNull { step.row(Tables.obligations, it.pk) }.forEach(step::delete)
    }

    /** The bills logged more than once, or whose papers made more than one index or reminder, per subscription. */
    private fun groups(view: BinderView, zone: ZoneId): List<Group> {
        val templates = view.all(Tables.templates).byKey()
        return view.all(Tables.assets)
            .filter { templates[it.templateKey]?.behavior?.role == Role.SUBSCRIPTION }
            .flatMap { groups(view, it, zone) }
    }

    private fun groups(view: BinderView, subscription: Asset, zone: ZoneId): List<Group> {
        val bills = PaperIdentity.bills(view, subscription)
            .sortedWith(compareBy<HistoryEntry> { it.occurredAt }.thenBy { RepairReading.key(it.id) })
        val placed = HashSet<UUID>()
        val groups = ArrayList<Group>()
        for ((index, bill) in bills.withIndex()) {
            if (bill.id in placed) continue
            val identity = PaperIdentity.of(view, bill, zone)
            val same = listOf(bill) + bills.drop(index + 1).filter { other ->
                other.id !in placed && identity.match(PaperIdentity.of(view, other, zone)) != null
            }
            placed += same.map { it.id }
            val papers = same.flatMap { HistoryRecords.papers(view, it) }
            if (same.size >= 2 || Join(view, papers, subscription).hasLeftovers) {
                val keep = same.maxBy { lastPaper(view, it) }
                groups += Group(keep.id, same.map { it.id }.filter { it != keep.id }.sortedBy(RepairReading::key))
            }
        }
        return groups
    }

    /** When the entry's newest paper was filed; an entry without one counts as oldest. */
    private fun lastPaper(view: BinderView, entry: HistoryEntry): Instant =
        HistoryRecords.papers(view, entry).maxOfOrNull { it.createdAt } ?: Instant.MIN

    private fun keepPapers(step: Step, papers: List<Attachment>, kept: HistoryEntry) {
        for (paper in papers) {
            step.row(Tables.attachments, paper.pk)?.let { step.update(it.copy(historyEntry = kept.pk)) }
        }
        val current = papers.mapNotNull { step.row(Tables.attachments, it.pk) }.filter { !it.isArchived }
        val newest = current.maxByOrNull { it.createdAt } ?: return
        for (older in current) {
            if (older.pk != newest.pk) step.update(older.copy(supersededBy = newest.pk, isArchived = true))
        }
    }

    /** The bill's number: the kept entry takes the first extra one's when it has none (iOS copies nothing else). */
    private fun joinReference(step: Step, extra: List<HistoryEntry>, kept: HistoryEntry) {
        val row = step.row(Tables.history, kept.pk) ?: return
        val number = extra.firstNotNullOfOrNull { filled(it.reference) }
        if (row.reference.isNullOrEmpty() && number != null) step.update(row.copy(reference = number))
    }
}

private fun filled(text: String?): String? = text?.takeIf { it.isNotEmpty() }
