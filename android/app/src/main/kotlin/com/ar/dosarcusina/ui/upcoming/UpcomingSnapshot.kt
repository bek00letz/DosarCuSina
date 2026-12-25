package com.ar.dosarcusina.ui.upcoming

import com.ar.dosarcusina.app.phone.PhonePreferences
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.catalog.SubscriptionFields
import com.ar.dosarcusina.core.attention.AttentionDigest
import com.ar.dosarcusina.core.attention.AttentionEntry
import com.ar.dosarcusina.core.attention.AttentionLaterSummary
import com.ar.dosarcusina.core.attention.AttentionModel
import com.ar.dosarcusina.core.attention.CalmNote
import com.ar.dosarcusina.core.attention.calmNotes
import com.ar.dosarcusina.core.attention.suggestionNote
import com.ar.dosarcusina.core.deadlines.HistoryKind
import com.ar.dosarcusina.core.reminders.ReminderClock
import com.ar.dosarcusina.core.subscriptions.BillRecord
import com.ar.dosarcusina.core.subscriptions.BillWatch
import com.ar.dosarcusina.core.subscriptions.BillingCycle
import com.ar.dosarcusina.core.subscriptions.MissingBills
import com.ar.dosarcusina.core.urgency.DeadlineSnapshot
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.core.values.ObligationKind
import com.ar.dosarcusina.core.values.ObligationStatus
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.DueWording
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.core.wording.formattedCompact
import com.ar.dosarcusina.store.BinderView
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.history.HistoryRecords
import com.ar.dosarcusina.store.locks.BinderLocks
import com.ar.dosarcusina.store.locks.RecordLock
import com.ar.dosarcusina.store.locks.isLocked
import com.ar.dosarcusina.store.locks.lock
import com.ar.dosarcusina.store.obligations.DeadlineCategory
import com.ar.dosarcusina.store.obligations.cycleReminders
import com.ar.dosarcusina.store.obligations.dueDay
import com.ar.dosarcusina.store.obligations.kind
import com.ar.dosarcusina.store.obligations.status
import com.ar.dosarcusina.store.repairs.DataRepairCenter
import com.ar.dosarcusina.store.repairs.DataRepairStepId
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.schema.snoozedUntil
import com.ar.dosarcusina.store.templates.keys
import com.ar.dosarcusina.ui.codes.RecoveryWording
import com.ar.dosarcusina.ui.locks.LockedWording
import java.time.ZoneId
import java.util.UUID
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

internal enum class UpcomingListKind { LATER, HIDDEN }

/** A sheet of a deadline's page other than „Am rezolvat”, which opens with its cycle ([CompletionRequest]). */
internal enum class ObligationModal { EDIT, SNOOZE, RESCHEDULE }

internal fun pauseStatusMessage(paused: Boolean, title: String): String =
    Word.app(if (paused) "Am readus %@ în Urmează." else "Pe pauză · %@", Word.text(title)).written()

/**
 * UI metadata for one deadline row in Urmează, pairing the pure [DeadlineSnapshot] with the
 * underlying [Obligation], [Asset], template lock key, and completion shape details needed for
 * quick actions without touching the store again during composition.
 */
data class UpcomingRowMeta(
    val snapshot: DeadlineSnapshot,
    val obligation: Obligation,
    val asset: Asset?,
    val templateKey: String?,
    val kind: ObligationKind,
    val closesInTheApp: Boolean,
    val isOneTap: Boolean = false,
) {
    /** Whether the row must stay masked while the lock session isn't unlocked. */
    fun isMasked(isUnlocked: Boolean): Boolean =
        snapshot.isSensitive && !isUnlocked

    /** Display title respecting category lock and [isUnlocked]. */
    fun displayTitle(isUnlocked: Boolean): String =
        UpcomingWording.maskedTitle(isMasked(isUnlocked), obligation.title)

    /** Where it belongs, as its row says it ([LockedWording.place]), respecting its lock and [isUnlocked]. */
    fun displaySectionName(isUnlocked: Boolean): String =
        LockedWording.place(asset?.name, snapshot.sectionIsGone, isLocked = isMasked(isUnlocked))

    /** Due or travel line shown beneath the row title; hidden while locked. */
    fun displaySubtitle(isUnlocked: Boolean, today: CalendarDay): String? =
        if (isMasked(isUnlocked)) null
        else DueWording.line(kind, snapshot.dueDay, today, snapshot.duePrecision)
}

/**
 * Complete snapshot of Urmează derived once per binder/repair/clock snapshot.
 */
data class UpcomingState(
    val digest: AttentionDigest,
    val rowsById: Map<UUID, UpcomingRowMeta>,
    val pausedEntries: List<AttentionEntry>,
    val snoozedEntries: List<AttentionEntry>,
    val laterEntries: List<AttentionEntry>,
    val calmNotes: List<CalmNote>,
    val sectionNames: Map<UUID, String>,
    val lockedCategoriesCount: Int,
    val totalNotArchived: Int,
) {
    /** Total hidden (snoozed + paused) items for „Amânate”. */
    val hiddenEntries: List<AttentionEntry> get() = snoozedEntries + pausedEntries
}

/**
 * Builds [UpcomingState] from [BinderView], [BinderLocks], and [DataRepairCenter.State].
 */
object UpcomingSnapshotBuilder {
    private const val PREF_NOTIFICATIONS_MINUTE = "notifications.reminderMinuteOfDay"
    private const val PREF_GENERAL_MINUTE = "preferences.reminderMinuteOfDay"

    /** Reads the general reminder time in minutes since midnight, falling back to 09:00. */
    fun usualReminderMinute(preferences: PhonePreferences): Int {
        val raw = (preferences[PREF_NOTIFICATIONS_MINUTE] as? JsonPrimitive)?.intOrNull
            ?: (preferences[PREF_GENERAL_MINUTE] as? JsonPrimitive)?.intOrNull
        return raw?.let(ReminderClock::clamped) ?: ReminderClock.DEFAULT_MINUTE_OF_DAY
    }

    /**
     * Produces the complete Urmează state for [today] in [zone]; [recoveryCodeToNote]: the codes' recovery
     * code waits to be noted, a calm note.
     */
    fun build(
        view: BinderView,
        locks: BinderLocks,
        repairs: DataRepairCenter.State,
        today: CalendarDay = DosarCalendar.today(),
        zone: ZoneId = DosarCalendar.zone(),
        recoveryCodeToNote: Boolean = false,
    ): UpcomingState {
        val templates = view.all(Tables.templates)
        val assetsByPk = view.all(Tables.assets).associateBy { it.pk }
        val sectionNames = view.all(Tables.assets).associate { it.id to it.name }
        val obligations = view.all(Tables.obligations)
            .filter { it.status != ObligationStatus.ARCHIVED }
        val metas = obligations.map { metaOf(view, it, assetsByPk, locks, zone) }
        val rowsById = metas.associateBy { it.obligation.id }
        val snapshots = metas.map { it.snapshot }
        val householdName = Word.app("Pentru toată casa").written()
        val digest = AttentionModel.digest(snapshots, today, householdName)
        val calmNotes = buildCalmNotes(view, templates, locks, repairs, today, zone, recoveryCodeToNote)
        val paused = metas.filter { it.obligation.status == ObligationStatus.PAUSED }
            .map { AttentionModel.entry(it.snapshot, today) }
        val snoozed = metas.filter {
            it.obligation.status == ObligationStatus.ACTIVE && it.snapshot.isSnoozed(today)
        }.map { AttentionModel.entry(it.snapshot, today) }
        val shownIds = (digest.now + digest.soon.flatMap { it.entries }).map { it.id }.toSet()
        val later = metas.filter {
            it.obligation.status == ObligationStatus.ACTIVE &&
                !it.snapshot.isSnoozed(today) &&
                it.obligation.id !in shownIds
        }.map { AttentionModel.entry(it.snapshot, today) }.sortedBy { it.deadline.dueDay }
        return UpcomingState(
            digest = digest,
            rowsById = rowsById,
            pausedEntries = paused,
            snoozedEntries = snoozed,
            laterEntries = later,
            calmNotes = calmNotes,
            sectionNames = sectionNames,
            lockedCategoriesCount = locks.lockedKeys.size,
            totalNotArchived = metas.size,
        )
    }

    private fun metaOf(
        view: BinderView,
        obligation: Obligation,
        assetsByPk: Map<Long, Asset>,
        locks: BinderLocks,
        zone: ZoneId,
    ): UpcomingRowMeta {
        val asset = obligation.asset?.let { assetsByPk[it] }
        val templateKey = asset?.templateKey
        val shape = DeadlineCategory.completionKind(view, obligation).shape
        val estimatedCost = obligation.estimatedCostAmount?.let { amount ->
            Money(amount, obligation.estimatedCostCurrency ?: Money.DEFAULT_CURRENCY)
        }
        val snapshot = DeadlineSnapshot(
            id = obligation.id,
            status = obligation.status,
            dueDay = obligation.dueDay(zone),
            snoozedUntil = obligation.snoozedUntil,
            reminders = obligation.cycleReminders(zone, DeadlineCategory.duePrecision(view, obligation)),
            reminderMinuteOfDay = obligation.reminderMinuteOfDay,
            isSensitive = locks.isLocked(obligation, asset),
            isExample = obligation.isExample,
            cycleKnownSince = obligation.cycleKnownAt,
            closesInTheApp = !shape.closesOutsideTheApp,
            title = obligation.title,
            estimatedCost = estimatedCost,
            sectionId = asset?.id,
            sectionName = asset?.name,
            sectionIsGone = obligation.lock(asset) == RecordLock.UnknownSection,
        )
        return UpcomingRowMeta(
            snapshot = snapshot,
            obligation = obligation,
            asset = asset,
            templateKey = templateKey,
            kind = obligation.kind,
            closesInTheApp = !shape.closesOutsideTheApp,
            isOneTap = shape.isOneTap,
        )
    }

    private fun buildCalmNotes(
        view: BinderView,
        templates: List<CategoryTemplate>,
        locks: BinderLocks,
        repairs: DataRepairCenter.State,
        today: CalendarDay,
        zone: ZoneId,
        recoveryCodeToNote: Boolean,
    ): List<CalmNote> {
        val subKeys = templates.keys(Role.SUBSCRIPTION)
        val watches = view.all(Tables.assets)
            .filter { it.templateKey in subKeys }
            .map { asset -> billWatchOf(view, asset, locks, zone) }
        val missingBills = MissingBills.find(watches, today)
        val topics = repairs.suggestions.map { topicTitle(it.step) }.distinct()
        val suggestionNote = AttentionModel.suggestionNote(repairs.suggestions.size, topics)
        return AttentionModel.calmNotes(missingBills, suggestionNote, recoveryCodeToNote)
    }

    private fun billWatchOf(
        view: BinderView,
        asset: Asset,
        locks: BinderLocks,
        zone: ZoneId,
    ): BillWatch {
        val values = asset.keptValues.value
        val service = values[SubscriptionFields.SERVICE]?.textValue
        val cycle = BillingCycle.interval(values[SubscriptionFields.CYCLE]?.textValue)
        val bills = HistoryRecords.of(view, asset)
            .filter { it.kindRaw == HistoryKind.PAYMENT.raw && it.obligation == null }
            .map { entry ->
                val amount = entry.totalCostAmount?.let {
                    Money(it, entry.totalCostCurrency ?: Money.DEFAULT_CURRENCY)
                }
                BillRecord(CalendarDay.of(entry.occurredAt, zone), amount)
            }
        return BillWatch(
            id = asset.id,
            service = service,
            cycle = cycle,
            bills = bills,
            isSensitive = locks.isLocked(asset.templateKey),
            isExample = asset.isExample,
        )
    }

    private fun topicTitle(step: DataRepairStepId): String = when (step) {
        DataRepairStepId.SECTIONS_INTO_THEIR_HOME -> Word.app("Ce ține de altă secțiune").written()
        else -> Word.app("Sugestii").written()
    }
}

/**
 * Plain Romanian wording helpers for Urmează rows, calm notes, masking and counts.
 */
object UpcomingWording {
    /** Masks a locked deadline's title until [unlocked] is false/true. */
    fun maskedTitle(isMasked: Boolean, title: String): String =
        if (isMasked) Word.app("Termen protejat").written() else title

    /** Title of a [CalmNote] inside „Din timp”. */
    fun calmTitle(note: CalmNote, sectionNames: Map<UUID, String>, isUnlocked: Boolean = false): String = when (note) {
        is CalmNote.MissingBill -> missingBillTitle(note, sectionNames[note.sectionId].orEmpty(), isUnlocked)
        is CalmNote.Suggestions -> Word.app("%lld sugestii pentru dosar", Word.count(note.count)).written()
        CalmNote.RecoveryCode -> RecoveryWording.upcomingNote
    }

    /** Subtitle of a [CalmNote] inside „Din timp”. */
    fun calmSubtitle(note: CalmNote): String? = when (note) {
        is CalmNote.MissingBill ->
            Word.app("De plătit până pe %@.", Word.text(DosarFormat.longDay(note.expectedDay))).written()
        is CalmNote.Suggestions ->
            Word.app("Deschide sugestiile. Alegi tu ce se schimbă.").written()
        CalmNote.RecoveryCode -> null
    }

    /** Header summary for „Mai târziu”. */
    fun laterTitle(count: Int): String =
        Word.app("%lld termene mai departe", Word.count(count)).written()

    /** Subtitle for „Mai târziu” showing the next day and/or estimated totals. */
    fun laterSubtitle(later: AttentionLaterSummary): String? {
        val nextDayText = later.nextDay?.let {
            Word.app("Următorul termen: %@.", Word.text(DosarFormat.dayMonth(it, later.nextPrecision))).written()
        }
        val costsText = later.estimatedCost.byCurrency
            .filterValues { it.signum() > 0 }
            .entries
            .joinToString(", ") { (currency, amount) -> Money(amount, currency).formattedCompact() }
            .ifEmpty { null }
        return listOfNotNull(nextDayText, costsText).joinToString(" · ").ifEmpty { null }
    }

    /** Summary label for hidden (paused or snoozed) entries. */
    fun hiddenCountTitle(count: Int): String =
        Word.app("%lld amânate sau pe pauză", Word.count(count)).written()

    /** Summary label for locked categories when any category is locked. */
    fun lockedCategoriesSummary(count: Int): String =
        Word.app("%lld categorii ascunse", Word.count(count)).written()

    /** Overflow caption when „Acum” capped and spilled into „Curând”. */
    fun overflowHint(count: Int): String =
        Word.app("Încă %lld sunt mai jos, la Curând.", Word.count(count)).written()

    private fun missingBillTitle(
        note: CalmNote.MissingBill,
        sectionName: String,
        isUnlocked: Boolean,
    ): String = when {
        (note.isLocked && !isUnlocked) || sectionName.isBlank() -> Word.app("O factură n-a venit încă").written()
        note.isWeekly -> Word.app("Factura de la %@ n-a venit săptămâna asta", Word.text(sectionName)).written()
        note.monthsApart > 0 -> Word.app(
            "Factura de la %@ n-a venit, o dată la %lld luni",
            Word.text(sectionName),
            Word.count(note.monthsApart),
        ).written()
        else -> Word.app("O factură n-a venit încă").written()
    }
}
