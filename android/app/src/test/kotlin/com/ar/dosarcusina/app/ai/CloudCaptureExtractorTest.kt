package com.ar.dosarcusina.app.ai

import com.ar.dosarcusina.app.graph.PhoneLog
import com.ar.dosarcusina.app.phone.PhonePreferences
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.capture.CaptureResult
import com.ar.dosarcusina.core.capture.CaptureTier
import com.ar.dosarcusina.core.capture.CapturedDocumentRef
import com.ar.dosarcusina.core.values.CalendarDay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.math.BigDecimal
import java.util.UUID
import java.util.concurrent.Executor

class CloudCaptureExtractorTest {
    @TempDir
    lateinit var tempRoot: File

    private fun configuredSettings(): AISettingsStore {
        val prefs = PhonePreferences(
            file = File(tempRoot, "extractor-prefs.json"),
            writer = Executor { it.run() },
            log = PhoneLog {},
        )
        return AISettingsStore(prefs, InMemoryAIKeyStore(mapOf(AIProvider.GEMINI to "gem-key"))).apply {
            provider = AIProvider.GEMINI
            readingMode = AIReadingMode.ON_DEMAND
        }
    }

    private fun captureResult(
        kind: CaptureDocumentKind,
        recognizedText: String = "",
    ): CaptureResult = CaptureResult(
        id = UUID.randomUUID(),
        kind = kind,
        kindConfidence = 0.4,
        fields = emptyList(),
        suggestions = emptyList(),
        reminder = null,
        recognizedText = recognizedText,
        barcodes = emptyList(),
        document = CapturedDocumentRef(
            storageKey = "doc-key",
            fileName = "doc.jpg",
            contentKind = "public.jpeg",
            pageCount = 1,
        ),
        notices = emptyList(),
        readWithCloudModel = false,
    )

    @Test
    fun `blocks bank card and card-number text without any network call`() = runBlocking {
        var calls = 0
        val extractor = CloudCaptureExtractor(
            settings = configuredSettings(),
            client = AIClient {
                calls++
                HttpResponse(200, ByteArray(0))
            },
            todayProvider = { CalendarDay(2026, 6, 1) },
        )

        val cardOutcome = extractor.readSecondOpinion(
            current = captureResult(CaptureDocumentKind.BANK_CARD),
            firstPageJpeg = byteArrayOf(1, 2, 3),
        )
        assertEquals(CloudExtractionOutcome.BlockedPhoneOnly, cardOutcome)

        val textWithCardOutcome = extractor.readSecondOpinion(
            current = captureResult(
                CaptureDocumentKind.UTILITY_INVOICE,
                recognizedText = "Factura platita cu card 4111 1111 1111 1111 la ENGIE Romania S.A.",
            ),
            firstPageJpeg = byteArrayOf(1, 2, 3),
        )
        assertEquals(CloudExtractionOutcome.BlockedPhoneOnly, textWithCardOutcome)
        assertEquals(0, calls)
    }

    @Test
    fun `requires explicit sensitive confirmation for identity and locked destinations`() = runBlocking {
        var calls = 0
        val payload = """
            {
              "candidates": [{
                "finishReason": "STOP",
                "content": {
                  "parts": [{
                    "text": "{\"documentKind\":\"identityCard\",\"personalNumber\":\"1800101990006\",\"documentNumber\":\"RX123456\"}"
                  }]
                }
              }]
            }
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val extractor = CloudCaptureExtractor(
            settings = configuredSettings(),
            client = AIClient {
                calls++
                HttpResponse(200, payload)
            },
            todayProvider = { CalendarDay(2026, 6, 1) },
        )

        val idDoc = captureResult(CaptureDocumentKind.IDENTITY_CARD)
        val unconfirmed = extractor.readSecondOpinion(
            current = idDoc,
            firstPageJpeg = byteArrayOf(1, 2, 3),
            sensitiveConfirmed = false,
        )
        assertEquals(CloudExtractionOutcome.NeedsSensitiveConfirmation, unconfirmed)
        assertEquals(0, calls)

        val confirmed = extractor.readSecondOpinion(
            current = idDoc,
            firstPageJpeg = byteArrayOf(1, 2, 3),
            sensitiveConfirmed = true,
        ) as CloudExtractionOutcome.Merged
        assertEquals(1, calls)
        assertTrue(confirmed.result.readWithCloudModel)
        assertEquals(
            "1800101990006",
            confirmed.result.fields.firstOrNull { it.key == CaptureFieldKeys.PERSONAL_NUMBER }?.value?.text,
        )

        val lockedOther = extractor.readSecondOpinion(
            current = captureResult(CaptureDocumentKind.OTHER),
            firstPageJpeg = byteArrayOf(1, 2, 3),
            isSensitiveOrProtected = true,
            sensitiveConfirmed = false,
        )
        assertEquals(CloudExtractionOutcome.NeedsSensitiveConfirmation, lockedOther)
        assertEquals(1, calls)
    }

    @Test
    fun `merges cloud second opinion fields via ModelAnswerMapper and CaptureInterpreter`() = runBlocking {
        val responseJson = """
            {
              "candidates": [{
                "finishReason": "STOP",
                "content": {
                  "parts": [{
                    "text": "{\"documentKind\":\"utilityInvoice\",\"provider\":\"ENGIE Romania S.A.\",\"invoiceNumber\":\"FACT-1001\",\"total\":{\"amount\":245.50,\"currency\":\"RON\"},\"dueDate\":\"2026-06-30\"}"
                  }]
                }
              }]
            }
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val extractor = CloudCaptureExtractor(
            settings = configuredSettings(),
            client = AIClient { HttpResponse(200, responseJson) },
            todayProvider = { CalendarDay(2026, 6, 1) },
        )

        val outcome = extractor.readSecondOpinion(
            current = captureResult(CaptureDocumentKind.OTHER, recognizedText = "Factura gaze B-123-ABC"),
            firstPageJpeg = byteArrayOf(1, 2, 3),
        ) as CloudExtractionOutcome.Merged

        val merged = outcome.result
        assertTrue(merged.readWithCloudModel)
        assertEquals(CaptureDocumentKind.UTILITY_INVOICE, merged.kind)
        val provider = merged.fields.first { it.key == CaptureFieldKeys.PROVIDER }
        assertEquals("ENGIE Romania S.A.", provider.value.text)
        assertEquals(CaptureTier.CLOUD_MODEL, provider.tier)
        val total = merged.fields.first { it.key == CaptureFieldKeys.TOTAL }.value.money
        assertEquals(0, BigDecimal("245.50").compareTo(total!!.amount))
        assertEquals("RON", total.currency)
        assertEquals(
            CalendarDay(2026, 6, 30),
            merged.fields.first { it.key == CaptureFieldKeys.DUE_DATE }.value.day,
        )
    }

    @Test
    fun `redacts payment card digits before outbound transport and schema covers kind fields`() {
        val redacted = CloudCaptureExtractor.redactOutboundText("Card 4111 1111 1111 1111 pentru ENGIE Romania S.A.")
        assertFalse(redacted.contains("4111 1111"))

        val schema = CloudSchema(CaptureDocumentKind.IDENTITY_CARD)
        assertTrue(schema.instructions.contains("machine-readable zone"))
        assertEquals("object", schema.json["type"]?.toString()?.trim('"'))
    }
}
