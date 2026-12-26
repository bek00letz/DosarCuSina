package com.ar.dosarcusina.core.text

import com.ar.dosarcusina.core.capture.RomanianFieldExtractor
import com.ar.dosarcusina.core.values.MachineText
import com.ar.dosarcusina.core.values.RomanianNumber
import com.ar.dosarcusina.core.values.VectorFolder
import com.ar.dosarcusina.core.values.bool
import com.ar.dosarcusina.core.values.int
import com.ar.dosarcusina.core.values.label
import com.ar.dosarcusina.core.values.text
import com.ar.dosarcusina.core.values.texts
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import java.io.File
import kotlin.concurrent.thread

/**
 * What names a code, and which codes a text holds, as the iOS app answers, in
 * shared/test-vectors/secret-rows/, written by ios/DosarCuSinaTests/SecretRowVectorsTests.swift and
 * CodesInTextVectorsTests.swift.
 */
object SecretRowVectors : VectorFolder(
    folderName = "secret-rows",
    files = setOf("looks-like-code", "codes-in-text"),
    writtenBy = "the iOS SecretRowVectorsTests and CodesInTextVectorsTests, as each says",
) {
    /** The whole of [name]: its words and limits beside its cases. */
    fun whole(name: String): JsonObject =
        MachineText.parse(File(folder, "$name.json").readText()).jsonObject
}

class SecretRowVectorsTest {
    private val rule = SecretRowVectors.whole("codes-in-text")

    @Test
    fun `every file of answers is read by a test`() {
        val files = SecretRowVectors.folder.listFiles { file -> file.extension == "json" }.orEmpty()
        assertEquals(SecretRowVectors.files, files.map { it.nameWithoutExtension }.toSet())
    }

    @Test
    fun `the words that name a code are the iPhone's, form by form`() {
        val words = SecretRowVectors.whole("looks-like-code").getValue("words").jsonArray.map { word ->
            CodeWords.Word(word.jsonObject.text("name"), word.jsonObject.texts("forms"))
        }
        assertEquals(words, CodeWords.words)
    }

    @TestFactory
    fun `a name is a code's as on the iPhone`(): List<DynamicTest> =
        SecretRowVectors.tests("looks-like-code", { label(it, "label") }) { case ->
            assertEquals(case.bool("hidden"), CodeWords.namesACode(case.text("label")))
        }

    @Test
    fun `the rule's words and limits are the iPhone's`() {
        assertEquals(rule.texts("leads"), CodesInText.leads)
        assertEquals(rule.texts("joiners"), CodesInText.joiners)
        assertEquals(rule.texts("beforeAYear"), CodesInText.beforeAYear)
        assertEquals(rule.texts("separators"), CodesInText.separators)
        assertEquals(rule.text("valueSymbols"), CodesInText.VALUE_SYMBOLS)
        assertEquals(rule.text("addressPattern"), CodesInText.ADDRESS_PATTERN)
        assertEquals(rule.text("maskedCardNumberPattern"), PaymentCardNumbers.MASKED_PATTERN)
        assertEquals(rule.int("mostWordsBetween"), CodesInText.MOST_WORDS_BETWEEN)
        assertEquals(rule.int("shortestBareValue"), CodesInText.SHORTEST_BARE_VALUE)
        assertEquals(rule.texts("identifierNames"), CodesInText.identifierNames)
        assertEquals(rule.text("mark"), CodesInText.mark)
        assertEquals(rule.texts("moneyWords"), RomanianNumber.moneyWords)
        assertEquals(rule.texts("monthNames"), RomanianFieldExtractor.monthNames)
    }

    @TestFactory
    fun `codes in a text are found as on the iPhone`(): List<DynamicTest> =
        SecretRowVectors.tests("codes-in-text", { label(it, "text") }) { case ->
            val text = case.text("text")
            val expected = case.getValue("found").jsonArray.map { found ->
                found.jsonObject.text("label") to found.jsonObject.text("value")
            }
            val found = CodesInText.find(text)
            assertEquals(expected, found.map { it.label to it.value })
            found.forEach { assertEquals(it.value, text.substring(it.start, it.end), "Its place in the text") }
            val left = CodesInText.replacing(text, found, CodesInText.mark)
            assertEquals(emptyList<CodesInText.Found>(), CodesInText.find(left), "Once kept, nothing is offered twice")
        }

    @Test
    fun `a row named as a code's holds one unless its whole value says something else, as on the iPhone`() {
        for (case in rule.getValue("wholeValues").jsonArray.map { it.jsonObject }) {
            val value = case.text("value")
            assertEquals(case.bool("canBeACode"), CodesInText.canBeACode(value), value)
        }
    }

    @Test
    fun `patterns made of words that change don't pile up, from several threads`() {
        val threads = List(4) { part ->
            thread {
                repeat(TextPattern.MOST_KEPT / 2) { TextPattern.first("^cuvânt${part}x$it$", "cuvânt") }
            }
        }
        threads.forEach { it.join() }
        assertTrue(TextPattern.keptCount <= TextPattern.MOST_KEPT)
    }

    @Test
    fun `only the codes leave a text`() {
        val text = "Parola Wi-Fi: „Soare2024”.\nCheia e la vecini, PIN 0000"
        assertEquals(
            "Parola Wi-Fi: „(…)”.\nCheia e la vecini, PIN (…)",
            CodesInText.replacing(text, CodesInText.find(text), "(…)"),
        )
    }

    @Test
    fun `a found code is never printed`() {
        assertEquals(listOf("Found(label=PIN)"), CodesInText.find("PIN: 0000").map { it.toString() })
    }
}
