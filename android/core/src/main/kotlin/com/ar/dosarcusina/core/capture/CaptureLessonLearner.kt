package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.search.SearchPrivacy
import com.ar.dosarcusina.core.text.PaymentCardNumbers
import com.ar.dosarcusina.core.text.UnicodePattern
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.NumberKind
import com.ar.dosarcusina.core.values.ProviderTaxID
import com.ar.dosarcusina.core.values.RomanianText
import com.ar.dosarcusina.core.values.TextRules

/**
 * Learns issuer-specific field labels from what the person saved, mirroring iOS `CaptureLessonLearner`.
 */
@Suppress("MagicNumber", "TooManyFunctions")
object CaptureLessonLearner {
    const val LONGEST_LABEL = 4
    const val SHORTEST_TEXT = 3
    val issuerFields: Set<String> = setOf(
        CaptureFieldKeys.PROVIDER,
        CaptureFieldKeys.RETAILER,
        CaptureFieldKeys.PROVIDER_TAX_ID,
    )

    data class Saved(
        val kind: CaptureDocumentKind,
        val values: Map<String, CaptureValue>,
        val household: Set<String> = emptySet(),
    )

    data class Outcome(
        val issuer: IssuerKey,
        val issuerName: String,
        val learned: List<CaptureLesson>,
        val forgotten: List<CaptureLesson>,
    )

    private val notLetters = UnicodePattern.regex("[^\\p{L}]+")
    private val spaces = UnicodePattern.regex("\\s+")

    private data class Place(val line: Int, val start: Int)

    fun lessons(
        source: CaptureReadingSource,
        saved: Saved,
        analyzer: CaptureAnalyzer = CaptureAnalyzer.standard(),
    ): Outcome? {
        val kind = saved.kind
        if (!kind.profile.learnsIssuerLabels) return null
        val book = source.lessons
        val read = analyze(source, kind, analyzer.learning(book))
        val issuer = read.issuer ?: return null
        val pageTaxID = issuer.taxID
        val savedTaxID = ProviderTaxID.normalized(saved.values[CaptureFieldKeys.PROVIDER_TAX_ID]?.text)
        if (pageTaxID != null && savedTaxID != null && savedTaxID != pageTaxID) return null

        val text = if (source.pages.isEmpty()) read.text else CaptureText(source.pages)
        val phone = firstValues(read.fields)
        val window = DateWindow.around(DosarCalendar.day(source.referenceAt))
        val personal = personalWords(saved.values) + saved.household + buyerBlockNames(read.text, kind)
        val standing = book.standing(issuer, kind)
        val right = saved.values.keys.filterTo(mutableSetOf()) { key ->
            phone[key]?.let { same(it, saved.values[key]) } ?: false
        }

        val paper = Paper(source, saved, analyzer, issuer, text, window, right)
        val forgotten = forgottenLessons(paper, standing).toMutableList()
        val found = candidates(paper, personal)
        val learned = learnedLessons(paper, found, standing, forgotten).filter { it !in standing }

        if (learned.isEmpty() && forgotten.isEmpty()) return null
        val name = issuerName(saved.values, read.text, kind).orEmpty()
        return Outcome(issuer, name, learned, forgotten)
    }

    /** The paper being learned from: what was read of it, what was saved, and which values the phone read [right]. */
    @Suppress("LongParameterList")
    private class Paper(
        val source: CaptureReadingSource,
        val saved: Saved,
        val analyzer: CaptureAnalyzer,
        val issuer: IssuerKey,
        val text: CaptureText,
        val window: DateWindow,
        val right: Set<String>,
    ) {
        val kind: CaptureDocumentKind get() = saved.kind

        /** What the kind's own readers read of the page without any lesson. */
        val kindAlone: Map<String, CaptureValue> by lazy { firstValues(analyze(source, kind, analyzer).fields) }

        fun readWith(book: LessonBook): CaptureAnalyzer.Analysis = analyze(source, kind, analyzer.learning(book))
    }

    /**
     * The standing lessons whose own label reads another value here than the one saved: what each reads alone, never
     * what another reader of the page read for the field.
     */
    private fun forgottenLessons(paper: Paper, standing: List<CaptureLesson>): List<CaptureLesson> =
        standing.filter { lesson ->
            val value = paper.saved.values[lesson.field].takeIf { lesson.field !in paper.right }
            val said = value?.let { paper.readWith(LessonBook(listOf(lesson))).learnedValues[lesson.field] }
            said != null && !same(said, value)
        }

    /** What each saved value the phone didn't read right would teach, before it is tried. */
    private fun candidates(paper: Paper, personal: Set<String>): List<CaptureLesson> =
        paper.saved.values.keys.sorted()
            .filter { paper.kind.profile.allows(it) && it !in paper.right }
            .mapNotNull { key ->
                val value = paper.saved.values.getValue(key)
                candidateLesson(key, value, paper, personal)?.takeUnless { lesson ->
                    lesson.folded in paper.kind.profile.wordingsOf(key) &&
                        paper.kindAlone[key]?.let { same(it, value) } == true
                }
            }

    /**
     * Of the lessons [found], those that stand: a label this page prints two of the saved values under names neither,
     * one the phone read right included; and told to the readers after what they knew, so it stands over an earlier
     * paper's label for another value, a lesson reads the saved value here and keeps what was right. The earlier
     * lessons it takes the place of join [forgotten].
     */
    private fun learnedLessons(
        paper: Paper,
        found: List<CaptureLesson>,
        standing: List<CaptureLesson>,
        forgotten: MutableList<CaptureLesson>,
    ): List<CaptureLesson> {
        val saved = paper.saved.values
        val known = paper.right.mapNotNull { key ->
            label(saved.getValue(key), key, paper.text, paper.window)
                ?.let { CaptureLesson(paper.issuer, paper.kind, key, it) }
        }
        val disputed = LessonBook.disputed(found + known)
        val learned = mutableListOf<CaptureLesson>()
        for (lesson in found.filter { it !in disputed }) {
            val trial = LessonBook(paper.source.lessons.lessons.filter { it !in forgotten } + learned + lesson)
            val again = firstValues(paper.readWith(trial).fields)
            if ((paper.right + lesson.field).all { key -> again[key]?.let { same(it, saved[key]) } == true }) {
                learned.add(lesson)
                forgotten += standing.filter { it.contradicts(lesson) && it !in forgotten }
            }
        }
        return learned
    }

    private fun candidateLesson(
        key: String,
        value: CaptureValue,
        paper: Paper,
        personal: Set<String>,
    ): CaptureLesson? {
        val label = label(value, key, paper.text, paper.window) ?: return null
        if (!accepts(label, value, personal)) return null
        val lesson = CaptureLesson(paper.issuer, paper.kind, key, label)
        return lesson.takeUnless { it.folded in paper.kind.profile.wordingsOtherThan(key) }
    }

    fun accepts(label: String, value: CaptureValue, personal: Set<String>): Boolean {
        if (!isLabelShaped(label)) return false
        val text = value.text
        if (text != null && RomanianText.compact(label).contains(RomanianText.compact(text))) return false
        return RomanianText.words(label).none { it in personal }
    }

    /**
     * Whether [label] is shaped like a label a lesson may keep, whoever wrote it (a backup's lessons are held to it
     * too): one to four words, no digits, no email address, no card number, nothing shaped like a CNP.
     */
    fun isLabelShaped(label: String): Boolean {
        val words = RomanianText.words(label)
        if (words.size !in 1..LONGEST_LABEL) return false
        if (holdsAValue(label) || words.none { it.length >= 2 }) return false
        return !PaymentCardNumbers.containsCardNumber(label) && !SearchPrivacy.containsCnpShaped(label)
    }

    /** Whether [text] holds what belongs to a value, never to a label: a digit, „²” too, or an email address's @. */
    private fun holdsAValue(text: String): Boolean =
        TextRules.characters(text).any { TextRules.isNumber(it) || it == "@" }

    /** Whether [character] is part of a word or a number, as the iPhone app's `isLetter` and `isNumber` read one. */
    private fun isWordPart(character: String): Boolean = TextRules.isLetter(character) || TextRules.isNumber(character)

    fun personalWords(values: Map<String, CaptureValue>): Set<String> =
        words(values.filterKeys { it !in issuerFields }.values.mapNotNull { it.text })

    fun words(texts: Collection<String>): Set<String> =
        texts.flatMapTo(mutableSetOf()) { text ->
            RomanianText.words(text).filter { it.length >= SHORTEST_TEXT }
        }

    /**
     * The proper names the page prints in its buyer's block ([RomanianFieldExtractor.buyerBlock]): the customer's
     * name and address as printed. Every word of an email address there and of what follows the buyer's label up to
     * a value („client: ion exemplu”), and elsewhere in the block each word that starts with a capital; none that is
     * a word of a label any table knows.
     */
    fun buyerBlockNames(text: CaptureText, kind: CaptureDocumentKind): Set<String> {
        val block = RomanianFieldExtractor.buyerBlock(text)
        if (block.isEmpty()) return emptySet()
        val lexicon = CaptureLexicon.builtIn
        val tableWords = (kind.profile.labels + CaptureCatalog.builtIn.commonLabels).flatMap { it.second }
        val known = words(
            tableWords + lexicon.buyerLabels + lexicon.nonItemWords +
                lexicon.holderAddressLabels + lexicon.policyholderNeighbourLabels,
        )
        val names = block.flatMapTo(mutableSetOf()) { line ->
            val original = text.original[line]
            val folded = text.folded[line]
            val printed = original.split(notLetters).filter { it.firstOrNull()?.isUpperCase() == true }
            val emails = original.split(spaces).filter { '@' in it }
            val beside = lexicon.buyerLabels.map { "$it:" }.filter { it in folded }
                .map { label -> upToANumber(folded.substringAfter(label)) }
            words(printed + emails + beside)
        }
        return names - known
    }

    private fun upToANumber(text: String): String =
        TextRules.characters(text).takeWhile { !TextRules.isNumber(it) }.joinToString("")

    fun label(value: CaptureValue, key: String, text: CaptureText, window: DateWindow): String? {
        val found = places(value, key, text, window).mapNotNull { labelAt(it, text) }
        val distinct = found.groupBy { RomanianText.fold(it) }
        return if (distinct.size == 1) found.first() else null
    }

    private fun places(value: CaptureValue, key: String, text: CaptureText, window: DateWindow): List<Place> =
        text.folded.indices.flatMap { index ->
            val line = text.folded[index]
            val starts: List<Int> = when (value) {
                is CaptureValue.Day -> RomanianFieldExtractor.dates(line, index, window)
                    .filter { it.day == value.value }
                    .map { it.range.first }
                is CaptureValue.MoneyValue -> RomanianFieldExtractor.amounts(line)
                    .filter { it.amount.compareTo(value.value.amount) == 0 }
                    .map { it.range.first }
                is CaptureValue.NumberValue -> RomanianFieldExtractor.numbers(
                    line,
                    if (key == CaptureFieldKeys.METER_INDEX) NumberKind.METER_INDEX else NumberKind.COUNT,
                ).filter { it.first.value.compareTo(value.value) == 0 }.map { it.second.first }
                is CaptureValue.Metric -> RomanianFieldExtractor.numbers(
                    line,
                    if (value.unit.key == "kilometres") NumberKind.KILOMETRES else NumberKind.METER_INDEX,
                ).filter { it.first.value.compareTo(value.value) == 0 }.map { it.second.first }
                is CaptureValue.Text -> textStarts(value.value, line)
                is CaptureValue.LineItems -> emptyList()
            }
            starts.map { Place(index, it) }
        }

    private fun textStarts(value: String, line: String): List<Int> {
        val target = RomanianText.compact(value)
        if (target.length < SHORTEST_TEXT) return emptyList()
        val marks = mutableListOf<Pair<Char, Int>>()
        for (i in line.indices) {
            val c = RomanianText.compact(line[i].toString())
            if (c.length == 1) marks.add(c[0] to i)
        }
        val wanted = target.toList()
        if (marks.size < wanted.size) return emptyList()
        fun standsApart(idx: Int?): Boolean = idx == null || !isWordPart(line[idx].toString())
        return (0..(marks.size - wanted.size)).mapNotNull { offset ->
            val matches = wanted.indices.all { k -> marks[offset + k].first == wanted[k] }
            if (!matches) return@mapNotNull null
            val start = marks[offset].second
            val end = marks[offset + wanted.size - 1].second
            val before = if (start > 0) start - 1 else null
            val after = if (end + 1 < line.length) end + 1 else null
            if (standsApart(before) && standsApart(after)) start else null
        }
    }

    private fun labelAt(place: Place, text: CaptureText): String? {
        val before = text.folded[place.line].substring(0, place.start)
        return when {
            TextRules.characters(before).any(::isWordPart) -> printedOn(place.line, place.start, text)
            text.boxes[place.line] == null -> {
                val aboveIdx = place.line - 1
                if (aboveIdx >= 0 && text.pages[aboveIdx] == text.pages[place.line]) {
                    printedOn(aboveIdx, null, text)
                } else {
                    null
                }
            }
            else -> {
                val above = LabelledLayout.lineAbove(place.line, text)?.let { printedOn(it, null, text) }
                val left = LabelledLayout.lineBefore(place.line, text, LessonBook.ROW_REACH)
                    ?.let { printedOn(it, null, text) }
                when {
                    above != null && left == null -> above
                    above == null && left != null -> left
                    above != null && left != null && RomanianText.fold(above) == RomanianText.fold(left) -> above
                    else -> null
                }
            }
        }
    }

    private fun printedOn(line: Int, end: Int?, text: CaptureText): String? {
        val folded = text.folded[line]
        val endIdx = end ?: folded.length
        val startIdx = afterLastValue(folded, endIdx)
        val slice = folded.substring(startIdx, endIdx)
        val words = RomanianText.words(slice)
        if (words.size !in 1..LONGEST_LABEL || holdsAValue(slice)) return null
        val original = text.original[line]
        val printed = if (original.length == folded.length) {
            original.substring(startIdx, endIdx)
        } else {
            words.joinToString(" ")
        }
        val label = LabelledLayoutFields.trimValueSeparators(printed)
        return label.ifEmpty { null }
    }

    fun afterLastValue(line: String, before: Int): Int {
        val prefix = line.substring(0, before)
        var cut = 0
        for (date in RomanianFieldExtractor.dates(prefix, 0)) {
            cut = maxOf(cut, date.range.last + 1)
        }
        for (amount in RomanianFieldExtractor.amounts(prefix)) {
            if (!amount.hasCurrency) continue
            var pos = amount.range.last + 1
            while (pos < prefix.length && prefix[pos].isWhitespace()) pos++
            while (pos < prefix.length && !prefix[pos].isWhitespace()) pos++
            cut = maxOf(cut, pos)
        }
        return cut
    }

    fun same(read: CaptureValue, saved: CaptureValue?): Boolean {
        if (saved == null) return false
        return when {
            read is CaptureValue.Text && saved is CaptureValue.Text ->
                RomanianText.compact(read.value) == RomanianText.compact(saved.value)
            read is CaptureValue.MoneyValue && saved is CaptureValue.MoneyValue ->
                read.value.amount.compareTo(saved.value.amount) == 0
            read is CaptureValue.Metric && saved is CaptureValue.Metric ->
                read.value.compareTo(saved.value) == 0
            read is CaptureValue.NumberValue && saved is CaptureValue.NumberValue ->
                read.value.compareTo(saved.value) == 0
            else -> read == saved
        }
    }

    private fun issuerName(
        saved: Map<String, CaptureValue>,
        page: CaptureText,
        kind: CaptureDocumentKind,
    ): String? {
        for (key in listOf(CaptureFieldKeys.PROVIDER, CaptureFieldKeys.RETAILER)) {
            val name = saved[key]?.text?.let { TextRules.trimming(it, TextRules::isWhitespaceOrNewline) }
            if (!name.isNullOrEmpty()) return name
        }
        return IssuerKey.name(page, kind)
    }

    private fun firstValues(fields: List<CaptureField>): Map<String, CaptureValue> {
        val map = linkedMapOf<String, CaptureValue>()
        for (field in fields) map.putIfAbsent(field.key, field.value)
        return map
    }

    private fun analyze(
        source: CaptureReadingSource,
        kind: CaptureDocumentKind,
        analyzer: CaptureAnalyzer,
    ): CaptureAnalyzer.Analysis = if (source.pages.isEmpty()) {
        analyzer.analyze(source.text, source.barcodes, source.referenceAt, kind)
    } else {
        analyzer.analyze(source.pages, source.barcodes, source.referenceAt, kind)
    }
}
