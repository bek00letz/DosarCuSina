package com.ar.dosarcusina.ui.capture

import android.content.Context
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureResult
import com.ar.dosarcusina.core.capture.LessonBook
import com.ar.dosarcusina.core.capture.photoIsOnRequest
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.add.DraftPaper
import com.ar.dosarcusina.ui.add.PickedDocument
import com.ar.dosarcusina.ui.add.PickedFileStorage
import com.ar.dosarcusina.ui.ds.DSButtonRole
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSCompactButton
import com.ar.dosarcusina.ui.ds.DSDelayedProgress
import com.ar.dosarcusina.ui.ds.DSLinkButton
import com.ar.dosarcusina.ui.ds.DSSectionHeader
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.OtherAppTask
import com.ar.dosarcusina.ui.ds.rememberOtherAppLauncher
import com.ar.dosarcusina.ui.shell.FormWork
import com.ar.dosarcusina.ui.shell.attempting
import com.ar.dosarcusina.ui.shell.rememberFormWork
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A paper picked for a form and what reading it on the phone gave: none when it couldn't be read. */
data class PaperRead(val document: PickedDocument, val result: CaptureResult?)

/**
 * What a form holds of its paper's reading once it filled in what it could: what the paper is, and whether
 * its photo is kept only when the person asks.
 */
internal data class ReadPaper(val kind: CaptureDocumentKind, val photoIsOnRequest: Boolean) {
    companion object {
        fun of(read: CaptureResult): ReadPaper = ReadPaper(read.kind, read.photoIsOnRequest())
    }
}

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
        val doc = withContext(Dispatchers.IO) { loader(appContext).also { made(PaperRead(it, null)) } }
        // A paper that can't be read is still attached; the form going stops the reading.
        val read = attempting {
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
    paper: DraftPaper,
    isReadingPaper: Boolean,
    onPickPaper: () -> Unit,
) {
    val pickedPaper = paper.picked
    val readPaper = paper.read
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
                        onClick = paper::takeOff,
                        role = DSButtonRole.DESTRUCTIVE,
                    )
                }
            }
        }
        if (isReadingPaper) DSDelayedProgress(label = Word.app("Citesc documentul…").written())
        if (pickedPaper != null && readPaper != null && readPaper.photoIsOnRequest) {
            KeepPhotoChoice(
                keepsPhoto = paper.keepsPhoto,
                onKeepsPhotoChange = { paper.keepsPhoto = it },
                kind = readPaper.kind,
            )
        }
    }
}
