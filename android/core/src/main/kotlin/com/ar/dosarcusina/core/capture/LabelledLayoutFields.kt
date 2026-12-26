package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.values.MeasurementUnit
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.core.values.NumberKind
import com.ar.dosarcusina.core.values.RomanianText
import com.ar.dosarcusina.core.values.TextRules

/**
 * Field-typed reading extension for [LabelledLayout]. A text counts only where it passes the field's own check
 * ([CaptureFieldRules.checked]), so a label with something else beside it reads nothing.
 */
internal object LabelledLayoutFields {
    private val VALUE_SEPARATORS = setOf(':', ';', '=', '|', '-', '\u2013', '\u2014')

    fun trimValueSeparators(value: String): String =
        TextRules.trimming(value) { cp ->
            TextRules.isWhitespace(cp) || cp.toChar() in VALUE_SEPARATORS
        }

    fun <Key> field(
        layout: LabelledLayout<Key>,
        key: Key,
        asField: String,
        kind: CaptureDocumentKind,
        window: DateWindow,
        currency: String,
        confidence: Double,
    ): CaptureField? {
        val shape = CompositeValue.shape(asField, kind)
        if (shape != null) {
            val found = layout.composite(shape, key) ?: return null
            return CaptureField(
                key = asField,
                value = CaptureValue.Text(found.value),
                confidence = minOf(confidence, found.quality.confidence),
                sourceText = found.source,
                tier = CaptureTier.HEURISTIC,
            )
        }
        for (found in layout.allCandidates(key)) {
            val (value, ambiguous) = extractValue(asField, found, window, currency) ?: continue
            return CaptureField(
                key = asField,
                value = value,
                confidence = CaptureAnalyzer.confidence(confidence, ambiguous),
                sourceText = found.source,
                tier = CaptureTier.HEURISTIC,
            )
        }
        return null
    }

    private fun <Key> extractValue(
        fieldKey: String,
        found: LabelledLayout.Found<Key>,
        window: DateWindow,
        currency: String,
    ): Pair<CaptureValue, Boolean>? = when (ModelQuestions.format(fieldKey)) {
        ModelFieldFormat.DATE -> {
            val line = found.lines.firstOrNull() ?: found.label.line
            RomanianFieldExtractor.dates(found.folded, line, window).firstOrNull()
                ?.let { CaptureValue.Day(it.day) to false }
        }
        ModelFieldFormat.MONEY -> {
            val stated = RomanianFieldExtractor.statedAmount(RomanianFieldExtractor.amounts(found.folded))
            stated?.let {
                val curr = RomanianFieldExtractor.currency(found.folded) ?: currency
                CaptureValue.MoneyValue(Money(it.amount, curr)) to it.isAmbiguous
            }
        }
        ModelFieldFormat.METER_INDEX, ModelFieldFormat.INTEGER -> extractNumeric(fieldKey, found)
        ModelFieldFormat.PHONE ->
            RomanianFieldExtractor.phones(found.folded).firstOrNull()
                ?.let { CaptureFieldRules.checked(fieldKey, it) }
                ?.let { CaptureValue.Text(it) to false }
        ModelFieldFormat.TEXT, ModelFieldFormat.DOCUMENT_NUMBER, ModelFieldFormat.PLATE ->
            trimValueSeparators(found.value)
                .takeIf { RomanianText.compact(it).length >= CaptureLessonLearner.SHORTEST_TEXT }
                ?.let { CaptureFieldRules.checked(fieldKey, it) }
                ?.let { CaptureValue.Text(it) to false }
        else -> null
    }

    private fun <Key> extractNumeric(
        fieldKey: String,
        found: LabelledLayout.Found<Key>,
    ): Pair<CaptureValue, Boolean>? {
        if (ModelQuestions.format(fieldKey) == ModelFieldFormat.METER_INDEX) {
            return BillReader.meterNumber(found.folded)?.let { CaptureValue.NumberValue(it.value) to it.needsCheck }
        }
        val km = fieldKey == CaptureFieldKeys.ODOMETER
        val num = RomanianFieldExtractor.numbers(
            found.folded,
            if (km) NumberKind.KILOMETRES else NumberKind.COUNT,
        ).firstOrNull()
        return num?.let { (reading, _) ->
            val v = if (km) CaptureValue.Metric(reading.value, MeasurementUnit.KILOMETRES)
            else CaptureValue.NumberValue(reading.value)
            v to reading.needsCheck
        }
    }
}
