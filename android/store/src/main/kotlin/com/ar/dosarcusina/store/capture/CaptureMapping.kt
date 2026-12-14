package com.ar.dosarcusina.store.capture

import com.ar.dosarcusina.archive.v3.ChoiceOption
import com.ar.dosarcusina.archive.v3.FieldDefinition
import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.ObligationBlueprint
import com.ar.dosarcusina.catalog.BlueprintFactRole
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.catalog.DocumentFields
import com.ar.dosarcusina.catalog.HomeFields
import com.ar.dosarcusina.catalog.PetFields
import com.ar.dosarcusina.catalog.PurchaseFieldKeys
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.catalog.SubscriptionFields
import com.ar.dosarcusina.catalog.VehicleFields
import com.ar.dosarcusina.catalog.factFields
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.capture.CaptureValue
import com.ar.dosarcusina.core.capture.InsuranceCover
import com.ar.dosarcusina.core.capture.SectionNameRule
import com.ar.dosarcusina.core.documents.DocumentTypeCatalog
import com.ar.dosarcusina.core.readiness.Citizenship
import com.ar.dosarcusina.core.readiness.TravelData
import com.ar.dosarcusina.core.subscriptions.ServiceKind
import com.ar.dosarcusina.core.text.PaymentCardNumbers
import com.ar.dosarcusina.core.text.UnicodePattern
import com.ar.dosarcusina.core.values.NumberKind
import com.ar.dosarcusina.core.values.RomanianNumber
import com.ar.dosarcusina.core.values.RomanianText
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.schema.keptSections
import com.ar.dosarcusina.store.sections.BonusMalusClass
import com.ar.dosarcusina.store.sections.MemberNames
import com.ar.dosarcusina.store.sections.SubscriptionNaming

/**
 * Maps capture's document kinds, fields and values to the binder's sections, fields and typed values,
 * matching iOS `CaptureMapping`.
 */
@Suppress("TooManyFunctions")
object CaptureMapping {
    val homeAddressKeys: Set<String> = setOf(
        HomeFields.ADDRESS,
        HomeFields.POD,
        HomeFields.CLC,
        SubscriptionFields.POD,
        SubscriptionFields.CLC,
    )

    val reviewOrder: List<String> = listOf(
        CaptureFieldKeys.DOCUMENT_VARIANT,
        CaptureFieldKeys.HOLDER_NAME,
        CaptureFieldKeys.SURNAME,
        CaptureFieldKeys.GIVEN_NAMES,
        CaptureFieldKeys.PERSONAL_NUMBER,
        CaptureFieldKeys.NATIONALITY,
        CaptureFieldKeys.BIRTH_DATE,
        CaptureFieldKeys.SEX,
        CaptureFieldKeys.DOCUMENT_NUMBER,
        CaptureFieldKeys.CARD_NETWORK,
        CaptureFieldKeys.CARD_LAST_FOUR,
        CaptureFieldKeys.LICENCE_CATEGORIES,
        CaptureFieldKeys.RECORD_RESULT,
        CaptureFieldKeys.ISSUER,
        CaptureFieldKeys.ISSUE_DATE,
        CaptureFieldKeys.EXPIRY_DATE,
        CaptureFieldKeys.COVERAGE_TYPE,
        CaptureFieldKeys.PROVIDER,
        CaptureFieldKeys.PROVIDER_TAX_ID,
        CaptureFieldKeys.PROVIDER_PHONE,
        CaptureFieldKeys.POLICY_NUMBER,
        CaptureFieldKeys.POLICYHOLDER,
        CaptureFieldKeys.POLICYHOLDER_PERSONAL_NUMBER,
        CaptureFieldKeys.BONUS_MALUS_CLASS,
        CaptureFieldKeys.INSURED_SUM,
        CaptureFieldKeys.INSURED_ADDRESS,
        CaptureFieldKeys.CLAIMS_PHONE,
        CaptureFieldKeys.LICENSE_PLATE,
        CaptureFieldKeys.VIN,
        CaptureFieldKeys.MAKE,
        CaptureFieldKeys.MODEL,
        CaptureFieldKeys.FIRST_REGISTRATION_DATE,
        CaptureFieldKeys.CIV_NUMBER,
        CaptureFieldKeys.ODOMETER,
        CaptureFieldKeys.SERVICE_KIND,
        CaptureFieldKeys.CLIENT_CODE,
        CaptureFieldKeys.CONTRACT_NUMBER,
        CaptureFieldKeys.POD_CODE,
        CaptureFieldKeys.CLC_CODE,
        CaptureFieldKeys.PLACE_CODE,
        CaptureFieldKeys.PHONE_NUMBER,
        CaptureFieldKeys.ACCOUNT,
        CaptureFieldKeys.SUPPLY_ADDRESS,
        CaptureFieldKeys.START_DATE,
        CaptureFieldKeys.MINIMUM_MONTHS,
        CaptureFieldKeys.MINIMUM_PERIOD_END,
        CaptureFieldKeys.MONTHLY_PRICE,
        CaptureFieldKeys.DIRECT_DEBIT,
        CaptureFieldKeys.METER_INDEX,
        CaptureFieldKeys.METER_READING,
        CaptureFieldKeys.INVOICE_NUMBER,
        CaptureFieldKeys.DUE_DATE,
        CaptureFieldKeys.TOTAL,
        CaptureFieldKeys.PAYMENT_CODE,
        CaptureFieldKeys.RETAILER,
        CaptureFieldKeys.PRODUCT_NAME,
        CaptureFieldKeys.SERIAL_NUMBER,
        CaptureFieldKeys.PURCHASE_DATE,
        CaptureFieldKeys.PURCHASE_PRICE,
        CaptureFieldKeys.WARRANTY_MONTHS,
        CaptureFieldKeys.WARRANTY_UNTIL,
        CaptureFieldKeys.PET_NAME,
        CaptureFieldKeys.MICROCHIP,
        CaptureFieldKeys.VACCINE_NAME,
        CaptureFieldKeys.NEXT_DOSE_DATE,
    )

    private val hiddenInReview: Set<String> = setOf(
        CaptureFieldKeys.DOCUMENT_CODE,
        CaptureFieldKeys.ISSUING_COUNTRY,
        CaptureFieldKeys.LINE_ITEMS,
        CaptureFieldKeys.PREVIOUS_METER_INDEX,
        CaptureFieldKeys.VALIDITY_PERIOD,
        CaptureFieldKeys.RENEWED_POLICY,
    )

    fun isShownInReview(key: String): Boolean = key !in hiddenInReview

    fun defaultTitle(kind: CaptureDocumentKind, fields: Map<String, CaptureValue>): String =
        kind.profile.defaultTitle(fields)

    fun kindTitle(kind: CaptureDocumentKind): String = kind.profile.title

    fun sectionName(
        kind: CaptureDocumentKind,
        fields: Map<String, CaptureValue>,
        holder: String?,
        title: String,
    ): String = when (val rule = kind.profile.sectionName) {
        SectionNameRule.Title -> title
        SectionNameRule.Holder -> holder?.trim()?.takeIf { it.isNotEmpty() } ?: title
        SectionNameRule.Vehicle -> {
            val makeModel = listOfNotNull(
                fields[CaptureFieldKeys.MAKE]?.text?.trim()?.takeIf { it.isNotEmpty() },
                fields[CaptureFieldKeys.MODEL]?.text?.trim()?.takeIf { it.isNotEmpty() },
            ).joinToString(" ")
            makeModel.ifEmpty {
                fields[CaptureFieldKeys.LICENSE_PLATE]?.text?.trim()?.takeIf { it.isNotEmpty() } ?: "Mașina"
            }
        }
        SectionNameRule.Subscription -> SubscriptionNaming.name(
            provider = fields[CaptureFieldKeys.PROVIDER]?.text,
            serviceKeyOrLabel = fields[CaptureFieldKeys.SERVICE_KIND]?.text,
        )
        SectionNameRule.Pet -> fields[CaptureFieldKeys.PET_NAME]?.text?.trim()?.takeIf { it.isNotEmpty() } ?: "Animalul"
        is SectionNameRule.Fixed -> rule.value
    }

    fun factRole(captureKey: String): BlueprintFactRole? = when (captureKey) {
        CaptureFieldKeys.PROVIDER -> BlueprintFactRole.INSURER
        CaptureFieldKeys.POLICY_NUMBER -> BlueprintFactRole.POLICY_NUMBER
        CaptureFieldKeys.CLAIMS_PHONE -> BlueprintFactRole.CLAIMS_PHONE
        CaptureFieldKeys.POLICYHOLDER -> BlueprintFactRole.POLICYHOLDER
        CaptureFieldKeys.INSURED_SUM -> BlueprintFactRole.INSURED_SUM
        else -> null
    }

    /** Resolves which stored [Asset] field key holds [captureKey], or null when only kept as history/deadline. */
    fun fieldKey(
        captureKey: String,
        templateKey: String?,
        role: Role?,
        blueprint: ObligationBlueprint? = null,
        isPersonalDocument: Boolean = role == Role.PERSONAL_DOCUMENT || templateKey == BuiltInTemplates.Key.DOCUMENTS,
    ): String? {
        val factKey = if (blueprint != null) {
            factRole(captureKey)?.let { blueprint.factFields?.field(it) }
        } else {
            null
        }
        return factKey ?: when {
            isPersonalDocument -> personalDocumentFieldKey(captureKey)
            role == Role.SUBSCRIPTION || templateKey == BuiltInTemplates.Key.SUBSCRIPTION ->
                subscriptionFieldKey(captureKey)
            role == Role.HOME || templateKey == BuiltInTemplates.Key.HOME -> homeFieldKey(captureKey)
            role == Role.VEHICLE || templateKey == BuiltInTemplates.Key.VEHICLE -> vehicleFieldKey(captureKey)
            templateKey == BuiltInTemplates.Key.PET -> petFieldKey(captureKey)
            templateKey == BuiltInTemplates.Key.PURCHASE -> purchaseFieldKey(captureKey)
            else -> null
        }
    }

    private fun personalDocumentFieldKey(captureKey: String): String? = when (captureKey) {
        CaptureFieldKeys.DOCUMENT_NUMBER -> DocumentFields.NUMBER
        CaptureFieldKeys.ISSUE_DATE -> DocumentFields.ISSUE_DATE
        CaptureFieldKeys.EXPIRY_DATE -> DocumentFields.EXPIRY
        CaptureFieldKeys.ISSUER -> DocumentFields.ISSUER
        CaptureFieldKeys.PERSONAL_NUMBER -> DocumentFields.PERSONAL_NUMBER
        CaptureFieldKeys.NATIONALITY -> DocumentFields.NATIONALITY
        CaptureFieldKeys.BIRTH_DATE -> DocumentFields.BIRTH_DATE
        CaptureFieldKeys.SEX -> DocumentFields.SEX
        CaptureFieldKeys.LICENCE_CATEGORIES -> DocumentFields.CATEGORIES
        CaptureFieldKeys.RECORD_RESULT -> DocumentFields.RECORD_RESULT
        CaptureFieldKeys.CARD_LAST_FOUR -> DocumentFields.CARD_LAST_FOUR
        CaptureFieldKeys.CARD_NETWORK -> DocumentFields.CARD_NETWORK
        CaptureFieldKeys.LICENSE_PLATE -> DocumentFields.VEHICLE_PLATE
        else -> null
    }

    private fun vehicleFieldKey(captureKey: String): String? = when (captureKey) {
        CaptureFieldKeys.LICENSE_PLATE -> VehicleFields.PLATE
        CaptureFieldKeys.VIN -> VehicleFields.VIN
        CaptureFieldKeys.MAKE -> VehicleFields.MAKE
        CaptureFieldKeys.MODEL -> VehicleFields.MODEL
        CaptureFieldKeys.CIV_NUMBER -> VehicleFields.CIV
        CaptureFieldKeys.ODOMETER -> VehicleFields.ODOMETER
        CaptureFieldKeys.FIRST_REGISTRATION_DATE -> VehicleFields.YEAR
        else -> null
    }

    private fun homeFieldKey(captureKey: String): String? = when (captureKey) {
        CaptureFieldKeys.INSURED_ADDRESS, CaptureFieldKeys.SUPPLY_ADDRESS -> HomeFields.ADDRESS
        CaptureFieldKeys.POD_CODE -> HomeFields.POD
        CaptureFieldKeys.CLC_CODE -> HomeFields.CLC
        else -> null
    }

    private fun subscriptionFieldKey(captureKey: String): String? = when (captureKey) {
        CaptureFieldKeys.PROVIDER -> SubscriptionFields.PROVIDER
        CaptureFieldKeys.SERVICE_KIND -> SubscriptionFields.SERVICE
        CaptureFieldKeys.CLIENT_CODE -> SubscriptionFields.CLIENT_CODE
        CaptureFieldKeys.CONTRACT_NUMBER -> SubscriptionFields.CONTRACT_NUMBER
        CaptureFieldKeys.POD_CODE -> SubscriptionFields.POD
        CaptureFieldKeys.CLC_CODE -> SubscriptionFields.CLC
        CaptureFieldKeys.PLACE_CODE -> SubscriptionFields.PLACE_CODE
        CaptureFieldKeys.PHONE_NUMBER -> SubscriptionFields.PHONE_NUMBER
        CaptureFieldKeys.ACCOUNT -> SubscriptionFields.ACCOUNT
        CaptureFieldKeys.START_DATE -> SubscriptionFields.START_DATE
        CaptureFieldKeys.MONTHLY_PRICE -> SubscriptionFields.PRICE
        CaptureFieldKeys.MINIMUM_MONTHS -> SubscriptionFields.MINIMUM_MONTHS
        CaptureFieldKeys.MINIMUM_PERIOD_END -> SubscriptionFields.MINIMUM_UNTIL
        CaptureFieldKeys.DIRECT_DEBIT -> SubscriptionFields.DIRECT_DEBIT
        CaptureFieldKeys.TOTAL -> SubscriptionFields.LAST_BILL
        else -> null
    }

    private fun petFieldKey(captureKey: String): String? = when (captureKey) {
        CaptureFieldKeys.MICROCHIP -> PetFields.MICROCHIP
        CaptureFieldKeys.DOCUMENT_NUMBER -> PetFields.PASSPORT
        else -> null
    }

    private fun purchaseFieldKey(captureKey: String): String? = when (captureKey) {
        CaptureFieldKeys.MODEL -> PurchaseFieldKeys.MODEL
        CaptureFieldKeys.SERIAL_NUMBER -> PurchaseFieldKeys.SERIAL
        CaptureFieldKeys.WARRANTY_MONTHS -> PurchaseFieldKeys.WARRANTY_MONTHS
        CaptureFieldKeys.WARRANTY_UNTIL -> PurchaseFieldKeys.WARRANTY_UNTIL
        else -> null
    }

    /** Converts a [CaptureValue] for [captureKey] into a stored [FieldValue] matching the field's [definition]. */
    fun fieldValue(
        captureKey: String,
        value: CaptureValue,
        definition: FieldDefinition? = null,
        citizenship: Citizenship = TravelData.builtIn.citizenship,
    ): FieldValue? = when {
        captureKey == CaptureFieldKeys.NATIONALITY ->
            (value.text?.let(citizenship::keyForNationality) ?: value.text)?.let(FieldValue::Text)
        captureKey == CaptureFieldKeys.BONUS_MALUS_CLASS ->
            (BonusMalusClass.key(value.text) ?: value.text)?.let(FieldValue::Text)
        captureKey == CaptureFieldKeys.CARD_LAST_FOUR ->
            (value.text?.let(PaymentCardNumbers::lastFourOf) ?: value.text)?.let(FieldValue::Text)
        captureKey == CaptureFieldKeys.FIRST_REGISTRATION_DATE && definition?.key == VehicleFields.YEAR ->
            (value.day?.year ?: value.text?.toIntOrNull())?.let { FieldValue.Number(it.toDouble()) }
        else -> convertStandardValue(captureKey, value, definition)
    }

    private fun convertStandardValue(
        captureKey: String,
        value: CaptureValue,
        definition: FieldDefinition?,
    ): FieldValue? = when (value) {
        is CaptureValue.Text -> convertTextValue(captureKey, value.value, definition)
        is CaptureValue.Day -> FieldValue.Day(value.value)
        is CaptureValue.MoneyValue -> FieldValue.Amount(value.value)
        is CaptureValue.NumberValue -> FieldValue.Number(
            if (definition?.type == "integer") value.value.toInt().toDouble() else value.value.toDouble(),
        )
        is CaptureValue.Metric -> FieldValue.Number(value.value.toDouble())
        is CaptureValue.LineItems -> null
    }

    private fun convertTextValue(captureKey: String, text: String, definition: FieldDefinition?): FieldValue? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        return when {
            captureKey == CaptureFieldKeys.DIRECT_DEBIT -> {
                val folded = RomanianText.fold(trimmed)
                FieldValue.Toggle(folded in setOf("da", "true", "activ", "activat"))
            }
            definition?.type == "integer" -> trimmed.toIntOrNull()?.let { FieldValue.Number(it.toDouble()) }
            definition?.type == "number" ->
                (RomanianNumber.read(trimmed, NumberKind.METER_INDEX) as? RomanianNumber.Outcome.Read)
                    ?.reading?.value?.toDouble()?.let(FieldValue::Number)
            else -> {
                val optionMatch = definition?.options?.firstOrNull { opt ->
                    opt.key == trimmed || RomanianText.compact(opt.label) == RomanianText.compact(trimmed)
                }
                FieldValue.Text(optionMatch?.key ?: trimmed)
            }
        }
    }

    fun holderName(fields: Map<String, CaptureValue>): String? {
        val explicit = fields[CaptureFieldKeys.HOLDER_NAME]?.text?.trim()?.takeIf { it.isNotEmpty() }
        if (explicit != null) return titleCased(explicit)
        val surname = fields[CaptureFieldKeys.SURNAME]?.text?.trim()?.takeIf { it.isNotEmpty() }
        val given = fields[CaptureFieldKeys.GIVEN_NAMES]?.text?.trim()?.takeIf { it.isNotEmpty() }
        val combined = listOfNotNull(given, surname).joinToString(" ").trim()
        return combined.takeIf { it.isNotEmpty() }?.let(::titleCased)
    }

    fun titleCased(text: String): String =
        text.trim().split(UnicodePattern.regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ") { word ->
            word.lowercase().replaceFirstChar { it.titlecase() }
        }

    /** The member a holder's document belongs to, by the one rule ([MemberNames.matching]). */
    fun matchingMember(holderSurname: String?, holder: String?, members: List<Asset>): Asset? {
        val name = holder?.takeIf { it.isNotBlank() } ?: return null
        val id = MemberNames.matching(holderSurname, name, members.map { it.id to it.name }) ?: return null
        return members.firstOrNull { it.id == id }
    }

    fun choices(
        captureKey: String,
        template: CategoryTemplate? = null,
        documentTypes: DocumentTypeCatalog = DocumentTypeCatalog.builtIn,
        citizenship: Citizenship = TravelData.builtIn.citizenship,
    ): List<ChoiceOption> = when (captureKey) {
        CaptureFieldKeys.COVERAGE_TYPE -> InsuranceCover.options.map { ChoiceOption(it.key, it.label) }
        CaptureFieldKeys.BONUS_MALUS_CLASS -> BonusMalusClass.options
        CaptureFieldKeys.SERVICE_KIND -> ServiceKind.services.map { ChoiceOption(it.key, it.label) }
        CaptureFieldKeys.NATIONALITY -> citizenship.options.map { ChoiceOption(it.key, it.label) }
        CaptureFieldKeys.DOCUMENT_VARIANT -> documentTypes.variants.map { ChoiceOption(it.key, it.label) }
        else -> template?.keptSections?.items.orEmpty()
            .flatMap { it.fields }
            .firstOrNull { it.key == captureKey }
            ?.options
            .orEmpty()
    }

    fun fieldDefinitions(template: CategoryTemplate?): Map<String, FieldDefinition> =
        template?.keptSections?.items.orEmpty()
            .flatMap { it.fields }
            .associateBy { it.key }

    fun displayText(key: String, value: CaptureValue): String = when (value) {
        is CaptureValue.Text -> when (key) {
            CaptureFieldKeys.COVERAGE_TYPE -> InsuranceCover.label(value.value) ?: value.value
            CaptureFieldKeys.SERVICE_KIND -> ServiceKind.service(value.value)?.label ?: value.value
            CaptureFieldKeys.BONUS_MALUS_CLASS -> BonusMalusClass.label(value.value) ?: value.value
            else -> value.value
        }
        is CaptureValue.Day -> value.value.isoString
        is CaptureValue.MoneyValue -> value.value.toString()
        is CaptureValue.NumberValue -> value.value.stripTrailingZeros().toPlainString()
        is CaptureValue.Metric -> "${value.value.stripTrailingZeros().toPlainString()} ${value.unit.key}"
        is CaptureValue.LineItems -> "${value.items.size}"
    }
}
