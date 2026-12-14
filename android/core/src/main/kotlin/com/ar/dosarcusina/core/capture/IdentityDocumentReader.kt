package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.subscriptions.PostalAddress
import com.ar.dosarcusina.core.text.CardNumberRuns
import com.ar.dosarcusina.core.text.PaymentCardNetwork
import com.ar.dosarcusina.core.text.PaymentCardNumbers
import com.ar.dosarcusina.core.text.TextPattern
import com.ar.dosarcusina.core.text.UnicodePattern
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.RomanianText
import com.ar.dosarcusina.core.values.TextRules

/** Template lookup for personal/identity documents, backed by `templates.json`. */
object IdentityTemplates {
    val all: List<IdentityTemplate> get() = CaptureCatalog.builtIn.identityTemplates

    fun template(
        kind: CaptureDocumentKind,
        text: CaptureText,
        machineReadableFormat: MRZParser.Format?,
    ): IdentityTemplate? {
        val candidates = all.filter { it.kind == kind }
        if (candidates.size <= 1) return candidates.firstOrNull()
        val haystack = text.joinedFolded
        fun score(t: IdentityTemplate): Int {
            val zone = if (machineReadableFormat != null && machineReadableFormat in t.machineReadableFormats) 5 else 0
            return zone + t.distinctive.count { CaptureText.containsWord(it, haystack) }
        }
        val best = candidates.maxOfOrNull(::score) ?: 0
        return candidates.firstOrNull { score(it) == best }
    }

    fun kind(forZone: MRZParser.Result): CaptureDocumentKind {
        val named = all.filter { forZone.format in it.machineReadableFormats }
            .flatMap { t ->
                t.machineReadableCodes.filter { forZone.documentCode.startsWith(it) }
                    .map { t.kind to it.length }
            }
        val byCode = named.maxByOrNull { it.second }?.first
        return byCode ?: if (forZone.isPassport) CaptureDocumentKind.PASSPORT else CaptureDocumentKind.IDENTITY_CARD
    }

    fun labelsOf(key: String, kind: CaptureDocumentKind): List<LabelWording> =
        all.filter { it.kind == kind }
            .flatMap { it.fields }
            .firstOrNull {
                it.key == key || (it.format is IdentityFormat.DateRange && it.format.startKey == key)
            }?.labels ?: emptyList()

    fun fieldKeys(kind: CaptureDocumentKind): Set<String> =
        all.filter { it.kind == kind }.flatMapTo(mutableSetOf()) { t ->
            t.fields.flatMap { f ->
                if (f.format is IdentityFormat.DateRange) listOf(f.format.startKey, f.key) else listOf(f.key)
            }
        }
}

/** Reads an identity or personal document with its [IdentityTemplate]. */
@Suppress("MagicNumber", "TooManyFunctions")
object IdentityDocumentReader {
    const val LABELLED = 0.8
    const val ANYWHERE = 0.7
    const val REGIONAL = 0.55
    const val FAILED_FORMAT = 0.45

    /**
     * A value placed by the order of the numbers read around it, not beside its own ([NumberedOrder]):
     * below [CaptureField.CHECK_THRESHOLD], so the review asks for a look; iOS `byOrder`.
     */
    const val BY_ORDER = 0.55
    private const val CNP_CONFIDENCE = 0.97

    private val networkWords: List<Pair<String, List<String>>> = listOf(
        PaymentCardNetwork.MAESTRO to listOf("maestro"),
        PaymentCardNetwork.MASTERCARD to listOf("mastercard", "master card"),
        PaymentCardNetwork.AMEX to listOf("american express", "amex"),
        PaymentCardNetwork.VISA to listOf("visa"),
    )

    data class Parsed(val value: CaptureValue, val passed: Boolean, val tier: CaptureTier = CaptureTier.HEURISTIC)

    fun read(text: CaptureText, template: IdentityTemplate, today: CalendarDay): List<CaptureField> {
        val table = template.fields.map { f -> (f.key as Any?) to f.labels } +
            listOf(null to template.otherLabels)
        val layout = LabelledLayout(text, table)
        fun win(key: String): DateWindow = CaptureConsistency.window(key, template.kind, today)
        val fields = mutableListOf<CaptureField>()
        fun add(
            key: String,
            value: CaptureValue,
            conf: Double,
            src: String?,
            tier: CaptureTier = CaptureTier.HEURISTIC,
        ) {
            if (fields.none { it.key == key }) fields.add(CaptureField(key, value, conf, src, tier))
        }

        val numbered = NumberedOrder.of(template, text)
        fun placed(field: IdentityTemplateField): NumberedOrder.Placed? =
            NumberedOrder.numberOf(field)?.let { number -> numbered?.placed(number, layout::isLabelLine) }
        for (field in template.fields) {
            if (!readSingleField(field, layout, ::win, ::add) { placed(field) }) {
                readAwayFromLabel(field, text, placed(field), win(field.key), ::add)
            }
        }
        crossCheckPersonalNumber(fields)
        val surname = fields.firstOrNull { it.key == CaptureFieldKeys.SURNAME }
            ?: fields.firstOrNull { it.key == CaptureFieldKeys.GIVEN_NAMES }
        if (surname != null) {
            val given = fields.firstOrNull { it.key == CaptureFieldKeys.GIVEN_NAMES }?.value?.text
            val sur = fields.firstOrNull { it.key == CaptureFieldKeys.SURNAME }?.value?.text
            val full = listOfNotNull(given, sur).joinToString(" ")
            add(CaptureFieldKeys.HOLDER_NAME, CaptureValue.Text(full), surname.confidence, null, surname.tier)
        }
        return fields
    }

    /**
     * [field]'s value when its label gave none: where the numbers' order puts it ([placed]), else in
     * its usual region, else anywhere when its format can't be mistaken.
     */
    private fun readAwayFromLabel(
        field: IdentityTemplateField,
        text: CaptureText,
        placed: NumberedOrder.Placed?,
        window: DateWindow,
        add: (String, CaptureValue, Double, String?, CaptureTier) -> Unit,
    ) {
        val byOrder = placed?.let { at -> parse(at.value, field.format, window)?.let { it to at } }
        val fromRegion = field.region?.let { inRegion(it, text, field.format, window) }
        if (byOrder != null) {
            val (parsed, at) = byOrder
            add(field.key, parsed.value, if (parsed.passed) BY_ORDER else FAILED_FORMAT, at.source, parsed.tier)
        } else if (fromRegion != null) {
            add(field.key, fromRegion.first, REGIONAL, fromRegion.second, CaptureTier.HEURISTIC)
        } else if (field.searchesEverywhere) {
            anywhere(text, field.format, window)?.let { found ->
                add(field.key, found.value, found.confidence, found.source, found.tier)
            }
        }
    }

    private fun readSingleField(
        field: IdentityTemplateField,
        layout: LabelledLayout<Any?>,
        win: (String) -> DateWindow,
        add: (String, CaptureValue, Double, String?, CaptureTier) -> Unit,
        placed: () -> NumberedOrder.Placed?,
    ): Boolean {
        val labelKey: Any = field.key
        return when (val fmt = field.format) {
            is IdentityFormat.DateRange -> {
                // At its label, else where the numbers' order puts it; nothing else is tried.
                val found = layout.found(labelKey)?.let { Triple(it.folded, it.label.line, it.source) to LABELLED }
                    ?: placed()?.let { Triple(RomanianText.fold(it.value), it.lines.first(), it.source) to BY_ORDER }
                val range = found?.let { dateRange(it.first, win(fmt.startKey), win(field.key)) }
                if (found != null && range != null) {
                    val (s, e, src) = range
                    add(field.key, CaptureValue.Day(e), found.second, src, CaptureTier.HEURISTIC)
                    add(fmt.startKey, CaptureValue.Day(s), found.second, src, CaptureTier.HEURISTIC)
                }
                true
            }
            is IdentityFormat.Composite -> readCompositeField(field.key, fmt, layout, labelKey, add)
            IdentityFormat.Date -> {
                val match = layout.day(labelKey, win(field.key))
                match?.let { (day, src) -> add(field.key, CaptureValue.Day(day), LABELLED, src, CaptureTier.HEURISTIC) }
                match != null
            }
            IdentityFormat.Categories -> readFormatted(field.key, fmt, win(field.key), add) {
                layout.restOfRow(labelKey) ?: layout.value(labelKey)
            }
            else -> readStandardField(field.key, fmt, layout.found(labelKey), win(field.key), add)
        }
    }

    private fun readFormatted(
        key: String,
        fmt: IdentityFormat,
        window: DateWindow,
        add: (String, CaptureValue, Double, String?, CaptureTier) -> Unit,
        fetchRaw: () -> Pair<String, String>?,
    ): Boolean {
        val rawPair = fetchRaw()
        val parsed = rawPair?.let { parse(it.first, fmt, window) }
        val ok = rawPair != null && parsed != null
        if (rawPair != null && parsed != null) {
            add(key, parsed.value, LABELLED, rawPair.second, CaptureTier.HEURISTIC)
        }
        return ok
    }

    private fun readStandardField(
        key: String,
        fmt: IdentityFormat,
        found: LabelledLayout.Found<Any?>?,
        window: DateWindow,
        add: (String, CaptureValue, Double, String?, CaptureTier) -> Unit,
    ): Boolean {
        val parsed = found?.let { parse(it.value, fmt, window) }
        val ok = found != null && parsed != null
        if (found != null && parsed != null) {
            val conf = if (parsed.passed) LABELLED else FAILED_FORMAT
            add(key, parsed.value, conf, found.source, parsed.tier)
        }
        return ok
    }

    private fun readCompositeField(
        key: String,
        fmt: IdentityFormat.Composite,
        layout: LabelledLayout<Any?>,
        labelKey: Any,
        add: (String, CaptureValue, Double, String?, CaptureTier) -> Unit,
    ): Boolean {
        val found = layout.composite(CaptureCatalog.builtIn.compositeShape(fmt.shapeName), labelKey)
            ?: return false
        val conf = if (found.quality >= CompositeValue.Quality.JOINED_FROM_TWO_PLACES) LABELLED else FAILED_FORMAT
        add(key, CaptureValue.Text(found.value), conf, found.source, CaptureTier.HEURISTIC)
        return true
    }

    fun parse(raw: String, format: IdentityFormat, window: DateWindow = DateWindow.aroundToday): Parsed? {
        val value = TextRules.trimming(raw, TextRules::isWhitespace)
        return parseTextFormat(value, format, window) ?: parseSpecializedFormat(value, format, window)
    }

    private fun parseTextFormat(
        value: String,
        format: IdentityFormat,
        window: DateWindow,
    ): Parsed? = when (format) {
        IdentityFormat.Name -> RomanianFieldExtractor.personName(value)?.let { Parsed(CaptureValue.Text(it), true) }
        IdentityFormat.PersonalNumber -> parsePersonalNumber(value)
        is IdentityFormat.DocumentNumber -> {
            val m = TextPattern.first(format.pattern, value.uppercase())
            val joined = m?.groups?.drop(1)?.filterNotNull()?.joinToString("")?.uppercase()
            if (joined != null && joined.any { it.isDigit() }) Parsed(CaptureValue.Text(joined), true) else null
        }
        is IdentityFormat.Composite -> {
            val shape = CaptureCatalog.builtIn.compositeShape(format.shapeName)
            shape.parts(value)?.takeIf { it.number != null }?.let { parts ->
                Parsed(CaptureValue.Text(shape.joined(parts)), !shape.isPartial(parts))
            }
        }
        IdentityFormat.Date, is IdentityFormat.DateRange ->
            RomanianFieldExtractor.dates(RomanianText.fold(value), 0, window).firstOrNull()
                ?.let { Parsed(CaptureValue.Day(it.day), true) }
        IdentityFormat.Sex -> {
            val letters = value.uppercase().filter { it.isLetter() }
            letters.firstOrNull { it == 'M' || it == 'F' }?.let { ch ->
                Parsed(CaptureValue.Text(ch.toString()), letters.length <= 3)
            }
        }
        IdentityFormat.Country -> parseCountry(value)
        IdentityFormat.Text -> if (value.any { it.isLetter() }) Parsed(CaptureValue.Text(value), true) else null
        else -> null
    }

    private fun parseSpecializedFormat(
        value: String,
        format: IdentityFormat,
        window: DateWindow,
    ): Parsed? = when (format) {
        IdentityFormat.Categories -> parseCategories(value)
        IdentityFormat.CardLastFour ->
            PaymentCardNumbers.lastFour(value, strict = true)?.let { Parsed(CaptureValue.Text(it), true) }
        IdentityFormat.CardExpiry -> cardExpiry(value, window)?.let { Parsed(CaptureValue.Day(it), true) }
        IdentityFormat.CardNetwork -> parseCardNetwork(value)
        IdentityFormat.BankName -> bankName(RomanianText.fold(value))?.let { Parsed(CaptureValue.Text(it), true) }
        IdentityFormat.RecordResult -> parseRecordResult(value)
        IdentityFormat.NameBeforeAddress -> nameBeforeAddress(value)?.let { Parsed(CaptureValue.Text(it), true) }
        IdentityFormat.LicensePlate ->
            RomanianFieldExtractor.licensePlate(CaptureText(value))?.let { Parsed(CaptureValue.Text(it.first), true) }
        else -> null
    }

    private fun parsePersonalNumber(value: String): Parsed? {
        val digits = value.filterNot { it.isWhitespace() }
        val cnp = TextPattern.first("(?<!\\d)(\\d{13})(?!\\d)", digits)?.get(1) ?: return null
        val valid = RomanianFieldExtractor.isValidCNP(cnp)
        return Parsed(CaptureValue.Text(cnp), valid, if (valid) CaptureTier.DETERMINISTIC else CaptureTier.HEURISTIC)
    }

    private fun parseCountry(value: String): Parsed? {
        val iso3 = TextPattern.first("\\b([A-Z]{3})\\b", value, caseInsensitive = false)?.get(1)
        val freeText = if (iso3 == null && value.length <= 30 && value.any { it.isLetter() }) {
            Parsed(CaptureValue.Text(value), value.all { it.isLetter() || it == ' ' })
        } else {
            null
        }
        return iso3?.let { Parsed(CaptureValue.Text(it), true) } ?: freeText
    }

    private fun parseCategories(value: String): Parsed? {
        val tokens = value.uppercase().split(UnicodePattern.regex("[^A-Z0-9]+")).filter { it.isNotEmpty() }
        val allowed = CaptureCatalog.builtIn.drivingCategories
        return if (tokens.isNotEmpty() && tokens.all { it in allowed }) {
            Parsed(CaptureValue.Text(tokens.joinToString(", ")), true)
        } else {
            null
        }
    }

    private fun parseCardNetwork(value: String): Parsed? {
        val byWord = readNetwork(RomanianText.fold(value))?.let { Parsed(CaptureValue.Text(it), true) }
        val byDigits = if (byWord == null) {
            CardNumberRuns.runs(value, strict = true).firstOrNull()?.digits
                ?.let(PaymentCardNumbers::network)
                ?.let { Parsed(CaptureValue.Text(it), false) }
        } else {
            null
        }
        return byWord ?: byDigits
    }

    private fun parseRecordResult(value: String): Parsed? {
        val folded = RomanianText.fold(value)
        if (!folded.contains("figureaza") || value.length > 160) return null
        val trimChars = setOf('.', ':', ';')
        val cleaned = TextRules.trimming(value) { cp ->
            TextRules.isWhitespaceOrNewline(cp) || cp.toChar() in trimChars
        }
        return Parsed(CaptureValue.Text(cleaned), true)
    }

    fun readNetwork(folded: String): String? =
        networkWords.firstOrNull { (_, names) -> names.any { CaptureText.containsWord(it, folded) } }?.first

    fun bankName(folded: String): String? =
        CaptureCatalog.builtIn.romanianBanks.firstOrNull { (words, _) ->
            CaptureText.containsWord(words, folded)
        }?.second

    fun nameBeforeAddress(value: String): String? {
        val firstPart = value.takeWhile { it != ',' && it != ';' && it != '\n' }
        if (RomanianFieldExtractor.namesACompany(firstPart)) return null
        val words = firstPart.split(' ').filter { it.isNotEmpty() }
            .takeWhile { w -> w.none { it.isDigit() } && !PostalAddress.isMarker(w) }
        if (words.size < 2) return null
        return RomanianFieldExtractor.personName(words.joinToString(" "))
    }

    fun cardExpiry(value: String, window: DateWindow): CalendarDay? {
        val pat = "(?<![\\d/])(0[1-9]|1[0-2])\\s?[/\\-.]\\s?(\\d{4}|\\d{2})(?![\\d/])"
        val days = TextPattern.matches(pat, value).mapNotNull { m ->
            val month = m[1]?.toIntOrNull() ?: return@mapNotNull null
            val yearText = m[2] ?: return@mapNotNull null
            val year = yearText.toIntOrNull() ?: return@mapNotNull null
            val first = if (yearText.length == 2) window.resolveTwoDigitYear(year, month, 1)
            else printedCalendarDay(year, month, 1)
            first?.let { f -> (28..31).reversed().firstNotNullOfOrNull { printedCalendarDay(f.year, f.month, it) } }
        }
        return days.filter { it in window }.maxOrNull() ?: days.maxOrNull()
    }

    /** Two days on [at]'s text (folded, its line, its source), the start before the end. */
    private fun dateRange(
        at: Triple<String, Int, String>,
        start: DateWindow,
        end: DateWindow,
    ): Triple<CalendarDay, CalendarDay, String>? {
        val (folded, line, source) = at
        val starts = RomanianFieldExtractor.dates(folded, line, start)
        val ends = RomanianFieldExtractor.dates(folded, line, end)
        return if (starts.size == 2 && ends.size == 2 && starts[0].day < ends[1].day) {
            Triple(starts[0].day, ends[1].day, source)
        } else {
            null
        }
    }

    private fun inRegion(
        region: TextBox,
        text: CaptureText,
        format: IdentityFormat,
        window: DateWindow,
    ): Pair<CaptureValue, String>? {
        text.boxes.forEachIndexed { idx, box ->
            if (box != null && box in region) {
                val parsed = parse(text.original[idx], format, window)
                if (parsed != null && parsed.passed) return parsed.value to text.original[idx]
            }
        }
        return null
    }

    private data class AnywhereFound(
        val value: CaptureValue,
        val source: String?,
        val confidence: Double,
        val tier: CaptureTier,
    )

    private fun anywhere(text: CaptureText, format: IdentityFormat, window: DateWindow): AnywhereFound? =
        when (format) {
            IdentityFormat.PersonalNumber -> RomanianFieldExtractor.personalNumber(text)?.let {
                AnywhereFound(CaptureValue.Text(it.first), it.second, CNP_CONFIDENCE, CaptureTier.DETERMINISTIC)
            }
            IdentityFormat.CardNetwork -> anywhereCardNetwork(text)
            IdentityFormat.CardLastFour, IdentityFormat.BankName, IdentityFormat.RecordResult -> {
                val rows = text.joiningRows()
                (rows.original + listOf(rows.original.joinToString(" "))).firstNotNullOfOrNull { line ->
                    parse(line, format)?.let { parsed ->
                        val src = if (format == IdentityFormat.RecordResult) line else null
                        AnywhereFound(
                            parsed.value,
                            src,
                            if (parsed.passed) ANYWHERE else FAILED_FORMAT,
                            CaptureTier.HEURISTIC,
                        )
                    }
                }
            }
            IdentityFormat.LicensePlate -> RomanianFieldExtractor.licensePlate(text)?.let {
                AnywhereFound(CaptureValue.Text(it.first), it.second, ANYWHERE, CaptureTier.HEURISTIC)
            }
            IdentityFormat.CardExpiry -> {
                val days = text.joiningRows().original.mapNotNull { cardExpiry(it, window) }
                (days.filter { it in window }.maxOrNull() ?: days.maxOrNull())?.let {
                    AnywhereFound(CaptureValue.Day(it), null, ANYWHERE, CaptureTier.HEURISTIC)
                }
            }
            is IdentityFormat.Composite -> {
                val shape = CaptureCatalog.builtIn.compositeShape(format.shapeName)
                text.original.firstNotNullOfOrNull { line ->
                    shape.wholeLine(line)?.let { parts ->
                        AnywhereFound(CaptureValue.Text(shape.joined(parts)), line, ANYWHERE, CaptureTier.HEURISTIC)
                    }
                }
            }
            is IdentityFormat.DocumentNumber -> {
                val whole = "^${format.pattern.replace("\\b", "")}$"
                text.original.firstNotNullOfOrNull { line ->
                    parse(line, IdentityFormat.DocumentNumber(whole))?.let {
                        AnywhereFound(it.value, line, ANYWHERE, CaptureTier.HEURISTIC)
                    }
                }
            }
            else -> null
        }

    private fun anywhereCardNetwork(text: CaptureText): AnywhereFound? {
        val byWord = readNetwork(text.joinedFolded)?.let {
            AnywhereFound(CaptureValue.Text(it), null, ANYWHERE, CaptureTier.HEURISTIC)
        }
        val byDigits = if (byWord == null) {
            text.joiningRows().original
                .firstNotNullOfOrNull { CardNumberRuns.runs(it, strict = true).firstOrNull()?.digits }
                ?.let(PaymentCardNumbers::network)
                ?.let { AnywhereFound(CaptureValue.Text(it), null, FAILED_FORMAT, CaptureTier.HEURISTIC) }
        } else {
            null
        }
        return byWord ?: byDigits
    }

    private fun crossCheckPersonalNumber(fields: MutableList<CaptureField>) {
        val cnp = fields.firstOrNull { it.key == CaptureFieldKeys.PERSONAL_NUMBER } ?: return
        if (cnp.tier != CaptureTier.DETERMINISTIC) return
        val digits = cnp.value.text ?: return
        val derived = listOf(
            CaptureFieldKeys.BIRTH_DATE to RomanianFieldExtractor.birthDate(digits)?.let { CaptureValue.Day(it) },
            CaptureFieldKeys.SEX to RomanianFieldExtractor.sex(digits)?.let { CaptureValue.Text(it) },
        )
        for ((key, value) in derived) {
            if (value == null) continue
            val checked = CaptureField(key, value, CNP_CONFIDENCE, cnp.sourceText, CaptureTier.DETERMINISTIC)
            val idx = fields.indexOfFirst { it.key == key }
            if (idx >= 0) {
                fields[idx] = if (fields[idx].value == value) {
                    CaptureField(key, value, CNP_CONFIDENCE, fields[idx].sourceText, CaptureTier.DETERMINISTIC)
                } else {
                    checked
                }
            } else {
                fields.add(checked)
            }
        }
    }
}
