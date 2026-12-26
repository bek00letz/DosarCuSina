package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.text.TextPattern
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.NumberKind
import com.ar.dosarcusina.core.values.NumberOrigin
import com.ar.dosarcusina.core.values.RomanianNumber
import com.ar.dosarcusina.core.values.RomanianText
import com.ar.dosarcusina.core.values.TextRules

/**
 * Pattern-based extraction for Romanian documents, mirroring iOS `RomanianFieldExtractor`.
 */
@Suppress("MagicNumber", "TooManyFunctions")
object RomanianFieldExtractor {
    private val COUNTY_CODES: Set<String> = setOf(
        "AB", "AR", "AG", "BC", "BH", "BN", "BT", "BV", "BR", "BZ", "CS", "CL", "CJ", "CT", "CV", "DB", "DJ",
        "GL", "GR", "GJ", "HR", "HD", "IL", "IS", "IF", "MM", "MH", "MS", "NT", "OT", "PH", "SM", "SJ", "SB",
        "SV", "TR", "TM", "TL", "VS", "VL", "VN", "B",
    )
    private val CUI_WEIGHTS = intArrayOf(7, 5, 3, 2, 1, 7, 5, 3, 2)
    private val CNP_WEIGHTS = intArrayOf(2, 7, 9, 1, 4, 6, 3, 5, 8, 2, 7, 9)
    private val VIN_WEIGHTS = intArrayOf(8, 7, 6, 5, 4, 3, 2, 10, 0, 9, 8, 7, 6, 5, 4, 3, 2)
    private val VIN_MAP = mapOf(
        'A' to 1, 'B' to 2, 'C' to 3, 'D' to 4, 'E' to 5, 'F' to 6, 'G' to 7, 'H' to 8,
        'J' to 1, 'K' to 2, 'L' to 3, 'M' to 4, 'N' to 5, 'P' to 7, 'R' to 9,
        'S' to 2, 'T' to 3, 'U' to 4, 'V' to 5, 'W' to 6, 'X' to 7, 'Y' to 8, 'Z' to 9,
    )
    private const val BUYER_BLOCK_LINES = 2
    private const val ROMANIAN_CHIP_PREFIX = "642"
    private val NAME_TRIM = setOf('<', '.', ',', ':')

    // MARK: Delegated Date / Money

    /** The months' names as documents print them, folded, whole or short. */
    internal val monthNames: List<String> get() = RomanianDateMoneyExtractor.monthNames.map { it.first }

    internal fun dates(line: String, index: Int, window: DateWindow = DateWindow.aroundToday) =
        RomanianDateMoneyExtractor.dates(line, index, window)

    internal fun allDates(text: CaptureText, window: DateWindow = DateWindow.aroundToday) =
        text.folded.flatMapIndexed { idx, line -> dates(line, idx, window) }

    internal fun labelledDate(
        labels: List<String>,
        text: CaptureText,
        window: DateWindow = DateWindow.aroundToday,
    ): Pair<CalendarDay, String>? = text.lines(labels).firstNotNullOfOrNull { idx ->
        val line = text.folded[idx]
        val labelEnd = labels.mapNotNull { l -> line.indexOf(l).takeIf { it >= 0 }?.let { it + l.length } }
            .minOrNull() ?: 0
        val sameLine = dates(line, idx, window).firstOrNull { it.range.first >= labelEnd }
            ?.let { it.day to text.original[idx] }
        val nextLine = if (sameLine == null && idx + 1 < text.folded.size) {
            dates(text.folded[idx + 1], idx + 1, window).firstOrNull()
                ?.let { it.day to "${text.original[idx]} ${text.original[idx + 1]}" }
        } else {
            null
        }
        sameLine ?: nextLine
    }

    internal fun validityPeriod(
        text: CaptureText,
        labels: List<String>,
        window: DateWindow = DateWindow.aroundToday,
    ): Triple<CalendarDay, CalendarDay, String>? {
        for (idx in text.lines(labels)) {
            val found = dates(text.folded[idx], idx, window).toMutableList()
            if (found.size < 2 && idx + 1 < text.folded.size) {
                found.addAll(dates(text.folded[idx + 1], idx + 1, window))
            }
            if (found.size >= 2 && found[0].day < found[1].day) {
                return Triple(found[0].day, found[1].day, text.original[idx])
            }
        }
        return null
    }

    internal fun amounts(line: String) = RomanianDateMoneyExtractor.amounts(line)
    internal fun statedAmount(matches: List<RomanianDateMoneyExtractor.AmountMatch>) =
        matches.firstOrNull { it.hasCurrency } ?: matches.lastOrNull()
    internal fun currency(line: String) = RomanianDateMoneyExtractor.currency(line)
    internal fun dominantCurrency(text: CaptureText) = RomanianDateMoneyExtractor.dominantCurrency(text)
    internal fun numbers(line: String, kind: NumberKind) = RomanianDateMoneyExtractor.numbers(line, kind)
    internal fun total(
        text: CaptureText,
        labels: List<String> = CaptureCatalog.builtIn.commonLabelsFor(CaptureFieldKeys.TOTAL),
    ) = RomanianDateMoneyExtractor.total(text, labels)
    internal fun labelledAmount(text: CaptureText, labels: List<String>) =
        RomanianDateMoneyExtractor.labelledAmount(text, labels)
    internal fun lineItems(text: CaptureText, currency: String, resolver: CaptureComponentResolving) =
        RomanianDateMoneyExtractor.lineItems(text, currency, resolver)

    // MARK: Identifiers

    fun isValidCUI(digits: String): Boolean {
        if (digits.length !in 2..10 || digits.any { it !in '0'..'9' }) return false
        val vals = digits.map { it - '0' }
        val control = vals.last()
        val body = vals.dropLast(1)
        val padded = List(9 - body.size) { 0 } + body
        val sum = padded.indices.sumOf { padded[it] * CUI_WEIGHTS[it] }
        val mod = (sum * 10) % 11
        val expected = if (mod == 10) 0 else mod
        return expected == control
    }

    data class TaxIDMatch(val value: String, val valid: Boolean, val line: Int)

    fun taxID(
        text: CaptureText,
        labels: List<String> = CaptureCatalog.builtIn.commonLabelsFor(CaptureFieldKeys.PROVIDER_TAX_ID),
        lines: IntRange? = null,
    ): TaxIDMatch? {
        if (labels.isEmpty()) return null
        val pat = "${printed(labels)}\\s*[:.]?\\s*(ro)?\\s*(\\d{2,10})\\b"
        text.folded.forEachIndexed { idx, line ->
            if (lines != null && idx !in lines) return@forEachIndexed
            val m = TextPattern.first(pat, line) ?: return@forEachIndexed
            val digits = m[2] ?: return@forEachIndexed
            val value = (if (m[1] != null) "RO" else "") + digits
            return TaxIDMatch(value, isValidCUI(digits), idx)
        }
        return null
    }

    private fun companyPattern(): String =
        "\\b${printed(CaptureLexicon.builtIn.companyForms)}(?=\\s|\$|,)"

    fun namesACompany(line: String): Boolean =
        TextPattern.first(companyPattern(), RomanianText.fold(line)) != null

    fun buyerBlock(text: CaptureText): Set<Int> {
        val block = mutableSetOf<Int>()
        val buyers = CaptureLexicon.builtIn.buyerLabels
        text.folded.forEachIndexed { idx, line ->
            if (buyers.any { line.contains(it) }) {
                val end = minOf(idx + BUYER_BLOCK_LINES, text.folded.lastIndex)
                for (i in idx..end) block.add(i)
            }
        }
        return block
    }

    fun issuerName(text: CaptureText): Pair<String, Int>? {
        val buyer = buyerBlock(text)
        val compPat = companyPattern()
        val prefixes = CaptureLexicon.builtIn.issuerPrefixes
        text.folded.forEachIndexed { idx, line ->
            if (idx in buyer || TextPattern.first(compPat, line) == null) return@forEachIndexed
            var name = text.original[idx]
            for (prefix in prefixes) {
                if (RomanianText.fold(name).startsWith(prefix)) {
                    name = name.drop(prefix.length)
                }
            }
            name = name.trim(' ', ':', ',')
            if (name.length >= 3) return name to idx
        }
        return null
    }

    fun invoiceNumber(
        text: CaptureText,
        labels: List<String> = CaptureCatalog.builtIn.commonLabelsFor(CaptureFieldKeys.INVOICE_NUMBER),
    ): CompositeValue.Found? =
        CompositeLabels.read(CompositeValue.invoice, CompositeLabels.tableForLabels(labels), text)

    private fun isValidPlateLetters(letters: String): Boolean =
        !letters.startsWith("I") && !letters.startsWith("O")

    fun licensePlate(text: CaptureText): Pair<String, String>? {
        val pat = "\\b([A-Z]{1,2})[ -]?(\\d{2,3})[ -]?([A-Z]{3})\\b"
        return text.original.firstNotNullOfOrNull { line ->
            TextPattern.matches(pat, line, caseInsensitive = false).firstNotNullOfOrNull { m ->
                val county = m[1]
                val digits = m[2]
                val letters = m[3]
                val valid = county != null && digits != null && letters != null &&
                    county in COUNTY_CODES && (digits.length == 2 || county == "B") &&
                    isValidPlateLetters(letters)
                if (valid) "$county $digits $letters" to line else null
            }
        }
    }

    data class VinMatch(val value: String, val checksumValid: Boolean, val source: String)

    fun vin(
        text: CaptureText,
        labels: List<String> = CaptureCatalog.builtIn.commonLabelsFor(CaptureFieldKeys.VIN),
    ): VinMatch? {
        val pat = "(?<![A-Z0-9])([A-HJ-NPR-Z0-9]{17})(?![A-Z0-9])"
        text.original.forEachIndexed { idx, line ->
            val candidates = mutableListOf(line.uppercase())
            val folded = text.folded[idx]
            val labelEnd = labels.mapNotNull { l -> folded.indexOf(l).takeIf { it >= 0 }?.let { it + l.length } }
                .minOrNull()
            if (labelEnd != null && labelEnd < line.length) {
                candidates.add(line.drop(labelEnd).uppercase().filterNot { it.isWhitespace() || it == ':' })
            }
            for (cand in candidates) {
                val m = TextPattern.first(pat, cand, caseInsensitive = false)
                val v = m?.get(1)
                if (v != null && v.any { it.isLetter() } && v.any { it.isDigit() }) {
                    return VinMatch(v, vinChecksumValid(v), line)
                }
            }
        }
        return null
    }

    fun vinChecksumValid(vin: String): Boolean {
        if (vin.length != 17) return false
        var sum = 0
        vin.forEachIndexed { idx, ch ->
            val value = if (ch in '0'..'9') ch - '0' else VIN_MAP[ch] ?: return false
            sum += value * VIN_WEIGHTS[idx]
        }
        val rem = sum % 11
        val expected = if (rem == 10) 'X' else ('0' + rem)
        return vin[8] == expected
    }

    fun phones(line: String): List<String> = phoneMatches(line).map { it.first }

    /** The same numbers, with where each is printed. */
    internal fun phoneMatches(line: String): List<Pair<String, IntRange>> {
        val pat = "(?<!\\d)((?:\\+40|0040|0)\\s?(?:7\\d{2}|800|801|[23]\\d{1,2})[\\s.-]?\\d{3}[\\s.-]?\\d{3,4}" +
            "|\\*\\d{3,4})(?!\\d)"
        return TextPattern.matches(pat, line).mapNotNull { m ->
            m[1]?.filter { it in '0'..'9' || it == '+' || it == '*' }?.let { it to m.range }
        }
    }

    fun claimsPhone(text: CaptureText, labels: List<String>): Pair<String, String>? =
        text.lines(labels).firstNotNullOfOrNull { idx ->
            val onLine = phones(text.folded[idx]).firstOrNull()?.let { it to text.original[idx] }
            val next = if (onLine == null && idx + 1 < text.folded.size) {
                phones(text.folded[idx + 1]).firstOrNull()?.let { it to text.original[idx + 1] }
            } else {
                null
            }
            onLine ?: next
        }

    fun policyNumber(
        text: CaptureText,
        labels: List<String> = CaptureCatalog.labelsFor(
            CaptureFieldKeys.POLICY_NUMBER,
            CaptureCatalog.builtIn.policyLabels,
        ),
        renewed: List<String> = CaptureCatalog.labelsFor(
            CaptureFieldKeys.RENEWED_POLICY,
            CaptureCatalog.builtIn.policyLabels,
        ),
    ): CompositeValue.Found? =
        CompositeLabels.read(CompositeValue.policy, CompositeLabels.policy(labels, renewed), text)

    fun civNumber(
        text: CaptureText,
        labels: List<String> = CaptureCatalog.labelsFor(
            CaptureFieldKeys.CIV_NUMBER,
            CaptureCatalog.builtIn.registrationLabels,
        ),
    ): CompositeValue.Found? =
        CompositeLabels.read(CompositeValue.vehicleCard, CompositeLabels.tableForLabels(labels), text)

    fun bonusMalus(text: CaptureText, labels: List<String>): String? {
        for (idx in text.lines(labels)) {
            TextPattern.first("\\b(b[0-8]|m[1-8])\\b", text.folded[idx])?.get(1)?.let {
                return it.uppercase()
            }
        }
        return null
    }

    data class OdometerMatch(val km: java.math.BigDecimal, val source: String, val labelled: Boolean)

    fun odometer(
        text: CaptureText,
        labels: List<String> = CaptureCatalog.builtIn.commonLabelsFor(CaptureFieldKeys.ODOMETER),
    ): OdometerMatch? {
        val numberPat = "(\\d{1,3}(?:[., ]\\d{3})+|\\d{3,7})(?!\\d|[.,]\\d)"
        val labelPat = alternatives(labels, "\\s*")
        val labelled = text.folded.withIndex().firstNotNullOfOrNull { (idx, line) ->
            val m = TextPattern.first("$labelPat\\s*[:.]?\\s*$numberPat", line)
            val km = m?.get(1)?.let { RomanianNumber.value(it, NumberKind.KILOMETRES, NumberOrigin.DOCUMENT) }
            km?.let { OdometerMatch(it, text.original[idx], labelled = true) }
        }
        val minKm = java.math.BigDecimal(100)
        val withUnit = if (labelled == null) {
            text.folded.withIndex().firstNotNullOfOrNull { (idx, line) ->
                val m = TextPattern.first("$numberPat\\s*km\\b", line)
                val km = m?.get(1)?.let { RomanianNumber.value(it, NumberKind.KILOMETRES, NumberOrigin.DOCUMENT) }
                km?.takeIf { it >= minKm }?.let { OdometerMatch(it, text.original[idx], labelled = false) }
            }
        } else {
            null
        }
        return labelled ?: withUnit
    }

    fun warrantyMonths(text: CaptureText, labels: List<String>): Pair<Int, String>? {
        val pat = "${alternatives(labels)}\\w*[^\\d\\n]{0,25}(\\d{1,3})\\s*(luni|luna|ani|an)\\b"
        return text.lines(labels).firstNotNullOfOrNull { idx ->
            val m = TextPattern.first(pat, text.folded[idx])
            val count = m?.get(1)?.toIntOrNull()
            val unit = m?.get(2)
            val months = if (count != null && unit != null) {
                if (unit.startsWith("an")) count * 12 else count
            } else {
                null
            }
            months?.takeIf { it in 1..240 }?.let { it to text.original[idx] }
        }
    }

    fun microchip(text: CaptureText, labels: List<String>): Pair<String, String>? {
        text.folded.forEachIndexed { idx, line ->
            val compact = line.replace(" ", "")
            val value = TextPattern.first("(?<!\\d)(\\d{15})(?!\\d)", compact)?.get(1) ?: return@forEachIndexed
            if (labels.any { CaptureText.containsWord(it, line) } || value.startsWith(ROMANIAN_CHIP_PREFIX)) {
                return value to text.original[idx]
            }
        }
        return null
    }

    fun serialNumber(text: CaptureText, labels: List<String>): Pair<String, String>? {
        val pat = "${alternatives(labels)}\\s*[:.#]?\\s*([A-Z0-9][A-Z0-9-]{4,24})"
        text.original.forEach { line ->
            TextPattern.first(pat, line)?.get(1)?.let { return it.uppercase() to line }
        }
        return null
    }

    fun registrationFields(
        text: CaptureText,
        table: List<Pair<String, List<String>>> = CaptureCatalog.builtIn.registrationLabels,
    ): Map<String, Pair<CaptureValue, String>> {
        fun start(key: String): String? {
            val nums = CaptureCatalog.labelsFor(key, table)
            return if (nums.isEmpty()) null else "^\\s*${printed(nums)}"
        }
        val makePat = start(CaptureFieldKeys.MAKE)?.let { "$it\\s+(.{2,30})$" }
        val modelPat = start(CaptureFieldKeys.MODEL)?.let { "$it\\s+(.{1,40})$" }
        val regPat = start(CaptureFieldKeys.FIRST_REGISTRATION_DATE)?.let { "$it\\s" }
        val result = linkedMapOf<String, Pair<CaptureValue, String>>()
        text.original.forEachIndexed { idx, line ->
            val folded = text.folded[idx]
            when {
                makePat != null -> TextPattern.first(makePat, line)?.get(1)?.let {
                    result[CaptureFieldKeys.MAKE] = CaptureValue.Text(it.trim()) to line
                }
                modelPat != null -> TextPattern.first(modelPat, line)?.get(1)?.let {
                    result[CaptureFieldKeys.MODEL] = CaptureValue.Text(it.trim()) to line
                }
                regPat != null && TextPattern.first(regPat, folded) != null -> dates(folded, idx).firstOrNull()?.let {
                    result[CaptureFieldKeys.FIRST_REGISTRATION_DATE] = CaptureValue.Day(it.day) to line
                }
            }
        }
        return result
    }

    // MARK: CNP & Names

    fun isValidCNP(digits: String): Boolean {
        if (digits.length != 13 || digits.any { it !in '0'..'9' }) return false
        val nums = digits.map { it - '0' }
        if (nums[0] !in 1..9) return false
        val sum = (0 until 12).sumOf { nums[it] * CNP_WEIGHTS[it] }
        val mod = sum % 11
        val control = if (mod == 10) 1 else mod
        return control == nums[12]
    }

    fun personalNumber(text: CaptureText): Pair<String, String>? {
        text.original.forEach { line ->
            val compact = line.filterNot { it.isWhitespace() }
            for (m in TextPattern.matches("(?<!\\d)(\\d{13})(?!\\d)", compact)) {
                val d = m[1]
                if (d != null && isValidCNP(d)) return d to line
            }
        }
        return null
    }

    fun birthDate(fromCNP: String): CalendarDay? {
        if (fromCNP.length != 13 || fromCNP.any { it !in '0'..'9' }) return null
        val nums = fromCNP.map { it - '0' }
        val century = when (nums[0]) {
            1, 2 -> 1900
            3, 4 -> 1800
            5, 6 -> 2000
            else -> return null
        }
        val year = century + nums[1] * 10 + nums[2]
        val month = nums[3] * 10 + nums[4]
        val day = nums[5] * 10 + nums[6]
        return if (month in 1..12 && day in 1..31) printedCalendarDay(year, month, day) else null
    }

    fun sex(fromCNP: String): String? {
        val first = fromCNP.firstOrNull()?.takeIf { it in '1'..'8' }?.minus('0') ?: return null
        return if (first % 2 == 0) "F" else "M"
    }

    fun personName(raw: String): String? {
        val letters = TextRules.trimming(raw) { cp ->
            TextRules.isWhitespaceOrNewline(cp) || cp.toChar() in NAME_TRIM
        }
        if (letters.length !in 2..60) return null
        val ok = letters.all { it.isLetter() || it == ' ' || it == '-' || it == '\'' }
        return if (ok) letters else null
    }

    // MARK: Regex helpers

    fun alternatives(labels: List<String>, spaces: String = " "): String {
        val wordings = labels.map { label ->
            label.split(' ').filter { it.isNotEmpty() }.joinToString(spaces) { Regex.escape(it) }
        }
        return "(?:${wordings.joinToString("|")})"
    }

    fun printed(labels: List<String>): String {
        val wordings = labels.map { label ->
            label.split(' ').filter { it.isNotEmpty() }.joinToString("\\s+") { word ->
                val pieces = word.split('.').filter { it.isNotEmpty() }.map { Regex.escape(it) }
                if (!word.contains('.')) pieces.joinToString("")
                else "${pieces.joinToString("\\.?\\s?")}\\.?"
            }
        }
        return "(?:${wordings.joinToString("|")})"
    }
}
