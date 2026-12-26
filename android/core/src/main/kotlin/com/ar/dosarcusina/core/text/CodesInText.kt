package com.ar.dosarcusina.core.text

import com.ar.dosarcusina.core.capture.RomanianFieldExtractor
import com.ar.dosarcusina.core.capture.printedCalendarDay
import com.ar.dosarcusina.core.subscriptions.SubscriptionCode
import com.ar.dosarcusina.core.values.RomanianNumber
import com.ar.dosarcusina.core.values.RomanianText
import com.ar.dosarcusina.core.values.TextRules
import com.ar.dosarcusina.core.values.statesMoney
import com.ar.dosarcusina.core.wording.Word

/**
 * A code typed into ordinary text (a note, the value of a row under Date importante): „Parola Wi-Fi:
 * Soare2024”, „PIN card 1234”. The one rule that finds one, so it can be offered to keep as a „Cod secret”
 * row, as the iOS app's `CodesInText` (ios/DosarCuSina/Services/Security/CodesInText.swift), which wrote the
 * answers both apps' tests check: shared/test-vectors/secret-rows/codes-in-text.json.
 *
 * A code needs two things side by side: a word that names one ([CodeWords]) and a value after it. „Schimbă
 * parola” alone, or „parola expiră lunar”, says nothing. Read line by line, in words apart by spaces:
 *
 * 1. **The name** starts at a word that names a code („Parola”, „PIN-ul”, „Wi Fi” as two words), with „cod”
 *    or „codul” just before it. Further words that name a code go on with it („Parola Wi-Fi”), and so do up
 *    to [MOST_WORDS_BETWEEN] other words before the value („Parola de la router”), joining words at its end
 *    („e”, „este”) left out of the name.
 * 2. **The value** is one word that looks like a code: at least [SHORTEST_BARE_VALUE] characters, with a
 *    digit, a symbol among letters or a capital inside a word in small letters. After a separator (a word
 *    ending in „:” or „=”, or a „:”, „=” or dash alone) it is the next word, even on the next line, and there
 *    any other word counts too when it stands alone: the last on its line, or before „,” „;” or „.” („Parola:
 *    casa”, never „Alarmă: instalată de firmă”). A word there that ends in „:”, or that names a code itself
 *    and has no digit, starts a name of its own („Parole:”, then „Wi-Fi: Soare2024”).
 * 3. **Never** a day the calendar has („12.05.2024”, „12 mai 2027”; „12-34-56” is no day, so it is a code), a
 *    whole web or email address („www.exemplu.ro”, „nume@exemplu.ro”), a time („10:30”), a year after „în” or
 *    a month („revizie mai 2027”), an amount with its currency („1200 lei”, „1500 de lei”) or a phone number,
 *    by the app's own readers ([RomanianFieldExtractor], [RomanianNumber.statesMoney]). Four to eight digits
 *    with nothing between them are never read as a day or a phone („PIN 120527”).
 * 4. **Nothing** when the name's line ends in a sentence, or when more than [MOST_WORDS_BETWEEN] words come
 *    first.
 *
 * The [mark] left where a kept code stood is never a value nor part of a name: a name it stands after is done
 * („Parola Wi-Fi: (cod secret)”).
 *
 * A word with „:” or „=” inside is two words there („PIN:1234”), unless digits stand on both sides („10:30”)
 * or the word is an address („https://exemplu.ro”). Quotes and a pair of brackets around the value, and
 * „,” „;” „.” „)” after it, stay in the text.
 *
 * A card number the app masked („•••• 1111”, by the mask's own rule, [PaymentCardNumbers.MASKED_PATTERN]) is
 * never a value either: its digits are the card's. It is passed over where it says which card a code is for
 * („PIN card •••• 1111: 0000”): it counts as none of the words before the value, and the name ends before it.
 *
 * The name never holds a digit, which may be part of a code, and a name that would hold the value finds
 * nothing. A value an identifier's name stands before is the identifier's („PIN și cod client: 12345678”,
 * [identifierNames]).
 */
@Suppress("TooManyFunctions") // One rule, each part of it with a name.
object CodesInText {
    /** A code found in a text. */
    data class Found(
        /** The row's name, in the text's own words („Parola Wi-Fi”), its first letter a capital. */
        val label: String,
        /** The code as typed. */
        val value: String,
        /** Where the code starts in the text it was found in. */
        val start: Int,
    ) {
        /** Where it ends: the place after its last character. */
        val end: Int get() = start + value.length

        /** Never says the code, wherever it is printed. */
        override fun toString(): String = "Found(label=$label)"
    }

    /** Words that may stand just before a code's word and belong to its name („Cod alarmă”). */
    val leads: List<String> = listOf("cod", "codul", "code")

    /** Words that join a name to its value and are left out of the name („Parola e Soare2024”). */
    val joiners: List<String> = listOf("e", "este", "era", "is", "sunt")

    /** Words before a year that make it a moment, not a code („în 2024”). */
    val beforeAYear: List<String> = listOf("in", "din", "anul", "since")

    /** A word alone that parts a name from its value. */
    val separators: List<String> = listOf(":", "=", "-", "–", "—")

    /** Symbols that make a word among letters look like a code („Casa#1”, „soare!mare”). */
    const val VALUE_SYMBOLS = "!@#$%^&*_+?~"

    /**
     * All of a web address (one that starts with „www.” or a scheme such as „https:”) or an email address,
     * whatever its capitals, with „<” and „>” around it and a separator after it left in. A word that only has an
     * „@” or a dot in it may be a password („soare@mare”, „soare.mare”).
     */
    const val ADDRESS_PATTERN = """^<?(?:[a-z0-9._%+\-]+@(?:[a-z0-9\-]+\.)+[a-z]{2,}|""" +
        """(?:[a-z][a-z0-9+.\-]*://[a-z0-9\-]+(?:\.[a-z0-9\-]+)*|""" +
        """www\.(?:[a-z0-9\-]+\.)+[a-z]{2,})(?::\d+)?(?:[/?#]\S*)?)>?[:=]?\z"""

    /** How many words other than a code's may stand between its word and the value. */
    const val MOST_WORDS_BETWEEN = 3

    /** How long a value with no separator before it has to be: a PIN's four digits. */
    const val SHORTEST_BARE_VALUE = 4

    /** What stands in a text where a code kept as a secret was, read as one word. */
    val mark: String by lazy { Word.app("(cod secret)").written() }

    /** The names of what identifies a contract rather than opens something: a subscription's codes. */
    val identifierNames: List<String> get() = SubscriptionCode.all.map { it.label }

    private val identifiers: List<RomanianText.Keyword> by lazy {
        identifierNames.map { RomanianText.Keyword(it, RomanianText.WordMatch.WORD) }
    }

    private val threeGroups = UnicodePattern.compile("""(\d{1,4})[./\-](\d{1,2})[./\-](\d{1,4})""")
    private val time = UnicodePattern.compile("""\d{1,2}:\d{2}""")
    private val year = UnicodePattern.compile("""(19|20)\d\d""")
    private val unbroken = UnicodePattern.compile("""\d{4,8}""")

    /** Where a value stands: its word, its characters, and where its name ends (the word after its last). */
    private class Value(val token: Int, val piece: Piece, val nameEnd: Int)

    /** Every code in [text], in order. */
    fun find(text: String): List<Found> {
        val tokens = Token.split(text)
        val found = mutableListOf<Found>()
        var index = 0
        var free = 0
        while (index < tokens.size) {
            val name = nameAt(index, tokens)
            val first = name?.let { withItsLead(it.first, free, tokens) } ?: index
            val value = name?.let { valueAfter(it, tokens) }
                ?.takeUnless { holdsAnIdentifiersName(text, tokens.subList(first, it.token)) }
            if (value == null) {
                index = (name?.last ?: index) + 1
            } else {
                val label = label(text, tokens.subList(first, value.nameEnd))
                val code = value.piece
                // Never a name that holds the code: it is said where the code isn't hidden.
                if (RomanianText.compact(code.text) !in RomanianText.compact(label)) {
                    found += Found(label, code.text, code.start)
                }
                index = value.token + 1
                free = index
            }
        }
        return found
    }

    /** [text] with each code found in it ([found]) replaced by [mark], every other character as it was. */
    fun replacing(text: String, found: List<Found>, mark: String): String =
        // From the last to the first, so the earlier places still hold.
        found.sortedByDescending { it.start }.fold(text) { left, code -> left.replaceRange(code.start, code.end, mark) }

    /**
     * Whether [value], all that a row named as a code's holds, can be one: not a day, a time, an address, an amount
     * with its currency, a phone number or a card number the app masked, nor the [mark] of a code kept before.
     */
    fun canBeACode(value: String): Boolean {
        val whole = TextRules.trimming(value, TextRules::isWhitespaceOrNewline)
        val words = Token.words(whole)
        val isWithDe = words.size > 2 && RomanianText.fold(words[words.lastIndex - 1]) == "de"
        val amount = if (isWithDe) words.dropLast(2) + words.last() else words
        val isSomethingElse = whole == mark || isADayOrATime(whole) || isAnAddress(whole) ||
            RomanianNumber.statesMoney(amount.joinToString(" ")) || whole.indices in daysAndPhones(whole) ||
            whole.indices in maskedCardNumbers(whole)
        return !isSomethingElse
    }

    /** The words of a code's word at [index]: one, or two for a word written in two („Wi Fi”). */
    private fun nameAt(index: Int, tokens: List<Token>): IntRange? {
        val token = tokens[index]
        val next = tokens.getOrNull(index + 1)
            ?.takeIf { it.line == token.line && !it.holdsTheMark && !it.namesACode }
        return when {
            token.holdsTheMark -> null
            token.namesACode -> index..index
            next != null && CodeWords.namesACode("${token.text} ${next.text}") -> index..index + 1
            else -> null
        }
    }

    /** Where the name starts: at the „cod” just before the code's word, unless a value found before holds it. */
    private fun withItsLead(first: Int, free: Int, tokens: List<Token>): Int {
        val lead = tokens.getOrNull(first - 1)?.takeIf { first > free && it.line == tokens[first].line }
        return if (lead != null && RomanianText.compact(lead.text).lowercase() in leads) first - 1 else first
    }

    private fun valueAfter(name: IntRange, tokens: List<Token>): Value? {
        val last = tokens[name.last]
        if (!last.endsInSeparator && last.endsASentence) return null
        return read(name.last + 1, name.last + 1, last.endsInSeparator, 0, tokens)
            ?.let { Value(it.token, it.piece, trimmingJoiners(it.nameEnd, tokens)) }
    }

    /**
     * Reads on from the word at [index] for the value of a name that ends before [nameEnd]: [separated] once
     * a separator stood before it, [between] words that name no code so far (a masked card number counts as
     * none). A name that comes to [mark] is done: its code was kept already.
     */
    private tailrec fun read(index: Int, nameEnd: Int, separated: Boolean, between: Int, tokens: List<Token>): Value? {
        val token = tokens.getOrNull(index)?.takeUnless { it.holdsTheMark } ?: return null
        val names = !separated && token.namesACode
        val others = if (names || token.isOfAMaskedCardNumber) between else between + 1
        return when {
            separated -> valueAt(index, tokens, afterSeparator = true)?.let { Value(index, it, nameEnd) }
            token.line != tokens[index - 1].line -> null
            token.text in separators -> read(index + 1, nameEnd, true, between, tokens)
            !names && valueAt(index, tokens) != null -> token.value?.let { Value(index, it, nameEnd) }
            others > MOST_WORDS_BETWEEN || (!token.endsInSeparator && token.endsASentence) -> null
            else -> read(index + 1, index + 1, token.endsInSeparator, others, tokens)
        }
    }

    private fun trimmingJoiners(end: Int, tokens: List<Token>): Int {
        var trimmed = end
        while (trimmed > 1 && RomanianText.fold(tokens[trimmed - 1].text) in joiners) trimmed -= 1
        return trimmed
    }

    /**
     * Whether an identifier's name stands in the words from the code's name to the value, so the value is the
     * identifier's: the names of a subscription's codes, as they are declared ([SubscriptionCode.label]).
     */
    private fun holdsAnIdentifiersName(text: String, tokens: List<Token>): Boolean {
        val between = RomanianText.fold(text.substring(tokens.first().start, tokens.last().end))
        return identifiers.any { it.isFound(between) }
    }

    /**
     * The value in the word at [index], if it is one: it looks like a code, or [afterSeparator] stands alone,
     * and says nothing else.
     */
    private fun valueAt(index: Int, tokens: List<Token>, afterSeparator: Boolean = false): Piece? =
        tokens[index].value
            ?.takeUnless { afterSeparator && tokens[index].startsItsOwnName }
            ?.takeIf { looksLikeACode(it) || afterSeparator && standsAlone(it, index, tokens) }
            ?.takeUnless { isSomethingElse(it, index, tokens) }

    /**
     * Whether a word looks like a code wherever it stands: long enough, with a digit, a symbol among letters or
     * a capital inside a word in small letters.
     */
    private fun looksLikeACode(piece: Piece): Boolean {
        val characters = piece.characters
        if (characters.size < SHORTEST_BARE_VALUE) return false
        val hasLetter = characters.any(TextRules::isLetter)
        return characters.any(TextRules::isNumber) ||
            hasLetter && characters.any { it in VALUE_SYMBOLS } ||
            characters.drop(1).any(::isCapital) && characters.any(::isSmall)
    }

    /**
     * Whether the word at [index] is all its name's separator is followed by: the last on its line, or with
     * „,” „;” or „.” after it.
     */
    private fun standsAlone(piece: Piece, index: Int, tokens: List<Token>): Boolean {
        val token = tokens[index]
        if (piece.characters.none { TextRules.isLetter(it) || TextRules.isNumber(it) }) return false
        val isFollowed = tokens.getOrNull(index + 1)?.line == token.line
        return !isFollowed || token.source.substring(piece.end, token.end).any { it in ENDS_A_VALUE }
    }

    /**
     * Whether [piece], in the word at [index], says something other than a code wherever it stands: a masked
     * card number, an address, a day, a time, a year after a word that makes it one, an amount with its
     * currency, a phone number, or a part of one of them.
     */
    private fun isSomethingElse(piece: Piece, index: Int, tokens: List<Token>): Boolean {
        if (tokens[index].isOfAMaskedCardNumber || isAnAddress(piece.text)) return true
        if (piece.characters.none(TextRules::isNumber)) return false
        return isAMoment(piece.text, tokens[index - 1]) ||
            statesMoney(piece, index, tokens) ||
            isPartOfADayOrAPhone(piece, tokens[index])
    }

    /** Where the card numbers the app masked stand in [text], their last digits included. */
    private fun maskedCardNumbers(text: String): List<IntRange> =
        TextPattern.matches(PaymentCardNumbers.MASKED_PATTERN, text).map { it.range }

    /** „1200 lei”, „1500 de lei”, „350€”: the number and the word after it, „de” between them left out. */
    private fun statesMoney(piece: Piece, index: Int, tokens: List<Token>): Boolean {
        val token = tokens[index]
        val next = tokens.getOrNull(index + 1)
        val after = if (next != null && RomanianText.fold(next.text) == "de") tokens.getOrNull(index + 2) else next
        val currency = after?.takeIf { it.line == token.line && piece.end == token.end }?.firstLetters
        return RomanianNumber.statesMoney(piece.text) ||
            currency != null && RomanianNumber.statesMoney("${piece.text} $currency")
    }

    /** Read over the word's whole line, since both may be written in several words („0700 000 000”). */
    private fun isPartOfADayOrAPhone(piece: Piece, token: Token): Boolean {
        val lineEnd = token.source.indexOfAny(LINE_ENDS, token.end).takeIf { it >= 0 } ?: token.source.length
        val line = token.source.substring(token.lineStart, lineEnd)
        val place = piece.start - token.lineStart until piece.end - token.lineStart
        return daysAndPhones(line).any { it.first <= place.last && place.first <= it.last }
    }

    /**
     * Where the readers capture reads days and phone numbers with find one in [line]. Neither a short number
     * („*1234”) nor four to eight digits with nothing between them count: each is as likely a keypad's code.
     */
    private fun daysAndPhones(line: String): List<IntRange> {
        val days = RomanianFieldExtractor.dates(line, 0).map { it.range }
        val phones = RomanianFieldExtractor.phoneMatches(line).filterNot { it.first.startsWith("*") }.map { it.second }
        return (days + phones).filterNot { unbroken.matcher(line.substring(it)).matches() }
    }

    /** „12.05.2024” or „10:30”, and nothing else. */
    private fun isADayOrATime(text: String): Boolean = isADay(text) || time.matcher(text).matches()

    /**
     * Whether three groups of digits are a day the calendar has, in a year a document prints: as capture reads
     * one („12.05.2024”), or with the year first („2024/05/12”). Any others may be a code („12-34-56”).
     */
    private fun isADay(text: String): Boolean {
        val groups = threeGroups.matcher(text).takeIf { it.matches() } ?: return false
        val (first, month, last) = (1..groups.groupCount()).map { groups.group(it).orEmpty() }
        return if (first.length == YEAR_DIGITS && last.length <= DAY_DIGITS) {
            printedCalendarDay(first.toInt(), month.toInt(), last.toInt()) != null
        } else {
            RomanianFieldExtractor.dates(text, 0).any { it.range == text.indices }
        }
    }

    /** Whether [text] is all of a web or email address ([ADDRESS_PATTERN]). */
    private fun isAnAddress(text: String): Boolean = TextPattern.first(ADDRESS_PATTERN, text) != null

    /** A day, a time, or a year after a word or a month that makes it one („în 2024”, „mai 2027”). */
    private fun isAMoment(text: String, previous: Token): Boolean {
        if (isADayOrATime(text)) return true
        val before = RomanianText.fold(previous.text)
        return year.matcher(text).matches() && (before in beforeAYear || before in RomanianFieldExtractor.monthNames)
    }

    private fun isCapital(character: String): Boolean =
        character != character.lowercase() && character == character.uppercase()

    private fun isSmall(character: String): Boolean =
        character != character.uppercase() && character == character.lowercase()

    /**
     * The name in the text's words up to the first digit, which may be part of a code („PIN 2: 0000” and
     * „PIN2: 0000” are both „PIN”), or to a card number the app masked.
     */
    private fun label(text: String, tokens: List<Token>): String {
        val words = text.substring(tokens.first().start, tokens.last().end)
        val name = TextRules.characters(words.substringBefore(PaymentCardNumbers.MASK))
            .takeWhile { !TextRules.isNumber(it) }
            .dropLastWhile { it in AFTER_A_NAME || isSpace(it) }
        return name.firstOrNull()?.uppercase().orEmpty() + name.drop(1).joinToString("")
    }

    private const val YEAR_DIGITS = 4
    private const val DAY_DIGITS = 2

    /** What is left out of a name's end. */
    private const val AFTER_A_NAME = ":=,.;-–("

    /** What ends a plain word that is a value („Parola: casa, …”). */
    private const val ENDS_A_VALUE = ",;."

    /** What ends a line, by its characters. */
    private val LINE_ENDS = charArrayOf('\n', '\u000B', '\u000C', '\r', '\u0085', '\u2028', '\u2029')

    private fun isSpace(character: String): Boolean = TextRules.isWhitespaceOrNewline(character.codePointAt(0))

    /** Some characters of the text, with the place they start at. */
    private class Piece(val start: Int, val characters: List<String>) {
        val text: String = characters.joinToString("")
        val end: Int = start + text.length
    }

    /** A line of the [source] text: which it is, where it starts, and the text's masked [cardNumbers]. */
    private class Line(val source: String, val number: Int, val start: Int, val cardNumbers: List<IntRange>)

    /**
     * A word of the text, apart from the next by spaces, with the line it is on. The [mark] of a code kept
     * before is one word, whatever stands against it.
     */
    private class Token(val start: Int, private val characters: List<String>, private val on: Line) {
        val source: String get() = on.source
        val line: Int get() = on.number
        val lineStart: Int get() = on.start
        val text: String = characters.joinToString("")
        val end: Int = start + text.length
        val holdsTheMark: Boolean by lazy { mark in text }

        /** Whether it is, or holds, a part of a card number the app masked: its dots or its last digits. */
        val isOfAMaskedCardNumber: Boolean = on.cardNumbers.any { it.first < end && start <= it.last }
        val namesACode: Boolean by lazy { CodeWords.namesACode(text) }

        /** The letters it starts with, or its first character when that is none: „lei” of „lei/lună”, „€”. */
        val firstLetters: String
            get() = characters.takeWhile(TextRules::isLetter).ifEmpty { characters.take(1) }.joinToString("")

        val endsInSeparator: Boolean = characters.size > 1 && characters.last() in PARTS_A_WORD
        val endsASentence: Boolean = characters.last() in ENDS_A_SENTENCE

        /**
         * Whether it starts a name of its own rather than being the value of the one before: it ends in „:”, or
         * names a code and has no digit. „=” may end a code („Zm9vMTIz=”).
         */
        val startsItsOwnName: Boolean
            get() = characters.size > 1 && characters.last() == ":" ||
                namesACode && characters.none(TextRules::isNumber)

        /**
         * The value in this word: without the quotes or the pair of brackets around it and the punctuation after
         * it. Null when nothing is left.
         */
        val value: Piece? by lazy {
            val opened = characters.takeWhile { it in QUOTES_BEFORE }
            var kept = characters.drop(opened.size)
            while (kept.isNotEmpty() && goesAfterAValue(kept)) kept = kept.dropLast(1)
            var from = start + opened.sumOf { it.length }
            if (isInBrackets(kept)) {
                kept = kept.subList(1, kept.lastIndex)
                from += 1
            }
            Piece(from, kept).takeIf { kept.isNotEmpty() }
        }

        /** Whether one pair of brackets stands around all of [kept], with no other in it. */
        private fun isInBrackets(kept: List<String>): Boolean =
            kept.size > 1 && kept.first() == "(" && kept.last() == ")" && kept.count { it == "(" || it == ")" } == 2

        /** Whether the last of [kept] is a quote, punctuation, or a parenthesis nothing in it opened. */
        private fun goesAfterAValue(kept: List<String>): Boolean =
            kept.last() in PUNCTUATION_AFTER || kept.last() == ")" && "(" !in kept

        companion object {
            private const val PARTS_A_WORD = ":="
            private const val ENDS_A_SENTENCE = ",.;!?"
            private const val QUOTES_BEFORE = "„“\"'«"
            private const val PUNCTUATION_AFTER = "”“\"'»,;."
            private val lineEnds = setOf("\n", "\u000B", "\u000C", "\r", "\r\n", "\u0085", "\u2028", "\u2029")

            /** The words of [text] as they are written, each apart from the next by spaces. */
            fun words(text: String): List<String> {
                val words = mutableListOf("")
                for (character in TextRules.characters(text)) {
                    if (isSpace(character)) words += "" else words[words.lastIndex] += character
                }
                return words.filter { it.isNotEmpty() }
            }

            /** The words of [text], each with its place and its line. */
            fun split(text: String): List<Token> {
                val tokens = mutableListOf<Token>()
                val word = mutableListOf<String>()
                var line = Line(text, 0, 0, maskedCardNumbers(text))
                var at = 0
                for (piece in pieces(text)) {
                    if (isSpace(piece)) {
                        tokens += parts(at, word, line)
                        word.clear()
                        if (piece in lineEnds) {
                            line = Line(text, line.number + 1, at + piece.length, line.cardNumbers)
                        }
                    } else {
                        word += TextRules.characters(piece)
                    }
                    at += piece.length
                }
                return tokens + parts(at, word, line)
            }

            /** The characters of [text], each [mark] in it whole. */
            private fun pieces(text: String): List<String> {
                if (mark !in text) return TextRules.characters(text)
                return text.split(mark).flatMapIndexed { index, left ->
                    if (index == 0) TextRules.characters(left) else listOf(mark) + TextRules.characters(left)
                }
            }

            /**
             * The word [characters] that ends at [end], cut after its first „:” or „=” that has something after
             * it, unless digits stand on both sides or the word is an address („https://exemplu.ro”).
             */
            private fun parts(end: Int, characters: List<String>, line: Line): List<Token> {
                if (characters.isEmpty()) return emptyList()
                val start = end - characters.sumOf { it.length }
                val word = characters.toList()
                val cut = (0 until word.lastIndex).firstOrNull { index ->
                    val before = word.getOrNull(index - 1).orEmpty()
                    word[index] in PARTS_A_WORD && !(TextRules.isNumber(before) && TextRules.isNumber(word[index + 1]))
                }?.takeUnless { isAnAddress(Token(start, word, line).value?.text.orEmpty()) }
                    ?: return listOf(Token(start, word, line))
                val name = word.take(cut + 1)
                return listOf(
                    Token(start, name, line),
                    Token(start + name.sumOf { it.length }, word.drop(cut + 1), line),
                )
            }
        }
    }
}
