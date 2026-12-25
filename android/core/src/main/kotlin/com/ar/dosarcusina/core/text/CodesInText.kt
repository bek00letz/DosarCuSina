package com.ar.dosarcusina.core.text

import com.ar.dosarcusina.core.subscriptions.SubscriptionCode
import com.ar.dosarcusina.core.values.RomanianText
import com.ar.dosarcusina.core.values.TextRules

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
 * 2. **The value** is one word. After a separator (a word ending in „:” or „=”, or a „:”, „=” or dash alone)
 *    it is the next word, even on the next line. Without one it has to look like a code: at least
 *    [SHORTEST_BARE_VALUE] characters, with a digit, a symbol among letters or a capital inside a word in
 *    small letters, never a day, a time or a year after „în”.
 * 3. **Nothing** when the name's line ends in a sentence, or when more than [MOST_WORDS_BETWEEN] words come
 *    first.
 *
 * A word with „:” or „=” inside is two words there („PIN:1234”), unless digits stand on both sides
 * („10:30”). Quotes around the value and „,” „;” „.” „)” after it stay in the text. The name never holds a
 * digit, which may be part of a code, and a name that would hold the value finds nothing. A value an
 * identifier's name stands before is the identifier's („PIN și cod client: 12345678”, [identifierNames]).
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

    /** How many words other than a code's may stand between its word and the value. */
    const val MOST_WORDS_BETWEEN = 3

    /** How long a value with no separator before it has to be: a PIN's four digits. */
    const val SHORTEST_BARE_VALUE = 4

    /** The names of what identifies a contract rather than opens something: a subscription's codes. */
    val identifierNames: List<String> get() = SubscriptionCode.all.map { it.label }

    private val identifiers: List<RomanianText.Keyword> by lazy {
        identifierNames.map { RomanianText.Keyword(it, RomanianText.WordMatch.WORD) }
    }

    private val day = UnicodePattern.compile("""\d{1,4}[./\-]\d{1,2}[./\-]\d{1,4}""")
    private val time = UnicodePattern.compile("""\d{1,2}:\d{2}""")
    private val year = UnicodePattern.compile("""(19|20)\d\d""")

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

    /** The words of a code's word at [index]: one, or two for a word written in two („Wi Fi”). */
    private fun nameAt(index: Int, tokens: List<Token>): IntRange? {
        val token = tokens[index]
        val next = tokens.getOrNull(index + 1)?.takeIf { it.line == token.line && !it.namesACode }
        return when {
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
     * a separator stood before it, [between] words that name no code so far.
     */
    private tailrec fun read(index: Int, nameEnd: Int, separated: Boolean, between: Int, tokens: List<Token>): Value? {
        val token = tokens.getOrNull(index) ?: return null
        val names = !separated && token.namesACode
        val others = if (names) between else between + 1
        return when {
            separated -> token.value?.let { Value(index, it, nameEnd) }
            token.line != tokens[index - 1].line -> null
            token.text in separators -> read(index + 1, nameEnd, true, between, tokens)
            !names && looksLikeAValue(token.value, tokens[index - 1]) -> token.value?.let { Value(index, it, nameEnd) }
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

    private fun looksLikeAValue(piece: Piece?, previous: Token): Boolean {
        val characters = piece?.characters.orEmpty()
        if (piece == null || characters.size < SHORTEST_BARE_VALUE || isAMoment(piece.text, previous)) return false
        val hasLetter = characters.any(TextRules::isLetter)
        return characters.any(TextRules::isNumber) ||
            hasLetter && characters.any { it in VALUE_SYMBOLS } ||
            characters.drop(1).any(::isCapital) && characters.any(::isSmall)
    }

    /** A day („12.05.2024”), a time („10:30”), or a year after a word that makes it one („în 2024”). */
    private fun isAMoment(text: String, previous: Token): Boolean =
        day.matcher(text).matches() || time.matcher(text).matches() ||
            year.matcher(text).matches() && RomanianText.fold(previous.text) in beforeAYear

    private fun isCapital(character: String): Boolean =
        character != character.lowercase() && character == character.uppercase()

    private fun isSmall(character: String): Boolean =
        character != character.uppercase() && character == character.lowercase()

    /**
     * The name in the text's words up to the first digit, which may be part of a code („PIN 2: 0000” and
     * „PIN2: 0000” are both „PIN”).
     */
    private fun label(text: String, tokens: List<Token>): String {
        val name = TextRules.characters(text.substring(tokens.first().start, tokens.last().end))
            .takeWhile { !TextRules.isNumber(it) }
            .dropLastWhile { it in AFTER_A_NAME || isSpace(it) }
        return name.firstOrNull()?.uppercase().orEmpty() + name.drop(1).joinToString("")
    }

    /** What is left out of a name's end. */
    private const val AFTER_A_NAME = ":=,.;-–("

    private fun isSpace(character: String): Boolean = TextRules.isWhitespaceOrNewline(character.codePointAt(0))

    /** Some characters of the text, with the place they start at. */
    private class Piece(val start: Int, val characters: List<String>) {
        val text: String = characters.joinToString("")
    }

    /** A word of the text, apart from the next by spaces, with the [line] it is on. */
    private class Token(val start: Int, private val characters: List<String>, val line: Int) {
        val text: String = characters.joinToString("")
        val end: Int = start + text.length
        val namesACode: Boolean by lazy { CodeWords.namesACode(text) }
        val endsInSeparator: Boolean = characters.size > 1 && characters.last() in PARTS_A_WORD
        val endsASentence: Boolean = characters.last() in ENDS_A_SENTENCE

        /**
         * The value in this word: without the quotes around it and the punctuation after it. Null when nothing
         * is left.
         */
        val value: Piece? by lazy {
            val opened = characters.takeWhile { it in QUOTES_BEFORE }
            var kept = characters.drop(opened.size)
            while (kept.isNotEmpty() && goesAfterAValue(kept)) kept = kept.dropLast(1)
            Piece(start + opened.sumOf { it.length }, kept).takeIf { kept.isNotEmpty() }
        }

        /** Whether the last of [kept] is a quote, punctuation, or a parenthesis nothing in it opened. */
        private fun goesAfterAValue(kept: List<String>): Boolean =
            kept.last() in PUNCTUATION_AFTER || kept.last() == ")" && "(" !in kept

        companion object {
            private const val PARTS_A_WORD = ":="
            private const val ENDS_A_SENTENCE = ",.;!?"
            private const val QUOTES_BEFORE = "„“\"'«"
            private const val PUNCTUATION_AFTER = "”“\"'»,;."
            private val lineEnds = setOf("\n", "\u000B", "\u000C", "\r", "\r\n", "\u0085", "\u2028", "\u2029")

            /** The words of [text], each apart from the next by spaces. */
            fun split(text: String): List<Token> {
                val tokens = mutableListOf<Token>()
                val word = mutableListOf<String>()
                var line = 0
                var at = 0
                for (character in TextRules.characters(text)) {
                    if (isSpace(character)) {
                        tokens += parts(at, word, line)
                        word.clear()
                        if (character in lineEnds) line += 1
                    } else {
                        word += character
                    }
                    at += character.length
                }
                return tokens + parts(at, word, line)
            }

            /**
             * The word [characters] that ends at [end], cut after its first „:” or „=” that has something after
             * it, unless digits stand on both sides.
             */
            private fun parts(end: Int, characters: List<String>, line: Int): List<Token> {
                if (characters.isEmpty()) return emptyList()
                val start = end - characters.sumOf { it.length }
                val word = characters.toList()
                val cut = (0 until word.lastIndex).firstOrNull { index ->
                    val before = word.getOrNull(index - 1).orEmpty()
                    word[index] in PARTS_A_WORD && !(TextRules.isNumber(before) && TextRules.isNumber(word[index + 1]))
                } ?: return listOf(Token(start, word, line))
                val name = word.take(cut + 1)
                return listOf(
                    Token(start, name, line),
                    Token(start + name.sumOf { it.length }, word.drop(cut + 1), line),
                )
            }
        }
    }
}
