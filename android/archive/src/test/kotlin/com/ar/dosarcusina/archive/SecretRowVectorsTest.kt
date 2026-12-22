package com.ar.dosarcusina.archive

import com.ar.dosarcusina.archive.v3.CustomFact
import com.ar.dosarcusina.core.values.MachineText
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Which names make a row under Date importante start as „Cod secret”: the iOS app writes them
 * (SecretRowVectorsTests, from its `CustomFact`) and Android reads them, so both apps decide alike.
 */
class SecretRowVectorsTest {
    private val vectors = MachineText.parse(
        File(sharedFolder, "test-vectors/secret-rows/looks-like-code.json").readText(),
    ) as JsonObject

    @Test
    fun `the code words are the iPhone's`() {
        val words = (vectors.getValue("codeWords") as JsonArray).map { it.jsonPrimitive.content }
        assertEquals(words, CustomFact.CODE_WORDS)
        assertEquals(vectors.getValue("codeWordStemFrom").jsonPrimitive.int, CustomFact.CODE_WORD_STEM_FROM)
    }

    @Test
    fun `a row named as a code starts hidden, and an ordinary identifier doesn't`() {
        val cases = (vectors.getValue("cases") as JsonArray).map { it as JsonObject }
        assertTrue(cases.any { it.getValue("hidden").jsonPrimitive.boolean })
        assertTrue(cases.any { !it.getValue("hidden").jsonPrimitive.boolean })
        val wrong = cases.filter { case ->
            CustomFact.looksLikeCode(case.getValue("label").jsonPrimitive.content) !=
                case.getValue("hidden").jsonPrimitive.boolean
        }.map { it.getValue("label").jsonPrimitive.content }
        assertEquals(emptyList<String>(), wrong, "Decided otherwise than on the iPhone")
    }
}
