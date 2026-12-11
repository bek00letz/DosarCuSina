package com.ar.dosarcusina.store.capture

import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.ObligationBlueprint
import com.ar.dosarcusina.catalog.BuiltInBlueprints
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.catalog.BlueprintRules
import com.ar.dosarcusina.catalog.Catalog
import com.ar.dosarcusina.catalog.isFieldDriven
import com.ar.dosarcusina.catalog.isWorthScheduling
import com.ar.dosarcusina.catalog.SubscriptionFields
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.capture.CaptureValue
import com.ar.dosarcusina.core.documents.DocumentTypeCatalog
import com.ar.dosarcusina.core.readiness.TravelData
import com.ar.dosarcusina.core.readings.ReadingBasis
import com.ar.dosarcusina.core.subscriptions.SubscriptionMeter
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.MeasurementUnit
import com.ar.dosarcusina.core.values.ObligationStatus
import com.ar.dosarcusina.core.values.ProviderTaxID
import com.ar.dosarcusina.core.values.RomanianText
import com.ar.dosarcusina.store.BinderView
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.history.PaperIdentity
import com.ar.dosarcusina.store.providers.ProviderTrade
import com.ar.dosarcusina.store.readings.stored
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.HistoryEntry
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.store.schema.dueDay
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.sections.BonusMalusClass
import com.ar.dosarcusina.store.sections.Policyholders
import java.time.ZoneId

/**
 * Computes what filing a [CaptureReview] will create, update or warn about before touching the binder,
 * matching iOS `CaptureFilingPlan`.
 */
data class CaptureFilingPlan(
    val deadline: Deadline?,
    val provider: Provider?,
    val bonusMalus: BonusMalus?,
    val meter: Meter?,
    val quiet: List<Quiet>,
) {
    sealed interface Deadline {
        /**
         * The section's deadline from this blueprint goes on to [newDue]: its cycle closes and the next
         * is [newDue] when it repeats, else it moves there (`CaptureFiler.renew`). A paused bill
         * reminder is taken up again first.
         */
        data class Renew(val obligation: Obligation, val currentDue: CalendarDay, val newDue: CalendarDay) : Deadline

        /** A new deadline from [blueprint], on [due]. */
        data class Create(val blueprint: ObligationBlueprint, val due: CalendarDay) : Deadline
        data class ReplaceDocument(
            val existingAsset: Asset,
            val blueprint: ObligationBlueprint?,
            val newDue: CalendarDay?,
        ) : Deadline
    }

    sealed interface Provider {
        data class Existing(val provider: com.ar.dosarcusina.store.schema.Provider) : Provider
        data class Create(
            val name: String,
            val taxID: String?,
            val phone: String?,
            val trade: ProviderTrade?,
        ) : Provider
    }

    data class BonusMalus(val person: Asset, val fromKey: String?, val toKey: String)

    data class Meter(val subscription: Asset?, val reading: SubscriptionMeter.Reading)

    /** What saving leaves alone, and why, so the review can say so plainly (iOS `CaptureFilingPlan.Quiet`). */
    sealed interface Quiet {
        /** The same bill is already in the binder: it is not logged again. */
        data class DuplicateBill(val existingEntry: HistoryEntry) : Quiet

        /** The same bill's index is already kept. */
        data class ReadingAlreadyFiled(val value: Double, val unit: MeasurementUnit?) : Quiet

        /** The document's date has no place yet: the person hasn't picked where it goes. */
        data object NeedsPlace : Quiet

        /** A bill whose reminder the person turned off. */
        data object NotWanted : Quiet

        /** The bank pays the subscription by direct debit. */
        data object PaidByDirectDebit : Quiet

        /** The day has passed, and a deadline that passed isn't worth a reminder. */
        data object DayPassed : Quiet

        /** The category it goes to keeps no such deadline. */
        data object NoSuchDeadline : Quiet

        /** The section already has this deadline on a later day; an older document never moves it back. */
        data class AlreadyLater(val day: CalendarDay) : Quiet

        /**
         * The bill is already in the binder and its reminder has been dealt with (paid, or taken away):
         * another photo of it never makes a second one.
         */
        data object BillFiledBefore : Quiet
    }

    val touchesReminders: Boolean
        get() = deadline != null

    @Suppress("TooManyFunctions")
    companion object {
        @Suppress("LongParameterList")
        fun make(
            review: CaptureReview,
            view: BinderView,
            catalog: Catalog = Catalog.builtIn,
            documentTypes: DocumentTypeCatalog = DocumentTypeCatalog.builtIn,
            zone: ZoneId = DosarCalendar.zone(),
            today: CalendarDay = CalendarDay.of(java.time.Instant.now(), zone),
        ): CaptureFilingPlan {
            val quiet = mutableListOf<Quiet>()
            val section = review.existingSection
            val provider = planProvider(review.provider, view)
            val meter = planMeter(review, section, view, zone, today, quiet)
            val filedBill = if (review.kind.profile.isBill && section != null) {
                filedBill(review, section, view, zone, today)
            } else {
                null
            }
            filedBill?.let { quiet += Quiet.DuplicateBill(it) }
            val deadline = planDeadline(review, section, view, catalog, documentTypes, zone, today, filedBill, quiet)
            val bonusMalus = planBonusMalus(review, view)
            return CaptureFilingPlan(
                deadline = deadline,
                provider = provider,
                bonusMalus = bonusMalus,
                meter = meter,
                quiet = quiet,
            )
        }

        fun filedBill(
            review: CaptureReview,
            subscription: Asset,
            view: BinderView,
            zone: ZoneId = DosarCalendar.zone(),
            today: CalendarDay = CalendarDay.of(java.time.Instant.now(), zone),
        ): HistoryEntry? {
            // The person said it is another bill: nothing filed before is this one.
            if (!review.kind.profile.isBill || review.isAnotherBill) return null
            val number = review.fieldValue(CaptureFieldKeys.INVOICE_NUMBER)?.text
            val day = review.documentDay ?: today
            val identity = PaperIdentity.bill(number = number, day = day, total = review.total)
            val bills = PaperIdentity.bills(view, subscription)
            return identity.filed(bills) { entry -> PaperIdentity.of(view, entry, zone) }?.first
        }

        fun readingFiledBefore(
            subscription: Asset,
            reading: SubscriptionMeter.Reading,
            view: BinderView,
            zone: ZoneId = DosarCalendar.zone(),
        ): Boolean {
            val logs = view.pointingAt(Tables.readings, "asset", subscription.pk)
                .mapNotNull { view.row(Tables.readings, it) }
            return logs.any { log -> reading.isRecorded(log.stored, zone) }
        }

        private fun planProvider(info: CaptureReview.ProviderInfo?, view: BinderView): Provider? {
            info ?: return null
            val existing = view.all(Tables.providers)
            val normalizedTax = info.taxID?.let(ProviderTaxID::normalized)
            val byTax = normalizedTax?.let { tax ->
                existing.firstOrNull { it.taxID?.let(ProviderTaxID::normalized) == tax }
            }
            val foldedName = RomanianText.compact(info.name)
            val matched = byTax ?: existing.firstOrNull { RomanianText.compact(it.name) == foldedName }
            val trade = info.trade?.let { raw -> ProviderTrade.entries.firstOrNull { it.raw == raw } }
            return matched?.let(Provider::Existing) ?: Provider.Create(info.name, info.taxID, info.phone, trade)
        }

        @Suppress("LongParameterList")
        private fun planMeter(
            review: CaptureReview,
            section: Asset?,
            view: BinderView,
            zone: ZoneId,
            today: CalendarDay,
            quiet: MutableList<Quiet>,
        ): Meter? {
            if (!review.kind.profile.isBill) return null
            val serviceKey = review.fieldValue(CaptureFieldKeys.SERVICE_KIND)?.text
                ?: (section?.keptValues?.value?.get(SubscriptionFields.SERVICE) as? FieldValue.Text)?.value
            val indexField = review.fieldValue(CaptureFieldKeys.METER_INDEX)
            val indexDecimal = when (indexField) {
                is CaptureValue.Metric -> indexField.value
                is CaptureValue.NumberValue -> indexField.value
                else -> return null
            }
            val basisText = review.fieldValue(CaptureFieldKeys.METER_READING)?.text
            val basisRaw = when (basisText?.let(RomanianText::fold)) {
                "estimat", "estimata", "estimated" -> ReadingBasis.ESTIMATED.raw
                "citit", "citita", "read" -> ReadingBasis.READ.raw
                else -> basisText?.trim()?.takeIf { it.isNotEmpty() }
            }
            val planned = SubscriptionMeter.reading(
                index = indexDecimal,
                basis = basisRaw,
                service = serviceKey,
                day = review.documentDay ?: today,
            ) ?: return null
            if (section != null && readingFiledBefore(section, planned, view, zone)) {
                quiet += Quiet.ReadingAlreadyFiled(planned.value, planned.unit)
            }
            return Meter(section, planned)
        }

        /**
         * The one rule for the deadline a document's date makes or moves, as iOS
         * `CaptureFilingPlan.make`: nothing without a day; nothing (and why, [Quiet]) without a place,
         * a deadline the category keeps, a wanted bill reminder, or a day worth a reminder; the
         * section's own deadline renewed ([Deadline.Renew]), never moved back by an older paper unless
         * its day follows a field; a bill already filed here never asks to be paid twice.
         */
        @Suppress("LongParameterList", "ReturnCount", "CyclomaticComplexMethod")
        private fun planDeadline(
            review: CaptureReview,
            section: Asset?,
            view: BinderView,
            catalog: Catalog,
            documentTypes: DocumentTypeCatalog,
            zone: ZoneId,
            today: CalendarDay,
            filedBill: HistoryEntry?,
            quiet: MutableList<Quiet>,
        ): Deadline? {
            val profile = review.kind.profile
            val day = review.reminderDay ?: return null
            val templateKey = filedTemplateKey(review)
            if (templateKey == null) {
                quiet += Quiet.NeedsPlace
                return null
            }
            val blueprint = blueprint(review, view, catalog)
            if (blueprint == null) {
                quiet += Quiet.NoSuchDeadline
                return null
            }
            if (profile.isBill) {
                if (!review.rememberBillDeadline) {
                    quiet += Quiet.NotWanted
                    return null
                }
                if (review.paysByDirectDebit) {
                    quiet += Quiet.PaidByDirectDebit
                    return null
                }
            }
            // The section's values as saving leaves them: what it has, with what was read on top.
            val values = CaptureFilerHelpers.valuesAfterFiling(
                review, section, templateKey, view, blueprint, documentTypes, TravelData.builtIn,
            )
            if (!BlueprintRules.applies(blueprint, values)) {
                quiet += Quiet.NoSuchDeadline
                return null
            }
            val existing = section?.let { existingDeadline(view, blueprint.key, it, takesUpPaused = profile.isBill) }
            if (existing != null) {
                val due = existing.dueDay ?: CalendarDay.of(existing.createdAt, zone)
                // A deadline that follows a field takes the document's own date; any other never
                // moves back for an older document.
                if (!blueprint.isFieldDriven && day < due) {
                    quiet += Quiet.AlreadyLater(due)
                    return null
                }
                return Deadline.Renew(existing, due, day)
            }
            // A bill already logged here whose reminder is no longer running (paid, or taken away):
            // another photo of it never asks to be paid a second time.
            val billIsHere = section != null && filedBill?.asset == section.pk
            if (profile.isBill && billIsHere) {
                quiet += Quiet.BillFiledBefore
                return null
            }
            if (!blueprint.isWorthScheduling(day, today, values)) {
                quiet += Quiet.DayPassed
                return null
            }
            if (review.kind.isPersonalDocument && section == null) {
                findReplaceableDocument(review, view, documentTypes)?.let { replaceable ->
                    return Deadline.ReplaceDocument(replaceable, blueprint, day)
                }
            }
            return Deadline.Create(blueprint, day)
        }

        /** The deadline the document is about, in the category it lands in. */
        private fun blueprint(review: CaptureReview, view: BinderView, catalog: Catalog): ObligationBlueprint? =
            review.deadlineBlueprint(view, catalog) ?: when {
                review.kind.profile.isBill -> catalog.definition(BuiltInTemplates.Key.SUBSCRIPTION)
                    ?.blueprints
                    ?.firstOrNull { it.key == SubscriptionFields.BILL_BLUEPRINT }
                review.kind.isPersonalDocument -> catalog.definition(BuiltInTemplates.Key.DOCUMENTS)
                    ?.blueprints
                    ?.firstOrNull { it.key == BuiltInBlueprints.DOCUMENT_RENEW }
                else -> null
            }

        /** The category the document's values land in; null when it is only kept. */
        fun filedTemplateKey(review: CaptureReview): String? = when (val destination = review.destination) {
            is CaptureReview.Destination.Section -> destination.asset.templateKey
            is CaptureReview.Destination.NewSection -> destination.templateKey
            is CaptureReview.Destination.UnderHome -> destination.templateKey
            CaptureReview.Destination.AttachOnly -> null
        }

        /**
         * The section's deadline from [blueprintKey] that a document moves: the running one, or, for a
         * bill ([takesUpPaused]), the one paused while the bank paid by direct debit, which a bill asking
         * to be reminded takes up again instead of making a second. As iOS `existingDeadline(takesUpPaused:)`.
         */
        fun existingDeadline(
            view: BinderView,
            blueprintKey: String,
            section: Asset,
            takesUpPaused: Boolean,
        ): Obligation? {
            val mine = view.pointingAt(Tables.obligations, "asset", section.pk)
                .mapNotNull { view.row(Tables.obligations, it) }
                .filter { it.blueprintKey == blueprintKey }
            val paused = mine.filter {
                takesUpPaused && ObligationStatus.stored(it.statusRaw) == ObligationStatus.PAUSED
            }
            return mine.firstOrNull { ObligationStatus.stored(it.statusRaw) == ObligationStatus.ACTIVE }
                ?: paused.maxByOrNull { it.dueDay ?: CalendarDay.of(it.createdAt, DosarCalendar.zone()) }
        }

        private fun findReplaceableDocument(
            review: CaptureReview,
            view: BinderView,
            documentTypes: DocumentTypeCatalog,
        ): Asset? {
            val holder = review.selectedHolder ?: return null
            val docType = review.kind.profile.documentType ?: return null
            return view.pointingAt(Tables.assets, "parent", holder.pk)
                .mapNotNull { view.row(Tables.assets, it) }
                .firstOrNull { sibling ->
                    val siblingType = (sibling.keptValues.value[documentTypes.typeField] as? FieldValue.Text)?.value
                    siblingType == docType &&
                        existingDeadline(view, BuiltInBlueprints.DOCUMENT_RENEW, sibling, takesUpPaused = false) != null
                }
        }

        private fun planBonusMalus(review: CaptureReview, view: BinderView): BonusMalus? {
            val rawClass = review.fieldValue(CaptureFieldKeys.BONUS_MALUS_CLASS)?.text ?: return null
            val targetKey = BonusMalusClass.key(rawClass) ?: return null
            val holderName = review.fieldValue(CaptureFieldKeys.POLICYHOLDER)?.text
            val personalNumber = review.fieldValue(CaptureFieldKeys.POLICYHOLDER_PERSONAL_NUMBER)?.text
            val person = Policyholders.person(holderName, personalNumber, Policyholders.people(view))
                ?: return null
            return if (person.bonusMalus == targetKey) {
                null
            } else {
                BonusMalus(person.asset, person.bonusMalus, targetKey)
            }
        }

    }
}
