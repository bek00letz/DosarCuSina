package com.ar.dosarcusina.core.capture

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
     * The fields a personal document of this kind carries that a reading of it lacks, in the order
     * its templates list them: what a second look at its photo is for. Empty for any other kind,
     * whose expected fields are what a model is asked, not what every one of its papers prints.
     */
    fun missingExpectedFields(kind: CaptureDocumentKind, fields: List<CaptureField>): List<String> {
        if (!kind.isIdentityDocument) return emptyList()
        val read = fields.mapTo(HashSet()) { it.key }
        return kind.profile.expectedKeys.filterNot { it in read }
    }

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
