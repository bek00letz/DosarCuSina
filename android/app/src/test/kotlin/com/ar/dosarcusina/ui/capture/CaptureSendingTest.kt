package com.ar.dosarcusina.ui.capture

import android.content.Context
import android.content.ContextWrapper
import com.ar.dosarcusina.app.ai.AIClient
import com.ar.dosarcusina.app.ai.AIProvider
import com.ar.dosarcusina.app.ai.AIReadingMode
import com.ar.dosarcusina.app.ai.AISettingsStore
import com.ar.dosarcusina.app.ai.CloudCaptureExtractor
import com.ar.dosarcusina.app.ai.HttpResponse
import com.ar.dosarcusina.app.ai.InMemoryAIKeyStore
import com.ar.dosarcusina.app.graph.PhoneLog
import com.ar.dosarcusina.app.phone.PhonePreferences
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureResult
import com.ar.dosarcusina.core.capture.CapturedDocumentRef
import com.ar.dosarcusina.core.capture.LessonBook
import com.ar.dosarcusina.core.values.CalendarDay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.UUID
import java.util.concurrent.Executor

/**
 * The automatic reading asks by the place the review made from the reading proposes: the review is
 * made first, then whether a page may go to the AI provider is asked of it. A locked place asks first
 * and sends nothing; an open one sends once.
 */
class CaptureSendingTest {
    @TempDir
    lateinit var tempRoot: File

    private val answer = """
        {"candidates": [{"finishReason": "STOP",
          "content": {"parts": [{"text": "{\"documentKind\":\"utilityInvoice\"}"}]}}]}
    """.trimIndent().toByteArray(Charsets.UTF_8)

    private fun settings() = AISettingsStore(
        PhonePreferences(file = File(tempRoot, "prefs.json"), writer = Executor { it.run() }, log = PhoneLog {}),
        InMemoryAIKeyStore(mapOf(AIProvider.GEMINI to "gem-key")),
    ).apply {
        provider = AIProvider.GEMINI
        readingMode = AIReadingMode.AUTOMATIC_WHEN_WEAK
    }

    /** A bill read with little certainty about what it is: weak, so the AI provider may read it. */
    private fun weakBill() = CaptureResult(
        id = UUID.randomUUID(),
        kind = CaptureDocumentKind.UTILITY_INVOICE,
        kindConfidence = 0.4,
        fields = emptyList(),
        suggestions = emptyList(),
        reminder = null,
        recognizedText = "",
        barcodes = emptyList(),
        document = CapturedDocumentRef(
            storageKey = "doc",
            fileName = "doc.jpg",
            contentKind = "public.jpeg",
            pageCount = 1,
        ),
        notices = emptyList(),
    )

    private class OnePage(private val result: CaptureResult) : CaptureProcessingPort {
        override suspend fun process(
            context: Context,
            payload: CapturePayload,
            ownerId: UUID?,
            lessons: LessonBook,
        ): CaptureResult = result

        override suspend fun firstPageJpeg(context: Context, payload: CapturePayload): ByteArray = byteArrayOf(1, 2, 3)

        override suspend fun previewPages(context: Context, payload: CapturePayload): List<ByteArray> = emptyList()

        override fun reinterpret(result: CaptureResult, asKind: CaptureDocumentKind): CaptureResult = result

        override fun appendPages(existing: CapturePayload, added: CapturePayload): CapturePayload? = null
    }

    private class Read(val asked: Boolean, val requests: Int)

    /** Reads one weak bill whose review proposes a place that [locked] says is locked or open. */
    private fun read(locked: Boolean): Read = runBlocking {
        var requests = 0
        val settings = settings()
        val extractor = CloudCaptureExtractor(
            settings = settings,
            client = AIClient {
                requests += 1
                HttpResponse(200, answer)
            },
            todayProvider = { CalendarDay(2026, 6, 1) },
        )
        // The review the holder makes from a reading, and the place it proposes.
        var reviewed: CaptureResult? = null
        val coordinator = CaptureCoordinator(
            context = ContextWrapper(null),
            scope = this,
            processingPort = OnePage(weakBill()),
            aiSettings = settings,
            cloudExtractor = extractor,
            sending = { ProviderSending(isProtected = reviewed != null && locked, staysOnPhone = false) },
            onReading = { result, _ -> reviewed = result },
        )
        coordinator.start(CapturePayload.Images(listOf(CapturePayload.Images.Page(byteArrayOf(1)))))
        withTimeout(WAIT_MILLIS) {
            while (coordinator.phase.value !is CapturePhase.Read || coordinator.rereading.value != null) yield()
        }
        coordinator.close()
        Read(coordinator.asksToSendToProvider.value, requests)
    }

    @Test
    fun `a weak reading whose review proposes a locked section asks first and sends nothing`() {
        val read = read(locked = true)
        assertTrue(read.asked)
        assertEquals(0, read.requests)
    }

    @Test
    fun `a weak reading whose review proposes an open section is sent once`() {
        val read = read(locked = false)
        assertFalse(read.asked)
        assertEquals(1, read.requests)
    }

    private companion object {
        const val WAIT_MILLIS = 5_000L
    }
}
