package com.ar.dosarcusina.store.capture

import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.ObligationBlueprint
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.catalog.Catalog
import com.ar.dosarcusina.catalog.HomeFields
import com.ar.dosarcusina.catalog.PetFields
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.catalog.SubscriptionFields
import com.ar.dosarcusina.catalog.VehicleFields
import com.ar.dosarcusina.core.capture.CaptureAlternative
import com.ar.dosarcusina.core.capture.CaptureComponentResolving
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureField
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.capture.CaptureFiling
import com.ar.dosarcusina.core.capture.CaptureInterpreter
import com.ar.dosarcusina.core.capture.CaptureLineItem
import com.ar.dosarcusina.core.capture.CaptureResult
import com.ar.dosarcusina.core.capture.CaptureTier
import com.ar.dosarcusina.core.capture.CaptureValue
import com.ar.dosarcusina.core.subscriptions.SubscriptionCode
import com.ar.dosarcusina.core.subscriptions.SubscriptionMatcher
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.core.values.RomanianText
import com.ar.dosarcusina.store.BinderView
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.schema.keptBlueprints
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.templates.behavior

/**
 * Editable state for reviewing a [CaptureResult] before filing it into the binder,
 * matching iOS `CaptureReview`.
 */
@Suppress("TooManyFunctions", "LongParameterList")
class CaptureReview private constructor(
    val result: CaptureResult,
    val kind: CaptureDocumentKind,
    var title: String,
    val fields: MutableList<Field>,
    var destination: Destination,
    var provider: ProviderInfo?,
    var selectedHolder: Asset? = null,
    var newHolderName: String? = null,
    var isSensitive: Boolean? = null,
    var rememberBillDeadline: Boolean = false,
    var keepsPhoto: Boolean = !kind.profile.photoIsOptIn,
    val lineItems: MutableList<CaptureLineItem> = mutableListOf(),
    var placeCheck: SubscriptionMatcher.HouseCheck? = null,
    var directDebitPausedProvider: String? = null,
    var hasPersonsChanges: Boolean = false,
    /** The person said this bill is another one than the bill it was matched with (`FiledPaper`'s „E altă factură”). */
    var isAnotherBill: Boolean = false,
) {
    sealed interface Destination {
        data class Section(val asset: Asset) : Destination
        data class NewSection(val templateKey: String, val name: String) : Destination
        data class UnderHome(val home: Asset, val templateKey: String, val name: String) : Destination
        data object AttachOnly : Destination
    }

    data class Field(
        val key: String,
        var value: CaptureValue,
        val confidence: Double = 1.0,
        val tier: CaptureTier = CaptureTier.DETERMINISTIC,
        val isAddedByPerson: Boolean = false,
        val alternative: CaptureAlternative<CaptureValue>? = null,
    ) {
        val needsCheck: Boolean
            get() = !isAddedByPerson &&
                (confidence < CaptureField.CHECK_THRESHOLD || tier == CaptureTier.ON_DEVICE_MODEL)
    }

    data class ProviderInfo(
        val name: String,
        val taxID: String?,
        val phone: String?,
        val trade: String?,
    )

    val fieldValues: Map<String, CaptureValue>
        get() {
            val map = LinkedHashMap<String, CaptureValue>()
            for (field in fields) map.putIfAbsent(field.key, field.value)
            if (lineItems.isNotEmpty()) map[CaptureFieldKeys.LINE_ITEMS] = CaptureValue.LineItems(lineItems.toList())
            return map
        }

    fun fieldValue(key: String): CaptureValue? = fields.firstOrNull { it.key == key }?.value

    val cover: String?
        get() {
            val read = fieldValue(CaptureFieldKeys.COVERAGE_TYPE)?.text
            val hasVehicle = fieldValue(CaptureFieldKeys.LICENSE_PLATE) != null ||
                fieldValue(CaptureFieldKeys.VIN) != null ||
                (destination as? Destination.Section)?.asset?.templateKey == BuiltInTemplates.Key.VEHICLE
            return kind.profile.cover(read = read, hasVehicle = hasVehicle)
        }

    val blueprintKey: String? get() = kind.profile.deadline(cover)?.blueprintKey

    val deadlineTemplateKey: String? get() = kind.profile.deadline(cover)?.templateKey

    fun deadlineBlueprint(view: BinderView, catalog: Catalog = Catalog.builtIn): ObligationBlueprint? {
        val bpKey = blueprintKey ?: return null
        val targetTemplateKey = deadlineTemplateKey ?: kind.profile.filedTemplateKey(cover) ?: return null
        val storedTemplate = view.all(Tables.templates).firstOrNull { t -> t.key == targetTemplateKey }
        val storedBp = storedTemplate?.keptBlueprints?.items?.firstOrNull { it.key == bpKey }
        return storedBp ?: catalog.definition(targetTemplateKey)?.blueprints?.firstOrNull { it.key == bpKey }
    }

    val existingSection: Asset? get() = (destination as? Destination.Section)?.asset

    val reminderDay: CalendarDay?
        get() = kind.profile.deadlineField?.let { fieldValue(it)?.day }
            ?: fieldValue(CaptureFieldKeys.DUE_DATE)?.day
            ?: fieldValue(CaptureFieldKeys.EXPIRY_DATE)?.day
            ?: fieldValue(CaptureFieldKeys.NEXT_DOSE_DATE)?.day
            ?: fieldValue(CaptureFieldKeys.WARRANTY_UNTIL)?.day

    val documentDay: CalendarDay?
        get() = kind.profile.documentDateFields.firstNotNullOfOrNull { fieldValue(it)?.day }

    val validUntil: CalendarDay?
        get() = fieldValue(CaptureFieldKeys.EXPIRY_DATE)?.day
            ?: fieldValue(CaptureFieldKeys.WARRANTY_UNTIL)?.day
            ?: fieldValue(CaptureFieldKeys.MINIMUM_PERIOD_END)?.day

    val total: Money?
        get() = fieldValue(CaptureFieldKeys.TOTAL)?.money
            ?: fieldValue(CaptureFieldKeys.PURCHASE_PRICE)?.money

    val validityMonths: Int?
        get() = wholeNumber(CaptureFieldKeys.MINIMUM_MONTHS)
            ?: wholeNumber(CaptureFieldKeys.WARRANTY_MONTHS)

    val minimumPeriodEnd: CalendarDay?
        get() = fieldValue(CaptureFieldKeys.MINIMUM_PERIOD_END)?.day

    val paysByDirectDebit: Boolean
        get() {
            val text = fieldValue(CaptureFieldKeys.DIRECT_DEBIT)?.text ?: return false
            return RomanianText.fold(text) in YES_WORDS
        }

    val directDebitStatement: Boolean
        get() = fields.any { it.key == CaptureFieldKeys.DIRECT_DEBIT }

    val asksForBackPage: Boolean
        get() = kind.profile.hasMachineReadableBack &&
            result.fields.none { it.sourceText == CaptureField.MACHINE_READABLE_SOURCE }

    val photoIsOnRequest: Boolean get() = kind.profile.photoIsOptIn

    val showsLineItems: Boolean get() = kind.profile.carriesLineItems && lineItems.isNotEmpty()

    val mainTier: CaptureTier? get() = fields.minByOrNull { it.tier.rank }?.tier

    val usedCloudModel: Boolean get() = result.readWithCloudModel

    val providerMayRead: Boolean get() = kind.profile.learnsIssuerLabels && provider != null

    val notices: List<ReviewNotice>
        get() = ReviewNotice.fromCapture(
            notices = result.notices,
            hasAnyValue = fields.isNotEmpty(),
            placeCheck = placeCheck,
            directDebitProvider = directDebitPausedProvider,
        )

    val addableKeys: List<String>
        get() = CaptureMapping.reviewOrder.filter { key ->
            CaptureMapping.isShownInReview(key) &&
                kind.profile.allows(key) &&
                fields.none { it.key == key }
        }

    fun addField(key: String, value: CaptureValue) {
        if (!CaptureMapping.isShownInReview(key)) return
        val index = fields.indexOfFirst { it.key == key }
        val entry = Field(key = key, value = value, isAddedByPerson = true)
        if (index >= 0) {
            fields[index] = entry
        } else {
            fields.add(entry)
            sortFieldsByReviewOrder()
        }
        hasPersonsChanges = true
    }

    fun setField(key: String, value: CaptureValue?) {
        val index = fields.indexOfFirst { it.key == key }
        if (value == null) {
            if (index >= 0) {
                fields.removeAt(index)
                hasPersonsChanges = true
            }
            return
        }
        if (index >= 0) {
            val prev = fields[index]
            fields[index] = prev.copy(value = value, confidence = 1.0, tier = CaptureTier.DETERMINISTIC)
        } else {
            fields.add(Field(key = key, value = value, isAddedByPerson = true))
            sortFieldsByReviewOrder()
        }
        hasPersonsChanges = true
    }

    fun choosePlace(place: Destination, view: BinderView) {
        destination = place
        placeCheck = null
        directDebitPausedProvider = directDebitNotice(kind, fieldValues, destination, view)
    }

    fun chooseKind(
        asKind: CaptureDocumentKind,
        view: BinderView,
        componentResolver: CaptureComponentResolving = CaptureComponentResolving.NONE,
    ): CaptureReview {
        if (asKind == kind) return this
        val reinterpreted = CaptureInterpreter.reinterpret(result, asKind, componentResolver)
        val built = build(reinterpreted, view)
        if (hasPersonsChanges) {
            for (field in fields.filter { it.isAddedByPerson }) {
                if (asKind.profile.allows(field.key)) {
                    built.addField(field.key, field.value)
                }
            }
        }
        return built
    }

    private fun sortFieldsByReviewOrder() {
        val order = CaptureMapping.reviewOrder.withIndex().associate { it.value to it.index }
        fields.sortBy { order[it.key] ?: Int.MAX_VALUE }
    }

    private fun wholeNumber(key: String): Int? = when (val v = fieldValue(key)) {
        is CaptureValue.NumberValue -> v.value.toInt()
        is CaptureValue.Text -> v.value.trim().toIntOrNull()
        else -> null
    }

    companion object {
        private val YES_WORDS = setOf("da", "true", "activ", "activat")

        fun build(
            result: CaptureResult,
            view: BinderView,
            currentAsset: Asset? = null,
        ): CaptureReview {
            val kind = result.kind
            val altMap = result.fieldAlternatives.associate { it.key to it.alternative }
            val fields = result.fields
                .filter { CaptureMapping.isShownInReview(it.key) }
                .map { f ->
                    Field(
                        key = f.key,
                        value = f.value,
                        confidence = f.clampedConfidence,
                        tier = f.tier,
                        alternative = altMap[f.key],
                    )
                }
                .toMutableList()
            val order = CaptureMapping.reviewOrder.withIndex().associate { it.value to it.index }
            fields.sortBy { order[it.key] ?: Int.MAX_VALUE }

            val rawValues = result.fields.associate { it.key to it.value }
            val lineItems = rawValues[CaptureFieldKeys.LINE_ITEMS]?.lineItems?.toMutableList() ?: mutableListOf()
            val title = CaptureMapping.defaultTitle(kind, rawValues)
            val provider = buildProvider(rawValues, kind)
            val suggested = suggestDestination(result, kind, rawValues, title, view, currentAsset)
            val directDebitProvider = directDebitNotice(kind, rawValues, suggested.destination, view)

            return CaptureReview(
                result = result,
                kind = kind,
                title = title,
                fields = fields,
                destination = suggested.destination,
                provider = provider,
                selectedHolder = suggested.holder,
                isSensitive = if (kind.isPersonalDocument) true else null,
                keepsPhoto = !kind.profile.photoIsOptIn,
                lineItems = lineItems,
                placeCheck = suggested.placeCheck,
                directDebitPausedProvider = directDebitProvider,
            )
        }

        fun subscriptionReading(
            fields: Map<String, CaptureValue>,
            kind: CaptureDocumentKind,
        ): SubscriptionMatcher.Reading {
            val codes = fields.mapNotNull { (key, value) ->
                val code = SubscriptionCode.ofCaptureKey(key) ?: return@mapNotNull null
                val text = value.text?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                code to text
            }.toMap(LinkedHashMap())
            return SubscriptionMatcher.Reading(
                provider = fields[CaptureFieldKeys.PROVIDER]?.text,
                service = fields[CaptureFieldKeys.SERVICE_KIND]?.text,
                codes = codes,
                isBill = kind.profile.isBill,
                supplyAddress = fields[CaptureFieldKeys.SUPPLY_ADDRESS]?.text
                    ?: fields[CaptureFieldKeys.INSURED_ADDRESS]?.text,
            )
        }

        private data class SuggestedDestination(
            val destination: Destination,
            val placeCheck: SubscriptionMatcher.HouseCheck? = null,
            val holder: Asset? = null,
        )

        private fun suggestDestination(
            result: CaptureResult,
            kind: CaptureDocumentKind,
            values: Map<String, CaptureValue>,
            title: String,
            view: BinderView,
            currentAsset: Asset?,
        ): SuggestedDestination {
            if (currentAsset != null) {
                val fresh = view.row(Tables.assets, currentAsset.pk) ?: currentAsset
                return SuggestedDestination(Destination.Section(fresh))
            }
            val templates = view.all(Tables.templates)
            val realAssets = view.all(Tables.assets).filter { !it.isExample }

            return when {
                kind.profile.filing == CaptureFiling.SUBSCRIPTION ->
                    suggestSubscription(kind, values, title, realAssets, templates)
                kind.isPersonalDocument ->
                    suggestPersonalDocument(kind, values, title, realAssets, templates)
                kind.profile.filing == CaptureFiling.KEEP_ONLY ->
                    SuggestedDestination(Destination.AttachOnly)
                else ->
                    suggestSectionOrNew(result, kind, values, title, realAssets)
            }
        }

        private fun suggestSectionOrNew(
            result: CaptureResult,
            kind: CaptureDocumentKind,
            values: Map<String, CaptureValue>,
            title: String,
            realAssets: List<Asset>,
        ): SuggestedDestination {
            val matched = findByIdentifier(result, realAssets)
            val hasVehicle = values.containsKey(CaptureFieldKeys.LICENSE_PLATE) ||
                values.containsKey(CaptureFieldKeys.VIN)
            val cover = kind.profile.cover(values[CaptureFieldKeys.COVERAGE_TYPE]?.text, hasVehicle)
            val templateKey = kind.profile.filedTemplateKey(cover) ?: kind.profile.templateKey
            return when {
                matched != null -> SuggestedDestination(Destination.Section(matched))
                templateKey == null -> SuggestedDestination(Destination.AttachOnly)
                else -> {
                    val matching = realAssets.filter { it.templateKey == templateKey }
                    if (matching.size == 1 && kind.profile.filing == CaptureFiling.INTO_SECTION) {
                        SuggestedDestination(Destination.Section(matching.first()))
                    } else {
                        val newName = CaptureMapping.sectionName(kind, values, CaptureMapping.holderName(values), title)
                        SuggestedDestination(Destination.NewSection(templateKey, newName))
                    }
                }
            }
        }

        private fun suggestSubscription(
            kind: CaptureDocumentKind,
            values: Map<String, CaptureValue>,
            title: String,
            assets: List<Asset>,
            templates: List<CategoryTemplate>,
        ): SuggestedDestination {
            val subscriptionKeys = templates.filter { it.behavior.role == Role.SUBSCRIPTION }
                .map { it.key }.toSet() + BuiltInTemplates.Key.SUBSCRIPTION
            val homeKeys = templates.filter { it.behavior.role == Role.HOME }
                .map { it.key }.toSet() + BuiltInTemplates.Key.HOME

            val subscriptions = assets.filter { it.templateKey in subscriptionKeys }.map { asset ->
                val stored = asset.keptValues.value
                val parentId = asset.parent?.let { pk -> assets.firstOrNull { it.pk == pk }?.id }
                SubscriptionMatcher.Subscription(
                    id = asset.id,
                    parentId = parentId,
                    provider = (stored[SubscriptionFields.PROVIDER] as? FieldValue.Text)?.value,
                    service = (stored[SubscriptionFields.SERVICE] as? FieldValue.Text)?.value,
                    codes = SubscriptionCode.kept { key -> (stored[key] as? FieldValue.Text)?.value },
                )
            }
            val homes = assets.filter { it.templateKey in homeKeys }.map { asset ->
                val stored = asset.keptValues.value
                SubscriptionMatcher.Home(
                    id = asset.id,
                    address = (stored[HomeFields.ADDRESS] as? FieldValue.Text)?.value,
                    fields = stored.storage.mapNotNull { (k, v) ->
                        (v as? FieldValue.Text)?.value?.let { k to it }
                    }.toMap(),
                )
            }
            val reading = subscriptionReading(values, kind)
            val placement = SubscriptionMatcher.place(reading, subscriptions, homes)
            val newName = CaptureMapping.sectionName(kind, values, null, title)
            val destination = when (val decision = placement.decision) {
                is SubscriptionMatcher.Decision.Existing ->
                    assets.firstOrNull { it.id == decision.id }?.let(Destination::Section)
                        ?: Destination.NewSection(BuiltInTemplates.Key.SUBSCRIPTION, newName)
                is SubscriptionMatcher.Decision.NewUnder ->
                    assets.firstOrNull { it.id == decision.home }
                        ?.let { Destination.UnderHome(it, BuiltInTemplates.Key.SUBSCRIPTION, newName) }
                        ?: Destination.NewSection(BuiltInTemplates.Key.SUBSCRIPTION, newName)
                SubscriptionMatcher.Decision.NewStandalone,
                SubscriptionMatcher.Decision.Undecided,
                -> Destination.NewSection(BuiltInTemplates.Key.SUBSCRIPTION, newName)
            }
            return SuggestedDestination(destination, placeCheck = placement.check)
        }

        private fun suggestPersonalDocument(
            kind: CaptureDocumentKind,
            values: Map<String, CaptureValue>,
            title: String,
            assets: List<Asset>,
            templates: List<CategoryTemplate>,
        ): SuggestedDestination {
            val holderKeys = templates.filter { it.behavior.role == Role.HOLDER }
                .map { it.key }.toSet() + BuiltInTemplates.Key.MEMBER
            val holders = assets.filter { it.templateKey in holderKeys }
            val holderName = CaptureMapping.holderName(values)
            val surname = values[CaptureFieldKeys.SURNAME]?.text
            val matchedHolder = CaptureMapping.matchingMember(surname, holderName, holders)
            val docName = CaptureMapping.sectionName(kind, values, holderName, title)
            return SuggestedDestination(
                destination = Destination.NewSection(BuiltInTemplates.Key.DOCUMENTS, docName),
                holder = matchedHolder,
            )
        }

        private fun findByIdentifier(result: CaptureResult, assets: List<Asset>): Asset? {
            val plateHint = result.fields.firstOrNull { it.key == CaptureFieldKeys.LICENSE_PLATE }?.value?.text
                ?.let(RomanianText::compact)
            val vinHint = result.fields.firstOrNull { it.key == CaptureFieldKeys.VIN }?.value?.text
                ?.let(RomanianText::compact)
            val chipHint = result.fields.firstOrNull { it.key == CaptureFieldKeys.MICROCHIP }?.value?.text
                ?.let(RomanianText::compact)

            return assets.firstOrNull { asset ->
                val stored = asset.keptValues.value
                val plate = (stored[VehicleFields.PLATE] as? FieldValue.Text)?.value?.let(RomanianText::compact)
                val vin = (stored[VehicleFields.VIN] as? FieldValue.Text)?.value?.let(RomanianText::compact)
                val chip = (stored[PetFields.MICROCHIP] as? FieldValue.Text)?.value?.let(RomanianText::compact)
                (plateHint != null && plate != null && plateHint == plate) ||
                    (vinHint != null && vin != null && vinHint == vin) ||
                    (chipHint != null && chip != null && chipHint == chip)
            }
        }

        private fun buildProvider(values: Map<String, CaptureValue>, kind: CaptureDocumentKind): ProviderInfo? {
            val name = values[CaptureFieldKeys.PROVIDER]?.text?.trim()?.takeIf { it.isNotEmpty() }
                ?: values[CaptureFieldKeys.RETAILER]?.text?.trim()?.takeIf { it.isNotEmpty() }
                ?: return null
            return ProviderInfo(
                name = name,
                taxID = values[CaptureFieldKeys.PROVIDER_TAX_ID]?.text?.trim()?.takeIf { it.isNotEmpty() },
                phone = values[CaptureFieldKeys.PROVIDER_PHONE]?.text?.trim()?.takeIf { it.isNotEmpty() },
                trade = kind.profile.trade,
            )
        }

        private fun directDebitNotice(
            kind: CaptureDocumentKind,
            values: Map<String, CaptureValue>,
            destination: Destination,
            view: BinderView,
        ): String? {
            if (!kind.profile.isBill) return null
            val sub = (destination as? Destination.Section)?.asset ?: return null
            val fresh = view.row(Tables.assets, sub.pk) ?: sub
            val subDirectDebit = (fresh.keptValues.value[SubscriptionFields.DIRECT_DEBIT] as? FieldValue.Toggle)?.value
                ?: false
            val paperDirectDebit = values[CaptureFieldKeys.DIRECT_DEBIT]?.text
                ?.let { RomanianText.fold(it) in YES_WORDS } ?: false
            if (!subDirectDebit && !paperDirectDebit) return null
            return values[CaptureFieldKeys.PROVIDER]?.text
                ?: (fresh.keptValues.value[SubscriptionFields.PROVIDER] as? FieldValue.Text)?.value
        }
    }
}
