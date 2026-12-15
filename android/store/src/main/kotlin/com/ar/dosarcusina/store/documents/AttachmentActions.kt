package com.ar.dosarcusina.store.documents

import com.ar.dosarcusina.archive.v3.Digests
import com.ar.dosarcusina.archive.v3.DocumentFraming
import com.ar.dosarcusina.archive.v3.MemoryFile
import com.ar.dosarcusina.archive.v3.PageFraming
import com.ar.dosarcusina.archive.v3.StoredFile
import com.ar.dosarcusina.catalog.Catalog
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.KeptObject
import com.ar.dosarcusina.core.values.MachineText
import com.ar.dosarcusina.core.values.StoredDay
import com.ar.dosarcusina.store.BinderView
import com.ar.dosarcusina.store.Step
import com.ar.dosarcusina.store.StoreFiles
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.UndoReceipt
import com.ar.dosarcusina.store.UnitOfWork
import com.ar.dosarcusina.store.examples.ExampleOwnership
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Attachment
import com.ar.dosarcusina.store.schema.AttachmentPage
import com.ar.dosarcusina.store.schema.HistoryEntry
import com.ar.dosarcusina.store.schema.MeasurementLog
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.store.schema.Provider
import com.ar.dosarcusina.store.schema.ServiceItem
import com.ar.dosarcusina.store.schema.keptFraming
import com.ar.dosarcusina.store.schema.withKeptFraming
import com.ar.dosarcusina.store.view
import java.time.Instant
import java.util.UUID

/** What kind of paper an [Attachment] is, matching iOS `DocumentKind`. */
enum class DocumentKind(val raw: String) {
    INVOICE("invoice"),
    RECEIPT("receipt"),
    POLICY("policy"),
    CONTRACT("contract"),
    CERTIFICATE("certificate"),
    REPORT("report"),
    IDENTITY("identity"),
    WARRANTY("warranty"),
    MANUAL("manual"),
    PRESCRIPTION("prescription"),
    PHOTO("photo"),
    OTHER("other"),
    ;

    companion object {
        fun of(raw: String): DocumentKind = entries.firstOrNull { it.raw == raw } ?: OTHER

        fun ofCapturedKind(kind: CaptureDocumentKind): DocumentKind = of(kind.profile.documentKind)
    }
}

/** What a document holds before it is stored in the binder, matching iOS `DocumentDraft`. */
class DocumentDraft(
    val title: String? = null,
    val fileName: String,
    val kind: DocumentKind = DocumentKind.OTHER,
    val contentType: String = CONTENT_DATA,
    val fileData: ByteArray? = null,
    val pages: List<ByteArray> = emptyList(),
    val thumbnailData: ByteArray? = null,
    val byteCount: Long = computeByteCount(fileData, pages),
    val extractedText: String? = null,
    val documentDay: CalendarDay? = null,
    val validUntil: CalendarDay? = null,
    val framing: DocumentFraming? = null,
    val documentId: String? = null,
    val sha256: String = computeSha256(fileData, pages),
) {
    companion object {
        const val CONTENT_PDF: String = "com.adobe.pdf"
        const val CONTENT_JPEG: String = "public.jpeg"
        const val CONTENT_DATA: String = "public.data"

        fun computeByteCount(fileData: ByteArray?, pages: List<ByteArray>): Long =
            fileData?.size?.toLong() ?: pages.sumOf { it.size.toLong() }

        /** SHA-256 of the original file, or of the pages in order when there is no original. */
        fun computeSha256(fileData: ByteArray?, pages: List<ByteArray>): String {
            if (fileData != null) return Digests.sha256(fileData)
            val hasher = Digests.hasher()
            for (page in pages) hasher.update(page)
            return MachineText.hex(hasher.digest())
        }
    }
}

/** Pages added to an already-filed document (for example the back of an identity card). */
class AddedPages(
    val pages: List<ByteArray>,
    val thumbnailData: ByteArray? = null,
    val framing: DocumentFraming? = null,
) {
    /** Why pages could not be added to an attachment. */
    sealed class Refusal(message: String) : Exception(message) {
        /** A document kept only as a whole original file does not accept camera pages added separately. */
        class KeptWhole : Refusal("This document is kept as a single file")

        /** This personal document type has no back side to photograph. */
        class NoBackSide : Refusal("This document type does not have a back side")
    }
}

/** A framing edit applied to an existing document picture. */
class PictureChange(
    val framing: DocumentFraming,
    val thumbnailData: ByteArray? = null,
)

/** A filed document's readable page sources, in display order. */
data class DocumentPageSource(
    val file: StoredFile?,
    val pages: List<StoredFile>,
)

/** Reads a document's kept files from [StoreFiles] in page order. */
object DocumentPages {
    fun sources(attachment: Attachment, view: BinderView, files: StoreFiles): DocumentPageSource {
        val file = attachment.fileData?.let(files::file)
        val pages = view.pointingAt(Tables.pages, "attachment", attachment.pk)
            .mapNotNull { view.row(Tables.pages, it) }
            .sortedWith(compareBy({ it.index }, { it.pk }))
            .mapNotNull { it.imageData?.let(files::file) }
        return DocumentPageSource(file = file, pages = pages)
    }
}

/**
 * The one way documents ([Attachment] and [AttachmentPage]) are filed, superseded, framed,
 * annotated and deleted, matching iOS `AttachmentActions` and `DocumentPictureActions`.
 */
@Suppress("TooManyFunctions")
class AttachmentActions(
    private val unit: UnitOfWork,
    private val now: () -> Instant = unit.clock,
    private val catalog: Catalog = Catalog.builtIn,
) {
    /** Any non-archived attachment in the binder with the same content fingerprint. */
    fun existing(draft: DocumentDraft): Attachment? = existing(unit.view(), draft.sha256)

    fun existing(view: BinderView, sha256: String): Attachment? =
        view.all(Tables.attachments).firstOrNull { !it.isArchived && it.sha256 == sha256 }

    /** Looks up a filed document by content fingerprint (preferring non-archived ones). */
    fun attachmentIdWithFingerprint(sha256: String): UUID? {
        val all = unit.view().all(Tables.attachments)
        val active = all.firstOrNull { !it.isArchived && it.sha256 == sha256 }
        return (active ?: all.firstOrNull { it.sha256 == sha256 })?.id
    }

    /** Looks up a filed document by its capture-store document identifier. */
    fun attachmentIdFromCapture(documentId: String): UUID? =
        unit.view().all(Tables.attachments).firstOrNull { it.documentID == documentId }?.id

    /** Files [draft] and attaches it to whichever parent records are given. */
    @Suppress("LongParameterList")
    fun file(
        draft: DocumentDraft,
        asset: Asset? = null,
        obligation: Obligation? = null,
        historyEntry: HistoryEntry? = null,
        serviceItem: ServiceItem? = null,
        measurement: MeasurementLog? = null,
        provider: Provider? = null,
        asExample: Boolean = false,
    ): Attachment = unit.perform(now = now()) { step ->
        insert(
            step = step,
            draft = draft,
            asset = asset,
            obligation = obligation,
            historyEntry = historyEntry,
            serviceItem = serviceItem,
            measurement = measurement,
            provider = provider,
            asExample = asExample,
        )
    }

    /** Files [draft] as the replacement of [existing], archiving [existing] and pointing `supersededBy` at it. */
    @Suppress("LongParameterList")
    fun supersede(
        existing: Attachment,
        draft: DocumentDraft,
        asset: Asset? = null,
        obligation: Obligation? = null,
        historyEntry: HistoryEntry? = null,
        serviceItem: ServiceItem? = null,
        measurement: MeasurementLog? = null,
        provider: Provider? = null,
    ): Attachment = unit.perform(now = now()) { step ->
        val old = fresh(step, existing)
        val created = insert(
            step = step,
            draft = draft,
            asset = asset,
            obligation = obligation,
            historyEntry = historyEntry,
            serviceItem = serviceItem,
            measurement = measurement,
            provider = provider,
            asExample = old.isExample,
        )
        step.update(old.copy(supersededBy = created.pk, isArchived = true))
        created
    }

    /** Files [draft] alongside an existing match as a newer copy. */
    @Suppress("LongParameterList")
    fun keepAsNewerCopy(
        draft: DocumentDraft,
        asset: Asset? = null,
        obligation: Obligation? = null,
        historyEntry: HistoryEntry? = null,
        serviceItem: ServiceItem? = null,
        measurement: MeasurementLog? = null,
        provider: Provider? = null,
    ): Attachment = file(
        draft = draft,
        asset = asset,
        obligation = obligation,
        historyEntry = historyEntry,
        serviceItem = serviceItem,
        measurement = measurement,
        provider = provider,
    )

    @Suppress("LongParameterList")
    internal fun insert(
        step: Step,
        draft: DocumentDraft,
        asset: Asset? = null,
        obligation: Obligation? = null,
        historyEntry: HistoryEntry? = null,
        serviceItem: ServiceItem? = null,
        measurement: MeasurementLog? = null,
        provider: Provider? = null,
        asExample: Boolean = false,
    ): Attachment {
        val currentAsset = asset?.let { step.row(Tables.assets, it.pk) ?: it }
        val isExample = ExampleOwnership.requireReal(step, currentAsset, catalog, creatingExample = asExample)
        val keptFile = draft.fileData?.let { step.keep(MemoryFile(it)) }
        val keptThumb = draft.thumbnailData?.let { step.keep(MemoryFile(it)) }
        val stamp = now()
        val row = Attachment(
            title = draft.title,
            fileName = draft.fileName,
            kindRaw = draft.kind.raw,
            contentType = draft.contentType,
            fileData = keptFile,
            thumbnailData = keptThumb,
            byteCount = draft.byteCount,
            sha256 = draft.sha256,
            extractedText = draft.extractedText,
            documentDayISO = draft.documentDay?.let(StoredDay::text),
            validUntilISO = draft.validUntil?.let(StoredDay::text),
            documentID = draft.documentId,
            isArchived = false,
            isExample = isExample,
            createdAt = stamp,
            updatedAt = stamp,
            asset = currentAsset?.pk,
            obligation = obligation?.pk,
            historyEntry = historyEntry?.pk,
            serviceItem = serviceItem?.pk,
            measurement = measurement?.pk,
            provider = provider?.pk,
        ).withKeptFraming(draft.framing?.let { KeptObject.made(it, DocumentFraming.codec) })
        val inserted = step.insert(row)
        draft.pages.forEachIndexed { index, bytes ->
            val digest = step.keep(MemoryFile(bytes))
            step.insert(
                AttachmentPage(
                    index = index,
                    imageData = digest,
                    attachment = inserted.pk,
                    attachmentID = inserted.id,
                ),
            )
        }
        return inserted
    }

    fun setArchived(attachment: Attachment, isArchived: Boolean): UndoReceipt =
        unit.performUndoable(now()) { step ->
            val current = fresh(step, attachment)
            if (current.isArchived != isArchived) step.update(current.copy(isArchived = isArchived))
        }.receipt

    fun delete(attachment: Attachment): UndoReceipt =
        unit.performUndoable(now()) { step ->
            step.delete(fresh(step, attachment))
        }.receipt

    /** Renames [attachment]; a blank title clears it, so the document goes by its kind again. Undoable. */
    fun rename(attachment: Attachment, title: String?): UndoReceipt {
        val cleaned = title?.trim()?.takeIf { it.isNotEmpty() }
        return unit.performUndoable(now()) { step ->
            val current = fresh(step, attachment)
            if (current.title != cleaned) step.update(current.copy(title = cleaned))
        }.receipt
    }

    /**
     * Turns page [pageIndex] of [attachment] a quarter turn clockwise per [turns] (the photo as taken is
     * never changed: only its framing says which way up it is shown), as iOS `AttachmentActions.turnPage`.
     * The person's turn is also their choice, so a later reading keeps it. Undoable.
     */
    fun turnPage(attachment: Attachment, pageIndex: Int, turns: Int = 1): UndoReceipt =
        unit.performUndoable(now()) { step ->
            val current = fresh(step, attachment)
            val kept = current.keptFraming
            val framing = kept?.value ?: DocumentFraming()
            val pages = framing.pages.toMutableList()
            while (pages.size <= pageIndex) pages.add(PageFraming())
            val old = pages[pageIndex]
            val next = Math.floorMod(old.quarterTurns + turns, QUARTER_TURNS_ROUND)
            pages[pageIndex] = old.copy(quarterTurns = next, choiceQuarterTurns = next)
            val updated = framing.copy(pages = pages)
            val framed = kept?.replacingValue(updated) ?: KeptObject.made(updated, DocumentFraming.codec)
            step.update(current.withKeptFraming(framed))
        }.receipt

    fun setFraming(attachment: Attachment, framing: DocumentFraming?): UndoReceipt =
        unit.performUndoable(now()) { step ->
            val current = fresh(step, attachment)
            val kept = framing?.let {
                val base = current.keptFraming
                base?.replacingValue(it) ?: KeptObject.made(it, DocumentFraming.codec)
            }
            step.update(current.withKeptFraming(kept))
        }.receipt

    fun apply(change: PictureChange, to: Attachment): UndoReceipt =
        unit.performUndoable(now()) { step ->
            val current = fresh(step, to)
            val kept = current.keptFraming?.replacingValue(change.framing)
                ?: KeptObject.made(change.framing, DocumentFraming.codec)
            val thumb = change.thumbnailData?.let { step.keep(MemoryFile(it)) } ?: current.thumbnailData
            step.update(current.withKeptFraming(kept).copy(thumbnailData = thumb))
        }.receipt

    fun addPages(pages: AddedPages, to: Attachment): Attachment {
        if (pages.pages.isEmpty()) return to
        return unit.perform(now = now()) { step ->
            val current = fresh(step, to)
            val existingPages = step.pointingAt(Tables.pages, "attachment", current.pk)
                .mapNotNull { step.row(Tables.pages, it) }
                .sortedWith(compareBy({ it.index }, { it.pk }))
            if (current.fileData != null && existingPages.isEmpty()) {
                throw AddedPages.Refusal.KeptWhole()
            }
            val startIndex = (existingPages.maxOfOrNull { it.index } ?: -1) + 1
            pages.pages.forEachIndexed { offset, bytes ->
                val digest = step.keep(MemoryFile(bytes))
                step.insert(
                    AttachmentPage(
                        index = startIndex + offset,
                        imageData = digest,
                        attachment = current.pk,
                        attachmentID = current.id,
                    ),
                )
            }
            val addedBytes = pages.pages.sumOf { it.size.toLong() }
            val thumb = pages.thumbnailData?.let { step.keep(MemoryFile(it)) } ?: current.thumbnailData
            val framingKept = pages.framing?.let {
                current.keptFraming?.replacingValue(it) ?: KeptObject.made(it, DocumentFraming.codec)
            } ?: current.keptFraming
            val updated = current.withKeptFraming(framingKept).copy(
                byteCount = current.byteCount + addedBytes,
                thumbnailData = thumb,
            )
            step.update(updated)
            updated
        }
    }

    fun setReadText(text: String?, on: Attachment) {
        unit.perform(now = now()) { step ->
            val current = fresh(step, on)
            val cleaned = text?.trim()?.takeIf { it.isNotEmpty() }
            if (current.extractedText != cleaned) step.update(current.copy(extractedText = cleaned))
        }
    }

    private companion object {
        /** Four quarter turns bring a page back to where it was. */
        const val QUARTER_TURNS_ROUND = 4
    }

    private fun fresh(step: Step, attachment: Attachment): Attachment =
        step.row(Tables.attachments, attachment.pk) ?: throw NoSuchElementException("The document isn't in the binder")
}
