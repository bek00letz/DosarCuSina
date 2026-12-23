package com.ar.dosarcusina.ui.add

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.ar.dosarcusina.app.capture.CaptureInput
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.phone.PageCopies
import com.ar.dosarcusina.archive.v3.Digests
import com.ar.dosarcusina.archive.v3.StoredFile
import com.ar.dosarcusina.core.values.MachineText
import com.ar.dosarcusina.store.Step
import com.ar.dosarcusina.store.Undoable
import com.ar.dosarcusina.store.documents.KeptPaper
import com.ar.dosarcusina.store.schema.Attachment
import java.io.File
import java.io.InputStream
import java.time.Instant

/** A file picked from Android's storage/gallery, streamed into a temp file with its SHA-256 digest. */
data class PickedDocument(
    val displayName: String,
    val contentType: String,
    val byteCount: Long,
    val tempFile: File,
    override val sha256: String,
) : StoredFile {
    override val size: Long get() = byteCount

    override fun open(): InputStream = tempFile.inputStream()

    fun deleteTemp() {
        tempFile.delete()
    }

    /** It as the paper an action keeps in its own step, with the record it belongs to. */
    fun asPaper(): KeptPaper = KeptPaper(this, displayName, contentType)
}

/**
 * Streams picked images/PDFs into [binder.store.files] cleanly through [UnitOfWork] so every
 * stored file is backed by an [Attachment] row and never pruned by `keepOnly`.
 */
object PickedFileStorage {
    val DOCUMENT_MIME_TYPES: Array<String> = arrayOf("image/*", "application/pdf")
    const val IMAGE_MIME_TYPE: String = "image/*"
    private const val DEFAULT_FILE_NAME = "document"
    private const val KIND_OTHER = "other"

    /**
     * Reads [uri] into a temporary file, computing SHA-256 while streaming (never loading whole file in RAM).
     * A file larger than a document may be ([CaptureInput.LARGEST_FILE]) is refused with
     * [CaptureInput.InputError.TooLarge]: before it is read when its size is stated, else once the copy passes it.
     */
    fun prepare(context: Context, uri: Uri): PickedDocument {
        val resolver = context.contentResolver
        val displayName = queryDisplayName(context, uri) ?: DEFAULT_FILE_NAME
        val mime = resolver.getType(uri)
        val uti = contentTypeFor(mime, displayName)
        val temp = PageCopies.create(context.cacheDir, PageCopies.Kind.PICKED, ".part")
        var ok = false
        try {
            val hasher = Digests.hasher()
            val stated = statedSize(context, uri)
            if (stated != null && stated > CaptureInput.LARGEST_FILE) throw CaptureInput.InputError.TooLarge()
            val input = resolver.openInputStream(uri) ?: throw CaptureInput.InputError.Unreadable()
            val total = input.use { stream ->
                temp.outputStream().use { out ->
                    CaptureInput.copyBounded(stream, out, stated) { piece, count -> hasher.update(piece, 0, count) }
                }
            }
            ok = true
            return PickedDocument(
                displayName = displayName,
                contentType = uti,
                byteCount = total,
                tempFile = temp,
                sha256 = MachineText.hex(hasher.digest()),
            )
        } finally {
            if (!ok) temp.delete()
        }
    }

    /**
     * The size [uri]'s provider states without the file being read; none when it states none. A
     * picked file's bytes are read through [CaptureInput], held to this size's limit.
     */
    fun statedSize(context: Context, uri: Uri): Long? =
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (index >= 0 && cursor.moveToFirst() && !cursor.isNull(index)) cursor.getLong(index) else null
            }
        }.getOrNull()

    /** A picked file's bytes in memory (a page's photo), refused past [CaptureInput.LARGEST_FILE] as [prepare] does. */
    fun bytes(context: Context, uri: Uri): ByteArray? {
        val stated = statedSize(context, uri)
        if (stated != null && stated > CaptureInput.LARGEST_FILE) throw CaptureInput.InputError.TooLarge()
        return context.contentResolver.openInputStream(uri)?.let { CaptureInput.bytes(it, stated) }
    }

    /** Inserts an [Attachment] referencing [picked] into [step], keeping its bytes in [binder.store.files]. */
    fun insertInStep(
        step: Step,
        picked: PickedDocument,
        now: Instant,
        assetPk: Long? = null,
        historyEntryPk: Long? = null,
        kindRaw: String = KIND_OTHER,
        isExample: Boolean = false,
    ): Attachment = picked.asPaper().keep(step, now, assetPk, historyEntryPk, isExample, kindRaw)

    /**
     * Stores a picked [uri] directly into [binder] as an undoable [Attachment] with no parent (for Adaugă's
     * picker before capture). Kept as the way back and called by nothing: Adaugă's pickers open capture,
     * which files a document under what it belongs to ([insertInStep] with its parent).
     */
    fun storeStandalone(context: Context, binder: OpenBinder, uri: Uri): Undoable<Attachment> {
        val picked = prepare(context, uri)
        try {
            val now = Instant.now()
            return binder.unit.performUndoable(now) { step ->
                insertInStep(step, picked, now)
            }
        } finally {
            picked.deleteTemp()
        }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? =
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0 && cursor.moveToFirst()) cursor.getString(index)?.takeIf { it.isNotBlank() } else null
            }
        }.getOrNull()

    private fun contentTypeFor(mime: String?, fileName: String): String = when {
        mime == "application/pdf" || fileName.endsWith(".pdf", ignoreCase = true) -> "com.adobe.pdf"
        mime == "image/jpeg" || fileName.endsWith(".jpg", ignoreCase = true) ||
            fileName.endsWith(".jpeg", ignoreCase = true) -> "public.jpeg"
        mime == "image/png" || fileName.endsWith(".png", ignoreCase = true) -> "public.png"
        mime == "image/heic" || fileName.endsWith(".heic", ignoreCase = true) -> "public.heic"
        mime?.startsWith("image/") == true -> "public.image"
        else -> "public.data"
    }
}
