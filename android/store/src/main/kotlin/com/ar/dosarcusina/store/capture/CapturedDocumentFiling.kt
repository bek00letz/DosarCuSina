package com.ar.dosarcusina.store.capture

import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CapturedDocumentRef
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.store.BinderView
import com.ar.dosarcusina.store.Step
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.documents.AttachmentActions
import com.ar.dosarcusina.store.documents.DocumentDraft
import com.ar.dosarcusina.store.documents.DocumentKind
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Attachment
import com.ar.dosarcusina.store.schema.HistoryEntry
import com.ar.dosarcusina.store.schema.MeasurementLog
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.store.schema.Provider
import com.ar.dosarcusina.store.schema.ServiceItem
import java.time.Instant

/** Why a captured document could not be resolved for filing, matching iOS `CapturedDocumentError`. */
sealed class CapturedDocumentError(message: String) : Exception(message) {
    /** The temporary pages in [CaptureDocumentStore] expired or were released before filing finished. */
    class PagesGone : CapturedDocumentError("The scanned pages are no longer in capture's temporary store")
}

/** What a filing step attaches: a newly scanned document or one already in the binder. */
sealed interface CapturedDocument {
    data class New(val document: ProcessedDocument) : CapturedDocument
    data class Kept(val attachment: Attachment) : CapturedDocument
}

/**
 * Resolves and files captured documents through [AttachmentActions], matching iOS `CapturedDocumentFiling`.
 */
object CapturedDocumentFiling {
    /** Resolves a core [CapturedDocumentRef] to either a pending [ProcessedDocument] or an existing [Attachment]. */
    fun resolve(
        ref: CapturedDocumentRef,
        documents: CaptureDocumentStore,
        view: BinderView,
    ): CapturedDocument {
        val storeRef = StoreDocumentRef.fromCore(ref) ?: throw CapturedDocumentError.PagesGone()
        return resolve(storeRef, documents, view)
    }

    /** Resolves a [StoreDocumentRef] to either a pending [ProcessedDocument] or an existing [Attachment]. */
    fun resolve(
        ref: StoreDocumentRef,
        documents: CaptureDocumentStore,
        view: BinderView,
    ): CapturedDocument = when (ref) {
        is StoreDocumentRef.Pending -> {
            val processed = documents.processed(ref) ?: throw CapturedDocumentError.PagesGone()
            val existing = view.all(Tables.attachments)
                .firstOrNull { !it.isArchived && it.sha256 == processed.sha256 }
            if (existing != null) CapturedDocument.Kept(existing) else CapturedDocument.New(processed)
        }
        is StoreDocumentRef.Kept -> {
            val existing = view.all(Tables.attachments).firstOrNull { it.id == ref.attachmentId }
                ?: throw CapturedDocumentError.PagesGone()
            CapturedDocument.Kept(existing)
        }
    }

    /**
     * Files or re-links [document] inside [step] and returns the stored [Attachment].
     * When [replacing] is given, archives [replacing] and points `supersededBy` at the newly filed attachment.
     */
    @Suppress("LongParameterList")
    internal fun fileCaptured(
        step: Step,
        attachments: AttachmentActions,
        document: CapturedDocument,
        kind: CaptureDocumentKind,
        title: String? = null,
        documentDay: CalendarDay? = null,
        validUntil: CalendarDay? = null,
        extractedText: String? = null,
        asset: Asset? = null,
        obligation: Obligation? = null,
        historyEntry: HistoryEntry? = null,
        serviceItem: ServiceItem? = null,
        measurement: MeasurementLog? = null,
        provider: Provider? = null,
        replacing: Attachment? = null,
        now: Instant,
    ): Attachment = when (document) {
        is CapturedDocument.New -> {
            val draft = document.document.draft(
                kind = kind,
                title = title,
                documentDay = documentDay,
                validUntil = validUntil,
                extractedText = extractedText,
            )
            val created = attachments.insert(
                step = step,
                draft = draft,
                asset = asset,
                obligation = obligation,
                historyEntry = historyEntry,
                serviceItem = serviceItem,
                measurement = measurement,
                provider = provider,
            )
            if (replacing != null) {
                val old = step.row(Tables.attachments, replacing.pk)
                if (old != null && old.pk != created.pk) {
                    step.update(old.copy(supersededBy = created.pk, isArchived = true))
                }
            }
            created
        }
        is CapturedDocument.Kept -> {
            val current = step.row(Tables.attachments, document.attachment.pk) ?: document.attachment
            refile(
                step = step,
                attachment = current,
                kind = DocumentKind.ofCapturedKind(kind),
                title = title,
                documentDay = documentDay,
                validUntil = validUntil,
                asset = asset,
                obligation = obligation,
                historyEntry = historyEntry,
                serviceItem = serviceItem,
                measurement = measurement,
                provider = provider,
                now = now,
            )
        }
    }

    /** Updates a previously filed [attachment]'s links and optional metadata in [step]. */
    @Suppress("LongParameterList")
    fun refile(
        step: Step,
        attachment: Attachment,
        kind: DocumentKind? = null,
        title: String? = null,
        documentDay: CalendarDay? = null,
        validUntil: CalendarDay? = null,
        asset: Asset? = null,
        obligation: Obligation? = null,
        historyEntry: HistoryEntry? = null,
        serviceItem: ServiceItem? = null,
        measurement: MeasurementLog? = null,
        provider: Provider? = null,
        now: Instant,
    ): Attachment {
        val current = step.row(Tables.attachments, attachment.pk) ?: attachment
        val updated = current.copy(
            title = title ?: current.title,
            kindRaw = kind?.raw ?: current.kindRaw,
            documentDayISO = documentDay?.let(com.ar.dosarcusina.core.values.StoredDay::text) ?: current.documentDayISO,
            validUntilISO = validUntil?.let(com.ar.dosarcusina.core.values.StoredDay::text) ?: current.validUntilISO,
            isArchived = false,
            asset = asset?.pk ?: current.asset,
            obligation = obligation?.pk ?: current.obligation,
            historyEntry = historyEntry?.pk ?: current.historyEntry,
            serviceItem = serviceItem?.pk ?: current.serviceItem,
            measurement = measurement?.pk ?: current.measurement,
            provider = provider?.pk ?: current.provider,
            updatedAt = now,
        )
        if (updated != current) step.update(updated)
        return updated
    }
}
