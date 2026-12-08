package com.ar.dosarcusina.store.capture

import com.ar.dosarcusina.catalog.VisitKind
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureField
import com.ar.dosarcusina.core.capture.CaptureReadingSource
import com.ar.dosarcusina.core.capture.CaptureResult
import com.ar.dosarcusina.core.capture.CaptureRouter
import com.ar.dosarcusina.core.capture.CaptureTier
import com.ar.dosarcusina.core.capture.CaptureValue
import com.ar.dosarcusina.core.capture.CapturedDocumentRef
import com.ar.dosarcusina.store.history.HistoryWording
import com.ar.dosarcusina.store.noon
import java.time.Instant

internal val testHistoryWording = object : HistoryWording {
    override fun entryTitle(kind: VisitKind?): String = "Vizită"
    override fun manyJobs(count: Int): String = "Revizie"
}

internal fun captureField(
    key: String,
    value: CaptureValue,
    confidence: Double = 0.95,
    tier: CaptureTier = CaptureTier.DETERMINISTIC,
): CaptureField = CaptureField(key = key, value = value, confidence = confidence, tier = tier)

internal fun testReadingSource(
    text: String,
    referenceAt: Instant = noon("2026-11-26"),
): CaptureReadingSource = CaptureReadingSource(
    text = text,
    pages = emptyList(),
    barcodes = emptyList(),
    referenceAt = referenceAt,
    modelFields = emptyList(),
    aiFields = null,
    isSinglePhoto = true,
)

internal fun testCaptureResult(
    kind: CaptureDocumentKind,
    fields: List<CaptureField>,
    recognizedText: String = "",
    document: CapturedDocumentRef? = null,
    source: CaptureReadingSource? = null,
    confidence: Double = 0.95,
): CaptureResult {
    val routing = CaptureRouter.route(kind, confidence, fields)
    return CaptureResult(
        kind = kind,
        kindConfidence = confidence,
        fields = fields,
        suggestions = routing.suggestions,
        reminder = routing.reminder,
        recognizedText = recognizedText,
        barcodes = emptyList(),
        document = document,
        notices = emptyList(),
        source = source,
    )
}
