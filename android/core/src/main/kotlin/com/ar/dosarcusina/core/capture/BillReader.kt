package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.readings.ReadingBasis
import com.ar.dosarcusina.core.text.TextPattern
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.NumberKind
import com.ar.dosarcusina.core.values.NumberOrigin
import com.ar.dosarcusina.core.values.RomanianNumber

/** Reads utility bill fields (issue date, due date, meter index & reading basis, payment code). */
@Suppress("MagicNumber")
object BillReader {
    const val USUAL_PAYMENT_MONTHS = 2
    const val SHORTEST_PAYMENT_CODE = 6

    fun fields(
        text: CaptureText,
        window: DateWindow = DateWindow.aroundToday,
        labels: List<Pair<String, List<String>>> = CaptureCatalog.builtIn.billLabels,
    ): List<CaptureField> {
        val layout = layout(text, labels)
        val result = mutableListOf<CaptureField>()
        val issued = layout.day(CaptureFieldKeys.ISSUE_DATE, window)
        if (issued != null) {
            result.add(field(CaptureFieldKeys.ISSUE_DATE, CaptureValue.Day(issued.first), 0.7, issued.second))
        }
        dueDate(text, layout, issued?.first, window)?.let { result.add(it) }
        meterIndex(layout)?.let { idx ->
            result.add(idx)
            readingBasis(text, layout)?.let { result.add(it) }
        }
        paymentCode(text, layout)?.let { result.add(it) }
        return result
    }

    fun layout(
        text: CaptureText,
        labels: List<Pair<String, List<String>>> = CaptureCatalog.builtIn.billLabels,
    ): LabelledLayout<String> = LabelledLayout.ofWords(text, labels)

    private fun dueDate(
        text: CaptureText,
        layout: LabelledLayout<String>,
        issued: CalendarDay?,
        window: DateWindow,
    ): CaptureField? {
        val labelled = layout.day(CaptureFieldKeys.DUE_DATE, window)
        val guess = if (labelled == null && issued != null) {
            val latest = issued.printedAddingMonths(USUAL_PAYMENT_MONTHS)
            if (latest != null) {
                RomanianFieldExtractor.allDates(text, window)
                    .filter { it.day > issued && it.day <= latest }
                    .maxByOrNull { it.day }
            } else {
                null
            }
        } else {
            null
        }
        return when {
            labelled != null -> field(
                CaptureFieldKeys.DUE_DATE,
                CaptureValue.Day(labelled.first),
                0.75,
                labelled.second,
            )
            guess != null -> field(
                CaptureFieldKeys.DUE_DATE,
                CaptureValue.Day(guess.day),
                CaptureField.CHECK_THRESHOLD - 0.15,
                text.original[guess.line],
            )
            else -> null
        }
    }

    fun meterIndex(layout: LabelledLayout<String>): CaptureField? {
        val readings = layout.allFound(CaptureFieldKeys.METER_INDEX).mapNotNull { found ->
            meterNumber(found.folded)?.let { it to found.source }
        }
        val first = readings.firstOrNull() ?: return null
        val (reading, source) = first
        val twoValues = readings.any { it.first.value != reading.value }
        val prev = previousIndex(layout)
        val lower = prev != null && reading.value < prev.value
        val confidence = CaptureAnalyzer.confidence(0.75, reading.needsCheck || twoValues || lower)
        return field(CaptureFieldKeys.METER_INDEX, CaptureValue.NumberValue(reading.value), confidence, source)
    }

    fun previousIndex(layout: LabelledLayout<String>): RomanianNumber.Reading? =
        layout.allFound(CaptureFieldKeys.PREVIOUS_METER_INDEX).firstNotNullOfOrNull { meterNumber(it.folded) }

    fun meterNumber(folded: String): RomanianNumber.Reading? = meterNumberAndRest(folded)?.first

    private fun meterNumberAndRest(folded: String): Pair<RomanianNumber.Reading, String>? {
        val dates = RomanianFieldExtractor.dates(folded, 0).map { it.range }
        val numbers = TextPattern.matches("(?<![\\d.,])(\\d+(?:[.,]\\d+)*)(?!\\d)", folded)
        val first = numbers.firstOrNull { m -> dates.none { it.first <= m.range.last && m.range.first <= it.last } }
            ?: return null
        val raw = first[1] ?: return null
        val outcome = RomanianNumber.read(raw, NumberKind.METER_INDEX, NumberOrigin.DOCUMENT)
            as? RomanianNumber.Outcome.Read ?: return null
        return outcome.reading to folded.substring(first.range.last + 1)
    }

    fun readingBasis(text: CaptureText, layout: LabelledLayout<String>): CaptureField? {
        val cues = CaptureDocumentKind.UTILITY_INVOICE.profile.meterReadingCues ?: return null
        // The first place the index is printed with a number says how it was taken; one without a
        // number is passed over (iOS `readingBasis`).
        val fromIndex = layout.allFound(CaptureFieldKeys.METER_INDEX).firstNotNullOfOrNull { found ->
            meterNumberAndRest(found.folded)?.let { found to it.second }
        }?.let { (found, rest) ->
            val label = text.folded[found.label.line].substring(found.label.start, found.label.end)
            MeterReadingCues.basis(cues, "$label $rest", rest)?.let { basis ->
                field(CaptureFieldKeys.METER_READING, CaptureValue.Text(basis.raw), 0.75, found.source)
            }
        }
        val fromReading = if (fromIndex == null) {
            layout.allFound(CaptureFieldKeys.METER_READING).firstNotNullOfOrNull { found ->
                MeterReadingCues.basis(cues, found.folded, found.folded)?.let { basis ->
                    field(CaptureFieldKeys.METER_READING, CaptureValue.Text(basis.raw), 0.7, found.source)
                }
            }
        } else {
            null
        }
        return fromIndex ?: fromReading ?: MeterReadingCues.regularisationLine(cues, text)?.let { line ->
            field(CaptureFieldKeys.METER_READING, CaptureValue.Text(ReadingBasis.READ.raw), 0.7, text.original[line])
        }
    }

    private fun paymentCode(text: CaptureText, layout: LabelledLayout<String>): CaptureField? {
        val labelled = layout.allFound(CaptureFieldKeys.PAYMENT_CODE).firstNotNullOfOrNull { found ->
            ContractReader.code(found.value)?.takeIf { it.length >= SHORTEST_PAYMENT_CODE }?.let { code ->
                field(CaptureFieldKeys.PAYMENT_CODE, CaptureValue.Text(code), 0.7, found.source)
            }
        }
        val minD = CaptureBarcode.MIN_PAYMENT_DIGITS
        val maxD = CaptureBarcode.MAX_PAYMENT_DIGITS
        val runPat = "(?<![\\d.,])(\\d{$minD,$maxD})(?![\\d.,])"
        val bare = if (labelled == null) {
            text.original.firstNotNullOfOrNull { line ->
                TextPattern.first(runPat, line)?.get(1)?.let { digits ->
                    field(CaptureFieldKeys.PAYMENT_CODE, CaptureValue.Text(digits), 0.6, line)
                }
            }
        } else {
            null
        }
        return labelled ?: bare
    }

    private fun field(key: String, value: CaptureValue, confidence: Double, source: String?) =
        CaptureField(key, value, confidence, source, CaptureTier.HEURISTIC)
}

internal object MeterReadingCues {
    fun basis(cues: MeterReadingCuesData, saidBy: String, marksAtStart: String): ReadingBasis? {
        val estimated = cues.estimatedWords.any { CaptureText.containsWord(it, saidBy) } ||
            startsWith(cues.estimatedMarks, marksAtStart)
        val read = cues.readWords.any { CaptureText.containsWord(it, saidBy) } ||
            startsWith(cues.readMarks, marksAtStart)
        return when {
            estimated && !read -> ReadingBasis.ESTIMATED
            read && !estimated -> ReadingBasis.READ
            else -> null
        }
    }

    fun mentions(cues: MeterReadingCuesData, basis: ReadingBasis, text: CaptureText): Boolean = when (basis) {
        ReadingBasis.ESTIMATED -> cues.estimatedWords.any { text.containsWord(it) }
        ReadingBasis.READ -> cues.readWords.any { text.containsWord(it) } || regularisationLine(cues, text) != null
    }

    fun regularisationLine(cues: MeterReadingCuesData, text: CaptureText): Int? =
        text.folded.indices.firstOrNull { idx ->
            val line = text.folded[idx]
            val bare = line.trim { it.isWhitespace() || !it.isLetterOrDigit() }
            bare in cues.regularisationHeadings || cues.regularisationWords.any { CaptureText.containsWord(it, line) }
        }

    private fun startsWith(marks: List<String>, text: String): Boolean {
        val alts = marks.joinToString("|") { Regex.escape(it) }
        return TextPattern.first("^[\\s\\-\u2013:]*[(\\[]?\\s*(?:$alts)\\s*[)\\]]?(?![\\p{L}\\d])", text) != null
    }
}
