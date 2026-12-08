package com.ar.dosarcusina.catalog

import com.ar.dosarcusina.core.capture.CaptureAnalyzer
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.capture.CaptureLineItem
import com.ar.dosarcusina.core.capture.CaptureValue
import com.ar.dosarcusina.core.capture.ModelAnswerMapper
import com.ar.dosarcusina.core.capture.ModelQuestions
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.MachineText
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.io.File

class CatalogComponentResolverTest {
    @Test
    fun resolvesCatalogComponentsAndMatchesAnalyzerVector() {
        val resolver = CatalogComponentResolver()
        assertEquals("brakes.padsFront", resolver.componentKey("Plăcuțe frână față Bosch"))
        assertNull(resolver.componentKey("Manoperă"))

        val analyzerFile = File(sharedFolder, "test-vectors/capture/analyzer.json")
        val c = MachineText.parse(analyzerFile.readText()).jsonObject
            .getValue("cases").jsonArray.single().jsonObject
        val serviceText = c.getValue("serviceText").jsonPrimitive.content
        val today = CalendarDay(2026, 11, 2)

        val analysis = CaptureAnalyzer.standard(resolver)
            .analyze(serviceText, referenceAt = today.noon(DosarCalendar.zone()))
        val analyzedItems = (analysis.fields.first { it.key == CaptureFieldKeys.LINE_ITEMS }.value
            as CaptureValue.LineItems).items
        assertLineItems(c.getValue("serviceFields").jsonArray, analyzedItems)

        val mapped = ModelAnswerMapper.fields(
            fromAnswer = c.getValue("modelAnswer"),
            asked = ModelQuestions(CaptureDocumentKind.SERVICE_INVOICE, ModelQuestions.Reader.PAGE),
            recognizedText = serviceText,
            today = today,
            resolver = resolver,
        )
        val mappedItems = (mapped.first { it.key == CaptureFieldKeys.LINE_ITEMS }.value
            as CaptureValue.LineItems).items
        assertLineItems(c.getValue("modelMappedFields").jsonArray, mappedItems)
    }

    private fun assertLineItems(expectedFields: kotlinx.serialization.json.JsonArray, actual: List<CaptureLineItem>) {
        val expected = expectedFields
            .map { it.jsonObject }
            .first { it.getValue("key").jsonPrimitive.content == CaptureFieldKeys.LINE_ITEMS }
            .getValue("value").jsonObject
            .getValue("items").jsonArray
            .map { it.jsonObject }
        assertEquals(expected.size, actual.size)
        expected.zip(actual).forEach { (e, a) ->
            assertEquals(e.getValue("description").jsonPrimitive.content, a.description)
            val rawKey = e["componentKey"]
            val expKey = (rawKey as? kotlinx.serialization.json.JsonPrimitive)?.content
                ?.takeIf { rawKey !is kotlinx.serialization.json.JsonNull }
            assertEquals(expKey, a.componentKey)
        }
    }
}
