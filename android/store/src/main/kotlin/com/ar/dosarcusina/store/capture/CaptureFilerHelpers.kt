package com.ar.dosarcusina.store.capture

import com.ar.dosarcusina.archive.v3.CategoryBehavior
import com.ar.dosarcusina.archive.v3.ComponentDefinition
import com.ar.dosarcusina.archive.v3.FieldDefinition
import com.ar.dosarcusina.archive.v3.FieldSection
import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.archive.v3.ObligationBlueprint
import com.ar.dosarcusina.catalog.BuiltInBlueprints
import com.ar.dosarcusina.catalog.Catalog
import com.ar.dosarcusina.catalog.FieldRules
import com.ar.dosarcusina.catalog.MemberFields
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.catalog.SubscriptionFields
import com.ar.dosarcusina.catalog.drivingField
import com.ar.dosarcusina.catalog.recurrenceRule
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.documents.DocumentTypeCatalog
import com.ar.dosarcusina.core.readiness.TravelData
import com.ar.dosarcusina.core.subscriptions.BillReminders
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.KeptList
import com.ar.dosarcusina.core.values.KeptObject
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.core.values.ObligationStatus
import com.ar.dosarcusina.store.BinderView
import com.ar.dosarcusina.store.Step
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.obligations.DeadlineCategory
import com.ar.dosarcusina.store.obligations.DeadlineMutations
import com.ar.dosarcusina.store.obligations.ObligationActions
import com.ar.dosarcusina.store.obligations.dueDay
import com.ar.dosarcusina.store.obligations.recurrence
import com.ar.dosarcusina.store.obligations.status
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.schema.HistoryEntry
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.store.schema.Provider
import com.ar.dosarcusina.store.schema.dueDay
import com.ar.dosarcusina.store.schema.keptBlueprints
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.schema.withDefinition
import com.ar.dosarcusina.store.schema.withKeptValues
import com.ar.dosarcusina.store.sections.AssetActions
import com.ar.dosarcusina.store.sections.SectionEditStart
import com.ar.dosarcusina.store.sections.SubscriptionNaming
import com.ar.dosarcusina.store.security.SecretFields
import com.ar.dosarcusina.store.security.SecretSealer
import com.ar.dosarcusina.store.templates.behavior
import com.ar.dosarcusina.store.templates.byKey
import java.time.Instant
import java.time.ZoneId

/**
 * Pure/step-local helpers for [CaptureFiler]: template installation, field value merging,
 * bill direct-debit handling, deadline mutations and policyholder traits.
 */
@Suppress("TooManyFunctions", "LongParameterList")
internal object CaptureFilerHelpers {
    fun ensureTemplate(
        step: Step,
        key: String,
        lockChoice: Boolean?,
        now: Instant,
        catalog: Catalog,
    ): CategoryTemplate {
        step.all(Tables.templates).byKey()[key]?.let { return it }
        val builtIn = catalog.definition(key) ?: throw CaptureFilingError.MissingDestination()
        val nextOrder = (step.all(Tables.templates).maxOfOrNull { it.homeOrder } ?: -1) + 1
        val row = CategoryTemplate(
            key = builtIn.key,
            name = builtIn.name,
            summary = builtIn.summary,
            symbol = builtIn.symbol,
            tintRaw = builtIn.tint,
            heroStyleRaw = builtIn.heroStyle,
            isBuiltIn = true,
            builtInVersion = builtIn.version,
            homeOrder = nextOrder,
            isOnHome = builtIn.isOnHomeByDefault,
            pocketsRaw = builtIn.pockets,
            createdAt = now,
            updatedAt = now,
        ).withDefinition(
            sections = KeptList.made(builtIn.sections, FieldSection.codec, FieldSection::key),
            blueprints = KeptList.made(builtIn.blueprints, ObligationBlueprint.codec, ObligationBlueprint::key),
            components = KeptList.made(builtIn.components, ComponentDefinition.codec, ComponentDefinition::key),
            behavior = KeptObject.made(builtIn.behavior, CategoryBehavior.codec),
        )
        val inserted = step.insert(row)
        step.lockMadeWith(inserted, lockChoice ?: builtIn.isSensitiveByDefault)
        return inserted
    }

    fun mergedAssetValues(
        current: Asset,
        role: Role?,
        review: CaptureReview,
        blueprint: ObligationBlueprint?,
        definitions: Map<String, FieldDefinition>,
        documentTypes: DocumentTypeCatalog,
        travelData: TravelData,
        sealer: SecretSealer,
    ): Pair<FieldValues, String> {
        val values = laidOver(
            current.keptValues.value, review, current.templateKey, role, blueprint, definitions,
            documentTypes, travelData,
        )
        val allDefs = definitions.values.toList()
        val normalized = FieldRules.normalizingChoices(values, allDefs)
        val ruled = FieldRules.applying(normalized, allDefs, current.keptValues.value, documentTypes)
        val sealed = SecretFields.sealing(ruled, allDefs, sealer)
        val newName = subscriptionNameOverride(review, current, sealed)
        return sealed to newName
    }

    /**
     * A section's values as filing [review] leaves them, before any rule runs: what [section] has (none
     * for a new one), with what was read on top, mapped into the category [templateKey]. What the
     * filing plan reads to know whether a deadline applies and is worth making, as iOS
     * `CaptureFilingPlan.make` reads `CaptureFiler.values(from:for:)`; the filer writes the same values
     * ([mergedAssetValues]).
     */
    fun valuesAfterFiling(
        review: CaptureReview,
        section: Asset?,
        templateKey: String,
        view: BinderView,
        blueprint: ObligationBlueprint?,
        documentTypes: DocumentTypeCatalog,
        travelData: TravelData,
    ): FieldValues {
        val template = view.all(Tables.templates).byKey()[templateKey]
        return laidOver(
            section?.keptValues?.value ?: FieldValues(),
            review,
            templateKey,
            template?.behavior?.role,
            blueprint,
            CaptureMapping.fieldDefinitions(template),
            documentTypes,
            travelData,
        )
    }

    private fun laidOver(
        stored: FieldValues,
        review: CaptureReview,
        templateKey: String,
        role: Role?,
        blueprint: ObligationBlueprint?,
        definitions: Map<String, FieldDefinition>,
        documentTypes: DocumentTypeCatalog,
        travelData: TravelData,
    ): FieldValues {
        val isPersonalDoc = review.kind.isPersonalDocument || role == Role.PERSONAL_DOCUMENT
        var values = stored
        for (field in review.fields) {
            val mapped = mappedField(
                field.key, field.value, templateKey, role, blueprint, isPersonalDoc,
                definitions, travelData,
            ) ?: continue
            values = values.with(mapped.first, mapped.second)
        }
        if (isPersonalDoc) {
            review.kind.profile.documentType?.let { values = values.with(documentTypes.typeField, FieldValue.Text(it)) }
            review.fieldValue(CaptureFieldKeys.DOCUMENT_VARIANT)?.text
                ?.let { values = values.with(documentTypes.variantField, FieldValue.Text(it)) }
        }
        return values
    }

    private fun mappedField(
        key: String,
        value: com.ar.dosarcusina.core.capture.CaptureValue,
        templateKey: String,
        role: Role?,
        blueprint: ObligationBlueprint?,
        isPersonalDoc: Boolean,
        definitions: Map<String, FieldDefinition>,
        travelData: TravelData,
    ): Pair<String, FieldValue>? {
        val targetKey = CaptureMapping.fieldKey(
            captureKey = key,
            templateKey = templateKey,
            role = role,
            blueprint = blueprint,
            isPersonalDocument = isPersonalDoc,
        ) ?: return null
        val converted = CaptureMapping.fieldValue(
            captureKey = key,
            value = value,
            definition = definitions[targetKey],
            citizenship = travelData.citizenship,
        ) ?: return null
        return targetKey to converted
    }

    private fun subscriptionNameOverride(
        review: CaptureReview,
        current: Asset,
        sealed: FieldValues,
    ): String {
        if (review.kind != CaptureDocumentKind.CONTRACT || current.name != "Abonament") return current.name
        val providerText = (sealed[SubscriptionFields.PROVIDER] as? FieldValue.Text)?.value
        val serviceText = (sealed[SubscriptionFields.SERVICE] as? FieldValue.Text)?.value
        val candidate = SubscriptionNaming.name(providerText, serviceText)
        return candidate.takeIf { it.isNotBlank() } ?: current.name
    }

    fun pauseDirectDebitBills(
        obligations: ObligationActions,
        existingBills: List<Obligation>,
        today: CalendarDay,
        zone: ZoneId,
    ) {
        val deadlines = existingBills.map { bill ->
            BillReminders.BillDeadline(
                bill.id,
                ObligationStatus.stored(bill.statusRaw),
                bill.dueDay ?: CalendarDay.of(bill.createdAt, zone),
            )
        }
        val followed = BillReminders.follow(false, true, deadlines, today) ?: return
        if (followed.change == BillReminders.Change.PAUSED) {
            existingBills.filter { it.id in followed.deadlines }.forEach(obligations::pause)
        }
    }

    /**
     * Carries out the plan's deadline in [step]: a new one is made, or the section's own goes on to the
     * document's day by the one rule ([renew]). Returns the deadline and the completion a closed cycle
     * wrote in Istoric.
     */
    fun applyDeadlinePlan(
        step: Step,
        obligations: ObligationActions,
        assets: AssetActions,
        review: CaptureReview,
        plan: CaptureFilingPlan.Deadline,
        section: Asset,
        provider: Provider?,
        paperMoment: Instant,
        now: Instant,
        zone: ZoneId,
        catalog: Catalog,
    ): Pair<Obligation?, HistoryEntry?> = when (plan) {
        is CaptureFilingPlan.Deadline.Create ->
            createDeadline(step, obligations, plan, review, section, provider, now, zone, catalog) to null
        is CaptureFilingPlan.Deadline.Renew -> {
            val current = step.row(Tables.obligations, plan.obligation.pk) ?: plan.obligation
            // A bill reminder paused while the bank paid: this bill asks for one again.
            if (ObligationStatus.stored(current.statusRaw) == ObligationStatus.PAUSED) obligations.resume(current)
            val completion = renew(step, obligations, assets, current, plan.newDue, review.total, now, zone, catalog)
            step.row(Tables.obligations, plan.obligation.pk) to completion
        }
        is CaptureFilingPlan.Deadline.ReplaceDocument ->
            replaceDocumentDeadline(step, obligations, plan, section, paperMoment, now, zone, catalog) to null
    }

    /**
     * The one rule for what a new document's date does to the deadline it renews, as iOS
     * `CaptureFiler.renew` for the review: an older or the same date changes nothing; a repeating
     * deadline closes the cycle that was due (a completion in Istoric) and goes on from the document's
     * date (a date already past still sets the next day, late as it is); a one-off moves to it; a
     * deadline whose date comes from a field has the field take the new date too, so the section and
     * the deadline agree. Returns the completion written.
     */
    @Suppress("LongParameterList")
    fun renew(
        step: Step,
        obligations: ObligationActions,
        assets: AssetActions,
        obligation: Obligation,
        printed: CalendarDay,
        cost: Money?,
        now: Instant,
        zone: ZoneId,
        catalog: Catalog,
    ): HistoryEntry? {
        val row = step.row(Tables.obligations, obligation.pk) ?: return null
        // A month-only deadline goes on from the month's last day, whatever day the paper prints.
        val precision = DeadlineCategory.duePrecision(step, row)
        val day = precision.storedDay(printed)
        if (day <= row.dueDay(zone)) return null
        val field = fieldDrivingDueDate(step, row, catalog)
        var entry: HistoryEntry? = null
        if (row.recurrence.repeats) {
            val today = CalendarDay.of(now, zone)
            val continuing = day.takeIf { ObligationActions.continues(it, today, precision) }
            entry = obligations.complete(row, cost = cost, continuingOn = continuing).value
            // A paper dated before today (an old report read now) still sets the next day, late as it is.
            val after = step.row(Tables.obligations, row.pk)?.takeIf { it.status == ObligationStatus.ACTIVE }
            if (continuing == null && after != null && after.dueDay(zone) != day) obligations.reschedule(after, day)
        } else if (field == null) {
            obligations.reschedule(row, day)
        }
        val asset = row.asset?.let { step.row(Tables.assets, it) }
        if (field != null && asset != null && asset.keptValues.value[field] != FieldValue.Day(day)) {
            // The field the deadline follows takes the day too (`AssetActions.update` moves it).
            assets.update(
                asset = asset,
                name = asset.name,
                values = asset.keptValues.value.with(field, FieldValue.Day(day)),
                notes = asset.notes,
                startedFrom = SectionEditStart.of(asset),
            )
        }
        return entry
    }

    /** The section field a one-off deadline takes its date from (a document's expiry); none for any other. */
    private fun fieldDrivingDueDate(step: Step, obligation: Obligation, catalog: Catalog): String? {
        val key = obligation.blueprintKey ?: return null
        val asset = obligation.asset?.let { step.row(Tables.assets, it) } ?: return null
        val stored = step.all(Tables.templates).byKey()[asset.templateKey]
        val blueprint = stored?.keptBlueprints?.items?.firstOrNull { it.key == key }
            ?: catalog.definition(asset.templateKey)?.blueprints?.firstOrNull { it.key == key }
            ?: return null
        if (blueprint.recurrenceRule.repeats) return null
        return blueprint.drivingField
    }

    private fun createDeadline(
        step: Step,
        obligations: ObligationActions,
        plan: CaptureFilingPlan.Deadline.Create,
        review: CaptureReview,
        section: Asset,
        provider: Provider?,
        now: Instant,
        zone: ZoneId,
        catalog: Catalog,
    ): Obligation {
        val today = CalendarDay.of(now, zone)
        // A section made by this filing may already have it, from the values just written.
        val existing = activeObligationForBlueprint(step, section, plan.blueprint.key)
        val created = if (existing != null) {
            if (existing.dueDay != plan.due) {
                obligations.reschedule(existing, plan.due)
                step.row(Tables.obligations, existing.pk) ?: existing
            } else {
                existing
            }
        } else {
            DeadlineMutations.makeObligation(step, plan.blueprint, section, plan.due, today, now, catalog)
        }
        val updated = created.copy(
            provider = provider?.name ?: created.provider,
            reference = review.fieldValue(CaptureFieldKeys.POLICY_NUMBER)?.text
                ?: review.fieldValue(CaptureFieldKeys.INVOICE_NUMBER)?.text
                ?: created.reference,
            estimatedCostAmount = review.total?.amount ?: created.estimatedCostAmount,
            estimatedCostCurrency = review.total?.currency ?: created.estimatedCostCurrency,
        )
        if (updated != created) step.update(updated)
        return updated
    }

    private fun replaceDocumentDeadline(
        step: Step,
        obligations: ObligationActions,
        plan: CaptureFilingPlan.Deadline.ReplaceDocument,
        section: Asset,
        paperMoment: Instant,
        now: Instant,
        zone: ZoneId,
        catalog: Catalog,
    ): Obligation? {
        val oldActive = step.pointingAt(Tables.obligations, "asset", plan.existingAsset.pk)
            .mapNotNull { step.row(Tables.obligations, it) }
            .filter {
                it.blueprintKey == BuiltInBlueprints.DOCUMENT_RENEW &&
                    ObligationStatus.stored(it.statusRaw) == ObligationStatus.ACTIVE
            }
        for (oldOb in oldActive) obligations.complete(oldOb, on = paperMoment)
        val bp = plan.blueprint
        val newDue = plan.newDue
        return if (bp == null || newDue == null) {
            null
        } else {
            val existing = activeObligationForBlueprint(step, section, bp.key)
            when {
                existing != null && existing.dueDay != newDue -> {
                    obligations.reschedule(existing, newDue)
                    step.row(Tables.obligations, existing.pk) ?: existing
                }
                existing != null -> existing
                else -> DeadlineMutations.makeObligation(
                    step,
                    bp,
                    section,
                    newDue,
                    CalendarDay.of(now, zone),
                    now,
                    catalog,
                )
            }
        }
    }

    private fun activeObligationForBlueprint(step: Step, section: Asset, blueprintKey: String): Obligation? =
        step.pointingAt(Tables.obligations, "asset", section.pk)
            .mapNotNull { step.row(Tables.obligations, it) }
            .firstOrNull {
                it.blueprintKey == blueprintKey &&
                    ObligationStatus.stored(it.statusRaw) == ObligationStatus.ACTIVE
            }

    fun keepBonusMalus(step: Step, plan: CaptureFilingPlan.BonusMalus) {
        val holder = step.row(Tables.assets, plan.person.pk) ?: return
        val values = holder.keptValues.value.with(MemberFields.BONUS_MALUS, FieldValue.Text(plan.toKey))
        step.update(holder.withKeptValues(holder.keptValues.replacingValue(values)))
    }

    fun keepCitizenship(
        step: Step,
        review: CaptureReview,
        documentAsset: Asset?,
        travelData: TravelData,
    ) {
        val holderPk = documentAsset?.parent ?: review.selectedHolder?.pk ?: return
        val holder = step.row(Tables.assets, holderPk) ?: return
        val docValues = documentAsset?.keptValues?.value ?: FieldValues()
        val nationalityText = review.fieldValue(CaptureFieldKeys.NATIONALITY)?.text
            ?: (docValues[com.ar.dosarcusina.catalog.DocumentFields.NATIONALITY] as? FieldValue.Text)?.value
            ?: return
        val citizenshipKey = travelData.citizenship.keyForNationality(nationalityText) ?: return
        val stored = holder.keptValues.value
        val existingChoices = when (val v = stored[MemberFields.CITIZENSHIP]) {
            is FieldValue.Choices -> v.value
            is FieldValue.Text -> listOf(v.value)
            else -> emptyList()
        }
        if (citizenshipKey in existingChoices) return
        val ordered = travelData.citizenship.ordered(existingChoices + citizenshipKey)
        val updatedValues = stored.with(MemberFields.CITIZENSHIP, FieldValue.Choices(ordered))
        step.update(holder.withKeptValues(holder.keptValues.replacingValue(updatedValues)))
    }
}
