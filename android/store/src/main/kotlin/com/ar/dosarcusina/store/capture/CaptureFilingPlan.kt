package com.ar.dosarcusina.store.capture

import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.ObligationBlueprint
import com.ar.dosarcusina.catalog.BuiltInBlueprints
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.catalog.Catalog
import com.ar.dosarcusina.catalog.SubscriptionFields
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.capture.CaptureValue
import com.ar.dosarcusina.core.documents.DocumentTypeCatalog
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
        data class Update(val obligation: Obligation, val currentDue: CalendarDay, val newDue: CalendarDay) : Deadline
        data class AskContinuation(
            val obligation: Obligation,
            val currentDue: CalendarDay,
            val newDue: CalendarDay,
        ) : Deadline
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

    sealed interface Quiet {
        data class DuplicateBill(val existingEntry: HistoryEntry) : Quiet
        data class ReadingAlreadyFiled(val value: Double, val unit: MeasurementUnit?) : Quiet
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
            if (review.kind.profile.isBill && section != null) {
                filedBill(review, section, view, zone, today)?.let { quiet += Quiet.DuplicateBill(it) }
            }
            val deadline = planDeadline(review, section, view, catalog, documentTypes, zone)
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
            if (!review.kind.profile.isBill) return null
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

        @Suppress("LongParameterList")
        private fun planDeadline(
            review: CaptureReview,
            section: Asset?,
            view: BinderView,
            catalog: Catalog,
            documentTypes: DocumentTypeCatalog,
            zone: ZoneId,
        ): Deadline? = when {
            review.kind.profile.isBill -> planBillDeadline(review, section, view, catalog, zone)
            review.kind.isPersonalDocument ->
                planPersonalDocumentDeadline(review, section, view, catalog, documentTypes, zone)
            else -> planStandardDeadline(review, section, view, catalog, zone)
        }

        private fun planStandardDeadline(
            review: CaptureReview,
            section: Asset?,
            view: BinderView,
            catalog: Catalog,
            zone: ZoneId,
        ): Deadline? {
            val blueprint = review.deadlineBlueprint(view, catalog) ?: return null
            val due = review.reminderDay ?: return null
            val existing = section?.let { activeObligation(view, it, blueprint.key) }
                ?: return Deadline.Create(blueprint, due)
            val currentDue = existing.dueDay ?: CalendarDay.of(existing.createdAt, zone)
            return when {
                currentDue == due -> null
                review.kind.profile.readsCover && due > currentDue ->
                    Deadline.AskContinuation(existing, currentDue, due)
                else -> Deadline.Update(existing, currentDue, due)
            }
        }

        private fun planBillDeadline(
            review: CaptureReview,
            section: Asset?,
            view: BinderView,
            catalog: Catalog,
            zone: ZoneId,
        ): Deadline? {
            if (!review.rememberBillDeadline || review.paysByDirectDebit) return null
            val due = review.reminderDay ?: return null
            val blueprint = review.deadlineBlueprint(view, catalog)
                ?: catalog.definition(BuiltInTemplates.Key.SUBSCRIPTION)
                    ?.blueprints
                    ?.firstOrNull { it.key == SubscriptionFields.BILL_BLUEPRINT }
                ?: return null
            val existing = section?.let { activeObligation(view, it, blueprint.key) }
                ?: return Deadline.Create(blueprint, due)
            val currentDue = existing.dueDay ?: CalendarDay.of(existing.createdAt, zone)
            return if (due != currentDue) Deadline.Update(existing, currentDue, due) else null
        }

        @Suppress("LongParameterList")
        private fun planPersonalDocumentDeadline(
            review: CaptureReview,
            section: Asset?,
            view: BinderView,
            catalog: Catalog,
            documentTypes: DocumentTypeCatalog,
            zone: ZoneId,
        ): Deadline? {
            val bp = review.deadlineBlueprint(view, catalog)
                ?: catalog.definition(BuiltInTemplates.Key.DOCUMENTS)
                    ?.blueprints
                    ?.firstOrNull { it.key == BuiltInBlueprints.DOCUMENT_RENEW }
            val due = review.reminderDay
            return when {
                section != null -> {
                    val existing = bp?.let { activeObligation(view, section, it.key) }
                    when {
                        bp == null || due == null -> null
                        existing == null -> Deadline.Create(bp, due)
                        else -> {
                            val currentDue = existing.dueDay ?: CalendarDay.of(existing.createdAt, zone)
                            if (currentDue != due) Deadline.Update(existing, currentDue, due) else null
                        }
                    }
                }
                else -> {
                    val replaceable = findReplaceableDocument(review, view, documentTypes)
                    when {
                        replaceable != null -> Deadline.ReplaceDocument(replaceable, bp, due)
                        bp != null && due != null -> Deadline.Create(bp, due)
                        else -> null
                    }
                }
            }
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
                        activeObligation(view, sibling, BuiltInBlueprints.DOCUMENT_RENEW) != null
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

        private fun activeObligation(view: BinderView, asset: Asset, blueprintKey: String): Obligation? =
            view.pointingAt(Tables.obligations, "asset", asset.pk)
                .mapNotNull { view.row(Tables.obligations, it) }
                .firstOrNull {
                    it.blueprintKey == blueprintKey &&
                        ObligationStatus.stored(it.statusRaw) == ObligationStatus.ACTIVE
                }
    }
}
