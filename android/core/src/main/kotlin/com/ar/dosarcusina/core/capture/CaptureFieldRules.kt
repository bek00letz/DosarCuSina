package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.subscriptions.PostalAddress
import com.ar.dosarcusina.core.subscriptions.SubscriptionCode
import java.math.BigDecimal

/** Field allowlists and line-item pruning rules applied after every capture tier. */
object CaptureFieldRules {
    const val LINE_ITEM_MAX_LENGTH = 90
    private const val CHECK_MIN_CONFIDENCE = 0.6

    val personalKeys: Set<String> = setOf(
        CaptureFieldKeys.PERSONAL_NUMBER,
        CaptureFieldKeys.BIRTH_DATE,
        CaptureFieldKeys.SEX,
        CaptureFieldKeys.NATIONALITY,
    )

    val subscriptionKeys: Set<String> = setOf(
        CaptureFieldKeys.SUPPLY_ADDRESS,
        CaptureFieldKeys.DIRECT_DEBIT,
        CaptureFieldKeys.METER_READING,
    )

    val policyKeys: Set<String> = setOf(
        CaptureFieldKeys.POLICYHOLDER,
        CaptureFieldKeys.POLICYHOLDER_PERSONAL_NUMBER,
        CaptureFieldKeys.BONUS_MALUS_CLASS,
        CaptureFieldKeys.INSURED_SUM,
        CaptureFieldKeys.INSURED_ADDRESS,
    )

    val personalDocumentFieldsStatic: Set<String> = setOf(
        CaptureFieldKeys.RECORD_RESULT,
        CaptureFieldKeys.CARD_NETWORK,
        CaptureFieldKeys.CARD_LAST_FOUR,
    )

    fun personalDocumentFields(kind: CaptureDocumentKind): Set<String> {
        val keys = IdentityTemplates.fieldKeys(kind).toMutableSet()
        keys.add(CaptureFieldKeys.HOLDER_NAME)
        keys.add(CaptureFieldKeys.DOCUMENT_VARIANT)
        if (IdentityTemplates.all.any { it.kind == kind && it.machineReadableFormats.isNotEmpty() }) {
            keys.addAll(CaptureAnalyzer.machineReadableKeys)
        }
        return keys
    }

    /**
     * [text] as the field [key] keeps it, or none when it isn't one: the field's own check, the same for whoever
     * read it (a label learned of an issuer, [LabelledLayoutFields]; a model's answer, [ModelAnswerMapper]). The
     * person's own number is a mobile one, written the way the phone reads it („0700 000 000”); an address names a
     * place and is no paragraph; direct debit is a statement that the bill is paid so, never an offer of it. A
     * field with no check of its own keeps the text as it is.
     */
    fun checked(key: String, text: String): String? = when (key) {
        CaptureFieldKeys.PHONE_NUMBER ->
            if (ContractReader.isMobileNumber(text)) ContractReader.displayPhone(text) else null
        CaptureFieldKeys.SUPPLY_ADDRESS ->
            text.takeIf { it.length <= ContractReader.ADDRESS_MAX_LENGTH && PostalAddress.read(it) != null }
        CaptureFieldKeys.DIRECT_DEBIT -> text.takeIf(ContractSupplyReader::statesDirectDebit)
        else -> text
    }

    fun realLineItems(items: List<CaptureLineItem>): List<CaptureLineItem> =
        items.filter { item ->
            val desc = item.description.trim()
            val validAmt = (item.amount?.amount ?: BigDecimal.ZERO) > BigDecimal.ZERO
            desc.length <= LINE_ITEM_MAX_LENGTH && desc.any { it.isLetter() } && (validAmt || item.componentKey != null)
        }

    fun lacksExpectedFields(kind: CaptureDocumentKind, fields: List<CaptureField>): Boolean {
        if (!kind.isIdentityDocument) return false
        val expected = kind.profile.essentialKeys.toSet() +
            setOf(CaptureFieldKeys.PERSONAL_NUMBER, CaptureFieldKeys.BIRTH_DATE, CaptureFieldKeys.GIVEN_NAMES)
        return fields.none { it.key in expected }
    }

    /**
     * The fields every document of [kind] prints that a reading lacks, as the iOS app's
     * `CaptureDocumentKind.missingExpectedFields`: what a second look at its photo is for. A value only
     * guessed at, one the review would ask to check ([CaptureField.needsCheck]: placed by the numbers'
     * order, or failing its format), counts as missed too. Empty for a kind nothing says all of whose
     * papers print a field (an invoice, a bank card).
     */
    fun missingExpectedFields(kind: CaptureDocumentKind, fields: List<CaptureField>): List<String> {
        val read = fields.filterNot { it.needsCheck }.mapTo(HashSet()) { it.key }
        return alwaysPrintedKeys(kind).filterNot { it in read }
    }

    /**
     * The fields every document of [kind] prints, in its templates' order: those every one of its templates reads and
     * marks as always printed ([IdentityTemplateField.alwaysPrinted]), as the iOS app's
     * `IdentityTemplates.alwaysPrintedKeys`. Empty for a kind without templates.
     */
    fun alwaysPrintedKeys(kind: CaptureDocumentKind, catalog: CaptureCatalog = CaptureCatalog.builtIn): List<String> {
        val templates = catalog.identityTemplates.filter { it.kind == kind }
        if (templates.isEmpty()) return emptyList()
        return templates.flatMap { template -> template.fields.flatMap(::keys) }.distinct().filter { key ->
            templates.all { template -> template.fields.any { it.alwaysPrinted && key in keys(it) } }
        }
    }

    /** The keys a template's field reads: a validity printed as one range gives its first day, then its last. */
    private fun keys(field: IdentityTemplateField): List<String> =
        (field.format as? IdentityFormat.DateRange)?.let { listOf(it.startKey, field.key) } ?: listOf(field.key)

    fun isComplete(
        kind: CaptureDocumentKind,
        fields: List<CaptureField>,
        minConfidence: Double = CHECK_MIN_CONFIDENCE,
    ): Boolean {
        val keys = kind.profile.essentialKeys
        if (keys.isEmpty()) return false
        return keys.all { key -> fields.any { it.key == key && it.confidence >= minConfidence } }
    }

    fun keepingServiceCodes(profile: CaptureKindProfile, fields: List<CaptureField>): List<CaptureField> {
        if (profile.filing != CaptureFiling.SUBSCRIPTION) return fields
        val service = fields.firstOrNull { it.key == CaptureFieldKeys.SERVICE_KIND }?.value?.text
        return SubscriptionCode.keeping(
            fields = fields,
            service = service,
            captureKey = { it.key },
            rekeyed = { field, newKey -> field.copy(key = newKey) },
        )
    }
}
