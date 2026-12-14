package com.ar.dosarcusina.store.documents

import com.ar.dosarcusina.archive.v3.StoredFile
import com.ar.dosarcusina.store.Step
import com.ar.dosarcusina.store.schema.Attachment
import java.time.Instant

/**
 * A paper the person picked or photographed for what they are saving („Am rezolvat”, a visit, a new
 * document): the file, streamed into the store a piece at a time, with the name and type it came with.
 * The action that saves the record keeps it in the same step ([keep]), so the paper and its record are
 * saved together or not at all, and one „Anulează” takes both back.
 */
data class KeptPaper(val file: StoredFile, val fileName: String, val contentType: String) {
    /** Its title: the file's name without its extension. */
    val title: String get() = fileName.substringBeforeLast('.').ifBlank { fileName }

    /**
     * Keeps it in [step] as a document of [asset]'s, of the record [historyEntry] when it is one's paper,
     * made at [now]; an example's when what it belongs to is one. Its [kind] is a document's
     * ([DocumentKind]), when the person or capture said which.
     */
    @Suppress("LongParameterList")
    fun keep(
        step: Step,
        now: Instant,
        asset: Long?,
        historyEntry: Long? = null,
        isExample: Boolean = false,
        kind: String = DocumentKind.OTHER.raw,
    ): Attachment {
        val digest = step.keep(file)
        return step.insert(
            Attachment(
                title = title,
                fileName = fileName,
                kindRaw = kind,
                contentType = contentType,
                fileData = digest,
                byteCount = file.size,
                sha256 = digest,
                createdAt = now,
                updatedAt = now,
                isExample = isExample,
                asset = asset,
                historyEntry = historyEntry,
            ),
        )
    }
}
