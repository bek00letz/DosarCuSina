package com.ar.dosarcusina.core.text

import java.util.regex.Pattern

/**
 * The one way a pattern that reads people's text is compiled, so it reads it as the iPhone app's
 * `NSRegularExpression` (ICU's) does: `\d`, `\w`, `\s` and `\b` are Unicode's (a digit of any
 * script is a digit, „ș” is a letter) and a case-insensitive pattern folds case by Unicode's rules.
 *
 * On Android, `java.util.regex` is ICU's and reads text that way by itself; it refuses
 * [Pattern.UNICODE_CHARACTER_CLASS] (the app would stop as it opens). On the JVM the tests run on,
 * that flag is what gives the same reading. So the flag is asked for only where it is accepted,
 * found once by trying it, never by naming a platform.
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
}
