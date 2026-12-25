@file:Suppress("MatchingDeclarationName") // CapturePayload and all three Wave B1/B2/B3 integration ports live together.

package com.ar.dosarcusina.ui.capture

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.createBitmap
import com.ar.dosarcusina.app.ai.AIClient
import com.ar.dosarcusina.app.ai.CloudCaptureExtractor
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.media.PictureDecoding
import com.ar.dosarcusina.app.phone.PageCopies
import com.ar.dosarcusina.archive.v3.FieldDefinition
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.Behavior
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.core.capture.CaptureAnalyzer
import com.ar.dosarcusina.core.capture.CaptureBarcode
import com.ar.dosarcusina.core.capture.CaptureCatalog
import com.ar.dosarcusina.core.capture.CaptureComponentResolving
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureField
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.capture.CaptureFiling
import com.ar.dosarcusina.core.capture.CaptureInterpreter
import com.ar.dosarcusina.core.capture.CaptureReadingSource
import com.ar.dosarcusina.core.capture.CaptureResult
import com.ar.dosarcusina.core.capture.CaptureRouter
import com.ar.dosarcusina.core.capture.CaptureSuggestion
import com.ar.dosarcusina.core.capture.CaptureValue
import com.ar.dosarcusina.core.capture.CapturedDocumentRef
import com.ar.dosarcusina.core.capture.LessonBook
import com.ar.dosarcusina.core.readings.LowerReadingAnswer
import com.ar.dosarcusina.core.subscriptions.SubscriptionCode
import com.ar.dosarcusina.core.subscriptions.SubscriptionMatcher
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.RomanianText
import com.ar.dosarcusina.core.values.StoredDay
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.UndoReceipt
import com.ar.dosarcusina.store.capture.CaptureFilingError
import com.ar.dosarcusina.store.locks.RecordLock
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.schema.keptBlueprints
import com.ar.dosarcusina.store.schema.keptSections
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.sections.MemberNames
import com.ar.dosarcusina.store.templates.behavior
import com.ar.dosarcusina.store.templates.byKey
import com.ar.dosarcusina.ui.add.PickedDocument
import com.ar.dosarcusina.ui.add.PickedFileStorage
import com.ar.dosarcusina.ui.ds.DSEmptyState
import com.ar.dosarcusina.ui.ds.DSSecondaryButton
import com.ar.dosarcusina.ui.ds.DSSheetTopBar
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.OtherAppTask
import com.ar.dosarcusina.ui.ds.rememberOtherAppLauncher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.UUID

/** Picked input handed to capture before OCR/interpretation runs. */
sealed interface CapturePayload {
    data class Images(val pages: List<Page>) : CapturePayload {
        data class Page(
            val bytes: ByteArray,
            val isPerspectiveCorrected: Boolean = false,
            val displayName: String? = null,
            val mimeType: String = "image/jpeg",
        ) {
            override fun equals(other: Any?): Boolean =
                other is Page &&
                    bytes.contentEquals(other.bytes) &&
                    isPerspectiveCorrected == other.isPerspectiveCorrected &&
                    displayName == other.displayName &&
                    mimeType == other.mimeType

            override fun hashCode(): Int {
                var result = bytes.contentHashCode()
                result = 31 * result + isPerspectiveCorrected.hashCode()
                result = 31 * result + (displayName?.hashCode() ?: 0)
                result = 31 * result + mimeType.hashCode()
                return result
            }
        }
    }

    /** A PDF; [pageLimit] reads only its first pages (null: as many as capture reads). */
    data class Pdf(
        val bytes: ByteArray,
        val displayName: String? = null,
        val pageLimit: Int? = null,
    ) : CapturePayload {
        override fun equals(other: Any?): Boolean =
            other is Pdf && bytes.contentEquals(other.bytes) && displayName == other.displayName &&
                pageLimit == other.pageLimit

        override fun hashCode(): Int =
            (31 * bytes.contentHashCode() + (displayName?.hashCode() ?: 0)) * 31 + (pageLimit ?: 0)
    }

    data class Text(val content: String, val displayName: String? = null) : CapturePayload

    /** Already-picked URI resolved via Android content resolver when starting from gallery/files. */
    data class ContentUri(val uri: Uri, val isImage: Boolean = false) : CapturePayload
}

/**
 * Port implemented by Wave 5-B2 (`CaptureInputProcessor` + PaddleOCR/ONNX) and defaulted
 * cleanly here so Wave B3 compiles, renders, and runs unit tests standalone.
 */
interface CaptureProcessingPort {
    suspend fun process(
        context: Context,
        payload: CapturePayload,
        ownerId: UUID? = null,
        lessons: LessonBook = LessonBook.EMPTY,
    ): CaptureResult

    suspend fun firstPageJpeg(context: Context, payload: CapturePayload): ByteArray?

    suspend fun previewPages(context: Context, payload: CapturePayload): List<ByteArray>

    fun reinterpret(result: CaptureResult, asKind: CaptureDocumentKind): CaptureResult

    fun appendPages(existing: CapturePayload, added: CapturePayload): CapturePayload?

    /**
     * Lets go of the pages a reading of this port staged for [document] (iOS `CaptureSession` releasing
     * its holdings): when the review closes, or a newer reading replaces the one that staged them.
     */
    fun release(document: CapturedDocumentRef) = Unit
}

/** Destination chosen on the capture review screen. */
sealed interface CaptureDestination {
    data object None : CaptureDestination
    data class ExistingAsset(val assetId: UUID) : CaptureDestination
    data class NewAsset(val templateKey: String) : CaptureDestination
}

/** Filing plan summary surfaced on [CaptureReviewView] before saving. */
data class CaptureFilingPlanSummary(
    val templateKey: String? = null,
    val day: CalendarDay? = null,
    val reminderSummary: String? = null,
    val bonusMalusNote: String? = null,
    val meterNote: String? = null,
    val filedBillEntryId: UUID? = null,
    val filedBillSummary: String? = null,
    val duplicateAttachmentId: UUID? = null,
    val schedulesReminder: Boolean = false,
)

/** Result of persisting a reviewed capture via [CaptureFilingPort]. */
data class CaptureFilingOutcome(
    val assetId: UUID?,
    val assetName: String?,
    val receipt: UndoReceipt?,
)

/**
 * Port implemented by Wave 5-B1 (`CaptureFiler` + `CaptureDocumentStore` + `CaptureReview`)
 * and defaulted here so Wave B3 compiles and runs standalone.
 */
interface CaptureFilingPort {
    fun suggestPlace(
        kind: CaptureDocumentKind,
        suggestions: List<CaptureSuggestion>,
        fields: List<CaptureField>,
        snap: BinderSnapshot,
    ): Pair<CaptureDestination, SubscriptionMatcher.HouseCheck?>

    fun plan(
        review: CaptureReviewState,
        snap: BinderSnapshot,
        today: CalendarDay,
    ): CaptureFilingPlanSummary

    /**
     * The first part of saving [review], while its screen is there: the locks the filing goes through
     * now, and the person asked to open them ([opensLocked], the unlock session) when there are any.
     * Throws [com.ar.dosarcusina.store.capture.CaptureFilingError.Locked] when they aren't opened;
     * nothing is written either way.
     */
    suspend fun prepare(
        review: CaptureReviewState,
        payload: CapturePayload,
        opensLocked: suspend () -> Boolean = { false },
    ): PreparedFiling

    /**
     * Files what [prepare] made ready, at once and off the main thread (a form's save): its pages kept,
     * its values written, in one undoable step. The locks are worked out again from the binder as it
     * is now; one not opened as it was prepared (a category locked meanwhile, a policy that now reaches
     * another person) refuses it with [com.ar.dosarcusina.store.capture.CaptureFilingError.Locked].
     * What the step asks (an example, a lower counter) it throws before writing anything, to be saved
     * again with the answer ([lowerReading]).
     */
    fun file(
        context: Context,
        prepared: PreparedFiling,
        lowerReading: LowerReadingAnswer? = null,
    ): CaptureFilingOutcome

    /**
     * Whether saving [review] puts its paper behind a lock, or takes it from there, read from the binder
     * as it is in [snap]: asked just before a page goes to the AI provider by itself. The place is the
     * one the review proposes, with the category the paper is filed in there; a section that can't be
     * found counts as locked.
     */
    fun headsForProtectedPlace(review: CaptureReviewState, snap: BinderSnapshot): Boolean

    /**
     * The categories whose lock covers the paper once [review] is saved where it stands
     * ([com.ar.dosarcusina.store.capture.CapturePlace.categories]), for a paper that waits in De verificat
     * until then; none when its place can't be told, which counts as locked.
     */
    fun placeCategories(review: CaptureReviewState, snap: BinderSnapshot): Set<String>?
}

/** A review made ready to file ([CaptureFilingPort.prepare]): the locks it goes through, opened then. */
data class PreparedFiling(
    val review: CaptureReviewState,
    val payload: CapturePayload,
    val opened: Set<RecordLock>,
)

/**
 * Slot for Wave 5-B2's CameraX document scanner preview (`CaptureCameraPreviewSlot`).
 * Default implementation falls back gracefully to system camera capture or informs the user
 * when the device has no camera hardware.
 */
fun interface CaptureCameraPreviewSlot {
    @Composable
    fun Content(
        onPagesCaptured: (List<ByteArray>) -> Unit,
        onCancel: () -> Unit,
        onError: (String) -> Unit,
    )
}

/** Integration registry allowing Wave 5-B1 and 5-B2 to plug in without editing Wave B3 UI files. */
object CapturePortsRegistry {
    @Volatile
    var processingPort: CaptureProcessingPort = StandaloneCaptureProcessingPort()

    /** How a review reaches the person's AI provider: the network, or a test's answers without it. */
    @Volatile
    var aiClient: AIClient = AIClient()

    @Volatile
    var filingPortFactory: (OpenBinder) -> CaptureFilingPort = { binder -> StandaloneCaptureFilingPort(binder) }

    @Volatile
    var cameraPreviewSlot: CaptureCameraPreviewSlot = SystemCaptureCameraPreviewSlot

    fun isCameraAvailable(context: Context): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
}

/** Standalone [CaptureProcessingPort] backed by `:core`'s [CaptureInterpreter] and Android PDF/Bitmap decoding. */
class StandaloneCaptureProcessingPort(
    private val resolver: CaptureComponentResolving = CaptureComponentResolving.NONE,
) : CaptureProcessingPort {
    override suspend fun process(
        context: Context,
        payload: CapturePayload,
        ownerId: UUID?,
        lessons: LessonBook,
    ): CaptureResult = withContext(Dispatchers.IO) {
        val resolved = resolvePayload(context, payload)
        val text = when (resolved) {
            is CapturePayload.Text -> resolved.content
            is CapturePayload.Pdf -> ""
            is CapturePayload.Images -> ""
            is CapturePayload.ContentUri -> ""
        }
        val pageCount = when (resolved) {
            is CapturePayload.Images -> resolved.pages.size
            is CapturePayload.Pdf -> renderPdfPages(context, resolved.bytes, maxPages = 1).size.coerceAtLeast(1)
            is CapturePayload.Text -> 1
            is CapturePayload.ContentUri -> 1
        }
        val contentKind = when (resolved) {
            is CapturePayload.Pdf -> "com.adobe.pdf"
            is CapturePayload.Text -> "public.plain-text"
            else -> "public.jpeg"
        }
        val fileName = when (resolved) {
            is CapturePayload.Pdf -> resolved.displayName ?: "document.pdf"
            is CapturePayload.Text -> resolved.displayName ?: "document.txt"
            is CapturePayload.Images -> resolved.pages.firstOrNull()?.displayName ?: "document.jpg"
            is CapturePayload.ContentUri -> "document"
        }
        val source = CaptureReadingSource(
            text = text,
            pages = emptyList(),
            barcodes = emptyList<CaptureBarcode>(),
            referenceAt = Instant.now(),
            modelFields = emptyList(),
            aiFields = null,
            isSinglePhoto = pageCount == 1 && resolved is CapturePayload.Images,
            lessons = lessons,
        )
        CaptureInterpreter.interpret(
            source = source,
            document = CapturedDocumentRef(
                storageKey = UUID.randomUUID().toString(),
                fileName = fileName,
                contentKind = contentKind,
                pageCount = pageCount,
            ),
            componentResolver = resolver,
        )
    }

    override suspend fun firstPageJpeg(context: Context, payload: CapturePayload): ByteArray? =
        withContext(Dispatchers.IO) {
            val resolved = resolvePayload(context, payload)
            val rawBytes = when (resolved) {
                is CapturePayload.Images -> resolved.pages.firstOrNull()?.bytes
                is CapturePayload.Pdf -> renderPdfPages(context, resolved.bytes, maxPages = 1).firstOrNull()
                is CapturePayload.Text, is CapturePayload.ContentUri -> null
            } ?: return@withContext null
            // Upright, at the size sent and never decoded whole (PictureDecoding).
            PictureDecoding.jpeg(rawBytes, CloudCaptureExtractor.SENT_LONG_EDGE, JPEG_QUALITY)
        }

    override suspend fun previewPages(context: Context, payload: CapturePayload): List<ByteArray> =
        withContext(Dispatchers.IO) {
            when (val resolved = resolvePayload(context, payload)) {
                is CapturePayload.Images -> resolved.pages.map { it.bytes }
                is CapturePayload.Pdf -> renderPdfPages(context, resolved.bytes, maxPages = PREVIEW_PDF_LIMIT)
                is CapturePayload.Text, is CapturePayload.ContentUri -> emptyList()
            }
        }

    override fun reinterpret(result: CaptureResult, asKind: CaptureDocumentKind): CaptureResult =
        CaptureInterpreter.reinterpret(result, asKind, resolver)

    override fun appendPages(existing: CapturePayload, added: CapturePayload): CapturePayload? {
        if (existing is CapturePayload.Images && added is CapturePayload.Images) {
            return CapturePayload.Images(existing.pages + added.pages)
        }
        return null
    }

    private fun resolvePayload(context: Context, payload: CapturePayload): CapturePayload {
        if (payload !is CapturePayload.ContentUri) return payload
        val picked = PickedFileStorage.prepare(context, payload.uri)
        return try {
            val bytes = picked.tempFile.readBytes()
            if (picked.contentType == "com.adobe.pdf") {
                CapturePayload.Pdf(bytes, picked.displayName)
            } else {
                CapturePayload.Images(
                    listOf(CapturePayload.Images.Page(bytes = bytes, displayName = picked.displayName)),
                )
            }
        } finally {
            picked.deleteTemp()
        }
    }

    private fun renderPdfPages(context: Context, pdfBytes: ByteArray, maxPages: Int): List<ByteArray> {
        if (pdfBytes.isEmpty()) return emptyList()
        val temp = PageCopies.create(context.cacheDir, PageCopies.Kind.CAPTURED_PDF, ".pdf")
        return try {
            temp.writeBytes(pdfBytes)
            ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val count = minOf(renderer.pageCount, maxPages)
                    (0 until count).mapNotNull { idx ->
                        renderer.openPage(idx).use { page ->
                            val bitmap = createBitmap(page.width * 2, page.height * 2)
                            bitmap.eraseColor(android.graphics.Color.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            ByteArrayOutputStream().use { out ->
                                bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                                bitmap.recycle()
                                out.toByteArray()
                            }
                        }
                    }
                }
            }
        } catch (_: Throwable) {
            emptyList()
        } finally {
            temp.delete()
        }
    }

    private companion object {
        const val PREVIEW_PDF_LIMIT = 8
        const val JPEG_QUALITY = 85
    }
}

/** Standalone [CaptureFilingPort] that routes and files attachments cleanly through [OpenBinder.unit]. */
@Suppress("TooManyFunctions") // One answer for each question the port asks.
class StandaloneCaptureFilingPort(private val binder: OpenBinder) : CaptureFilingPort {
    /** Without the binder's filing rules, every place counts as protected: a page goes only when the person says. */
    override fun headsForProtectedPlace(review: CaptureReviewState, snap: BinderSnapshot): Boolean = true

    /** Nor can it tell where a paper is headed. */
    override fun placeCategories(review: CaptureReviewState, snap: BinderSnapshot): Set<String>? = null

    override fun suggestPlace(
        kind: CaptureDocumentKind,
        suggestions: List<CaptureSuggestion>,
        fields: List<CaptureField>,
        snap: BinderSnapshot,
    ): Pair<CaptureDestination, SubscriptionMatcher.HouseCheck?> {
        val assets = snap.all(Tables.assets).filter { !it.isExample }
        val behaviors = snap.all(Tables.templates).byKey().mapValues { it.value.behavior }
        return if (kind.profile.filing == CaptureFiling.SUBSCRIPTION) {
            suggestSubscriptionPlace(kind, fields, assets, behaviors)
        } else {
            suggestAssetOrMemberPlace(kind, suggestions, fields, assets, behaviors) to null
        }
    }

    private fun suggestSubscriptionPlace(
        kind: CaptureDocumentKind,
        fields: List<CaptureField>,
        assets: List<Asset>,
        behaviors: Map<String, Behavior>,
    ): Pair<CaptureDestination, SubscriptionMatcher.HouseCheck?> {
        val values = fields.associate { it.key to it.value }
        val assetsByPk = assets.associateBy { it.pk }
        val reading = SubscriptionMatcher.Reading(
            provider = values[CaptureFieldKeys.PROVIDER]?.text,
            service = values[CaptureFieldKeys.SERVICE_KIND]?.text,
            codes = SubscriptionCode.all
                .associateWith { values[it.captureKey]?.text }
                .filterValues { it != null }
                .mapValues { it.value.orEmpty() },
            isBill = kind.profile.isBill,
            supplyAddress = values[CaptureFieldKeys.SUPPLY_ADDRESS]?.text,
        )
        val subs = assets.filter { behaviors[it.templateKey]?.role == Role.SUBSCRIPTION }
            .map { asset ->
                val texts = asset.keptValues.value.texts
                SubscriptionMatcher.Subscription(
                    id = asset.id,
                    parentId = asset.parent?.let { pk -> assetsByPk[pk]?.id },
                    provider = texts["subscription.provider"],
                    service = texts["subscription.service"],
                    codes = SubscriptionCode.kept { key -> texts[key] },
                )
            }
        val homes = assets.filter { behaviors[it.templateKey]?.role == Role.HOME }
            .map { asset ->
                val texts = asset.keptValues.value.texts
                SubscriptionMatcher.Home(id = asset.id, address = texts["home.address"], fields = texts)
            }
        val placement = SubscriptionMatcher.place(reading, subs, homes)
        return when (val d = placement.decision) {
            is SubscriptionMatcher.Decision.Existing -> CaptureDestination.ExistingAsset(d.id) to placement.check
            is SubscriptionMatcher.Decision.NewUnder -> CaptureDestination.ExistingAsset(d.home) to placement.check
            SubscriptionMatcher.Decision.NewStandalone -> {
                val subKey = behaviors.entries.firstOrNull { it.value.role == Role.SUBSCRIPTION }?.key
                (subKey?.let { CaptureDestination.NewAsset(it) } ?: CaptureDestination.None) to null
            }
            SubscriptionMatcher.Decision.Undecided -> CaptureDestination.None to null
        }
    }

    private fun suggestAssetOrMemberPlace(
        kind: CaptureDocumentKind,
        suggestions: List<CaptureSuggestion>,
        fields: List<CaptureField>,
        assets: List<Asset>,
        behaviors: Map<String, Behavior>,
    ): CaptureDestination {
        val hints = suggestions.flatMap { it.assetHints }
        val candidates = assets.filter {
            (behaviors[it.templateKey]?.role == Role.PERSONAL_DOCUMENT) == kind.isPersonalDocument
        }
        val matchedAsset = hints.firstNotNullOfOrNull { hint ->
            val wanted = RomanianText.compact(hint.value)
            if (wanted.isEmpty()) {
                null
            } else {
                candidates.firstOrNull { asset ->
                    asset.keptValues.value.texts.values.any { RomanianText.compact(it) == wanted }
                }
            }
        }
        val values = fields.associate { it.key to it.value }
        val memberMatch = if (matchedAsset == null && kind.isPersonalDocument) {
            matchPersonalMember(values, candidates, behaviors)
        } else {
            null
        }
        return matchedAsset?.let { CaptureDestination.ExistingAsset(it.id) }
            ?: memberMatch
            ?: fallbackTemplateDestination(kind, suggestions, candidates)
    }

    private fun matchPersonalMember(
        values: Map<String, CaptureValue>,
        candidates: List<Asset>,
        behaviors: Map<String, Behavior>,
    ): CaptureDestination? {
        val holder = CaptureMapping.holderName(values) ?: return null
        val holderKey = behaviors.entries.firstOrNull { it.value.role == Role.HOLDER }?.key ?: return null
        val members = candidates.filter { behaviors[it.templateKey]?.role == Role.HOLDER }.map { it.id to it.name }
        val matched = MemberNames.matching(
            holderSurname = values[CaptureFieldKeys.SURNAME]?.text,
            holderName = holder,
            among = members,
        )
        return matched?.let { CaptureDestination.ExistingAsset(it) } ?: CaptureDestination.NewAsset(holderKey)
    }

    private fun fallbackTemplateDestination(
        kind: CaptureDocumentKind,
        suggestions: List<CaptureSuggestion>,
        candidates: List<Asset>,
    ): CaptureDestination {
        val templateKey = CaptureSuggestion.templateKeys(suggestions).firstOrNull() ?: kind.profile.templateKey
            ?: return CaptureDestination.None
        val createsNew = suggestions.any { it.destination is CaptureSuggestion.Destination.NewAsset }
        val sameKind = candidates.filter { it.templateKey == templateKey }
        return when {
            !createsNew && sameKind.size == 1 -> CaptureDestination.ExistingAsset(sameKind.first().id)
            createsNew || sameKind.isEmpty() -> CaptureDestination.NewAsset(templateKey)
            else -> CaptureDestination.None
        }
    }

    override fun plan(
        review: CaptureReviewState,
        snap: BinderSnapshot,
        today: CalendarDay,
    ): CaptureFilingPlanSummary {
        val templates = snap.all(Tables.templates).byKey()
        val assets = snap.all(Tables.assets)
        val destTemplateKey = when (val dest = review.destination) {
            CaptureDestination.None -> null
            is CaptureDestination.ExistingAsset -> assets.firstOrNull { it.id == dest.assetId }?.templateKey
            is CaptureDestination.NewAsset -> dest.templateKey
        }
        val day = review.reminderDay
        val reminderSummary = CaptureReminderPreview.text(
            review = review,
            day = day,
            template = destTemplateKey?.let { templates[it] },
            today = today,
        )
        return CaptureFilingPlanSummary(
            templateKey = destTemplateKey,
            day = day,
            reminderSummary = reminderSummary,
            schedulesReminder = day != null && review.destination != CaptureDestination.None,
        )
    }

    override suspend fun prepare(
        review: CaptureReviewState,
        payload: CapturePayload,
        opensLocked: suspend () -> Boolean,
    ): PreparedFiling {
        // A locked section that exists is opened before anything is written into it.
        val locks = withContext(Dispatchers.IO) {
            val snap = binder.snapshot.value
            sectionLocks(review.destination, snap, binder.binderLocks(snap))
        }
        if (locks.isNotEmpty() && !opensLocked()) throw CaptureFilingError.Locked()
        return PreparedFiling(review, payload, locks)
    }

    override fun file(
        context: Context,
        prepared: PreparedFiling,
        lowerReading: LowerReadingAnswer?,
    ): CaptureFilingOutcome {
        val review = prepared.review
        val payload = prepared.payload
        val now = Instant.now()
        val snap = binder.snapshot.value
        val templates = snap.all(Tables.templates).byKey()
        val locked = sectionLocks(review.destination, snap, binder.binderLocks(snap))
        if (!prepared.opened.containsAll(locked)) throw CaptureFilingError.Locked()
        val picked = preparePickedDocument(context, review, payload)
        var targetAsset: Asset? = null
        return try {
            val undoable = binder.unit.performUndoable(now) { step ->
                val resolvedAsset = resolveOrCreateAsset(step, snap, templates, review, now)
                targetAsset = resolvedAsset
                if (picked != null && review.keepsPhoto) {
                    val inserted = PickedFileStorage.insertInStep(
                        step = step,
                        picked = picked,
                        now = now,
                        assetPk = resolvedAsset?.pk,
                        kindRaw = review.kind.raw,
                    )
                    step.update(
                        inserted.copy(
                            title = review.title.trim().ifEmpty { inserted.title },
                            extractedText = review.result.recognizedText.takeIf { it.isNotBlank() },
                            documentDayISO = review.documentDay?.let { StoredDay.text(it) },
                            validUntilISO = review.validUntil?.let { StoredDay.text(it) },
                        ),
                    )
                }
            }
            CaptureFilingOutcome(
                assetId = targetAsset?.id,
                assetName = targetAsset?.name,
                receipt = undoable.receipt,
            )
        } finally {
            picked?.deleteTemp()
        }
    }

    private fun resolveOrCreateAsset(
        step: com.ar.dosarcusina.store.Step,
        snap: BinderSnapshot,
        templates: Map<String, CategoryTemplate>,
        review: CaptureReviewState,
        now: Instant,
    ): Asset? = when (val dest = review.destination) {
        CaptureDestination.None -> null
        is CaptureDestination.ExistingAsset -> snap.all(Tables.assets).firstOrNull { it.id == dest.assetId }
        is CaptureDestination.NewAsset -> {
            val tpl = templates[dest.templateKey]
            val name = review.newAssetName.trim().ifEmpty { review.title.trim().ifEmpty { tpl?.name.orEmpty() } }
            step.insert(
                Asset(
                    name = name,
                    templateKey = dest.templateKey,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
        }
    }

    private fun preparePickedDocument(
        context: Context,
        review: CaptureReviewState,
        payload: CapturePayload,
    ): PickedDocument? {
        if (!review.keepsPhoto) return null
        val bytes: ByteArray
        val fileName: String
        val contentType: String
        when (payload) {
            is CapturePayload.Images -> {
                val first = payload.pages.firstOrNull() ?: return null
                bytes = first.bytes
                fileName = first.displayName ?: "document.jpg"
                contentType = "public.jpeg"
            }
            is CapturePayload.Pdf -> {
                bytes = payload.bytes
                fileName = payload.displayName ?: "document.pdf"
                contentType = "com.adobe.pdf"
            }
            is CapturePayload.Text, is CapturePayload.ContentUri -> return null
        }
        val temp = PageCopies.create(context.cacheDir, PageCopies.Kind.CAPTURE_SAVE, ".part")
        temp.writeBytes(bytes)
        val hasher = com.ar.dosarcusina.archive.v3.Digests.hasher()
        hasher.update(bytes)
        return PickedDocument(
            displayName = fileName,
            contentType = contentType,
            byteCount = bytes.size.toLong(),
            tempFile = temp,
            sha256 = com.ar.dosarcusina.core.values.MachineText.hex(hasher.digest()),
        )
    }
}

private val FieldValues.texts: Map<String, String>
    get() = storage.mapNotNull { (k, v) -> v.textValue?.let { k to it } }.toMap()

/** Default camera preview slot using Android's system camera launcher when CameraX (5-B2) is not attached. */
private object SystemCaptureCameraPreviewSlot : CaptureCameraPreviewSlot {
    @Composable
    override fun Content(
        onPagesCaptured: (List<ByteArray>) -> Unit,
        onCancel: () -> Unit,
        onError: (String) -> Unit,
    ) {
        val context = LocalContext.current
        val available = CapturePortsRegistry.isCameraAvailable(context)
        val launcher = rememberOtherAppLauncher(
            OtherAppTask.CAMERA,
            ActivityResultContracts.TakePicturePreview(),
        ) { bitmap ->
            if (bitmap == null) {
                onCancel()
                return@rememberOtherAppLauncher
            }
            val bytes = ByteArrayOutputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, DEFAULT_JPEG_QUALITY, out)
                out.toByteArray()
            }
            bitmap.recycle()
            if (bytes.isEmpty()) {
                onError(Word.app("Poza nu s-a putut deschide. Încearcă din nou.").written())
            } else {
                onPagesCaptured(listOf(bytes))
            }
        }

        LaunchedEffect(available) {
            if (available) {
                launcher.launch(null)
            }
        }

        Column(modifier = Modifier.fillMaxSize()) {
            DSSheetTopBar(
                title = Word.app("Fotografiază un document").written(),
                cancelTitle = Word.app("Închide").written(),
            )
            DSEmptyState(
                title = Word.app("Fotografiază un document").written(),
                message = Word.app("Pagina se îndreaptă singură. Poți face mai multe pagini.").written(),
                symbol = DSSymbol.CAMERA,
                actionTitle = if (available) Word.app("Fotografiază documentul").written() else null,
                onAction = if (available) ({ launcher.launch(null) }) else null,
                modifier = Modifier.weight(1f).padding(DSSpace.m),
            )
            DSSecondaryButton(
                title = Word.app("Închide").written(),
                onClick = onCancel,
                modifier = Modifier.padding(DSSpace.m),
            )
        }
    }

    private const val DEFAULT_JPEG_QUALITY = 90
}
