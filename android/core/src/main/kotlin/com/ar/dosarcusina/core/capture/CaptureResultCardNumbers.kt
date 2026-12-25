@file:Suppress("MatchingDeclarationName")

package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.text.PaymentCardNumbers

/** Card-number masking across capture results and models, backed by [PaymentCardNumbers]. */
class CaptureCardMask(kind: CaptureDocumentKind, readValues: List<Pair<String, CaptureValue>>) {
    val strict: Boolean = kind == CaptureDocumentKind.BANK_CARD
    val kept: PaymentCardNumbers.KeptWhole =
        if (strict) PaymentCardNumbers.KeptWhole.NOTHING else keptWhole(readValues)

    fun text(value: String): String = PaymentCardNumbers.redact(value, strict = strict, keeping = kept)

    fun showsCardNumber(text: String): Boolean = PaymentCardNumbers.containsCardNumber(text, keeping = kept)

    companion object {
        fun keptWhole(values: List<Pair<String, CaptureValue>>): PaymentCardNumbers.KeptWhole =
            PaymentCardNumbers.KeptWhole.typed(
                values.mapNotNull { (key, value) ->
                    val type = typeKeptWhole(key) ?: return@mapNotNull null
                    val text = value.text ?: return@mapNotNull null
                    PaymentCardNumbers.TypedText(text, type)
                },
            )

        fun typeKeptWhole(fieldKey: String): String? =
            if (fieldKey == CaptureFieldKeys.MICROCHIP) PaymentCardNumbers.FieldTypes.MICROCHIP else null
    }
}

val CaptureResult.showsCardNumber: Boolean
    get() {
        if (showedCardNumber) return true
        val mask = CaptureCardMask(kind, allReadValues())
        return mask.showsCardNumber(recognizedText) || mask.showsCardNumber(source?.text ?: "")
    }

fun CaptureResult.photoIsOnRequest(asKind: CaptureDocumentKind = kind): Boolean =
    asKind.profile.photoIsOptIn || showsCardNumber

fun CaptureResult.withoutCardNumbers(): CaptureResult {
    val mask = CaptureCardMask(kind, allReadValues())
    val strict = mask.strict
    val kept = mask.kept
    val showed = showsCardNumber
    return copy(
        fields = fields.map { it.withoutCardNumbers(strict, kept) },
        recognizedText = mask.text(recognizedText),
        fieldAlternatives = fieldAlternatives.map { alt ->
            CaptureFieldAlternative(
                key = alt.key,
                alternative = CaptureAlternative(
                    alt.alternative.value.withoutCardNumbers(alt.key, strict),
                    alt.alternative.source,
                ),
            )
        },
        source = source?.let { src ->
            src.copy(
                text = mask.text(src.text),
                pages = src.pages.map { page -> page.map { it.copy(text = mask.text(it.text)) } },
                modelFields = src.modelFields.map { it.withoutCardNumbers(strict, kept) },
                aiFields = src.aiFields?.map { it.withoutCardNumbers(strict, kept) },
            )
        },
        showedCardNumber = showed,
    )
}

private fun CaptureResult.allReadValues(): List<Pair<String, CaptureValue>> {
    val readers = fields + (source?.modelFields ?: emptyList()) + (source?.aiFields ?: emptyList())
    return readers.map { it.key to it.value } + fieldAlternatives.map { it.key to it.alternative.value }
}

private fun CaptureField.withoutCardNumbers(
    strict: Boolean,
    kept: PaymentCardNumbers.KeptWhole,
): CaptureField = copy(
    value = value.withoutCardNumbers(key, strict),
    sourceText = sourceText?.let { PaymentCardNumbers.redact(it, strict = strict, keeping = kept) },
)

/** The value of [key] with card numbers in its words masked, strictly on a bank card; a microchip stays whole. */
fun CaptureValue.withoutCardNumbers(key: String, strict: Boolean): CaptureValue = when (this) {
    is CaptureValue.Text -> when {
        key == CaptureFieldKeys.CARD_LAST_FOUR ->
            PaymentCardNumbers.lastFourOf(value)?.let { CaptureValue.Text(it) } ?: this
        !strict && PaymentCardNumbers.keepsWhole(value, CaptureCardMask.typeKeptWhole(key)) -> this
        else -> CaptureValue.Text(PaymentCardNumbers.redact(value, strict = strict))
    }
    is CaptureValue.LineItems -> CaptureValue.LineItems(
        items.map { item ->
            item.copy(description = PaymentCardNumbers.redact(item.description, strict = strict))
        },
    )
    else -> this
}
