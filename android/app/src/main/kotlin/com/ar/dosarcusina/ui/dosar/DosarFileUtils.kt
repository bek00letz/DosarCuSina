@file:Suppress("TooManyFunctions") // IO helpers for attachments, bitmaps, PDF pages, and neutral sharing.

package com.ar.dosarcusina.ui.dosar

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import androidx.core.net.toUri
import com.ar.dosarcusina.app.capture.PDFTextLines
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.phone.ShareFileProvider
import com.ar.dosarcusina.archive.v3.Digests
import com.ar.dosarcusina.archive.v3.DocumentFraming
import com.ar.dosarcusina.archive.v3.PageFraming
import com.ar.dosarcusina.archive.v3.StoredFile
import com.ar.dosarcusina.core.documents.DocumentTypeCatalog
import com.ar.dosarcusina.core.text.UnicodePattern
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.UndoReceipt
import com.ar.dosarcusina.store.locks.isLocked
import com.ar.dosarcusina.store.schema.Attachment
import com.ar.dosarcusina.store.schema.keptFraming
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.schema.withKeptFraming
import com.ar.dosarcusina.ui.locks.UnlockResult
import com.ar.dosarcusina.ui.locks.UnlockSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.UUID

private const val FULL_ROTATION_TURNS = 4
private const val QUARTER_DEGREES = 90f
private const val PDF_RENDER_SCALE = 2
private const val JPEG_QUALITY = 90
private const val PNG_QUALITY = 100
private const val SAMPLE_STEP = 2
private const val SHORT_ID_LENGTH = 8
private const val SHARE_ROOT = "share"
private const val PHOTO_MAX_SIDE = 1600
private const val TEL_SCHEME = "tel:"
private const val SMS_SCHEME = "smsto:"

/** Attachment mutations performed safely through [OpenBinder.unit]. */
object AttachmentOps {
    fun setArchived(binder: OpenBinder, attachment: Attachment, isArchived: Boolean): UndoReceipt =
        binder.unit.performUndoable { step ->
            val current = step.row(Tables.attachments, attachment.pk)
                ?: throw NoSuchElementException("The document isn't in the binder")
            step.update(current.copy(isArchived = isArchived))
        }.receipt

    fun rename(binder: OpenBinder, attachment: Attachment, newTitle: String?): UndoReceipt {
        val cleaned = newTitle?.trim()?.takeIf { it.isNotEmpty() }
        return binder.unit.performUndoable { step ->
            val current = step.row(Tables.attachments, attachment.pk)
                ?: throw NoSuchElementException("The document isn't in the binder")
            step.update(current.copy(title = cleaned))
        }.receipt
    }

    fun delete(binder: OpenBinder, attachment: Attachment): UndoReceipt =
        binder.unit.performUndoable { step ->
            val current = step.row(Tables.attachments, attachment.pk)
                ?: throw NoSuchElementException("The document isn't in the binder")
            step.delete(current)
        }.receipt

    fun turnPage(binder: OpenBinder, attachment: Attachment, pageIndex: Int, turns: Int = 1): UndoReceipt =
        binder.unit.performUndoable { step ->
            val current = step.row(Tables.attachments, attachment.pk)
                ?: throw NoSuchElementException("The document isn't in the binder")
            val kept = current.keptFraming
            val framing = kept?.value ?: DocumentFraming()
            val pages = framing.pages.toMutableList()
            while (pages.size <= pageIndex) pages.add(PageFraming())
            val old = pages[pageIndex]
            val nextTurns = Math.floorMod(old.quarterTurns + turns, FULL_ROTATION_TURNS)
            pages[pageIndex] = old.copy(quarterTurns = nextTurns, choiceQuarterTurns = nextTurns)
            val updated = framing.copy(pages = pages)
            val newKept = kept?.replacingValue(updated)
                ?: com.ar.dosarcusina.core.values.KeptObject.made(updated, DocumentFraming.codec)
            step.update(current.withKeptFraming(newKept))
        }.receipt
}

/** Safe off-thread bitmap loading, framing crop/rotation, and PDF page rendering. */
object DocumentMedia {
    suspend fun loadSectionPhoto(binder: OpenBinder, digest: String?, maxSide: Int): ImageBitmap? {
        digest ?: return null
        return withContext(Dispatchers.IO) { decodeSampled(binder.store.files.file(digest), maxSide)?.asImageBitmap() }
    }

    suspend fun loadPageBitmap(
        binder: OpenBinder,
        digest: String?,
        framing: PageFraming?,
        maxSide: Int = PHOTO_MAX_SIDE,
    ): ImageBitmap? {
        digest ?: return null
        return withContext(Dispatchers.IO) {
            val raw = decodeSampled(binder.store.files.file(digest), maxSide) ?: return@withContext null
            applyFraming(raw, framing).asImageBitmap()
        }
    }

    suspend fun renderPdfPageCount(binder: OpenBinder, digest: String, cacheDir: File): Int =
        withContext(Dispatchers.IO) {
            withPdfRenderer(binder.store.files.file(digest), cacheDir) { renderer -> renderer.pageCount } ?: 0
        }

    suspend fun renderPdfPage(
        binder: OpenBinder,
        digest: String,
        pageIndex: Int,
        cacheDir: File,
    ): ImageBitmap? = withContext(Dispatchers.IO) {
        withPdfRenderer(binder.store.files.file(digest), cacheDir) { renderer ->
            if (pageIndex !in 0 until renderer.pageCount) return@withPdfRenderer null
            renderer.openPage(pageIndex).use { page ->
                val bmp = createBitmap(
                    page.width * PDF_RENDER_SCALE,
                    page.height * PDF_RENDER_SCALE,
                )
                bmp.eraseColor(android.graphics.Color.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bmp.asImageBitmap()
            }
        }
    }

    private inline fun <T> withPdfRenderer(file: StoredFile, cacheDir: File, block: (PdfRenderer) -> T): T? {
        cacheDir.mkdirs()
        val temp = File.createTempFile("pdf-view-", ".pdf", cacheDir)
        return try {
            file.open().use { input -> temp.outputStream().use { out -> input.copyTo(out) } }
            ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use(block)
            }
        } catch (_: Exception) {
            null
        } finally {
            temp.delete()
        }
    }

    private fun decodeSampled(file: StoredFile, maxSide: Int): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        file.open().use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / sample > maxSide || bounds.outHeight / sample > maxSide) sample *= SAMPLE_STEP
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        file.open().use { BitmapFactory.decodeStream(it, null, opts) }
    } catch (_: Exception) {
        null
    }

    fun applyFraming(source: Bitmap, framing: PageFraming?): Bitmap {
        framing ?: return source
        val corners = framing.crop?.takeIf { it.size == FULL_ROTATION_TURNS }
        val cropped = if (!framing.prefersWholePhoto && corners != null) {
            val xs = corners.map { it.first.toFloat().coerceIn(0f, 1f) }
            val ys = corners.map { it.second.toFloat().coerceIn(0f, 1f) }
            val rect = RectF(
                xs.min() * source.width,
                ys.min() * source.height,
                xs.max() * source.width,
                ys.max() * source.height,
            )
            val w = rect.width().toInt().coerceAtLeast(1)
            val h = rect.height().toInt().coerceAtLeast(1)
            if (w < source.width || h < source.height) {
                Bitmap.createBitmap(source, rect.left.toInt().coerceAtLeast(0), rect.top.toInt().coerceAtLeast(0), w, h)
            } else {
                source
            }
        } else {
            source
        }
        val turns = Math.floorMod(framing.quarterTurns, FULL_ROTATION_TURNS)
        if (turns == 0) return cropped
        val matrix = Matrix().apply { postRotate(turns * QUARTER_DEGREES) }
        return Bitmap.createBitmap(cropped, 0, 0, cropped.width, cropped.height, matrix, true)
    }

    /** Creates an in-memory [StoredFile] from a picked photo URI, downscaled safely. */
    suspend fun readPickedPhoto(context: Context, uri: Uri): StoredFile? = withContext(Dispatchers.IO) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { stream ->
            val raw = BitmapFactory.decodeStream(stream) ?: return@use null
            val scale = maxOf(raw.width, raw.height).toFloat() / PHOTO_MAX_SIDE
            val target = if (scale > 1f) {
                raw.scale(
                    (raw.width / scale).toInt().coerceAtLeast(1),
                    (raw.height / scale).toInt().coerceAtLeast(1),
                )
            } else {
                raw
            }
            ByteArrayOutputStream().use { out ->
                target.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                out.toByteArray()
            }
        } ?: return@withContext null
        val digest = Digests.sha256(bytes)
        object : StoredFile {
            override val sha256: String = digest
            override val size: Long = bytes.size.toLong()
            override fun open(): InputStream = bytes.inputStream()
        }
    }
}

/** Neutral file staging and Android share sheet launch (`ShareFileProvider`). */
object DocumentSharer {
    fun neutralName(snap: BinderSnapshot, attachment: Attachment): String {
        val asset = attachment.asset?.let { snap.row(Tables.assets, it) }
        val types = DocumentTypeCatalog.builtIn
        val stored = asset?.keptValues?.value?.get(types.typeField)?.textValue
        val known = types.key(stored)?.let { types.label(it) }
        if (known != null) return known
        val kind = DocumentKind.stored(attachment.kindRaw)
        return PocketWording.documentKindTitle(kind)
    }

    fun needsCare(snap: BinderSnapshot, attachment: Attachment): Boolean {
        val asset = attachment.asset?.let { snap.row(Tables.assets, it) } ?: return false
        val types = DocumentTypeCatalog.builtIn
        return types.isSharedWithCare(asset.keptValues.value[types.typeField]?.textValue)
    }

    /** How a „Trimite” ended: the share sheet opened, the person didn't confirm, or the files failed. */
    enum class Outcome { SENT, NOT_CONFIRMED, FAILED }

    /**
     * Sends [attachment] out of the phone: the one way a document leaves. A document a locked section
     * holds (any section it belongs to, [BinderLocks.isLocked]) asks the phone's unlock first, every
     * time ([UnlockSession.confirmSharing]); a cancelled unlock sends nothing and says nothing.
     */
    @Suppress("LongParameterList")
    suspend fun share(
        context: Context,
        binder: OpenBinder,
        session: UnlockSession,
        shareFolder: File,
        attachment: Attachment,
        snap: BinderSnapshot,
        chooserTitle: String,
    ): Outcome {
        val locked = binder.binderLocks(snap).isLocked(attachment, DosarSnapshotQueries.documentSections(snap))
        val reason = Word.app("Confirmă că vrei să trimiți actul.").written()
        if (session.confirmSharing(fromLockedCategory = locked, reason = reason) != UnlockResult.SUCCESS) {
            return Outcome.NOT_CONFIRMED
        }
        return if (open(context, binder, shareFolder, attachment, snap, chooserTitle)) Outcome.SENT else Outcome.FAILED
    }

    @Suppress("LongParameterList")
    private suspend fun open(
        context: Context,
        binder: OpenBinder,
        shareFolder: File,
        attachment: Attachment,
        snap: BinderSnapshot,
        chooserTitle: String,
    ): Boolean = withContext(Dispatchers.IO) {
        val prepared = prepareShareFiles(context, binder, shareFolder, attachment, snap) ?: return@withContext false
        withContext(Dispatchers.Main) {
            val (uris, mime) = prepared
            val intent = if (uris.size == 1) {
                Intent(Intent.ACTION_SEND).apply {
                    type = mime
                    putExtra(Intent.EXTRA_STREAM, uris.first())
                }
            } else {
                Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    type = mime
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                }
            }.apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, chooserTitle))
        }
        true
    }

    /**
     * Writes [attachment]'s files for one share through [DocumentShareFiles], the one way they are
     * written: every picture drawn afresh as PNG, a PDF without its own details, each sent with the
     * type its bytes are. Null when nothing can be sent.
     */
    private fun prepareShareFiles(
        context: Context,
        binder: OpenBinder,
        shareFolder: File,
        attachment: Attachment,
        snap: BinderSnapshot,
    ): Pair<List<Uri>, String>? {
        PDFTextLines.initIfNeeded(context)
        val baseName = neutralName(snap, attachment).replace(UnicodePattern.regex("[^\\p{L}\\p{N}._-]+"), "_")
        val planned = DocumentShareFiles.plan(
            attachment = attachment,
            pages = DosarSnapshotQueries.pagesOf(snap, attachment),
            framing = attachment.keptFraming?.value,
            baseName = baseName,
            tag = UUID.randomUUID().toString().take(SHORT_ID_LENGTH),
        )
        val written = DocumentShareFiles.write(
            planned = planned,
            folder = shareFolder,
            draw = { picture -> drawPicture(binder, picture) },
            read = { digest -> binder.store.files.file(digest).open().use { it.readBytes() } },
        ) ?: return null
        return written.files.map { ShareFileProvider.uriFor(context, SHARE_ROOT, it.name) } to written.mime
    }

    /** A page drawn as it is shown (cut out, turned) and written as PNG: the picture alone, no details. */
    private fun drawPicture(binder: OpenBinder, picture: DocumentShareFiles.Source.Picture): ByteArray? {
        val raw = binder.store.files.file(picture.digest).open().use { BitmapFactory.decodeStream(it) }
            ?: return null
        val framed = DocumentMedia.applyFraming(raw, picture.framing)
        return ByteArrayOutputStream().use { out ->
            framed.compress(Bitmap.CompressFormat.PNG, PNG_QUALITY, out)
            out.toByteArray()
        }
    }

    fun dial(context: Context, phone: String) {
        val digits = phone.filter { it.isDigit() || it == '+' }
        if (digits.isEmpty()) return
        context.startActivity(Intent(Intent.ACTION_DIAL, "$TEL_SCHEME$digits".toUri()))
    }

    fun message(context: Context, phone: String) {
        val digits = phone.filter { it.isDigit() || it == '+' }
        if (digits.isEmpty()) return
        context.startActivity(Intent(Intent.ACTION_SENDTO, "$SMS_SCHEME$digits".toUri()))
    }
}
