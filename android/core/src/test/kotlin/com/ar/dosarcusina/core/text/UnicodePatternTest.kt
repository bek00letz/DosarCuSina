package com.ar.dosarcusina.core.text

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Patterns read people's text as the iPhone app's ICU patterns do, here on the JVM as on a phone
 * (where `java.util.regex` is ICU's and refuses the JVM's flag for it).
 */
class UnicodePatternTest {
    @Test
    fun `a digit of any script is a digit`() {
        assertTrue(UnicodePattern.compile("^\\d+$").matcher("١٢").find())
        assertTrue(UnicodePattern.compile("^\\d+$").matcher("１２").find())
    }

    @Test
    fun `ș and ț are letters of a word`() {
        assertTrue(UnicodePattern.compile("^\\w+$").matcher("ștampilă").find())
        assertTrue(UnicodePattern.compile("\\bțară\\b").matcher("o țară").find())
    }

    @Test
    fun `a no-break space is a space`() {
        assertTrue(UnicodePattern.compile("^\\s$").matcher(" ").find())
    }

    @Test
    fun `case folds by Unicode's rules`() {
        assertTrue(UnicodePattern.compile("^ș$", caseInsensitive = true).matcher("Ș").find())
        assertTrue(UnicodePattern.compile("^ă$", caseInsensitive = true).matcher("Ă").find())
    }

    @Test
    fun `Kotlin's Regex from the one compiler reads the same`() {
        assertTrue(UnicodePattern.regex("^\\d+$").matches("١٢"))
        assertTrue(UnicodePattern.regex("\\bțară\\b").containsMatchIn("o țară"))
        assertTrue(UnicodePattern.regex("^ș$", caseInsensitive = true).matches("Ș"))
        assertTrue(UnicodePattern.regex("^\\s$").matches("\u00A0"))
    }
}
