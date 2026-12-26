package com.ar.dosarcusina.core.text

import java.util.regex.Pattern

/**
 * The regular expressions the text rules are written in, as the iOS app's `TextPattern`
 * (ios/Shared/TextPattern.swift) runs them through `NSRegularExpression`, which is ICU's: `\d`,
 * `\w`, `\s` and `\b` are Unicode's (a digit of any script is a digit), and a case-insensitive
 * pattern folds case by Unicode's rules. Every pattern here is compiled by [UnicodePattern],
 * which reads the same on Android and on the JVM, so a rule ported from Swift keeps its pattern
 * as written. Ranges are in UTF-16 code units, as `NSRange`'s.
 */
object TextPattern {
    /** One match: its groups (the whole match first, null for a group that took no part) and where it is. */
    class Match internal constructor(val groups: List<String?>, val range: IntRange) {
        operator fun get(index: Int): String? = groups.getOrNull(index)
    }

    /** How many patterns are kept: more than the app's own readers use. */
    const val MOST_KEPT = 1_000

    /** A map's own defaults, which have to be said to order it by use. */
    private const val FIRST_ROOM = 16
    private const val LOAD = 0.75f

    /**
     * The last [MOST_KEPT] patterns used, so patterns made from words that change never pile up; read and
     * written only inside its own lock, since capture reads away from the main thread.
     */
    private val compiled = object : LinkedHashMap<Pair<String, Boolean>, Pattern>(FIRST_ROOM, LOAD, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<String, Boolean>, Pattern>?) =
            size > MOST_KEPT
    }

    /** How many are kept now. */
    internal val keptCount: Int get() = synchronized(compiled) { compiled.size }

    /** Every match of [pattern] in [text], in order. A pattern that doesn't compile is a mistake in code: it throws. */
    fun matches(pattern: String, text: String, caseInsensitive: Boolean = true): List<Match> {
        val matcher = compile(pattern, caseInsensitive).matcher(text)
        val found = mutableListOf<Match>()
        while (matcher.find()) {
            val groups = (0..matcher.groupCount()).map { matcher.group(it) }
            found.add(Match(groups, matcher.start() until matcher.end()))
        }
        return found
    }

    fun first(pattern: String, text: String, caseInsensitive: Boolean = true): Match? =
        matches(pattern, text, caseInsensitive).firstOrNull()

    private fun compile(pattern: String, caseInsensitive: Boolean): Pattern =
        synchronized(compiled) {
            compiled.getOrPut(pattern to caseInsensitive) { UnicodePattern.compile(pattern, caseInsensitive) }
        }
}
