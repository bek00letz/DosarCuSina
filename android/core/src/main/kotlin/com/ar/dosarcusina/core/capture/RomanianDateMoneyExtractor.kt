package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.text.TextPattern
import com.ar.dosarcusina.core.text.UnicodePattern
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.core.values.NumberKind
import com.ar.dosarcusina.core.values.NumberOrigin
import com.ar.dosarcusina.core.values.RomanianNumber
import com.ar.dosarcusina.core.values.RomanianText
import com.ar.dosarcusina.core.values.TextRules
import java.math.BigDecimal

/**
 * Date, money, number, and invoice line-item extractors shared by [RomanianFieldExtractor].
 */
@Suppress("MagicNumber", "TooManyFunctions")
internal object RomanianDateMoneyExtractor {
    data class DateMatch(val day: CalendarDay, val line: Int, val range: IntRange)
    data class AmountMatch(
        val amount: BigDecimal,
        val isAmbiguous: Boolean,
        val range: IntRange,
        val hasCurrency: Boolean = false,
    )

    data class TotalFound(val money: Money, val source: String, val strong: Boolean, val ambiguous: Boolean)
    data class LabelledAmount(val money: Money, val source: String, val ambiguous: Boolean)

    private val monthNames: List<Pair<String, Int>> = listOf(
        "ianuarie" to 1, "februarie" to 2, "martie" to 3, "aprilie" to 4, "mai" to 5, "iunie" to 6,
        "iulie" to 7, "august" to 8, "septembrie" to 9, "octombrie" to 10, "noiembrie" to 11, "decembrie" to 12,
        "ian" to 1, "feb" to 2, "mar" to 3, "apr" to 4, "iun" to 6, "iul" to 7, "aug" to 8,
        "sept" to 9, "sep" to 9, "oct" to 10, "noi" to 11, "nov" to 11, "dec" to 12,
        "jan" to 1, "may" to 5, "jun" to 6, "jul" to 7,
    )
    private val monthNamesUnion: String = monthNames.joinToString("|") { it.first }

    private val romanMonths: Map<String, Int> = mapOf(
        "i" to 1, "ii" to 2, "iii" to 3, "iv" to 4, "v" to 5, "vi" to 6,
        "vii" to 7, "viii" to 8, "ix" to 9, "x" to 10, "xi" to 11, "xii" to 12,
    )

    private const val MIN_DIGIT_ID_LEN = 10
    private const val PLAIN_TOTAL_LABEL = "total"
    private val NOT_THE_TOTAL = listOf("tva", "subtotal", "fara")
    private val DESCRIPTION_TRIM = setOf(' ', '-', ':', '.', '*', '\t')

    const val AMOUNT_PATTERN: String =
        "(?<![\\d.,])(?:(?<=lei|ron|eur)|(?<!\\p{L}))" +
            "(\\d{1,3}(?:\\.\\d{3})+(?:,\\d{1,2})?|\\d{1,3}(?: \\d{3})+,\\d{1,2}|" +
            "\\d{1,3}(?:,\\d{3})+(?:\\.\\d{1,2})?|\\d+(?:[.,]\\d{1,2})?)" +
            "(?!\\d|[.,]\\d)(?:(?=(?:lei|ron|eur|euro)(?!\\p{L}))|(?!\\p{L}))"

    private const val CURRENCY_AFTER = "^\\s*(?:lei|ron|eur|euro|usd|€|\\\$)(?!\\p{L})"

    private fun overlapsAny(ranges: List<DateMatch>, candidate: IntRange): Boolean =
        ranges.any { it.range.first <= candidate.last && candidate.first <= it.range.last }

    fun dates(line: String, index: Int, window: DateWindow = DateWindow.aroundToday): List<DateMatch> {
        val found = mutableListOf<DateMatch>()
        collectIsoDates(line, index, found)
        collectNumericDates(line, index, window, found)
        collectSpacedDates(line, index, found)
        collectRomanAndNamedDates(line, index, window, found)
        return found.sortedBy { it.range.first }
    }

    private fun collectIsoDates(line: String, index: Int, found: MutableList<DateMatch>) {
        TextPattern.matches("(?<!\\d)(\\d{4})-(\\d{2})-(\\d{2})(?!\\d)", line).forEach { m ->
            val y = m[1]?.toIntOrNull()
            val mo = m[2]?.toIntOrNull()
            val d = m[3]?.toIntOrNull()
            if (y != null && mo != null && d != null) {
                printedCalendarDay(y, mo, d)?.let { found.add(DateMatch(it, index, m.range)) }
            }
        }
    }

    private fun collectNumericDates(
        line: String,
        index: Int,
        window: DateWindow,
        found: MutableList<DateMatch>,
    ) {
        val numericPat = "(?<![\\d.])(\\d{1,2})\\s?[./-]\\s?(\\d{1,2})\\s?[./-]\\s?(\\d{4}|\\d{2})(?![\\d])"
        TextPattern.matches(numericPat, line).forEach { m ->
            if (!overlapsAny(found, m.range)) {
                val d = m[1]?.toIntOrNull()
                val mo = m[2]?.toIntOrNull()
                val day = resolveNumericDay(d, mo, m[3], window)
                if (day != null) found.add(DateMatch(day, index, m.range))
            }
        }
    }

    private fun collectSpacedDates(line: String, index: Int, found: MutableList<DateMatch>) {
        val spacedPat = "(?<![\\d.,])(?<!\\d )(0[1-9]|[12]\\d|3[01]) (0[1-9]|1[0-2]) ((?:19|20)\\d{2})(?! ?\\d)"
        TextPattern.matches(spacedPat, line).forEach { m ->
            if (!overlapsAny(found, m.range)) {
                val d = m[1]?.toIntOrNull()
                val mo = m[2]?.toIntOrNull()
                val y = m[3]?.toIntOrNull()
                if (d != null && mo != null && y != null) {
                    printedCalendarDay(y, mo, d)?.let { found.add(DateMatch(it, index, m.range)) }
                }
            }
        }
    }

    private fun collectRomanAndNamedDates(
        line: String,
        index: Int,
        window: DateWindow,
        found: MutableList<DateMatch>,
    ) {
        collectRomanDates(line, index, found)
        collectNamedDates(line, index, found)
        collectBilingualDates(line, index, window, found)
    }

    private fun collectRomanDates(line: String, index: Int, found: MutableList<DateMatch>) {
        val romanPat = "(?<!\\d)(\\d{1,2})[./-](x{0,1}i{1,3}|iv|v|vi{1,3}|ix|x|xi{1,2})[./-](\\d{4})(?!\\d)"
        TextPattern.matches(romanPat, line).forEach { m ->
            val d = m[1]?.toIntOrNull()
            val mo = m[2]?.lowercase()?.let(romanMonths::get)
            val y = m[3]?.toIntOrNull()
            if (d != null && mo != null && y != null) {
                printedCalendarDay(y, mo, d)?.let { found.add(DateMatch(it, index, m.range)) }
            }
        }
    }

    private fun collectNamedDates(line: String, index: Int, found: MutableList<DateMatch>) {
        val namedPat = "(?<!\\d)(\\d{1,2})\\s+($monthNamesUnion)\\.?,?\\s+(\\d{4})(?!\\d)"
        TextPattern.matches(namedPat, line).forEach { m ->
            val d = m[1]?.toIntOrNull()
            val mo = m[2]?.lowercase()?.let { n -> monthNames.firstOrNull { it.first == n }?.second }
            val y = m[3]?.toIntOrNull()
            if (d != null && mo != null && y != null) {
                printedCalendarDay(y, mo, d)?.let { found.add(DateMatch(it, index, m.range)) }
            }
        }
    }

    private fun collectBilingualDates(
        line: String,
        index: Int,
        window: DateWindow,
        found: MutableList<DateMatch>,
    ) {
        val bilingualPat =
            "(?<!\\d)(\\d{1,2})\\s+($monthNamesUnion)\\s*/\\s*(?:$monthNamesUnion)\\.?\\s+(\\d{4}|\\d{2})(?!\\d)"
        TextPattern.matches(bilingualPat, line).forEach { m ->
            if (!overlapsAny(found, m.range)) {
                val d = m[1]?.toIntOrNull()
                val mo = m[2]?.lowercase()?.let { n -> monthNames.firstOrNull { it.first == n }?.second }
                val day = resolveNumericDay(d, mo, m[3], window)
                if (day != null) found.add(DateMatch(day, index, m.range))
            }
        }
    }

    private fun resolveNumericDay(d: Int?, mo: Int?, rawY: String?, window: DateWindow): CalendarDay? {
        val y = rawY?.toIntOrNull()
        return if (d != null && mo != null && y != null) {
            if (rawY.length == 2) window.resolveTwoDigitYear(y, mo, d) else printedCalendarDay(y, mo, d)
        } else {
            null
        }
    }

    fun amount(raw: String): RomanianNumber.Reading? {
        val digits = raw.filterNot { it.isWhitespace() }
        if (digits.all { it.isDigit() } && digits.length >= MIN_DIGIT_ID_LEN) return null
        val outcome = RomanianNumber.read(raw, NumberKind.MONEY, NumberOrigin.DOCUMENT)
        return (outcome as? RomanianNumber.Outcome.Read)?.reading
    }

    fun numbers(line: String, kind: NumberKind): List<Pair<RomanianNumber.Reading, IntRange>> {
        val dateRanges = dates(line, 0).map { it.range }
        return TextPattern.matches("(?<![\\d.,])(\\d+(?:[.,]\\d+)*)(?!\\d)", line).mapNotNull { m ->
            if (dateRanges.any { it.first <= m.range.last && m.range.first <= it.last }) return@mapNotNull null
            val raw = m[1] ?: return@mapNotNull null
            val outcome = RomanianNumber.read(raw, kind, NumberOrigin.DOCUMENT) as? RomanianNumber.Outcome.Read
            outcome?.reading?.let { it to m.range }
        }
    }

    fun amounts(line: String): List<AmountMatch> {
        val dateRanges = dates(line, 0).map { it.range }
        return TextPattern.matches(AMOUNT_PATTERN, line).mapNotNull { m ->
            if (dateRanges.any { it.first <= m.range.last && m.range.first <= it.last }) return@mapNotNull null
            val raw = m[1] ?: return@mapNotNull null
            val reading = amount(raw) ?: return@mapNotNull null
            val tail = line.substring(m.range.last + 1)
            val hasCurrency = TextPattern.first(CURRENCY_AFTER, tail) != null
            AmountMatch(reading.value, reading.needsCheck, m.range, hasCurrency)
        }
    }

    fun currency(line: String): String? = when {
        TextPattern.first("\\b(lei|ron)\\b", line) != null -> "RON"
        line.contains("€") || TextPattern.first("\\beur(o)?\\b", line) != null -> "EUR"
        line.contains("\$") || TextPattern.first("\\busd\\b", line) != null -> "USD"
        else -> null
    }

    fun dominantCurrency(text: CaptureText): String {
        val counts = linkedMapOf<String, Int>()
        for (line in text.folded) currency(line)?.let { counts[it] = (counts[it] ?: 0) + 1 }
        return counts.entries.maxWithOrNull(
            compareBy<Map.Entry<String, Int>> { it.value }
                .thenByDescending { it.key == "RON" }
                .thenBy { it.key },
        )?.key ?: "RON"
    }

    fun total(text: CaptureText, strongLabels: List<String>): TotalFound? {
        val strong = labelledAmount(text, strongLabels)?.let {
            TotalFound(it.money, it.source, strong = true, ambiguous = it.ambiguous)
        }
        val fallback = dominantCurrency(text)
        val plain = if (strong == null) {
            text.lines(listOf(PLAIN_TOTAL_LABEL)).reversed().firstNotNullOfOrNull { idx ->
                val line = text.folded[idx]
                if (NOT_THE_TOTAL.any { CaptureText.containsWord(it, inFolded = line) }) {
                    return@firstNotNullOfOrNull null
                }
                amountNear(idx, listOf(PLAIN_TOTAL_LABEL), text, fallback)?.let { (money, amb) ->
                    TotalFound(money, text.original[idx], strong = false, ambiguous = amb)
                }
            }
        } else {
            null
        }
        return strong ?: plain
    }

    fun labelledAmount(text: CaptureText, labels: List<String>): LabelledAmount? {
        val fallback = dominantCurrency(text)
        for (label in labels) {
            for (idx in text.lines(listOf(label))) {
                amountNear(idx, listOf(label), text, fallback)?.let { (money, amb) ->
                    return LabelledAmount(money, text.original[idx], amb)
                }
            }
        }
        return null
    }

    private fun amountNear(
        index: Int,
        labels: List<String>,
        text: CaptureText,
        fallbackCurrency: String,
    ): Pair<Money, Boolean>? {
        val line = text.folded[index]
        val labelEnd = labels.mapNotNull { l -> line.indexOf(l).takeIf { it >= 0 }?.let { it + l.length } }
            .minOrNull() ?: 0
        val onLine = amounts(line).filter { it.range.first >= labelEnd }
        val stated = onLine.firstOrNull { it.hasCurrency } ?: onLine.lastOrNull()
        if (stated != null) {
            return Money(stated.amount, currency(line) ?: fallbackCurrency) to stated.isAmbiguous
        }
        val nextLine = if (index + 1 < text.folded.size) text.folded[index + 1] else null
        val next = nextLine?.let { amounts(it).firstOrNull() }
        return if (nextLine != null && next != null && standsAlone(next, nextLine)) {
            Money(next.amount, currency(nextLine) ?: fallbackCurrency) to next.isAmbiguous
        } else {
            null
        }
    }

    fun standsAlone(match: AmountMatch, line: String): Boolean {
        val before = line.substring(0, match.range.first)
            .replace(UnicodePattern.regex("(?<!\\p{L})(?:lei|ron|eur|euro|usd)(?!\\p{L})", caseInsensitive = true), "")
        return before.none { it.isLetter() }
    }

    fun lineItems(
        text: CaptureText,
        currency: String,
        resolver: CaptureComponentResolving,
    ): List<CaptureLineItem> {
        val items = mutableListOf<CaptureLineItem>()
        val nonItems = CaptureLexicon.builtIn.nonItemWords.map { RomanianText.Keyword(it) }
        val qtyPat = "(?<![\\w.,])(\\d+(?:[.,]\\d+)?)\\s*(buc|bucati|bucata|l|litri|ore|h|set|kit|x)\\b"
        text.folded.forEachIndexed { index, line ->
            if (nonItems.any { it.isFound(line) }) return@forEachIndexed
            if (RomanianFieldExtractor.personalNumber(CaptureText(text.original[index])) != null) return@forEachIndexed
            val amountMatch = amounts(line).lastOrNull() ?: return@forEachIndexed
            if (amountMatch.amount <= BigDecimal.ZERO) return@forEachIndexed
            var qty: BigDecimal? = null
            var descEnd = amountMatch.range.first
            val qtyMatch = TextPattern.matches(qtyPat, line).lastOrNull()
            if (qtyMatch != null && qtyMatch.range.last + 1 <= amountMatch.range.first) {
                qty = qtyMatch[1]?.let { RomanianNumber.value(it, NumberKind.METER_INDEX, NumberOrigin.DOCUMENT) }
                descEnd = qtyMatch.range.first
            }
            val descPart = line.substring(0, descEnd)
            if (descPart.count { it.isLetter() } < 3) return@forEachIndexed
            val orig = text.original[index]
            val cut = minOf(descPart.length, orig.length)
            val description = orig.substring(0, cut).trim { it in DESCRIPTION_TRIM }
            if (description.isEmpty()) return@forEachIndexed
            items.add(
                CaptureLineItem(
                    description = description,
                    quantity = qty,
                    amount = Money(amountMatch.amount, currency),
                    componentKey = resolver.componentKey(description),
                ),
            )
        }
        return items
    }
}
