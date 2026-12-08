package com.ar.dosarcusina.store.capture

import com.ar.dosarcusina.archive.v3.Digests
import com.ar.dosarcusina.archive.v3.DocumentFraming
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CapturedDocumentRef
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.MachineText
import com.ar.dosarcusina.store.StoreFiles
import com.ar.dosarcusina.store.documents.DocumentDraft
import com.ar.dosarcusina.store.documents.DocumentKind
import java.io.File
import java.time.Instant
import java.util.UUID

/** One encoded document page ready for capture storage (JPEG/PNG bytes, outside android.graphics). */
class EncodedPage(
    val data: ByteArray,
    val fileExtension: String = "jpg",
    val pixelWidth: Int? = null,
    val pixelHeight: Int? = null,
)

/** Fingerprint and metadata of a captured file or page sequence, matching iOS `StoredFile`. */
data class StoredFileMeta(
    val fileName: String,
    val byteCount: Long,
    val sha256: String,
    val contentType: String,
)

/** A captured document waiting in the pending capture store, matching iOS `StoredDocument`. */
class StoredDocument(
    val id: UUID,
    val pages: List<EncodedPage>,
    val thumbnail: EncodedPage? = null,
    val originalPdf: ByteArray? = null,
    val originalFile: StoredFileMeta,
    val framing: DocumentFraming? = null,
    val extractedText: String? = null,
    val createdAt: Instant,
)

/** A stored capture document paired with a builder for its [DocumentDraft], matching iOS `ProcessedDocument`. */
class ProcessedDocument(
    val stored: StoredDocument,
) {
    val sha256: String get() = stored.originalFile.sha256

    fun draft(
        kind: CaptureDocumentKind,
        title: String? = null,
        documentDay: CalendarDay? = null,
        validUntil: CalendarDay? = null,
        extractedText: String? = stored.extractedText,
    ): DocumentDraft = draft(
        documentKind = DocumentKind.ofCapturedKind(kind),
        title = title,
        documentDay = documentDay,
        validUntil = validUntil,
        extractedText = extractedText,
    )

    fun draft(
        documentKind: DocumentKind,
        title: String? = null,
        documentDay: CalendarDay? = null,
        validUntil: CalendarDay? = null,
        extractedText: String? = stored.extractedText,
    ): DocumentDraft {
        val pageBytes = stored.pages.map { it.data }
        return DocumentDraft(
            title = title,
            fileName = stored.originalFile.fileName,
            kind = documentKind,
            contentType = stored.originalFile.contentType,
            fileData = stored.originalPdf,
            pages = if (stored.originalPdf == null) pageBytes else emptyList(),
            thumbnailData = stored.thumbnail?.data,
            byteCount = stored.originalFile.byteCount,
            extractedText = extractedText,
            documentDay = documentDay,
            validUntil = validUntil,
            framing = stored.framing,
            documentId = stored.id.toString(),
            sha256 = stored.originalFile.sha256,
        )
    }
}

/**
 * Reference to a captured document either still pending in [CaptureDocumentStore] or already
 * filed in the binder (`Attachment`), convertible to/from `:core`'s [CapturedDocumentRef].
 */
sealed interface StoreDocumentRef {
    data class Pending(val id: UUID, val claim: UUID) : StoreDocumentRef
    data class Kept(val attachmentId: UUID) : StoreDocumentRef

    fun toCore(fileName: String, contentKind: String, pageCount: Int): CapturedDocumentRef {
        val key = when (this) {
            is Pending -> "$PENDING_PREFIX$id:$claim"
            is Kept -> "$KEPT_PREFIX$attachmentId"
        }
        return CapturedDocumentRef(
            storageKey = key,
            fileName = fileName,
            contentKind = contentKind,
            pageCount = pageCount,
        )
    }

    companion object {
        private const val PENDING_PREFIX = "pending:"
        private const val KEPT_PREFIX = "kept:"

        fun fromCore(ref: CapturedDocumentRef): StoreDocumentRef? {
            val key = ref.storageKey
            return when {
                key.startsWith(PENDING_PREFIX) -> parsePending(key.drop(PENDING_PREFIX.length))
                key.startsWith(KEPT_PREFIX) -> parseUuid(key.drop(KEPT_PREFIX.length))?.let(::Kept)
                else -> null
            }
        }

        private fun parsePending(body: String): Pending? {
            val parts = body.split(':')
            if (parts.size != 2) return null
            val id = parseUuid(parts[0])
            val claim = parseUuid(parts[1])
            return if (id != null && claim != null) Pending(id, claim) else null
        }

        private fun parseUuid(raw: String): UUID? = runCatching { UUID.fromString(raw) }.getOrNull()
    }
}

/**
 * Holds captured documents temporarily while capture, review and editing run, deduplicating
 * by SHA-256 and ref-counting active claims until every holder releases or files the document.
 * Matching iOS `CaptureDocumentStore`.
 */
class CaptureDocumentStore(
    private val clock: () -> Instant = Instant::now,
    backingFolder: File? = null,
) {
    private val disk: StoreFiles? = backingFolder?.let(::StoreFiles)
    private val lock = Any()
    private val byId = LinkedHashMap<UUID, StoredDocument>()
    private val byDigest = LinkedHashMap<String, UUID>()
    private val claims = LinkedHashMap<UUID, MutableSet<UUID>>()

    val pendingCount: Int
        get() = synchronized(lock) { byId.size }

    /**
     * Stores captured pages/PDF bytes, returning a [StoreDocumentRef.Kept] if [existingInBinder]
     * already holds the same SHA-256 fingerprint, or a [StoreDocumentRef.Pending] (reusing an
     * existing pending entry with a new claim when already stored).
     */
    @Suppress("LongParameterList")
    fun store(
        pages: List<EncodedPage>,
        originalPdf: ByteArray? = null,
        thumbnail: EncodedPage? = null,
        fileName: String? = null,
        contentType: String? = null,
        framing: DocumentFraming? = null,
        extractedText: String? = null,
        existingInBinder: (sha256: String) -> UUID? = { null },
    ): StoreDocumentRef {
        val pageBytes = pages.map { it.data }
        val sha256 = computeSha256(originalPdf, pageBytes)
        val keptId = existingInBinder(sha256)
        return if (keptId != null) {
            StoreDocumentRef.Kept(keptId)
        } else {
            storePending(pages, originalPdf, thumbnail, fileName, contentType, framing, extractedText, sha256)
        }
    }

    @Suppress("LongParameterList")
    private fun storePending(
        pages: List<EncodedPage>,
        originalPdf: ByteArray?,
        thumbnail: EncodedPage?,
        fileName: String?,
        contentType: String?,
        framing: DocumentFraming?,
        extractedText: String?,
        sha256: String,
    ): StoreDocumentRef.Pending {
        val pageBytes = pages.map { it.data }
        val resolvedContentType = contentType
            ?: if (originalPdf != null) DocumentDraft.CONTENT_PDF else DocumentDraft.CONTENT_JPEG
        val defaultName = if (originalPdf != null) "document.pdf" else "document.jpg"
        val resolvedName = fileName?.trim()?.takeIf { it.isNotEmpty() } ?: defaultName
        val byteCount = originalPdf?.size?.toLong() ?: pageBytes.sumOf { it.size.toLong() }

        return synchronized(lock) {
            val existingId = byDigest[sha256]
            if (existingId != null && existingId in byId) {
                val claim = UUID.randomUUID()
                claims.getOrPut(existingId) { LinkedHashSet() }.add(claim)
                StoreDocumentRef.Pending(existingId, claim)
            } else {
                val id = UUID.randomUUID()
                val claim = UUID.randomUUID()
                val stored = StoredDocument(
                    id = id,
                    pages = pages,
                    thumbnail = thumbnail,
                    originalPdf = originalPdf,
                    originalFile = StoredFileMeta(
                        fileName = resolvedName,
                        byteCount = byteCount,
                        sha256 = sha256,
                        contentType = resolvedContentType,
                    ),
                    framing = framing,
                    extractedText = extractedText,
                    createdAt = clock(),
                )
                disk?.let { persistToDisk(it, stored) }
                byId[id] = stored
                byDigest[sha256] = id
                claims[id] = LinkedHashSet<UUID>().apply { add(claim) }
                StoreDocumentRef.Pending(id, claim)
            }
        }
    }

    /** Returns the [ProcessedDocument] for [ref] while it is still pending, or null if gone. */
    fun processed(ref: StoreDocumentRef.Pending): ProcessedDocument? = synchronized(lock) {
        val activeClaims = claims[ref.id] ?: return@synchronized null
        if (ref.claim !in activeClaims) return@synchronized null
        byId[ref.id]?.let(::ProcessedDocument)
    }

    /** Returns the [ProcessedDocument] for a pending document by [id] if still active. */
    fun processed(id: UUID): ProcessedDocument? = synchronized(lock) {
        byId[id]?.let(::ProcessedDocument)
    }

    /** Adds another claim to an already-stored document [id], returning the claim if active. */
    fun addClaim(id: UUID): StoreDocumentRef.Pending? = synchronized(lock) {
        if (id !in byId) return@synchronized null
        val claim = UUID.randomUUID()
        claims.getOrPut(id) { LinkedHashSet() }.add(claim)
        StoreDocumentRef.Pending(id, claim)
    }

    /** Releases one claim; removes the pending document and unreferenced disk bytes when the last claim ends. */
    fun release(ref: StoreDocumentRef) {
        if (ref !is StoreDocumentRef.Pending) return
        synchronized(lock) {
            val activeClaims = claims[ref.id] ?: return
            activeClaims.remove(ref.claim)
            if (activeClaims.isEmpty()) {
                claims.remove(ref.id)
                val removed = byId.remove(ref.id)
                if (removed != null) {
                    byDigest.remove(removed.originalFile.sha256)
                }
                disk?.let(::gcDisk)
            }
        }
    }

    fun clearAll() {
        synchronized(lock) {
            claims.clear()
            byId.clear()
            byDigest.clear()
            disk?.keepOnly(emptySet())
        }
    }

    private fun persistToDisk(files: StoreFiles, doc: StoredDocument) {
        doc.originalPdf?.let { files.keep(com.ar.dosarcusina.archive.v3.MemoryFile(it)) }
        doc.thumbnail?.let { files.keep(com.ar.dosarcusina.archive.v3.MemoryFile(it.data)) }
        doc.pages.forEach { page -> files.keep(com.ar.dosarcusina.archive.v3.MemoryFile(page.data)) }
    }

    private fun gcDisk(files: StoreFiles) {
        val activeDigests = LinkedHashSet<String>()
        for (doc in byId.values) {
            doc.originalPdf?.let { activeDigests += Digests.sha256(it) }
            doc.thumbnail?.let { activeDigests += Digests.sha256(it.data) }
            doc.pages.forEach { activeDigests += Digests.sha256(it.data) }
        }
        files.keepOnly(activeDigests)
    }

    companion object {
        fun computeSha256(originalPdf: ByteArray?, pages: List<ByteArray>): String {
            if (originalPdf != null) return Digests.sha256(originalPdf)
            val hasher = Digests.hasher()
            for (page in pages) hasher.update(page)
            return MachineText.hex(hasher.digest())
        }
    }
}
