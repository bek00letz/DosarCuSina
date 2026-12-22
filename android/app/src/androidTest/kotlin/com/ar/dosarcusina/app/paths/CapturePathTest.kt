package com.ar.dosarcusina.app.paths

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.capture.CaptureResult
import com.ar.dosarcusina.ui.capture.CapturePayload
import com.ar.dosarcusina.ui.capture.CapturePortsRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Capture's path as the app takes it: a photo read by the phone's own text reader (the ONNX models
 * in the app's assets), and a typed PDF, each through the engine the app installs as it starts,
 * into a result with the fields the review shows.
 */
@RunWith(AndroidJUnit4::class)
class CapturePathTest {
    @Test
    fun aPhotoOfABillIsReadIntoItsFields() = runBlocking<Unit> {
        OnThePhone.binder()
        val page = CapturePayload.Images.Page(OnThePhone.fixture("invoice.png"), mimeType = "image/png")
        val result = CapturePortsRegistry.processingPort.process(OnThePhone.app, CapturePayload.Images(listOf(page)))
        try {
            assertTrue(result.recognizedText, result.recognizedText.contains("ENGIE"))
            assertEquals(result.recognizedText, CaptureDocumentKind.UTILITY_INVOICE, result.kind)
            assertTrue(describe(result), text(result, CaptureFieldKeys.PROVIDER).contains("ENGIE", ignoreCase = true))
            assertEquals(describe(result), "123.45", money(result, CaptureFieldKeys.TOTAL))
        } finally {
            result.document?.let(CapturePortsRegistry.processingPort::release)
        }
    }

    @Test
    fun aTypedPdfIsReadIntoItsFields() = runBlocking<Unit> {
        OnThePhone.binder()
        val payload = CapturePayload.Pdf(PlaceholderPdf.invoice(), "factura.pdf")
        val result = CapturePortsRegistry.processingPort.process(OnThePhone.app, payload)
        try {
            assertTrue(describe(result), result.recognizedText.contains("ENGIE Romania"))
            assertTrue(describe(result), result.fields.isNotEmpty())
        } finally {
            result.document?.let(CapturePortsRegistry.processingPort::release)
        }
    }

    private fun text(result: CaptureResult, key: String): String =
        result.fields.firstOrNull { it.key == key }?.value?.text.orEmpty()

    private fun money(result: CaptureResult, key: String): String? =
        result.fields.firstOrNull { it.key == key }?.value?.money?.amount?.toPlainString()

    private fun describe(result: CaptureResult): String =
        "${result.kind}: ${result.fields.joinToString { "${it.key}=${it.value}" }}\n${result.recognizedText}"
}
