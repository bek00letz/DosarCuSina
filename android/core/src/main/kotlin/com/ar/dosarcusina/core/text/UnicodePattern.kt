package com.ar.dosarcusina.core.text

import java.util.regex.Pattern

/**
 * The one way every pattern in the app is compiled, so it reads text as the iPhone app's
 * `NSRegularExpression` (ICU's) does, and the same on the phone and in the tests: `\d`, `\w`, `\s`
 * and `\b` are Unicode's (a digit of any script is a digit, „ș” is a letter) and a case-insensitive
 * pattern folds case by Unicode's rules.
 *
 * On Android, `java.util.regex` (and Kotlin's `Regex` over it) is ICU's and reads text that way by
 * itself; it refuses [Pattern.UNICODE_CHARACTER_CLASS] (the app would stop as it opens). On the JVM
 * the tests run on, a pattern compiled without that flag reads ASCII only, so a test could pass on a
 * reading the phone never makes. So the flag is asked for only where it is accepted, found once by
 * trying it, never by naming a platform; and no pattern is compiled another way (detekt's
 * `DosarPatternOutsideUnicodePattern`). A pattern meant for machine text (an id, a PDF's syntax)
 * spells its classes (`[0-9]`, `[A-Za-z]`) where only ASCII is meant.
 */
object UnicodePattern {
    private val unicode: Int = try {
        Pattern.compile("", Pattern.UNICODE_CHARACTER_CLASS)
        Pattern.UNICODE_CHARACTER_CLASS
    } catch (_: IllegalArgumentException) {
        Pattern.UNICODE_CASE
    }

    fun compile(pattern: String, caseInsensitive: Boolean = false): Pattern =
        Pattern.compile(pattern, unicode or (if (caseInsensitive) Pattern.CASE_INSENSITIVE else 0))

    /** The same pattern as Kotlin's [Regex]. */
    fun regex(pattern: String, caseInsensitive: Boolean = false): Regex = compile(pattern, caseInsensitive).toRegex()
}
