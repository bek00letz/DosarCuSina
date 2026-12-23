package com.ar.dosarcusina.ui.capture

import android.content.Context
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.ar.dosarcusina.app.phone.PageCopies
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.archive.v3.Digests
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.capture.CaptureResult
import com.ar.dosarcusina.core.capture.CaptureValue
import com.ar.dosarcusina.core.capture.LessonBook
import com.ar.dosarcusina.core.capture.photoIsOnRequest
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.MachineText
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.add.PickedDocument
import com.ar.dosarcusina.ui.add.PickedFileStorage
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSButtonRole
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSCompactButton
import com.ar.dosarcusina.ui.ds.DSDelayedProgress
import com.ar.dosarcusina.ui.ds.DSLinkButton
import com.ar.dosarcusina.ui.ds.DSListRow
import com.ar.dosarcusina.ui.ds.DSRowSeparator
import com.ar.dosarcusina.ui.ds.DSSectionHeader
import com.ar.dosarcusina.ui.ds.DSSheetTopBar
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.LocalToastCenter
import com.ar.dosarcusina.ui.ds.OtherAppTask
import com.ar.dosarcusina.ui.ds.rememberOtherAppLauncher
import com.ar.dosarcusina.ui.shell.DSSheet
import com.ar.dosarcusina.ui.shell.FormWork
import com.ar.dosarcusina.ui.shell.rememberFormWork
import com.ar.dosarcusina.ui.upcoming.CompletionDraft
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Source chooser sheet offering camera scan (when camera hardware is available),
 * photo library pick, and document picker.
 */
@Composable
fun CaptureSourceSheet(
    visible: Boolean,
    onDismiss: () -> Unit,
    onCamera: (() -> Unit)?,
    onPhotos: () -> Unit,
    onFiles: () -> Unit,
    title: String = Word.app("Document").written(),
    cameraTitle: String = Word.app("Fotografiază").written(),
    subtitle: String? = null,
) {
    val context = LocalContext.current
    val hasCamera = remember(context) { CapturePortsRegistry.isCameraAvailable(context) }
    val cameraAction = if (hasCamera) onCamera else null

    DSSheet(visible = visible, onDismissRequest = onDismiss) {
        Column(modifier = Modifier.fillMaxWidth().background(DS.colors.background)) {
            DSSheetTopBar(title = title)
            Column(
                modifier = Modifier.fillMaxWidth().padding(DSSpace.m),
                verticalArrangement = Arrangement.spacedBy(DSSpace.m),
            ) {
                subtitle?.let {
                    DSText(
                        text = it,
                        style = DSTextStyle.SUBHEADLINE,
                        color = DS.colors.secondaryLabel,
                    )
                }
                DSCard {
                    Column {
                        cameraAction?.let { openCamera ->
                            DSListRow(
                                title = cameraTitle,
                                symbol = DSSymbol.CAMERA,
                                tint = DS.colors.accent,
                                showsChevron = true,
                                modifier = Modifier.clickable {
                                    onDismiss()
                                    openCamera()
                                },
                            )
                            DSRowSeparator()
                        }
                        DSListRow(
                            title = Word.app("Alege din poze").written(),
                            symbol = DSSymbol.DOCUMENT,
                            tint = DS.colors.accent,
                            showsChevron = true,
                            modifier = Modifier.clickable {
                                onDismiss()
                                onPhotos()
                            },
                        )
                        DSRowSeparator()
                        DSListRow(
                            title = Word.app("Din Fișiere").written(),
                            symbol = DSSymbol.FOLDER,
                            tint = DS.colors.secondaryLabel,
                            showsChevron = true,
                            modifier = Modifier.clickable {
                                onDismiss()
                                onFiles()
                            },
                        )
                    }
                }
            }
        }
    }
}

/** Wraps [CapturePortsRegistry.cameraPreviewSlot] inside a routed [DSSheet]. */
@Composable
fun CaptureCameraSheet(
    visible: Boolean,
    onDismiss: () -> Unit,
    onPagesCaptured: (List<ByteArray>) -> Unit,
    onError: (String) -> Unit,
) {
    DSSheet(visible = visible, onDismissRequest = onDismiss) {
        Column(modifier = Modifier.fillMaxSize().background(DS.colors.background)) {
            CapturePortsRegistry.cameraPreviewSlot.Content(
                onPagesCaptured = { pages ->
                    onDismiss()
                    if (pages.isNotEmpty()) onPagesCaptured(pages)
                },
                onCancel = onDismiss,
                onError = { message ->
                    onDismiss()
                    onError(message)
                },
            )
        }
    }
}

/**
 * Wraps [CaptureFlowView] inside a routed [DSSheet] and surfaces an undo toast on filing. [shaping]
 * lays what else the ending does over its result before its toast shows (an item of De verificat
 * leaving it: [IntakeInbox.leaving]).
 */
@Composable
fun CaptureFlowSheet(
    input: CaptureFlowInput?,
    onDismiss: () -> Unit,
    onCompleted: (CaptureFlowResult) -> Unit = {},
    shaping: (CaptureFlowResult) -> CaptureFlowResult = { it },
) {
    val toasts = LocalToastCenter.current
    DSSheet(visible = input != null, onDismissRequest = onDismiss) {
        input?.let { active ->
            CaptureFlowView(input = active) { ended ->
                val result = shaping(ended)
                onDismiss()
                when (result) {
                    is CaptureFlowResult.Filed -> toasts?.show(result.toast)
                    is CaptureFlowResult.VisitSaved -> toasts?.show(result.toast)
                    is CaptureFlowResult.RemovedFromInbox -> toasts?.show(result.toast)
                    CaptureFlowResult.Dismissed -> Unit
                }
                onCompleted(result)
            }
        }
    }
}

/**
 * Reusable host for photo-first capture flows (e.g., PersonalDocumentPage replacement / photo prompt
 * and AddRoot actions). Exposes launcher callbacks via [content].
 */
@Suppress("LongMethod")
@Composable
fun PhotoFirstCaptureHost(
    preferredAssetId: UUID? = null,
    filesAsPersonalDocument: Boolean = false,
    onError: (String) -> Unit = {},
    onCompleted: (CaptureFlowResult) -> Unit = {},
    content: @Composable (
        openSourceChooser: () -> Unit,
        startCamera: () -> Unit,
        startPhotos: () -> Unit,
        startFiles: () -> Unit,
    ) -> Unit,
) {
    // The camera's sheet comes back when Android closes the app in the background, so the photo being
    // taken there still arrives.
    var showSourceSheet by remember { mutableStateOf(false) }
    var showCameraSheet by rememberSaveable { mutableStateOf(false) }
    var activeInput by remember { mutableStateOf<CaptureFlowInput?>(null) }

    val photoPicker = rememberOtherAppLauncher(OtherAppTask.PHOTOS, ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            activeInput = CaptureFlowInput(
                payload = CapturePayload.ContentUri(uri, isImage = true),
                preferredAssetId = preferredAssetId,
                filesAsPersonalDocument = filesAsPersonalDocument,
            )
        }
    }
    val filePicker = rememberOtherAppLauncher(OtherAppTask.FILES, ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            activeInput = CaptureFlowInput(
                payload = CapturePayload.ContentUri(uri, isImage = false),
                preferredAssetId = preferredAssetId,
                filesAsPersonalDocument = filesAsPersonalDocument,
            )
        }
    }

    CaptureSourceSheet(
        visible = showSourceSheet,
        onDismiss = { showSourceSheet = false },
        onCamera = { showCameraSheet = true },
        onPhotos = { photoPicker.launch(PickedFileStorage.IMAGE_MIME_TYPE) },
        onFiles = { filePicker.launch(PickedFileStorage.DOCUMENT_MIME_TYPES) },
    )

    CaptureCameraSheet(
        visible = showCameraSheet,
        onDismiss = { showCameraSheet = false },
        onPagesCaptured = { pages ->
            activeInput = CaptureFlowInput(
                payload = CaptureInlineReading.imagePayload(pages),
                preferredAssetId = preferredAssetId,
                filesAsPersonalDocument = filesAsPersonalDocument,
            )
        },
        onError = onError,
    )

    CaptureFlowSheet(
        input = activeInput,
        onDismiss = { activeInput = null },
        onCompleted = onCompleted,
    )

    content(
        { showSourceSheet = true },
        { showCameraSheet = true },
        { photoPicker.launch(PickedFileStorage.IMAGE_MIME_TYPE) },
        { filePicker.launch(PickedFileStorage.DOCUMENT_MIME_TYPES) },
    )
}

/** Helper utilities to turn picked/captured files into [PickedDocument] and run local [CaptureProcessingPort] OCR. */
object CaptureInlineReading {
    fun imagePayload(pages: List<ByteArray>): CapturePayload.Images = CapturePayload.Images(
        pages.mapIndexed { idx, bytes ->
            CapturePayload.Images.Page(
                bytes = bytes,
                isPerspectiveCorrected = true,
                displayName = "scan-${idx + 1}.jpg",
            )
        },
    )
    fun documentFromBytes(
        context: Context,
        bytes: ByteArray,
        displayName: String = "document.jpg",
        contentType: String = "public.jpeg",
    ): PickedDocument {
        val temp = PageCopies.create(context.cacheDir, PageCopies.Kind.CAPTURED_PHOTO, ".jpg")
        var ok = false
        try {
            temp.writeBytes(bytes)
            val hasher = Digests.hasher()
            hasher.update(bytes)
            ok = true
            return PickedDocument(
                displayName = displayName,
                contentType = contentType,
                byteCount = bytes.size.toLong(),
                tempFile = temp,
                sha256 = MachineText.hex(hasher.digest()),
            )
        } finally {
            if (!ok) temp.delete()
        }
    }

    suspend fun readDocument(
        context: Context,
        document: PickedDocument,
        lessons: LessonBook = LessonBook.EMPTY,
        ownerId: UUID? = null,
    ): CaptureResult = withContext(Dispatchers.IO) {
        val bytes = document.tempFile.readBytes()
        val payload = if (document.contentType == "com.adobe.pdf") {
            CapturePayload.Pdf(bytes = bytes, displayName = document.displayName)
        } else {
            CapturePayload.Images(
                listOf(
                    CapturePayload.Images.Page(
                        bytes = bytes,
                        displayName = document.displayName,
                    ),
                ),
            )
        }
        CapturePortsRegistry.processingPort.process(
            context = context,
            payload = payload,
            ownerId = ownerId,
            lessons = lessons,
        )
    }
}

/** A paper picked for a form and what reading it on the phone gave: none when it couldn't be read. */
data class PaperRead(val document: PickedDocument, val result: CaptureResult?)

/**
 * A form's paper being read, kept with the form ([rememberFormWork], by the same [keys] as its paper):
 * it goes on while Android makes the screen again, and a reading no form takes lets its copy go.
 */
@Composable
fun rememberPaperReading(vararg keys: Any?): FormWork<PaperRead> =
    rememberFormWork(*keys) { read: PaperRead -> read.document.deleteTemp() }

/**
 * Convenience host for inline paper attachment on existing forms ([AddVisitFlow], [ObligationCompleteSheet])
 * that prepares a [PickedDocument] and runs local OCR without replacing the form. The reading is the
 * form's [reading]: it reaches the form shown when it ends ([onResult], [onError]), once.
 */
@Composable
fun InlinePaperCaptureHost(
    title: String,
    cameraTitle: String,
    reading: FormWork<PaperRead>,
    lessons: LessonBook = LessonBook.EMPTY,
    ownerId: UUID? = null,
    onResult: (PickedDocument, CaptureResult?) -> Unit,
    onError: (String) -> Unit,
    content: @Composable (openChooser: () -> Unit, isReading: Boolean) -> Unit,
) {
    // The camera's sheet comes back when Android closes the app in the background, so the photo being
    // taken there still arrives.
    var showSourceSheet by remember { mutableStateOf(false) }
    var showCameraSheet by rememberSaveable { mutableStateOf(false) }
    val failedReadingMessage = Word.app("Nu am putut citi documentul").written()

    reading.Outcome { read ->
        read.onSuccess { onResult(it.document, it.result) }.onFailure { err ->
            // A refusal says why in its own words; anything else, that the document wasn't read.
            onError(SaveFailureWording.domainMessage(err) ?: failedReadingMessage)
        }
    }

    // Copies the paper and reads it, with the app's context: a copy made is the form's to let go of.
    fun processPrepared(loader: (Context) -> PickedDocument) = reading.start {
        val doc = withContext(Dispatchers.IO) { loader(appContext).also { made(it) } }
        val read = runCatching {
            CaptureInlineReading.readDocument(appContext, doc, lessons = lessons, ownerId = ownerId)
        }.getOrNull()
        PaperRead(doc, read)
    }

    val photoPicker = rememberOtherAppLauncher(OtherAppTask.PHOTOS, ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) processPrepared { app -> PickedFileStorage.prepare(app, uri) }
    }
    val filePicker = rememberOtherAppLauncher(OtherAppTask.FILES, ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) processPrepared { app -> PickedFileStorage.prepare(app, uri) }
    }

    CaptureSourceSheet(
        visible = showSourceSheet,
        title = title,
        cameraTitle = cameraTitle,
        onDismiss = { showSourceSheet = false },
        onCamera = { showCameraSheet = true },
        onPhotos = { photoPicker.launch(PickedFileStorage.IMAGE_MIME_TYPE) },
        onFiles = { filePicker.launch(PickedFileStorage.DOCUMENT_MIME_TYPES) },
    )

    CaptureCameraSheet(
        visible = showCameraSheet,
        onDismiss = { showCameraSheet = false },
        onPagesCaptured = { pages ->
            val first = pages.firstOrNull() ?: return@CaptureCameraSheet
            processPrepared { app -> CaptureInlineReading.documentFromBytes(app, first) }
        },
        onError = onError,
    )

    content({ showSourceSheet = true }, reading.isRunning)
}

@Composable
internal fun AttachedPaperSection(
    buttonTitle: String,
    pickedPaper: PickedDocument?,
    scannedPaper: CaptureResult?,
    keepsPaperPhoto: Boolean,
    isReadingPaper: Boolean,
    onPickPaper: () -> Unit,
    onRemovePaper: () -> Unit,
    onKeepsPaperPhotoChange: (Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
        DSSectionHeader(title = Word.app("Document").written())
        DSCard {
            if (pickedPaper == null) {
                DSCompactButton(title = buttonTitle, onClick = onPickPaper, symbol = DSSymbol.CAMERA)
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DSText(text = pickedPaper.displayName, style = DSTextStyle.BODY, modifier = Modifier.weight(1f))
                    DSLinkButton(
                        title = Word.app("Scoate poza").written(),
                        onClick = onRemovePaper,
                        role = DSButtonRole.DESTRUCTIVE,
                    )
                }
            }
        }
        if (isReadingPaper) DSDelayedProgress(label = Word.app("Citesc documentul…").written())
        if (pickedPaper != null && scannedPaper != null && scannedPaper.photoIsOnRequest()) {
            KeepPhotoChoice(
                keepsPhoto = keepsPaperPhoto,
                onKeepsPhotoChange = onKeepsPaperPhotoChange,
                kind = scannedPaper.kind,
            )
        }
    }
}

internal fun CaptureResult?.applyToCompletionDraft(
    draft: CompletionDraft,
    today: CalendarDay,
): CompletionDraft {
    if (this == null) return draft
    val done = firstDayIn(listOf(CaptureFieldKeys.ISSUE_DATE, CaptureFieldKeys.PURCHASE_DATE))
        ?.takeIf { it <= today }
    val newEnd = firstDayIn(
        listOf(
            CaptureFieldKeys.EXPIRY_DATE,
            CaptureFieldKeys.WARRANTY_UNTIL,
            CaptureFieldKeys.NEXT_DOSE_DATE,
            CaptureFieldKeys.DUE_DATE,
        ),
    )?.takeIf { it > today }
    val money = fields.firstOrNull { it.key == CaptureFieldKeys.TOTAL }?.value?.money
    val reading = firstReadingIn(
        listOf(CaptureFieldKeys.ODOMETER, CaptureFieldKeys.METER_READING, CaptureFieldKeys.METER_INDEX),
    )
    return draft
        .withScannedDates(done, newEnd)
        .withScannedCostAndReading(money, reading)
}

private fun CompletionDraft.withScannedDates(done: CalendarDay?, newEnd: CalendarDay?): CompletionDraft =
    copy(
        doneDay = done?.takeIf { shape.asksDate && doneDay == initialDoneDay } ?: doneDay,
        // A month-only deadline's end is its month's last day, whatever day the paper prints.
        newEndDay = newEnd?.let(precision::storedDay)?.takeIf { shape.asksNewExpiry && newEndDay == null } ?: newEndDay,
    )

private fun CompletionDraft.withScannedCostAndReading(
    money: com.ar.dosarcusina.core.values.Money?,
    reading: Double?,
): CompletionDraft {
    val fillCost = shape.cost != null && costAmount == null && money != null
    val fillReading = shape.asksReading && counterReading == null && reading != null
    return copy(
        costAmount = if (fillCost) money.amount else costAmount,
        costCurrency = if (fillCost) money.currency else costCurrency,
        counterReading = if (fillReading) reading else counterReading,
    )
}

private fun CaptureResult.firstDayIn(keys: List<String>): CalendarDay? =
    keys.firstNotNullOfOrNull { key -> fields.firstOrNull { it.key == key }?.value?.day }

private fun CaptureResult.firstReadingIn(keys: List<String>): Double? =
    keys.firstNotNullOfOrNull { key ->
        fields.firstOrNull { it.key == key }?.value?.let {
            (it as? CaptureValue.Metric)?.value?.toDouble() ?: (it as? CaptureValue.NumberValue)?.value?.toDouble()
        }
    }
