package com.ar.dosarcusina.core.capture

/** Check-digit-guided OCR-B correction helpers for ICAO Doc 9303 MRZ fields. */
internal object MRZRepair {
    enum class FieldContent { NUMERIC, ALPHANUMERIC }

    data class CheckedField(
        val value: String,
        val check: String,
        val valid: Boolean,
        val original: String,
    ) {
        val isRepaired: Boolean get() = value != original
        val unrepaired: CheckedField
            get() = if (isRepaired) CheckedField(original, check, false, original) else this
    }

    private const val MAXIMUM_REPAIRS = 2
    private const val DECIMAL_RADIX = 10
    private const val ASCII_UPPER_OFFSET = 55
    private val CHECK_WEIGHTS = intArrayOf(7, 3, 1)

    private val DIGIT_LOOKALIKES: Map<Char, Char> = mapOf(
        'O' to '0', 'Q' to '0', 'D' to '0', 'U' to '0',
        'I' to '1', 'L' to '1', 'T' to '1',
        'Z' to '2', 'S' to '5', 'B' to '8', 'G' to '6',
    )

    fun checkDigit(field: String): Int? {
        var sum = 0
        for (index in field.indices) {
            val v = characterValue(field[index]) ?: return null
            sum += v * CHECK_WEIGHTS[index % CHECK_WEIGHTS.size]
        }
        return sum % DECIMAL_RADIX
    }

    fun checked(raw: String, rawCheck: Char, content: FieldContent): CheckedField {
        val checkChar = DIGIT_LOOKALIKES[rawCheck] ?: rawCheck
        val check = checkChar.toString()
        val field = if (content == FieldContent.NUMERIC) {
            raw.map { DIGIT_LOOKALIKES[it] ?: it }.joinToString("")
        } else {
            fillers(raw)
        }
        val asRead = CheckedField(field, check, false, field)
        val expected = checkValue(checkChar) ?: return asRead
        if (checkDigit(field) == expected) return CheckedField(field, check, true, field)
        if (content != FieldContent.ALPHANUMERIC) return asRead
        return tryRepairs(field, check, expected, asRead)
    }

    private fun tryRepairs(
        field: String,
        check: String,
        expected: Int,
        asRead: CheckedField,
    ): CheckedField {
        val chars = field.toCharArray()
        val choices = chars.indices.mapNotNull { idx ->
            val opts = alternatives(idx, chars)
            if (opts.isEmpty()) null else idx to opts
        }
        if (choices.isEmpty()) return asRead
        val cap = minOf(MAXIMUM_REPAIRS, choices.size)
        val firstMatch = (1..cap).asSequence()
            .map { uniquePassingRepair(chars, choices, it, expected) }
            .firstOrNull { it.isNotEmpty() }
        return if (firstMatch?.size == 1) CheckedField(firstMatch.first(), check, true, field) else asRead
    }

    private fun uniquePassingRepair(
        chars: CharArray,
        choices: List<Pair<Int, List<Char>>>,
        count: Int,
        expected: Int,
    ): Set<String> {
        val passing = linkedSetOf<String>()
        for (picked in combinations(choices.size, count)) {
            for (attempt in substitutions(chars, picked.map { choices[it] })) {
                if (checkDigit(attempt) == expected) {
                    passing.add(attempt)
                    if (passing.size > 1) return passing
                }
            }
        }
        return passing
    }

    private fun alternatives(index: Int, chars: CharArray): List<Char> {
        val ch = chars[index]
        val indices = listOf(index - 1, index + 1).filter { it in chars.indices }
        val nonFiller = indices.map { chars[it] }.filter { it != '<' }
        if (ch == 'K') {
            return if (nonFiller.size < indices.size) listOf('<') else emptyList()
        }
        val standsOut = if (ch.isLetter()) {
            nonFiller.any { it.isDigit() }
        } else {
            nonFiller.isNotEmpty() && nonFiller.all { it.isLetter() }
        }
        if (!standsOut) return emptyList()
        return CaptureText.lookAlikes.firstOrNull { ch in it }?.filter { it != ch } ?: emptyList()
    }

    private fun combinations(total: Int, count: Int): List<List<Int>> {
        if (count <= 0) return listOf(emptyList())
        if (total < count) return emptyList()
        val result = mutableListOf<List<Int>>()
        fun build(start: Int, current: List<Int>) {
            if (current.size == count) {
                result.add(current)
                return
            }
            for (i in start until total) build(i + 1, current + i)
        }
        build(0, emptyList())
        return result
    }

    private fun substitutions(chars: CharArray, choices: List<Pair<Int, List<Char>>>): List<String> {
        var results = listOf(chars)
        for ((index, options) in choices) {
            results = results.flatMap { partial ->
                options.map { opt -> partial.copyOf().apply { this[index] = opt } }
            }
        }
        return results.map { String(it) }
    }

    /**
     * A field that holds only letters (a country's code, a name, the document's code): a digit
     * read there can only be the letter it looks like (`0` is `O`, `1` is `I`), by recognition's
     * one list of look-alikes. Not a guess, as a letter where only a digit stands isn't.
     */
    fun letters(field: String): String = field.map { ch ->
        if (ch in '0'..'9') CaptureText.lookAlikes.firstOrNull { ch in it }?.firstOrNull { it.isLetter() } ?: ch else ch
    }.joinToString("")

    fun fillers(field: String): String {
        val chars = field.toCharArray()
        for (i in chars.indices) if (chars[i] == '«') chars[i] = '<'
        for (i in chars.indices) {
            if (chars[i] != 'K') continue
            val before = chars.getOrNull(i - 1)
            val after = chars.getOrNull(i + 1)
            if (before == '<' && (after == '<' || after == null)) chars[i] = '<'
        }
        return String(chars)
    }

    fun characterValue(ch: Char): Int? = when {
        ch == '<' -> 0
        ch in '0'..'9' -> ch - '0'
        ch in 'A'..'Z' -> ch.code - ASCII_UPPER_OFFSET
        else -> null
    }

    fun checkValue(ch: Char): Int? {
        val resolved = DIGIT_LOOKALIKES[ch] ?: ch
        return when {
            resolved == '<' -> 0
            resolved in '0'..'9' -> resolved - '0'
            else -> null
        }
    }
}
