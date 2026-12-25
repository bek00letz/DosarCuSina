@file:Suppress("TooManyFunctions")

package com.ar.dosarcusina.app.capture

import android.content.Context
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.archive.v3.DocumentFraming
import com.ar.dosarcusina.archive.v3.PageFraming
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.catalog.Catalog
import com.ar.dosarcusina.catalog.CatalogComponentResolver
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.core.capture.CaptureComponentResolving
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureField
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.capture.CaptureFiling
import com.ar.dosarcusina.core.capture.CaptureInterpreter
import com.ar.dosarcusina.core.capture.CaptureResult
import com.ar.dosarcusina.core.capture.CaptureSuggestion
import com.ar.dosarcusina.core.capture.CaptureValue
import com.ar.dosarcusina.core.capture.CapturedDocumentRef
import com.ar.dosarcusina.core.capture.LessonBook
import com.ar.dosarcusina.core.documents.DocumentTypeCatalog
import com.ar.dosarcusina.core.readings.LowerReadingAnswer
import com.ar.dosarcusina.core.subscriptions.SubscriptionMatcher
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.BinderView
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.capture.CapturePlace
import com.ar.dosarcusina.store.locks.BinderLocks
import com.ar.dosarcusina.store.locks.RecordLock
import com.ar.dosarcusina.store.view
import com.ar.dosarcusina.store.capture.CaptureDocumentStore
import com.ar.dosarcusina.store.capture.CaptureFilingError
import com.ar.dosarcusina.store.capture.EncodedPage
import com.ar.dosarcusina.store.capture.StoreDocumentRef
import com.ar.dosarcusina.store.capture.StoredDocument
import com.ar.dosarcusina.store.documents.DocumentDraft
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.templates.behavior
import com.ar.dosarcusina.store.templates.byKey
import com.ar.dosarcusina.ui.add.PickedFileStorage
import com.ar.dosarcusina.ui.capture.CaptureFilingOutcome
import com.ar.dosarcusina.ui.capture.CaptureFilingPlanSummary
import com.ar.dosarcusina.ui.capture.CaptureFilingPort
import com.ar.dosarcusina.ui.capture.CapturePortsRegistry
import com.ar.dosarcusina.ui.capture.CaptureProcessingPort
import com.ar.dosarcusina.ui.capture.CaptureReminderPreview
import com.ar.dosarcusina.ui.capture.CaptureReviewState
import com.ar.dosarcusina.ui.capture.PreparedFiling
import com.ar.dosarcusina.ui.capture.StandaloneCaptureFilingPort
import com.ar.dosarcusina.ui.capture.StandaloneCaptureProcessingPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.util.UUID
import kotlin.math.max
import com.ar.dosarcusina.app.capture.CapturePayload as AppCapturePayload
import com.ar.dosarcusina.store.capture.CaptureFilingPlan as StoreCaptureFilingPlan
import com.ar.dosarcusina.store.capture.CaptureReview as StoreCaptureReview
import com.ar.dosarcusina.ui.capture.CaptureDestination as UiCaptureDestination
import com.ar.dosarcusina.ui.capture.CaptureMapping as UiCaptureMapping
import com.ar.dosarcusina.ui.capture.CapturePayload as UiCapturePayload

/**
 * Installs the live Phase 5 on-device OCR, PDF, CameraX and store-backed filing integrations into
 * [CapturePortsRegistry] as the single production implementation behind `:ui`'s capture ports.
 */
object AppCaptureIntegration {
    private val stagingDocuments = CaptureDocumentStore()

    fun install() {
        val processing = OnnxCaptureProcessingPort(stagingDocuments = stagingDocuments)
        CapturePortsRegistry.processingPort = processing
        CapturePortsRegistry.filingPortFactory = { binder ->
            StoreCaptureFilingPort(binder = binder, stagingDocuments = stagingDocuments)
        }
        CapturePortsRegistry.cameraPreviewSlot = CameraXCapturePreviewSlot
    }
}

/**
 * Live [CaptureProcessingPort] backed by PaddleOCR PP-OCRv5 ONNX Runtime ([OnnxPaddleRecognizer]),
 * perspective-quad flattening, PDF coverage routing ([CaptureInputProcessor]), and [CaptureDocumentStore].
 */
class OnnxCaptureProcessingPort internal constructor(
    private val stagingDocuments: CaptureDocumentStore = CaptureDocumentStore(),
    private val resolver: CaptureComponentResolving = CatalogComponentResolver(),
    private val initialRecognizer: CaptureRecognizing? = null,
    private val cacheDirOverride: File? = null,
    private val imageDecoder: (ByteArray) -> CapturePixelBuffer? = { bytes ->
        CaptureInputProcessor.decodeImageBytes(bytes)
    },
    private val imageEncoder: (CapturePixelBuffer) -> ByteArray = { buffer -> encodeBufferAsJpeg(buffer) },
) : CaptureProcessingPort {
    constructor(stagingDocuments: CaptureDocumentStore = CaptureDocumentStore()) :
        this(stagingDocuments, CatalogComponentResolver(), null, null)

    private val recognizerLock = Any()

    @Volatile
    private var cachedRecognizer: CaptureRecognizing? = initialRecognizer

    private val helperPort = StandaloneCaptureProcessingPort(resolver)

    private fun recognizer(context: Context): CaptureRecognizing {
        cachedRecognizer?.let { return it }
        return synchronized(recognizerLock) {
            cachedRecognizer ?: OnnxPaddleRecognizer.fromAssets(context.applicationContext.assets)
                .also { cachedRecognizer = it }
        }
    }

    override suspend fun process(
        context: Context,
        payload: UiCapturePayload,
        ownerId: UUID?,
        lessons: LessonBook,
    ): CaptureResult {
        var staged: CapturedDocumentRef? = null
        try {
            return withContext(Dispatchers.IO) {
                val resolved = resolvePayload(context, payload)
                val appPayload = toAppPayload(resolved)
                val processor = CaptureInputProcessor(
                    recognizer = recognizer(context),
                    componentResolver = resolver,
                    pdfRasterizer = AndroidPdfRasterizer(cacheDirOverride ?: context.cacheDir),
                )
                val output = processor.process(
                    payload = appPayload,
                    options = CaptureProcessOptions(referenceAt = Instant.now(), lessons = lessons),
                )
                val coreRef = stageDocument(resolved, output)
                staged = coreRef
                output.result.copy(document = coreRef, source = output.source)
            }
        } catch (cancelled: CancellationException) {
            // Nobody will hold a reading that was stopped: its staged pages go now.
            staged?.let(::release)
            throw cancelled
        }
    }

    override suspend fun firstPageJpeg(context: Context, payload: UiCapturePayload): ByteArray? =
        helperPort.firstPageJpeg(context, payload)

    override suspend fun previewPages(context: Context, payload: UiCapturePayload): List<ByteArray> =
        helperPort.previewPages(context, payload)

    override fun reinterpret(result: CaptureResult, asKind: CaptureDocumentKind): CaptureResult =
        CaptureInterpreter.reinterpret(result, asKind, resolver)

    override fun appendPages(existing: UiCapturePayload, added: UiCapturePayload): UiCapturePayload? =
        helperPort.appendPages(existing, added)

    override fun release(document: CapturedDocumentRef) {
        StoreDocumentRef.fromCore(document)?.let(stagingDocuments::release)
    }

    private fun resolvePayload(context: Context, payload: UiCapturePayload): UiCapturePayload {
        if (payload !is UiCapturePayload.ContentUri) return payload
        val picked = PickedFileStorage.prepare(context, payload.uri)
        return try {
            val bytes = picked.tempFile.readBytes()
            if (picked.contentType == DocumentDraft.CONTENT_PDF) {
                UiCapturePayload.Pdf(bytes = bytes, displayName = picked.displayName)
            } else {
                UiCapturePayload.Images(
                    listOf(
                        UiCapturePayload.Images.Page(
                            bytes = bytes,
                            displayName = picked.displayName,
                        ),
                    ),
                )
            }
        } finally {
            picked.deleteTemp()
        }
    }

    private fun toAppPayload(payload: UiCapturePayload): AppCapturePayload = when (payload) {
        is UiCapturePayload.Text -> AppCapturePayload.Text(payload.content)
        is UiCapturePayload.Pdf -> AppCapturePayload.Pdf(
            payload.bytes,
            payload.pageLimit ?: CaptureInputProcessor.MAX_PDF_PAGES,
        )
        is UiCapturePayload.Images -> {
            val inputs = payload.pages.mapNotNull { page ->
                imageDecoder(page.bytes)?.let { buffer ->
                    CaptureImageInput(
                        buffer = buffer,
                        sourceBytes = page.bytes,
                        isPerspectiveCorrected = page.isPerspectiveCorrected,
                    )
                }
            }
            require(inputs.isNotEmpty()) { "No decodable image pages in capture payload" }
            AppCapturePayload.Images(inputs)
        }
        is UiCapturePayload.ContentUri -> error("Unresolved ContentUri")
    }

    private fun stageDocument(
        payload: UiCapturePayload,
        output: CaptureProcessOutput,
    ): CapturedDocumentRef? = when (payload) {
        is UiCapturePayload.Text, is UiCapturePayload.ContentUri -> null
        is UiCapturePayload.Pdf -> {
            val thumb = output.pdfThumbnail?.let {
                EncodedPage(imageEncoder(it), "jpg", it.width, it.height)
            }
            val fileName = payload.displayName ?: "document.pdf"
            val pageCount = max(1, output.source.pages.size)
            val ref = stagingDocuments.store(
                pages = emptyList(),
                originalPdf = payload.bytes,
                thumbnail = thumb,
                fileName = fileName,
                contentType = DocumentDraft.CONTENT_PDF,
                extractedText = output.result.recognizedText.takeIf { it.isNotBlank() },
            )
            ref.toCore(fileName, DocumentDraft.CONTENT_PDF, pageCount)
        }
        is UiCapturePayload.Images -> {
            val pages = payload.pages.zip(output.preparedPages).map { (inputPage, prepared) ->
                val encoded = if (inputPage.isPerspectiveCorrected && prepared.quarterTurns == 0) {
                    inputPage.bytes
                } else {
                    imageEncoder(prepared.original)
                }
                EncodedPage(
                    data = encoded,
                    fileExtension = "jpg",
                    pixelWidth = prepared.original.width,
                    pixelHeight = prepared.original.height,
                )
            }
            val pageFramings = output.preparedPages.map(::pageFramingOf)
            val framing = DocumentFraming(pages = pageFramings).takeUnless { it.isPlain }
            val fileName = payload.pages.firstOrNull()?.displayName ?: "document.jpg"
            val ref = stagingDocuments.store(
                pages = pages,
                framing = framing,
                fileName = fileName,
                contentType = DocumentDraft.CONTENT_JPEG,
                extractedText = output.result.recognizedText.takeIf { it.isNotBlank() },
            )
            ref.toCore(fileName, DocumentDraft.CONTENT_JPEG, max(1, pages.size))
        }
    }

    private fun pageFramingOf(page: PreparedCapturePage): PageFraming {
        val w = page.original.width.toDouble()
        val h = page.original.height.toDouble()
        val normalizedCrop = page.detectedQuad?.corners?.map { pt ->
            (pt.x / w).coerceIn(0.0, 1.0) to (pt.y / h).coerceIn(0.0, 1.0)
        }
        return PageFraming(
            crop = normalizedCrop,
            prefersWholePhoto = page.prefersWholePhoto,
            quarterTurns = page.quarterTurns,
        )
    }
}

/**
 * Live [CaptureFilingPort] backed by `:store`'s [com.ar.dosarcusina.store.capture.CaptureFiler],
 * [StoreCaptureFilingPlan], [CaptureDocumentStore], and [com.ar.dosarcusina.store.learning.IssuerLessons].
 */
class StoreCaptureFilingPort(
    private val binder: OpenBinder,
    private val stagingDocuments: CaptureDocumentStore? = null,
    private val resolver: CaptureComponentResolving = CatalogComponentResolver(),
) : CaptureFilingPort {
    private val destinationFallback = StandaloneCaptureFilingPort(binder)

    override fun suggestPlace(
        kind: CaptureDocumentKind,
        suggestions: List<CaptureSuggestion>,
        fields: List<CaptureField>,
        snap: BinderSnapshot,
    ): Pair<UiCaptureDestination, SubscriptionMatcher.HouseCheck?> =
        destinationFallback.suggestPlace(kind, suggestions, fields, snap)

    override fun plan(
        review: CaptureReviewState,
        snap: BinderSnapshot,
        today: CalendarDay,
    ): CaptureFilingPlanSummary {
        val storeReview = toStoreReview(review, snap)
        val storePlan = StoreCaptureFilingPlan.make(
            review = storeReview,
            view = snap,
            catalog = Catalog.builtIn,
            documentTypes = DocumentTypeCatalog.builtIn,
            zone = DosarCalendar.zone(),
            today = today,
        )
        val templates = snap.all(Tables.templates).byKey()
        val destTemplateKey = destinationTemplateKey(storeReview)
        val reminderDay = planReminderDay(storePlan.deadline) ?: storeReview.reminderDay
        val reminderSummary = CaptureReminderPreview.text(
            review = review,
            day = reminderDay,
            template = destTemplateKey?.let { templates[it] },
            today = today,
        )
        val duplicateBill = storePlan.quiet
            .filterIsInstance<StoreCaptureFilingPlan.Quiet.DuplicateBill>()
            .firstOrNull()
        return CaptureFilingPlanSummary(
            templateKey = destTemplateKey,
            day = reminderDay,
            reminderSummary = reminderSummary,
            bonusMalusNote = storePlan.bonusMalus?.toKey,
            filedBillEntryId = duplicateBill?.existingEntry?.id,
            filedBillSummary = duplicateBill?.existingEntry?.title,
            schedulesReminder = storePlan.touchesReminders,
        )
    }

    override fun headsForProtectedPlace(review: CaptureReviewState, snap: BinderSnapshot): Boolean =
        isGone(review, snap) || CapturePlace.isProtected(toStoreReview(review, snap), snap, binder.binderLocks(snap))

    override fun placeCategories(review: CaptureReviewState, snap: BinderSnapshot): Set<String>? =
        if (isGone(review, snap)) null else CapturePlace.categories(toStoreReview(review, snap), snap)

    /** The review names a section that isn't there: the store's review would only keep the paper. */
    private fun isGone(review: CaptureReviewState, snap: BinderSnapshot): Boolean {
        val chosen = review.destination as? UiCaptureDestination.ExistingAsset ?: return false
        return snap.all(Tables.assets).none { it.id == chosen.assetId }
    }

    override suspend fun prepare(
        review: CaptureReviewState,
        payload: UiCapturePayload,
        opensLocked: suspend () -> Boolean,
    ): PreparedFiling {
        // A locked section the filing writes into, or moves a kept copy out of, opens first: nothing
        // is written when the person doesn't open it (iOS `CaptureFiler.openLockedSections`).
        val locks = withContext(Dispatchers.IO) { locksToOpen(review, binder.unit.view()) }
        if (locks.isNotEmpty() && !opensLocked()) throw CaptureFilingError.Locked()
        return PreparedFiling(review, payload, locks)
    }

    /** The locks filing [review] goes through, read from the binder as it is in [view]. */
    private fun locksToOpen(review: CaptureReviewState, view: BinderView): Set<RecordLock> {
        val naming = view.all(Tables.assets).map { it.templateKey }
        val locks = BinderLocks.of(view.all(Tables.templates), naming, binder.locks)
        return binder.captureFiler.locksToOpen(toStoreReview(review, view), view, locks)
    }

    override fun file(
        context: Context,
        prepared: PreparedFiling,
        lowerReading: LowerReadingAnswer?,
    ): CaptureFilingOutcome {
        val review = prepared.review
        val payload = prepared.payload
        val view = binder.unit.view()
        // Worked out again as it saves: a lock that came on since the person opened the others refuses it.
        if (!prepared.opened.containsAll(locksToOpen(review, view))) throw CaptureFilingError.Locked()
        val staged = review.result.document?.let(StoreDocumentRef::fromCore) as? StoreDocumentRef.Pending
        val (coreRef, binderCopy) = if (review.keepsPhoto) {
            transferToBinderStore(context, review, payload, view)
        } else {
            null to null
        }
        val outcome = try {
            binder.captureFiler.fileReview(
                review = toStoreReview(review, view, documentRef = coreRef),
                lowerReading = lowerReading,
            )
        } catch (@Suppress("TooGenericExceptionCaught") failure: Throwable) {
            // Nothing was kept: the copy made for the binder goes; the staged pages stay with the
            // review, which can save again (after a question) or lets go of them when it closes.
            binderCopy?.let(binder.captureDocuments::release)
            throw failure
        }
        // Kept, or saved without its photo: the staged pages are no longer needed.
        staged?.let { stagingDocuments?.release(it) }
        return CaptureFilingOutcome(
            assetId = outcome.asset?.id,
            assetName = outcome.asset?.name,
            receipt = outcome.receipt,
        )
    }

    private fun transferToBinderStore(
        context: Context,
        review: CaptureReviewState,
        payload: UiCapturePayload,
        view: BinderView,
    ): Pair<CapturedDocumentRef?, StoreDocumentRef.Pending?> {
        // Returns the document the filer is handed, and the copy this save put in the binder's store
        // (none when the document was already there), which goes again if the filing fails.
        val docRef = review.result.document
        val parsed = docRef?.let(StoreDocumentRef::fromCore)
        val inBinderOrKept = parsed is StoreDocumentRef.Kept ||
            (parsed is StoreDocumentRef.Pending && binder.captureDocuments.processed(parsed) != null)
        return when {
            inBinderOrKept -> docRef to null
            parsed is StoreDocumentRef.Pending -> {
                val staged = stagingDocuments?.processed(parsed)?.stored
                if (staged != null) {
                    val binderRef = storeIntoBinder(staged, review.result.recognizedText, view)
                    val core = binderRef.toCore(
                        staged.originalFile.fileName,
                        staged.originalFile.contentType,
                        max(1, staged.pages.size),
                    )
                    core to (binderRef as? StoreDocumentRef.Pending)
                } else {
                    storeFallbackPayload(context, review, payload, view)
                }
            }
            else -> storeFallbackPayload(context, review, payload, view)
        }
    }

    private fun storeIntoBinder(
        staged: StoredDocument,
        recognizedText: String,
        view: BinderView,
    ): StoreDocumentRef {
        val text = recognizedText.takeIf { it.isNotBlank() } ?: staged.extractedText
        return binder.captureDocuments.store(
            pages = staged.pages,
            originalPdf = staged.originalPdf,
            thumbnail = staged.thumbnail,
            fileName = staged.originalFile.fileName,
            contentType = staged.originalFile.contentType,
            framing = staged.framing,
            extractedText = text,
            existingInBinder = { sha -> existingAttachmentId(view, sha) },
        )
    }

    private fun storeFallbackPayload(
        context: Context,
        review: CaptureReviewState,
        payload: UiCapturePayload,
        view: BinderView,
    ): Pair<CapturedDocumentRef?, StoreDocumentRef.Pending?> {
        val resolved = resolveFallbackPayload(context, payload)
        val extracted = review.result.recognizedText.takeIf { it.isNotBlank() }
        return when (resolved) {
            is UiCapturePayload.Pdf -> {
                val name = resolved.displayName ?: "document.pdf"
                val ref = binder.captureDocuments.store(
                    pages = emptyList(),
                    originalPdf = resolved.bytes,
                    fileName = name,
                    contentType = DocumentDraft.CONTENT_PDF,
                    extractedText = extracted,
                    existingInBinder = { sha -> existingAttachmentId(view, sha) },
                )
                ref.toCore(name, DocumentDraft.CONTENT_PDF, 1) to (ref as? StoreDocumentRef.Pending)
            }
            is UiCapturePayload.Images -> {
                val encoded = resolved.pages.map { EncodedPage(it.bytes, "jpg") }
                if (encoded.isEmpty()) return null to null
                val name = resolved.pages.firstOrNull()?.displayName ?: "document.jpg"
                val ref = binder.captureDocuments.store(
                    pages = encoded,
                    fileName = name,
                    contentType = DocumentDraft.CONTENT_JPEG,
                    extractedText = extracted,
                    existingInBinder = { sha -> existingAttachmentId(view, sha) },
                )
                ref.toCore(name, DocumentDraft.CONTENT_JPEG, encoded.size) to (ref as? StoreDocumentRef.Pending)
            }
            is UiCapturePayload.Text, is UiCapturePayload.ContentUri -> null to null
        }
    }

    private fun resolveFallbackPayload(context: Context, payload: UiCapturePayload): UiCapturePayload {
        if (payload !is UiCapturePayload.ContentUri) return payload
        val picked = PickedFileStorage.prepare(context, payload.uri)
        return try {
            val bytes = picked.tempFile.readBytes()
            if (picked.contentType == DocumentDraft.CONTENT_PDF) {
                UiCapturePayload.Pdf(bytes = bytes, displayName = picked.displayName)
            } else {
                UiCapturePayload.Images(listOf(UiCapturePayload.Images.Page(bytes, displayName = picked.displayName)))
            }
        } finally {
            picked.deleteTemp()
        }
    }

    private fun existingAttachmentId(view: BinderView, sha256: String): UUID? =
        view.all(Tables.attachments).firstOrNull { !it.isArchived && it.sha256 == sha256 }?.id

    internal fun toStoreReview(
        uiReview: CaptureReviewState,
        view: BinderView,
        documentRef: CapturedDocumentRef? = uiReview.result.document,
    ): StoreCaptureReview {
        val base = StoreCaptureReview.build(uiReview.result.copy(document = documentRef), view)
        val review = if (uiReview.kind != base.kind) {
            base.chooseKind(uiReview.kind, view, resolver)
        } else {
            base
        }
        review.title = uiReview.title
        review.rememberBillDeadline = uiReview.remindsToPay
        review.keepsPhoto = uiReview.keepsPhoto
        review.isAnotherBill = uiReview.isAnotherBill

        syncFieldsAndProvider(review, uiReview)
        applyDestination(review, uiReview, view)
        return review
    }

    private fun syncFieldsAndProvider(review: StoreCaptureReview, uiReview: CaptureReviewState) {
        review.fields.clear()
        uiReview.fields
            .filter { it.value != null && it.key != CaptureFieldKeys.LINE_ITEMS }
            .mapTo(review.fields) { f ->
                StoreCaptureReview.Field(
                    key = f.key,
                    value = requireNotNull(f.value),
                    confidence = f.confidence,
                    tier = f.tier,
                    isAddedByPerson = f.isEdited,
                )
            }
        review.lineItems.clear()
        review.lineItems.addAll(uiReview.lineItems)
        if (uiReview.turnsOnDirectDebit && review.fieldValue(CaptureFieldKeys.DIRECT_DEBIT) == null) {
            review.setField(CaptureFieldKeys.DIRECT_DEBIT, CaptureValue.Text("da"))
        }
        val values = review.fieldValues
        val providerName = values[CaptureFieldKeys.PROVIDER]?.text?.trim()?.takeIf { it.isNotEmpty() }
            ?: values[CaptureFieldKeys.RETAILER]?.text?.trim()?.takeIf { it.isNotEmpty() }
        review.provider = providerName?.let { name ->
            StoreCaptureReview.ProviderInfo(
                name = name,
                taxID = values[CaptureFieldKeys.PROVIDER_TAX_ID]?.text?.trim()?.takeIf { it.isNotEmpty() },
                phone = values[CaptureFieldKeys.PROVIDER_PHONE]?.text?.trim()?.takeIf { it.isNotEmpty() },
                trade = review.kind.profile.trade,
            )
        }
    }

    private fun applyDestination(
        review: StoreCaptureReview,
        uiReview: CaptureReviewState,
        view: BinderView,
    ) {
        val templates = view.all(Tables.templates).byKey()
        val assets = view.all(Tables.assets)
        val fallbackName = uiReview.newAssetName.trim().ifEmpty { uiReview.title.trim() }
        when (val dest = uiReview.destination) {
            UiCaptureDestination.None -> {
                review.destination = StoreCaptureReview.Destination.AttachOnly
                review.selectedHolder = null
                review.newHolderName = null
            }
            is UiCaptureDestination.ExistingAsset ->
                applyExistingAssetDestination(review, uiReview, assets.firstOrNull { it.id == dest.assetId }, templates)
            is UiCaptureDestination.NewAsset ->
                applyNewAssetDestination(review, uiReview, dest.templateKey, fallbackName, templates)
        }
    }

    private fun applyExistingAssetDestination(
        review: StoreCaptureReview,
        uiReview: CaptureReviewState,
        asset: Asset?,
        templates: Map<String, com.ar.dosarcusina.store.schema.CategoryTemplate>,
    ) {
        if (asset == null) {
            review.destination = StoreCaptureReview.Destination.AttachOnly
            return
        }
        val role = templates[asset.templateKey]?.behavior?.role
        when {
            uiReview.kind.isPersonalDocument && role == Role.HOLDER -> {
                review.selectedHolder = asset
                review.newHolderName = null
                val docTitle = uiReview.title.trim().ifEmpty { uiReview.newAssetName.trim() }
                review.destination = StoreCaptureReview.Destination.NewSection(BuiltInTemplates.Key.DOCUMENTS, docTitle)
            }
            uiReview.kind.profile.filing == CaptureFiling.SUBSCRIPTION && role == Role.HOME -> {
                val subName = uiReview.newAssetName.trim().ifEmpty { uiReview.title.trim() }
                review.destination = StoreCaptureReview.Destination.UnderHome(
                    home = asset,
                    templateKey = BuiltInTemplates.Key.SUBSCRIPTION,
                    name = subName,
                )
            }
            else -> {
                review.destination = StoreCaptureReview.Destination.Section(asset)
            }
        }
    }

    private fun applyNewAssetDestination(
        review: StoreCaptureReview,
        uiReview: CaptureReviewState,
        templateKey: String,
        fallbackName: String,
        templates: Map<String, com.ar.dosarcusina.store.schema.CategoryTemplate>,
    ) {
        val role = templates[templateKey]?.behavior?.role
        if (uiReview.kind.isPersonalDocument && role == Role.HOLDER) {
            val holder = uiReview.newAssetName.trim().ifEmpty {
                UiCaptureMapping.holderName(uiReview.valuesByKey) ?: fallbackName
            }
            val docTitle = uiReview.title.trim().ifEmpty { holder }
            review.selectedHolder = null
            review.newHolderName = holder
            review.destination = StoreCaptureReview.Destination.NewSection(BuiltInTemplates.Key.DOCUMENTS, docTitle)
        } else {
            review.destination = StoreCaptureReview.Destination.NewSection(templateKey, fallbackName)
        }
    }

    private fun destinationTemplateKey(review: StoreCaptureReview): String? = when (val dest = review.destination) {
        is StoreCaptureReview.Destination.Section -> dest.asset.templateKey
        is StoreCaptureReview.Destination.NewSection -> dest.templateKey
        is StoreCaptureReview.Destination.UnderHome -> dest.templateKey
        StoreCaptureReview.Destination.AttachOnly -> null
    }

    private fun planReminderDay(deadline: StoreCaptureFilingPlan.Deadline?): CalendarDay? = when (deadline) {
        is StoreCaptureFilingPlan.Deadline.Create -> deadline.due
        is StoreCaptureFilingPlan.Deadline.Renew -> deadline.newDue
        is StoreCaptureFilingPlan.Deadline.ReplaceDocument -> deadline.newDue
        null -> null
    }
}
