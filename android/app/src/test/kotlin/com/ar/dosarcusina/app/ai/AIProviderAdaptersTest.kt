package com.ar.dosarcusina.app.ai

import com.ar.dosarcusina.app.graph.PhoneLog
import com.ar.dosarcusina.app.phone.PhonePreferences
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureField
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.capture.CaptureResult
import com.ar.dosarcusina.core.capture.CaptureTier
import com.ar.dosarcusina.core.capture.CaptureValue
import com.ar.dosarcusina.core.capture.CapturedDocumentRef
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.UUID
import java.util.concurrent.Executor

class AIProviderAdaptersTest {
    @TempDir
    lateinit var tempRoot: File

    private fun preferences(): PhonePreferences =
        PhonePreferences(
            file = File(tempRoot, "ai-prefs.json"),
            writer = Executor { it.run() },
            log = PhoneLog {},
        )

    private fun sampleRequest(): CloudReadingRequest = CloudReadingRequest(
        instructions = "Read invoice fields",
        schema = buildJsonObject {
            put("type", JsonPrimitive("object"))
        },
        jpeg = byteArrayOf(0x01, 0x02, 0x03),
    )

    @Test
    fun `keys are sent strictly in HTTP headers and never in request URLs`() {
        val configs = listOf(
            AIProviderConfig(AIProvider.GEMINI, "gemini-3.8-flash", "gem-secret-key"),
            AIProviderConfig(AIProvider.OPEN_AI, "gpt-6-astra", "oa-secret-key"),
            AIProviderConfig(AIProvider.ANTHROPIC, "claude-opus-5-5", "ant-secret-key"),
            AIProviderConfig(AIProvider.OPEN_AI_COMPATIBLE, "local-vision", "compat-key", "http://localhost:1234"),
        )
        for (config in configs) {
            val adapter = config.provider.adapter
            val reqs = listOf(
                adapter.readingRequest(sampleRequest(), config),
                adapter.keyTestRequest(config),
                adapter.modelsRequest(config),
            )
            for (spec in reqs) {
                assertFalse(spec.url.contains(config.key!!), "Key leaked in URL: ${spec.url}")
                assertFalse(spec.url.contains("key="), "Unexpected key param in URL: ${spec.url}")
            }
        }
        assertEquals(
            "gem-secret-key",
            GeminiAdapter.readingRequest(sampleRequest(), configs[0]).headers["x-goog-api-key"],
        )
        assertEquals(
            "Bearer oa-secret-key",
            OpenAIAdapter.readingRequest(sampleRequest(), configs[1]).headers["Authorization"],
        )
        assertEquals(
            "ant-secret-key",
            AnthropicAdapter.readingRequest(sampleRequest(), configs[2]).headers["x-api-key"],
        )
    }

    @Test
    fun `gemini adapter skips thought blocks and parses json payload`() {
        val raw = """
            {
              "candidates": [{
                "finishReason": "STOP",
                "content": {
                  "parts": [
                    { "thought": true, "text": "thinking..." },
                    { "text": "```json\n{\"documentKind\":\"utilityBill\",\"provider\":\"ENGIE Romania S.A.\"}\n```" }
                  ]
                }
              }]
            }
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val parsed = GeminiAdapter.answer(raw)
        assertEquals(JsonPrimitive("utilityBill"), parsed["documentKind"])
        assertEquals(JsonPrimitive("ENGIE Romania S.A."), parsed["provider"])
    }

    @Test
    fun `openai and anthropic adapters parse structured outputs and surface refusals`() {
        val openAiOk = """
            {
              "status": "completed",
              "output": [{
                "type": "message",
                "content": [{
                  "type": "output_text",
                  "text": "{\"documentKind\":\"insurancePolicy\",\"policyNumber\":\"POL-123\"}"
                }]
              }]
            }
        """.trimIndent().toByteArray(Charsets.UTF_8)
        assertEquals(JsonPrimitive("POL-123"), OpenAIAdapter.answer(openAiOk)["policyNumber"])

        val openAiRefusal = """
            {
              "status": "completed",
              "output": [{
                "type": "message",
                "content": [{
                  "type": "refusal",
                  "refusal": "Cannot process"
                }]
              }]
            }
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val refusalErr = runCatching { OpenAIAdapter.answer(openAiRefusal) }.exceptionOrNull() as? AIProviderException
        assertEquals(AIProviderError.REFUSED, refusalErr?.error)

        val anthropicOk = """
            {
              "stop_reason": "end_turn",
              "content": [{
                "type": "text",
                "text": "{\"documentKind\":\"utilityBill\",\"invoiceNumber\":\"INV-99\"}"
              }]
            }
        """.trimIndent().toByteArray(Charsets.UTF_8)
        assertEquals(JsonPrimitive("INV-99"), AnthropicAdapter.answer(anthropicOk)["invoiceNumber"])
    }

    @Test
    fun `model filtering keeps vision-capable models and maps status errors`() = runBlocking {
        val transport = HttpTransport { spec ->
            if (spec.url.endsWith("/v1/models")) {
                val json = """
                    {
                      "data": [
                        { "id": "text-only-old", "created": 100 },
                        { "id": "gpt-6-astra", "created": 500 },
                        { "id": "tts-1-hd", "created": 400 },
                        { "id": "gpt-5-mini", "created": 300 }
                      ]
                    }
                """.trimIndent().toByteArray(Charsets.UTF_8)
                HttpResponse(200, json)
            } else {
                HttpResponse(401, """{"error":{"message":"Invalid key"}}""".toByteArray())
            }
        }
        val client = AIClient(transport)
        val cfg = AIProviderConfig(AIProvider.OPEN_AI, "gpt-6-astra", "sk-test")

        val models = client.listModels(cfg)
        assertTrue(models.any { it.id == "gpt-6-astra" })
        assertTrue(models.any { it.id == "gpt-5-mini" })
        assertFalse(models.any { it.id == "tts-1-hd" })

        val keyStatus = client.testKey(cfg)
        assertEquals(AIKeyStatus.Failed(AIProviderError.INVALID_KEY), keyStatus)
    }

    @Test
    fun `an address is used only over https, a server on the home network included`() {
        assertEquals("https://api.example.ro/v1", AISettingsStore.validatedBaseURL("https://api.example.ro/v1/"))
        assertEquals("https://studio.local:1234/v1", AISettingsStore.validatedBaseURL("https://studio.local:1234/v1"))
        assertEquals("https://192.168.1.42:8080", AISettingsStore.validatedBaseURL("https://192.168.1.42:8080"))

        assertNull(AISettingsStore.validatedBaseURL("http://localhost:1234/"))
        assertNull(AISettingsStore.validatedBaseURL("http://192.168.1.42:8080"))
        assertNull(AISettingsStore.validatedBaseURL("http://api.example.ro/v1"))
        assertNull(AISettingsStore.validatedBaseURL("https://user:pass@example.com"))
        assertNull(AISettingsStore.validatedBaseURL("https://example.com?token=1"))
    }

    @Test
    fun `an http address is refused before it is kept, and the one kept before stays`() {
        assertTrue(AISettingsStore.isClearText("http://192.168.1.42:8080"))
        assertTrue(AISettingsStore.isClearText("  HTTP://studio.local:1234"))
        assertFalse(AISettingsStore.isClearText("https://api.example.ro/v1"))
        assertFalse(AISettingsStore.isClearText("http"))

        val store = AISettingsStore(preferences(), InMemoryAIKeyStore(emptyMap()))
        store.provider = AIProvider.OPEN_AI_COMPATIBLE
        assertTrue(store.keepBaseURL("https://api.example.ro/v1"))
        assertFalse(store.keepBaseURL("http://192.168.1.42:8080"))
        assertEquals("https://api.example.ro/v1", store.baseURLText)
        assertEquals("https://api.example.ro/v1", store.connection(AIProvider.OPEN_AI_COMPATIBLE)?.baseURL)
    }

    @Test
    fun `automaticReading obeys readingMode, ReadingArbiter, PhoneOnlyReading, and IdentitySignals`() {
        val store = AISettingsStore(preferences(), InMemoryAIKeyStore(mapOf(AIProvider.GEMINI to "gem-key")))
        store.provider = AIProvider.GEMINI
        store.readingMode = AIReadingMode.AUTOMATIC_WHEN_WEAK

        val weakBill = weakResult(CaptureDocumentKind.UTILITY_INVOICE)
        assertEquals(AISettingsStore.AutomaticReading.READ, store.automaticReading(weakBill))
        assertEquals(
            AISettingsStore.AutomaticReading.ASK_FIRST,
            store.automaticReading(weakBill, headedForProtectedPlace = true),
        )
        assertEquals(
            AISettingsStore.AutomaticReading.NONE,
            store.automaticReading(weakBill, staysOnPhone = true),
        )

        val weakId = weakResult(CaptureDocumentKind.IDENTITY_CARD)
        assertEquals(AISettingsStore.AutomaticReading.ASK_FIRST, store.automaticReading(weakId))

        val weakCard = weakResult(CaptureDocumentKind.BANK_CARD)
        assertEquals(AISettingsStore.AutomaticReading.NONE, store.automaticReading(weakCard))

        store.readingMode = AIReadingMode.ON_DEMAND
        assertEquals(AISettingsStore.AutomaticReading.NONE, store.automaticReading(weakBill))
    }

    private fun weakResult(kind: CaptureDocumentKind): CaptureResult = CaptureResult(
        id = UUID.randomUUID(),
        kind = kind,
        kindConfidence = 0.25,
        fields = listOf(
            CaptureField(
                key = CaptureFieldKeys.PROVIDER,
                value = CaptureValue.Text("ENGIE"),
                confidence = 0.3,
                tier = CaptureTier.HEURISTIC,
            ),
        ),
        suggestions = emptyList(),
        reminder = null,
        recognizedText = "",
        barcodes = emptyList(),
        document = CapturedDocumentRef(
            storageKey = "k",
            fileName = "doc.jpg",
            contentKind = "public.jpeg",
            pageCount = 1,
        ),
        notices = emptyList(),
        readWithCloudModel = false,
    )
}
