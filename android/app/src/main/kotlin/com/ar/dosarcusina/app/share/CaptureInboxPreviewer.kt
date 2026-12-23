package com.ar.dosarcusina.app.share

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.core.graphics.scale
import com.ar.dosarcusina.app.capture.CaptureInput
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.capture.CaptureResult
import com.ar.dosarcusina.core.capture.CaptureValue
import com.ar.dosarcusina.core.capture.PhoneOnlyReading
import com.ar.dosarcusina.core.capture.photoIsOnRequest
import com.ar.dosarcusina.core.search.SearchPrivacy
import com.ar.dosarcusina.ui.capture.CapturePortsRegistry
import com.ar.dosarcusina.ui.capture.InboxPreviewing
import com.ar.dosarcusina.ui.capture.IntakeInbox
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Reads a waiting item's first page so De verificat can tell items apart, as the iPhone app's
 * `InboxPreviewer`: what it is in a few words, the category it would go to (so an item of a locked
 * one names nothing) and a small picture of its first page.
 *
 * On the phone only, never the person's AI provider: capture's own reading ([CapturePortsRegistry]),
 * whose pages it lets go of at once. Nothing is stored in the binder. No picture of what may be a
 * bank card or a document read only on the phone, nor of a page whose photo is kept only on request.
 */
class CaptureInboxPreviewer(private val context: Context) : InboxPreviewing {
    override suspend fun read(item: InboxItem, files: List<File>): Pair<InboxPreview, ByteArray?>? {
        val pageCount = when (item.payload) {
            InboxItem.Payload.IMAGES -> files.size
            InboxItem.Payload.PDF -> files.firstOrNull()?.let(::pdfPages) ?: 1
            InboxItem.Payload.TEXT -> 1
        }
        val unread = InboxPreview(kind = null, title = null, categoryKey = null, pageCount = pageCount) to null
        // The first page alone, the only one read: enough to say what it is. Text that is too long or
        // not UTF-8 is not read ([CaptureInput.text]): the row names nothing, and opening it says why.
        val port = CapturePortsRegistry.processingPort
        val (first, result) = runCatching { IntakeInbox.firstPage(item, files) }.getOrNull()
            ?.let { page -> runCatching { port.process(context, page) }.getOrNull()?.let { page to it } }
            ?: return unread
        result.document?.let(port::release)
        val summary = summary(result)
        val thumbnail = if (mayKeepPicture(result)) port.firstPageJpeg(context, first)?.let(::small) else null
        return InboxPreview(summary.kind, summary.title, summary.categoryKey, pageCount) to thumbnail
    }

    /** What the list shows: the kind, a title made by the kind's own rule, and the category it would go to. */
    data class Summary(val kind: String?, val title: String?, val categoryKey: String?)

    private fun pdfPages(file: File): Int? = runCatching {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            PdfRenderer(descriptor).use { it.pageCount }
        }
    }.getOrNull()

    private fun small(jpeg: ByteArray): ByteArray? {
        val decoded = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: return null
        val longEdge = maxOf(decoded.width, decoded.height)
        val ratio = minOf(1.0, THUMBNAIL_LONG_EDGE.toDouble() / longEdge)
        val scaled = if (ratio < 1.0) {
            val width = (decoded.width * ratio).toInt().coerceAtLeast(1)
            decoded.scale(width, (decoded.height * ratio).toInt().coerceAtLeast(1))
        } else {
            decoded
        }
        return ByteArrayOutputStream().use { out ->
            scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            out.toByteArray()
        }
    }

    companion object {
        /** The picture's long edge, enough for a row's thumbnail on any screen. */
        const val THUMBNAIL_LONG_EDGE: Int = 240
        private const val JPEG_QUALITY = 80

        /** What the list shows of a reading; nothing for a page the phone couldn't tell. */
        fun summary(result: CaptureResult): Summary {
            if (result.kind == CaptureDocumentKind.OTHER) return Summary(null, null, null)
            val profile = result.kind.profile
            val values = LinkedHashMap<String, CaptureValue>()
            for (field in result.fields) values.putIfAbsent(field.key, field.value)
            val hasVehicle = values[CaptureFieldKeys.LICENSE_PLATE] != null || values[CaptureFieldKeys.VIN] != null
            val cover = profile.cover(values[CaptureFieldKeys.COVERAGE_TYPE]?.text, hasVehicle)
            val title = SearchPrivacy.outsideText(profile.defaultTitle(values))
            return Summary(result.kind.raw, title, profile.filedTemplateKey(cover))
        }

        /**
         * Whether the first page's picture may be kept beside the item: never one that may show a card
         * number or be a document read only on the phone, nor one whose photo is kept only on request.
         */
        fun mayKeepPicture(result: CaptureResult): Boolean =
            !result.photoIsOnRequest() && !PhoneOnlyReading.mayBeOne(result)
    }
}
