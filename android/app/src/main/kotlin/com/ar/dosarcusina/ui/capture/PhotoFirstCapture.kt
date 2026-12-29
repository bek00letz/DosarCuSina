package com.ar.dosarcusina.ui.capture

import android.content.Context
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.ar.dosarcusina.app.phone.PageCopies
import com.ar.dosarcusina.archive.v3.Digests
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.capture.CaptureResult
import com.ar.dosarcusina.core.capture.CaptureValue
import com.ar.dosarcusina.core.capture.LessonBook
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.MachineText
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.add.PickedDocument
import com.ar.dosarcusina.ui.add.PickedFileStorage
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSListRow
import com.ar.dosarcusina.ui.ds.DSRowSeparator
import com.ar.dosarcusina.ui.ds.DSSheetTopBar
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.LocalToastCenter
import com.ar.dosarcusina.ui.ds.OtherAppTask
import com.ar.dosarcusina.ui.ds.rememberOtherAppLauncher
import com.ar.dosarcusina.ui.shell.DSSheet
import com.ar.dosarcusina.ui.shell.rememberDraft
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
 * Wraps [CaptureFlowView] inside a routed [DSSheet]. A filing's toast is on the shell already, shown as
 * its save ended (wherever the review was then); what else the capture ends with is shown here.
 * [onRemoveUnfiled] takes an earlier version's unfiled document out of De verificat.
 *
 * The document waits in De verificat until the person saves it or closes the sheet ([UnsavedCapture]);
 * it is kept here, outside the lock its review is drawn behind, so a sheet that goes with its page when
 * the lock comes back leaves it waiting.
 */
@Composable
fun CaptureFlowSheet(
    input: CaptureFlowInput?,
    onDismiss: () -> Unit,
    onCompleted: (CaptureFlowResult) -> Unit = {},
    onRemoveUnfiled: (UUID) -> Unit = {},
) {
    val toasts = LocalToastCenter.current
    val unsaved = rememberUnsavedCapture(input)
    val close = {
        unsaved?.end()
        onDismiss()
    }
    DSSheet(visible = input != null, onDismissRequest = close) {
        if (input != null && unsaved != null) {
            CaptureFlowView(input = input, unsaved = unsaved, onRemoveUnfiled = onRemoveUnfiled) { result ->
                close()
                when (result) {
                    is CaptureFlowResult.Filed -> Unit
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
    // The capture being reviewed, kept in memory through the activity being made again with its review
    // (it holds the page's bytes or a link, never saved state): after Android closes the app, its document
    // waits in De verificat ([UnsavedCapture]).
    var activeInput by rememberDraft<CaptureFlowInput?>(CAPTURE_DRAFT, preferredAssetId, filesAsPersonalDocument) {
        null
    }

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
    )?.takeIf { draft.precision.isAhead(it, today) }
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

/** The key the capture being reviewed is kept under while the screen is made again. */
private const val CAPTURE_DRAFT = "capture"
