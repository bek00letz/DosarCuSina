package com.ar.dosarcusina.app.paths

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ar.dosarcusina.app.ai.AIClient
import com.ar.dosarcusina.app.ai.AIProvider
import com.ar.dosarcusina.app.ai.AIReadingMode
import com.ar.dosarcusina.app.ai.AISettingsStore
import com.ar.dosarcusina.app.ai.CloudCaptureExtractor
import com.ar.dosarcusina.app.ai.CloudExtractionOutcome
import com.ar.dosarcusina.app.ai.HttpRequestSpec
import com.ar.dosarcusina.app.ai.HttpResponse
import com.ar.dosarcusina.app.ai.InMemoryAIKeyStore
import com.ar.dosarcusina.app.graph.PhoneLog
import com.ar.dosarcusina.app.phone.PhonePreferences
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.capture.CaptureResult
import com.ar.dosarcusina.core.capture.CapturedDocumentRef
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.MachineText
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.Executor

/**
 * Reading a page with each AI provider, as the app does it, without the network: the request each
 * adapter builds is written as the app's transport writes it, and the answer is an answer recorded in
 * that provider's shape (src/androidTest/assets/ai), decoded and merged into the reading.
 */
@RunWith(AndroidJUnit4::class)
class AIProvidersPathTest {
    @Test
    fun everyProvidersRequestIsWrittenAndItsAnswerRead() = runBlocking<Unit> {
        for (provider in AIProvider.entries) {
            val sent = mutableListOf<HttpRequestSpec>()
            val answer = OnThePhone.fixture("ai/${provider.raw}.json")
            val client = AIClient { request ->
                sent.add(request)
                val body = checkNotNull(request.body) { "${provider.raw}: a reading carries a body" }
                // Written exactly as the app's transport writes it, and read back as JSON.
                val written = MachineText.reader.encodeToString(JsonObject.serializer(), body)
                assertTrue(provider.raw, JSONObject(written).length() > 0)
                HttpResponse(HTTP_OK, answer)
            }
            val extractor = CloudCaptureExtractor(settings(provider), client, todayProvider = { CalendarDay(2026, 6, 1) })
            val outcome = extractor.readSecondOpinion(reading(), firstPageJpeg = byteArrayOf(1, 2, 3))

            assertEquals(provider.raw, 1, sent.size)
            // Android connects to an AI service only over https, a compatible one of the person's own included.
            assertTrue(provider.raw, sent.single().url.startsWith("https://"))
            assertFalse("${provider.raw}: the key goes in a header", sent.single().url.contains(KEY))
            val merged = (outcome as CloudExtractionOutcome.Merged).result
            assertTrue(provider.raw, merged.readWithCloudModel)
            assertEquals(provider.raw, CaptureDocumentKind.UTILITY_INVOICE, merged.kind)
            assertEquals(provider.raw, "ENGIE Romania S.A.", text(merged, CaptureFieldKeys.PROVIDER))
            assertEquals(provider.raw, "245.5", merged.fields.firstOrNull { it.key == CaptureFieldKeys.TOTAL }
                ?.value?.money?.amount?.toPlainString())
        }
    }

    private fun settings(provider: AIProvider): AISettingsStore {
        val file = File(OnThePhone.app.cacheDir, "ai-path-${UUID.randomUUID()}.json")
        file.deleteOnExit()
        val preferences = PhonePreferences(file, Executor { it.run() }, PhoneLog {})
        val keys = if (provider.requiresKey) mapOf(provider to KEY) else emptyMap()
        return AISettingsStore(preferences, InMemoryAIKeyStore(keys)).apply {
            this.provider = provider
            readingMode = AIReadingMode.ON_DEMAND
            if (provider == AIProvider.OPEN_AI_COMPATIBLE) {
                assertTrue("An https address is kept", keepBaseURL("https://api.example.ro/v1"))
                setCustomModel("model-exemplu", provider)
            }
        }
    }

    private fun reading(): CaptureResult = CaptureResult(
        id = UUID.randomUUID(),
        kind = CaptureDocumentKind.OTHER,
        kindConfidence = 0.4,
        fields = emptyList(),
        suggestions = emptyList(),
        reminder = null,
        recognizedText = "ENGIE Romania S.A.\nFactura FACT-1001\nTotal de plata 245,50 lei\nScadenta 30.06.2026",
        barcodes = emptyList(),
        document = CapturedDocumentRef(storageKey = "doc-key", fileName = "doc.jpg", contentKind = "public.jpeg", pageCount = 1),
        notices = emptyList(),
        readWithCloudModel = false,
    )

    private fun text(result: CaptureResult, key: String): String? =
        result.fields.firstOrNull { it.key == key }?.value?.text

    private companion object {
        /** Placeholder words where a key goes: never a real one, and never shaped like one. */
        const val KEY = "cheie-exemplu"
        const val HTTP_OK = 200
    }
}
