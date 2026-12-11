package com.ar.dosarcusina.ui.add

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.archive.v3.Digests
import com.ar.dosarcusina.archive.v3.StoredFile
import com.ar.dosarcusina.core.values.MachineText
import com.ar.dosarcusina.store.Step
import com.ar.dosarcusina.store.Undoable
import com.ar.dosarcusina.store.schema.Attachment
import java.io.File
import java.io.IOException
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
}

/**
 * Streams picked images/PDFs into [binder.store.files] cleanly through [UnitOfWork] so every
 * stored file is backed by an [Attachment] row and never pruned by `keepOnly`.
 */
object PickedFileStorage {
    val DOCUMENT_MIME_TYPES: Array<String> = arrayOf("image/*", "application/pdf")
    const val IMAGE_MIME_TYPE: String = "image/*"
    private const val BUFFER_BYTES = 64 * 1024
    private const val DEFAULT_FILE_NAME = "document"
    private const val KIND_OTHER = "other"

    /** Reads [uri] into a temporary file, computing SHA-256 while streaming (never loading whole file in RAM). */
    fun prepare(context: Context, uri: Uri): PickedDocument {
        val resolver = context.contentResolver
        val displayName = queryDisplayName(context, uri) ?: DEFAULT_FILE_NAME
        val mime = resolver.getType(uri)
        val uti = contentTypeFor(mime, displayName)
        val temp = File.createTempFile("picked-", ".part", context.cacheDir)
        var ok = false
        try {
            val hasher = Digests.hasher()
            val input = resolver.openInputStream(uri) ?: throw IOException("Could not open picked URI")
            val total = copyAndHash(input, temp, hasher)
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

    private fun copyAndHash(input: InputStream, temp: File, hasher: java.security.MessageDigest): Long {
        var total = 0L
        input.use { stream ->
            temp.outputStream().use { out ->
                val buffer = ByteArray(BUFFER_BYTES)
                while (true) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    hasher.update(buffer, 0, read)
                    out.write(buffer, 0, read)
                    total += read
                }
            }
        }
        return total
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
    ): Attachment {
        val digest = step.keep(picked)
        val title = picked.displayName.substringBeforeLast('.').ifBlank { picked.displayName }
        return step.insert(
            Attachment(
                title = title,
                fileName = picked.displayName,
                kindRaw = kindRaw,
                contentType = picked.contentType,
                fileData = digest,
                byteCount = picked.size,
                sha256 = digest,
                createdAt = now,
                updatedAt = now,
                isExample = isExample,
                asset = assetPk,
                historyEntry = historyEntryPk,
            ),
        )
    }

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
