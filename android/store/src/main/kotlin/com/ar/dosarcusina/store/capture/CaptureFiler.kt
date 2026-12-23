package com.ar.dosarcusina.store.capture

import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.archive.v3.ObligationBlueprint
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.catalog.Catalog
import com.ar.dosarcusina.catalog.SubscriptionFields
import com.ar.dosarcusina.core.capture.CaptureComponentResolving
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.capture.CaptureLessonLearner
import com.ar.dosarcusina.core.capture.CaptureValue
import com.ar.dosarcusina.core.deadlines.HistoryKind
import com.ar.dosarcusina.core.documents.DocumentTypeCatalog
import com.ar.dosarcusina.core.readiness.TravelData
import com.ar.dosarcusina.core.readings.LowerReadingAnswer
import com.ar.dosarcusina.core.readings.MeasurementKind
import com.ar.dosarcusina.core.readings.ReadingSource
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.MeasurementUnit
import com.ar.dosarcusina.core.values.ObligationStatus
import com.ar.dosarcusina.store.BinderView
import com.ar.dosarcusina.store.Step
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.UndoReceipt
import com.ar.dosarcusina.store.UnitOfWork
import com.ar.dosarcusina.store.documents.AttachmentActions
import com.ar.dosarcusina.store.examples.ExampleOwnership
import com.ar.dosarcusina.store.history.HistoryActions
import com.ar.dosarcusina.store.history.HistoryRecord
import com.ar.dosarcusina.store.history.HistoryWording
import com.ar.dosarcusina.store.history.LineItemDraft
import com.ar.dosarcusina.store.history.VisitRecord
import com.ar.dosarcusina.store.learning.HouseholdValues
import com.ar.dosarcusina.store.learning.IssuerLessons
import com.ar.dosarcusina.store.learning.LessonLocks
import com.ar.dosarcusina.store.locks.BinderLocks
import com.ar.dosarcusina.store.locks.DocumentSections
import com.ar.dosarcusina.store.locks.RecordLock
import com.ar.dosarcusina.store.locks.isLocked
import com.ar.dosarcusina.store.locks.lock
import com.ar.dosarcusina.store.obligations.ObligationActions
import com.ar.dosarcusina.store.providers.ProviderActions
import com.ar.dosarcusina.store.providers.ProviderTrade
import com.ar.dosarcusina.store.readings.HouseholdReadings
import com.ar.dosarcusina.store.readings.PlannedSectionReading
import com.ar.dosarcusina.store.readings.stored
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Attachment
import com.ar.dosarcusina.store.schema.HistoryEntry
import com.ar.dosarcusina.store.schema.MeasurementLog
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.store.schema.Provider
import com.ar.dosarcusina.store.schema.dueDay
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.sections.AssetActions
import com.ar.dosarcusina.store.sections.SectionEditStart
import com.ar.dosarcusina.store.security.SecretSealer
import com.ar.dosarcusina.store.templates.behavior
import com.ar.dosarcusina.store.templates.byKey
import com.ar.dosarcusina.store.view
import java.time.Instant
import java.time.ZoneId

/** Why filing a captured document could not proceed, matching iOS `CaptureFiler.FilingError`. */
sealed class CaptureFilingError(message: String) : Exception(message) {
    /** No destination section or new category could be resolved. */
    class MissingDestination : CaptureFilingError("No destination to file this document into")

    /** Completing a deadline whose cycle was closed meanwhile. */
    class CycleClosed : CaptureFilingError("This deadline cycle was already closed")

    /** Continuing a deadline onto a day that has already passed. */
    class ContinuationDayHasPassed : CaptureFilingError("The next due date must be after today")

    /** The filing writes into a locked section, or moves a document out of one, and it wasn't opened. */
    class Locked : CaptureFilingError("A locked section the filing writes into wasn't opened")
}

/**
 * Atomically files a reviewed capture into the binder (sections, field values, deadlines, history
 * entries, service items, providers, meter/odometer readings and attachments), matching iOS
 * `CaptureFiler`. What the review's paper teaches the phone's reader ([CaptureLessonLearner]) is
 * worked out before the unit opens and kept in it, so "Anulează" takes the lessons back too.
 * Opening a locked section the filing writes into is asked first ([locksToOpen]).
 */
@Suppress("TooManyFunctions", "LongParameterList")
class CaptureFiler(
    private val unit: UnitOfWork,
    private val documents: CaptureDocumentStore,
    private val historyWording: HistoryWording,
    private val sealer: SecretSealer = SecretSealer.NOT_YET,
    private val now: () -> Instant = unit.clock,
    private val zone: () -> ZoneId = DosarCalendar::zone,
    private val catalog: Catalog = Catalog.builtIn,
    private val documentTypes: DocumentTypeCatalog = DocumentTypeCatalog.builtIn,
    private val travelData: TravelData = TravelData.builtIn,
    private val componentResolver: CaptureComponentResolving = CaptureComponentResolving.NONE,
) {
    /** What the person confirms to file: review, deadline completion, or service/medical visit. */
    sealed interface Intent {
        data class FileReview(
            val review: CaptureReview,
            val lowerReading: LowerReadingAnswer? = null,
        ) : Intent

        data class CompleteDeadline(
            val obligation: Obligation,
            val cycle: CalendarDay? = null,
            val review: CaptureReview,
            val lowerReading: LowerReadingAnswer? = null,
        ) : Intent

        data class FileVisit(
            val review: CaptureReview,
            val asset: Asset,
            val visitKind: HistoryKind = HistoryKind.MAINTENANCE,
            val lowerReading: LowerReadingAnswer? = null,
        ) : Intent
    }

    /** Everything persisted by one filing action. */
    data class Outcome(
        val asset: Asset?,
        val attachment: Attachment?,
        val obligation: Obligation?,
        val historyEntry: HistoryEntry?,
        val provider: Provider?,
        val measurement: MeasurementLog?,
        val billLogged: Boolean,
        val receipt: UndoReceipt,
    )

    private val attachments = AttachmentActions(unit, now, catalog)
    private val assets = AssetActions(unit, sealer, now, zone, catalog, documentTypes)
    private val history = HistoryActions(unit, historyWording, now, catalog)
    private val obligations = ObligationActions(unit, now, zone, catalog)
    private val providers = ProviderActions(unit, now)

    fun plan(review: CaptureReview): CaptureFilingPlan =
        CaptureFilingPlan.make(review, unit.view(), catalog, documentTypes, zone(), CalendarDay.of(now(), zone()))

    /**
     * The locks filing [review] goes through now, by the one answer for each ([BinderLocks]): each locked
     * section it writes into that already exists (the section it goes to or one above it, the person a
     * personal document joins, the person whose bonus-malus class the policy brings), and the lock of the
     * kept document it moves when that is locked ([DocumentSections]), [RecordLock.UnknownSection] for
     * one whose section is gone. A new section reveals nothing, so it doesn't count. As iOS
     * `CaptureFiler.openLockedSections`: the screen opens the unlock session first when there is any,
     * and nothing is written when the person doesn't open it. Worked out again as the filing saves, a
     * lock not among those opened then (a category locked meanwhile, a policy that now reaches another
     * person) refuses the save.
     */
    fun locksToOpen(review: CaptureReview, view: BinderView, locks: BinderLocks): Set<RecordLock> {
        val written = buildList {
            when (val destination = review.destination) {
                is CaptureReview.Destination.Section -> add(destination.asset)
                is CaptureReview.Destination.UnderHome -> add(destination.home)
                is CaptureReview.Destination.NewSection -> review.selectedHolder?.let(::add)
                CaptureReview.Destination.AttachOnly -> Unit
            }
            plan(review, view).bonusMalus?.person?.let(::add)
        }
        val sections = written.flatMap { section ->
            generateSequence(view.row(Tables.assets, section.pk) ?: section) { node ->
                node.parent?.let { view.row(Tables.assets, it) }
            }.filter { locks.isLocked(it.templateKey) }.map { RecordLock.Section(it.id) }.toList()
        }
        return (sections + listOfNotNull(keptDocumentLock(review, view, locks))).toSet()
    }

    private fun keptDocumentLock(review: CaptureReview, view: BinderView, locks: BinderLocks): RecordLock? {
        val kept = review.result.document?.let(StoreDocumentRef::fromCore) as? StoreDocumentRef.Kept ?: return null
        val document = view.all(Tables.attachments).firstOrNull { it.id == kept.attachmentId } ?: return null
        val sections = DocumentSections(
            view.all(Tables.assets),
            view.all(Tables.obligations),
            view.all(Tables.history),
            view.all(Tables.items),
            view.all(Tables.readings),
        )
        return locks.lock(document, sections).takeIf { locks.isLocked(document, sections) }
    }

    private fun plan(review: CaptureReview, view: BinderView): CaptureFilingPlan =
        CaptureFilingPlan.make(review, view, catalog, documentTypes, zone(), CalendarDay.of(now(), zone()))

    /** Files [intent] in one atomic undoable transaction. */
    fun file(intent: Intent): Outcome = when (intent) {
        is Intent.FileReview -> fileReview(intent.review, intent.lowerReading)
        is Intent.CompleteDeadline ->
            fileCompletion(intent.obligation, intent.cycle, intent.review, intent.lowerReading)
        is Intent.FileVisit -> fileVisit(intent.review, intent.asset, intent.visitKind, intent.lowerReading)
    }

    /** Files a standalone reviewed document (new section, existing section, bill, contract, policy, receipt, etc.). */
    fun fileReview(
        review: CaptureReview,
        lowerReading: LowerReadingAnswer? = null,
    ): Outcome {
        val view = unit.view()
        val capturedDoc = resolveCapturedDocument(review, view)
        val initialPlan = CaptureFilingPlan.make(
            review, view, catalog, documentTypes, zone(), CalendarDay.of(now(), zone()),
        )
        val existing = review.existingSection?.let { view.row(Tables.assets, it.pk) ?: it }
        if (existing != null) ExampleOwnership.requireReal(view, existing, catalog)

        val plannedMeter = prepareMeterReading(view, initialPlan, lowerReading)
        val plannedOdometer = prepareOdometerReading(view, review, existing, lowerReading)
        // What the paper teaches takes time too: worked out now, before anything is written.
        val lessons = lessons(review, view)
        val locks = LessonLocks.of(view, unit.locks::binder)

        // From here nothing waits: one step, everything or nothing, the lessons included.
        val undoable = unit.performUndoable(now()) { step ->
            val pending = performFileReview(
                step, review, initialPlan, capturedDoc, plannedMeter, plannedOdometer, lowerReading,
            )
            if (lessons != null) {
                IssuerLessons(unit, now).record(step, lessons, pending.asset?.templateKey, locks)
            }
            pending
        }
        releasePendingDocument(review)
        return undoable.value.toOutcome(undoable.receipt)
    }

    @Suppress("LongParameterList")
    private fun performFileReview(
        step: Step,
        review: CaptureReview,
        initialPlan: CaptureFilingPlan,
        capturedDoc: CapturedDocument?,
        plannedMeter: PlannedSectionReading?,
        plannedOdometer: PlannedSectionReading?,
        lowerReading: LowerReadingAnswer?,
    ): PendingOutcome {
        val target = routeDestination(step, review)
        val provider = resolveProvider(step, initialPlan.provider, target)
        val recorded = if (review.kind.profile.isBill && target != null) {
            logAndFinishBill(step, review, initialPlan, target, provider, plannedMeter, lowerReading)
        } else {
            fileNonBill(step, review, initialPlan, target, provider, plannedOdometer, lowerReading)
        }
        if (initialPlan.bonusMalus != null) CaptureFilerHelpers.keepBonusMalus(step, initialPlan.bonusMalus)
        if (review.kind.isPersonalDocument) CaptureFilerHelpers.keepCitizenship(step, review, target, travelData)
        val finalAsset = target?.let { step.row(Tables.assets, it.pk) ?: it }
        val attachment = fileAttachmentIfKept(
            step, review, capturedDoc, finalAsset, recorded.obligation, recorded.entry, recorded.measurement, provider,
        )
        return PendingOutcome(
            asset = finalAsset,
            attachment = attachment,
            obligation = recorded.obligation,
            historyEntry = recorded.entry,
            provider = provider,
            measurement = recorded.measurement,
            billLogged = recorded.logged,
        )
    }

    @Suppress("LongParameterList")
    private fun fileNonBill(
        step: Step,
        review: CaptureReview,
        plan: CaptureFilingPlan,
        target: Asset?,
        provider: Provider?,
        odometerReading: PlannedSectionReading?,
        lowerReading: LowerReadingAnswer?,
    ): RecordedWork {
        if (target != null) {
            // The section's values, its counter reading among them: recorded once, here.
            writeValues(step, target, review, review.deadlineBlueprint(step, catalog), odometerReading, lowerReading)
        }
        val (ob, completion) = if (target != null && plan.deadline != null) {
            CaptureFilerHelpers.applyDeadlinePlan(
                step, obligations, assets, review, plan.deadline, target, provider,
                paperMoment(review), now(), zone(), catalog,
            )
        } else {
            null to null
        }
        // A paper whose date closed its deadline's cycle goes with that record in Istoric (iOS `renew`);
        // it logs no second one.
        val entry = completion ?: if (review.kind.profile.logsHistory && target != null) {
            logNonBillHistory(step, review, target, provider)
        } else {
            null
        }
        return RecordedWork(obligation = ob, entry = entry, measurement = null, logged = false)
    }

    /** Completes an active [obligation] from a captured renewal/receipt/bill, moving it forward if applicable. */
    fun fileCompletion(
        obligation: Obligation,
        cycle: CalendarDay?,
        review: CaptureReview,
        lowerReading: LowerReadingAnswer? = null,
    ): Outcome {
        val view = unit.view()
        val capturedDoc = resolveCapturedDocument(review, view)
        val (currentOb, expectedCycle) = openCycleOrThrow(view, obligation, cycle)
        val newDay = newContinuationDay(review, CalendarDay.of(now(), zone()))
        val asset = currentOb.asset?.let { view.row(Tables.assets, it) }
        if (asset != null) ExampleOwnership.requireReal(view, asset, catalog)

        val initialPlan = CaptureFilingPlan.make(
            review, view, catalog, documentTypes, zone(), CalendarDay.of(now(), zone()),
        )
        val odometer = fieldOdometer(review)
        val lineItems = buildLineItems(review, asset, view)

        val undoable = unit.performUndoable(now()) { step ->
            val target = asset?.let { step.row(Tables.assets, it.pk) ?: it }
            val provider = resolveProvider(step, initialPlan.provider, target)
            if (target != null) {
                writeValues(step, target, review, review.deadlineBlueprint(step, catalog), null, null)
            }
            if (initialPlan.bonusMalus != null) CaptureFilerHelpers.keepBonusMalus(step, initialPlan.bonusMalus)
            val completedEntry = obligations.complete(
                obligation = currentOb,
                on = paperMoment(review),
                cost = review.total,
                metricReading = odometer,
                providers = listOfNotNull(provider),
                lowerReading = lowerReading,
                cycle = expectedCycle,
                continuingOn = newDay,
                items = lineItems,
            ).value
            val updatedOb = step.row(Tables.obligations, currentOb.pk)
            val finalAsset = target?.let { step.row(Tables.assets, it.pk) ?: it }
            val attachment = fileAttachmentIfKept(
                step, review, capturedDoc, finalAsset, updatedOb, completedEntry, null, provider,
            )
            PendingOutcome(finalAsset, attachment, updatedOb, completedEntry, provider, null, false)
        }
        releasePendingDocument(review)
        return undoable.value.toOutcome(undoable.receipt)
    }

    /** Files a service, repair or medical visit with line items, odometer reading and invoice attachment. */
    fun fileVisit(
        review: CaptureReview,
        asset: Asset,
        visitKind: HistoryKind = HistoryKind.MAINTENANCE,
        lowerReading: LowerReadingAnswer? = null,
    ): Outcome {
        val view = unit.view()
        val capturedDoc = resolveCapturedDocument(review, view)
        val section = view.row(Tables.assets, asset.pk) ?: throw CaptureFilingError.MissingDestination()
        ExampleOwnership.requireReal(view, section, catalog)
        val initialPlan = CaptureFilingPlan.make(
            review, view, catalog, documentTypes, zone(), CalendarDay.of(now(), zone()),
        )
        val lineItems = buildLineItems(review, section, view)
        val odometer = fieldOdometer(review)
        val date = paperMoment(review)
        val reading = odometer?.let {
            HouseholdReadings.plan(view, section.pk, it, date, ReadingSource.DOCUMENT, MeasurementUnit.KILOMETRES)
        }
        HouseholdReadings.askAboutReading(view, reading, lowerReading)

        val undoable = unit.performUndoable(now()) { step ->
            val freshAsset = step.row(Tables.assets, section.pk) ?: section
            val provider = resolveProvider(step, initialPlan.provider, freshAsset)
            val visit = VisitRecord(
                kind = visitKind,
                title = review.title.takeIf { it.isNotBlank() },
                occurredAt = date,
                extraItems = lineItems,
                totalCost = review.total,
                odometer = odometer,
                odometerSource = ReadingSource.DOCUMENT,
                provider = provider,
                reference = review.fieldValue(CaptureFieldKeys.INVOICE_NUMBER)?.text,
            )
            val entry = history.recordVisit(freshAsset, visit, lowerReading).value
            val attachment = fileAttachmentIfKept(step, review, capturedDoc, freshAsset, null, entry, null, provider)
            PendingOutcome(freshAsset, attachment, null, entry, provider, null, false)
        }
        releasePendingDocument(review)
        return undoable.value.toOutcome(undoable.receipt)
    }

    /**
     * What filing [review] teaches the phone's own reader, as iOS `CaptureFiler.lessons(taughtBy:household:)`:
     * its saved values, every one the person saw, compared with what the phone read of the same page with
     * the lessons it had, with the words of what the binder keeps that names the household
     * ([HouseholdValues]). Worked out before the filing's unit opens; none without the page read.
     */
    fun lessons(review: CaptureReview, view: BinderView = unit.view()): CaptureLessonLearner.Outcome? {
        if (!review.kind.profile.learnsIssuerLabels) return null
        val source = review.result.source ?: return null
        val book = IssuerLessons(unit, now).book(view)
        return CaptureLessonLearner.lessons(
            source = source.copy(lessons = book),
            saved = CaptureLessonLearner.Saved(
                kind = review.kind,
                values = review.fieldValues,
                household = HouseholdValues.words(view),
            ),
        )
    }

    private fun routeDestination(step: Step, review: CaptureReview): Asset? =
        when (val dest = review.destination) {
            is CaptureReview.Destination.Section ->
                step.row(Tables.assets, dest.asset.pk) ?: throw CaptureFilingError.MissingDestination()
            is CaptureReview.Destination.UnderHome -> {
                val home = step.row(Tables.assets, dest.home.pk) ?: throw CaptureFilingError.MissingDestination()
                createSection(step, dest.templateKey, dest.name, parent = home, lockChoice = review.isSensitive)
            }
            is CaptureReview.Destination.NewSection -> {
                val holder = if (review.kind.isPersonalDocument) resolveOrCreateHolder(step, review) else null
                createSection(step, dest.templateKey, dest.name, parent = holder, lockChoice = review.isSensitive)
            }
            CaptureReview.Destination.AttachOnly -> null
        }

    private fun resolveOrCreateHolder(step: Step, review: CaptureReview): Asset? {
        val selected = review.selectedHolder
        val newName = review.newHolderName?.trim()?.takeIf { it.isNotEmpty() }
        return when {
            selected != null -> step.row(Tables.assets, selected.pk) ?: selected
            newName != null -> {
                val holderTemplate = CaptureFilerHelpers.ensureTemplate(
                    step, BuiltInTemplates.Key.MEMBER, lockChoice = null, now = now(), catalog = catalog,
                )
                assets.create(name = newName, template = holderTemplate, values = FieldValues(), parent = null)
            }
            else -> null
        }
    }

    private fun createSection(
        step: Step,
        templateKey: String,
        name: String,
        parent: Asset?,
        lockChoice: Boolean?,
    ): Asset {
        val template = CaptureFilerHelpers.ensureTemplate(step, templateKey, lockChoice, now(), catalog)
        val finalName = name.trim().ifEmpty { template.name }
        return assets.create(name = finalName, template = template, values = FieldValues(), parent = parent)
    }

    private fun resolveProvider(
        step: Step,
        plan: CaptureFilingPlan.Provider?,
        linkedTo: Asset?,
    ): Provider? = when (plan) {
        null -> null
        is CaptureFilingPlan.Provider.Existing -> {
            val row = step.row(Tables.providers, plan.provider.pk) ?: plan.provider
            if (linkedTo != null) providers.link(row, linkedTo)
            row
        }
        is CaptureFilingPlan.Provider.Create -> providers.findOrCreate(
            name = plan.name,
            taxID = plan.taxID,
            trade = plan.trade ?: ProviderTrade.OTHER,
            phone = plan.phone,
            linkedTo = linkedTo,
        )
    }

    @Suppress("LongParameterList")
    private fun writeValues(
        step: Step,
        asset: Asset,
        review: CaptureReview,
        blueprint: ObligationBlueprint?,
        odometerReading: PlannedSectionReading?,
        lowerReading: LowerReadingAnswer?,
    ) {
        val current = step.row(Tables.assets, asset.pk) ?: asset
        val template = step.all(Tables.templates).byKey()[current.templateKey]
        val (sealed, newName) = CaptureFilerHelpers.mergedAssetValues(
            current = current,
            role = template?.behavior?.role,
            review = review,
            blueprint = blueprint,
            definitions = CaptureMapping.fieldDefinitions(template),
            documentTypes = documentTypes,
            travelData = travelData,
            sealer = sealer,
        )
        if (sealed != current.keptValues.value || newName != current.name) {
            assets.update(
                asset = current,
                name = newName,
                values = sealed,
                notes = current.notes,
                startedFrom = SectionEditStart.of(current),
                readingSource = ReadingSource.DOCUMENT,
                readingDate = paperMoment(review),
                lowerReading = lowerReading,
            )
        } else if (odometerReading != null) {
            HouseholdReadings.recordReading(step, odometerReading, lowerReading, isExample = current.isExample)
        }
    }

    @Suppress("LongParameterList")
    private fun logAndFinishBill(
        step: Step,
        review: CaptureReview,
        plan: CaptureFilingPlan,
        subscription: Asset,
        provider: Provider?,
        plannedMeter: PlannedSectionReading?,
        lowerReading: LowerReadingAnswer?,
    ): RecordedWork {
        val currentSub = step.row(Tables.assets, subscription.pk) ?: subscription
        val isDuplicate = plan.quiet.any { it is CaptureFilingPlan.Quiet.DuplicateBill }
        writeValues(step, currentSub, review, review.deadlineBlueprint(step, catalog), null, null)

        var savedEntry: HistoryEntry? = null
        var savedMeasurement: MeasurementLog? = null
        if (!isDuplicate) {
            savedEntry = history.record(
                asset = currentSub,
                record = HistoryRecord(
                    kind = HistoryKind.PAYMENT,
                    title = review.title,
                    occurredAt = paperMoment(review),
                    totalCost = review.total,
                    reference = review.fieldValue(CaptureFieldKeys.INVOICE_NUMBER)?.text,
                    providers = listOfNotNull(provider),
                ),
            )
            val readingToRecord = plannedMeter
                ?: plan.meter?.reading?.let { PlannedSectionReading(currentSub.pk, it.planned(emptyList(), zone())) }
            if (readingToRecord != null && plan.quiet.none { it is CaptureFilingPlan.Quiet.ReadingAlreadyFiled }) {
                savedMeasurement = HouseholdReadings.recordReading(
                    step, readingToRecord, lowerReading, isExample = currentSub.isExample,
                )
            }
        }
        val updatedSub = step.row(Tables.assets, currentSub.pk) ?: currentSub
        val obligation = finishBill(step, review, plan, updatedSub)
        return RecordedWork(obligation, savedEntry, savedMeasurement, logged = !isDuplicate)
    }

    private fun finishBill(
        step: Step,
        review: CaptureReview,
        plan: CaptureFilingPlan,
        subscription: Asset,
    ): Obligation? {
        val directDebit = (subscription.keptValues.value[SubscriptionFields.DIRECT_DEBIT] as? FieldValue.Toggle)?.value
            ?: review.paysByDirectDebit
        val existingBills = step.pointingAt(Tables.obligations, "asset", subscription.pk)
            .mapNotNull { step.row(Tables.obligations, it) }
            .filter { it.blueprintKey == SubscriptionFields.BILL_BLUEPRINT }

        if (directDebit) {
            CaptureFilerHelpers.pauseDirectDebitBills(
                obligations, existingBills, CalendarDay.of(now(), zone()), zone(),
            )
            return existingBills.firstOrNull()
        }
        val deadlinePlan = plan.deadline ?: return existingBills.firstOrNull {
            ObligationStatus.stored(it.statusRaw) == ObligationStatus.ACTIVE
        }
        val (saved, _) = CaptureFilerHelpers.applyDeadlinePlan(
            step, obligations, assets, review, deadlinePlan, subscription,
            provider = null, paperMoment = paperMoment(review), now = now(), zone = zone(), catalog = catalog,
        )
        val day = when (deadlinePlan) {
            is CaptureFilingPlan.Deadline.Create -> deadlinePlan.due
            is CaptureFilingPlan.Deadline.Renew -> deadlinePlan.newDue
            is CaptureFilingPlan.Deadline.ReplaceDocument -> deadlinePlan.newDue
        }
        // This bill's amount and number on its reminder, once the reminder is this bill's.
        if (saved != null && saved.dueDay == day) {
            obligations.setDetails(saved, review.total, review.fieldValue(CaptureFieldKeys.INVOICE_NUMBER)?.text)
        }
        return saved?.let { step.row(Tables.obligations, it.pk) ?: it }
    }

    private fun logNonBillHistory(
        step: Step,
        review: CaptureReview,
        asset: Asset,
        provider: Provider?,
    ): HistoryEntry {
        val current = step.row(Tables.assets, asset.pk) ?: asset
        val kind = when (review.kind) {
            CaptureDocumentKind.FISCAL_RECEIPT -> HistoryKind.PURCHASE
            CaptureDocumentKind.MEDICAL_RESULT, CaptureDocumentKind.VETERINARY_RECORD -> HistoryKind.VISIT
            else -> HistoryKind.NOTE
        }
        val reference = review.fieldValue(CaptureFieldKeys.INVOICE_NUMBER)?.text
            ?: review.fieldValue(CaptureFieldKeys.DOCUMENT_NUMBER)?.text
        return history.record(
            asset = current,
            record = HistoryRecord(
                kind = kind,
                title = review.title,
                occurredAt = paperMoment(review),
                // The counter is the section's, recorded once with its values (`writeValues`), never
                // a second time as the record's.
                totalCost = review.total,
                reference = reference,
                items = buildLineItems(review, current, step),
                providers = listOfNotNull(provider),
            ),
        )
    }

    private fun openCycleOrThrow(
        view: BinderView,
        obligation: Obligation,
        cycle: CalendarDay?,
    ): Pair<Obligation, CalendarDay?> {
        val currentOb = view.row(Tables.obligations, obligation.pk) ?: throw CaptureFilingError.CycleClosed()
        val expectedCycle = cycle ?: currentOb.dueDay
        val closed = ObligationStatus.stored(currentOb.statusRaw) != ObligationStatus.ACTIVE ||
            (expectedCycle != null && !obligations.isOpen(currentOb, expectedCycle))
        if (closed) throw CaptureFilingError.CycleClosed()
        return currentOb to expectedCycle
    }

    private fun resolveCapturedDocument(review: CaptureReview, view: BinderView): CapturedDocument? {
        if (!review.keepsPhoto) return null
        val ref = review.result.document ?: return null
        return CapturedDocumentFiling.resolve(ref, documents, view)
    }

    @Suppress("LongParameterList")
    private fun fileAttachmentIfKept(
        step: Step,
        review: CaptureReview,
        capturedDoc: CapturedDocument?,
        asset: Asset?,
        obligation: Obligation?,
        historyEntry: HistoryEntry?,
        measurement: MeasurementLog?,
        provider: Provider?,
    ): Attachment? {
        if (!review.keepsPhoto || capturedDoc == null) return null
        return CapturedDocumentFiling.fileCaptured(
            step = step,
            attachments = attachments,
            document = capturedDoc,
            kind = review.kind,
            title = review.title.takeIf { it.isNotBlank() },
            documentDay = review.documentDay,
            validUntil = review.validUntil,
            extractedText = review.result.recognizedText.takeIf { it.isNotBlank() },
            asset = asset,
            obligation = obligation,
            historyEntry = historyEntry,
            measurement = measurement,
            provider = provider,
            now = now(),
        )
    }

    private fun releasePendingDocument(review: CaptureReview) {
        val ref = review.result.document?.let(StoreDocumentRef::fromCore) ?: return
        documents.release(ref)
    }

    private fun prepareMeterReading(
        view: BinderView,
        plan: CaptureFilingPlan,
        lowerReading: LowerReadingAnswer?,
    ): PlannedSectionReading? {
        val meter = plan.meter ?: return null
        val target = meter.subscription ?: return null
        val sub = view.row(Tables.assets, target.pk) ?: target
        val existing = HouseholdReadings.readings(view, sub.pk).map { it.stored }
        val planned = PlannedSectionReading(sub.pk, meter.reading.planned(existing, zone()))
        HouseholdReadings.askAboutReading(view, planned, lowerReading)
        return planned
    }

    private fun prepareOdometerReading(
        view: BinderView,
        review: CaptureReview,
        existing: Asset?,
        lowerReading: LowerReadingAnswer?,
    ): PlannedSectionReading? {
        val asset = existing ?: return null
        val odometer = fieldOdometer(review) ?: return null
        val planned = HouseholdReadings.plan(
            view = view,
            asset = asset.pk,
            value = odometer,
            at = paperMoment(review),
            source = ReadingSource.DOCUMENT,
            unit = MeasurementUnit.KILOMETRES,
            kind = MeasurementKind.ODOMETER,
        )
        HouseholdReadings.askAboutReading(view, planned, lowerReading)
        return planned
    }

    private fun fieldOdometer(review: CaptureReview): Double? =
        when (val v = review.fieldValue(CaptureFieldKeys.ODOMETER)) {
            is CaptureValue.Metric -> v.value.toDouble()
            is CaptureValue.NumberValue -> v.value.toDouble()
            else -> null
        }

    private fun paperMoment(review: CaptureReview): Instant =
        review.documentDay?.noon(zone()) ?: now()

    private fun newContinuationDay(review: CaptureReview, today: CalendarDay): CalendarDay? {
        val day = review.reminderDay ?: return null
        if (!ObligationActions.continues(day, today)) throw CaptureFilingError.ContinuationDayHasPassed()
        return day
    }

    private fun buildLineItems(review: CaptureReview, asset: Asset?, view: BinderView): List<LineItemDraft> {
        val hasTemplate = asset?.let { view.all(Tables.templates).byKey()[it.templateKey] } != null
        return review.lineItems.map { item ->
            val key = item.componentKey ?: if (hasTemplate) componentResolver.componentKey(item.description) else null
            LineItemDraft(name = item.description, componentKey = key, cost = item.amount)
        }
    }

    private data class RecordedWork(
        val obligation: Obligation?,
        val entry: HistoryEntry?,
        val measurement: MeasurementLog?,
        val logged: Boolean,
    )

    private data class PendingOutcome(
        val asset: Asset?,
        val attachment: Attachment?,
        val obligation: Obligation?,
        val historyEntry: HistoryEntry?,
        val provider: Provider?,
        val measurement: MeasurementLog?,
        val billLogged: Boolean,
    ) {
        fun toOutcome(receipt: UndoReceipt) = Outcome(
            asset = asset,
            attachment = attachment,
            obligation = obligation,
            historyEntry = historyEntry,
            provider = provider,
            measurement = measurement,
            billLogged = billLogged,
            receipt = receipt,
        )
    }
}
