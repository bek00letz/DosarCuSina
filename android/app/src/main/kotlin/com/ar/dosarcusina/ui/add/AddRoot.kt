package com.ar.dosarcusina.ui.add

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.schema.Attachment
import com.ar.dosarcusina.ui.capture.CaptureFlowInput
import com.ar.dosarcusina.ui.capture.CaptureFlowResult
import com.ar.dosarcusina.ui.capture.CaptureFlowSheet
import com.ar.dosarcusina.ui.capture.CapturePayload
import com.ar.dosarcusina.ui.capture.CapturePortsRegistry
import com.ar.dosarcusina.ui.capture.IntakeInbox
import com.ar.dosarcusina.ui.capture.PhotoFirstCaptureHost
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSListRow
import com.ar.dosarcusina.ui.ds.DSNotice
import com.ar.dosarcusina.ui.ds.DSNoticeKind
import com.ar.dosarcusina.ui.ds.DSRowSeparator
import com.ar.dosarcusina.ui.ds.DSSectionHeader
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSTopBar
import com.ar.dosarcusina.ui.ds.LocalToastCenter
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import com.ar.dosarcusina.ui.shell.AddSectionRequest
import com.ar.dosarcusina.ui.shell.DSSheet
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.LocalShellSheets
import com.ar.dosarcusina.ui.shell.ShellSheet
import com.ar.dosarcusina.ui.shell.rememberBinderView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant

/**
 * Root screen of the Adaugă tab: lets the user attach photos/PDFs into [binder.store.files],
 * shows the calm Phase 5 AI notice, and offers direct manual paths.
 */
@Composable
fun AddRoot() {
    val binder = LocalOpenBinder.current
    val sheets = LocalShellSheets.current
    val toasts = LocalToastCenter.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val (snap, _) = rememberBinderView()
    val intakeInbox = remember { IntakeInbox() }
    val leaving by intakeInbox.leaving.collectAsState()
    val inbox = remember(snap, leaving) { intakeInbox.waiting(snap) }
    val hasCamera = remember(context) { CapturePortsRegistry.isCameraAvailable(context) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isOpeningInbox by remember { mutableStateOf(false) }
    var inboxCaptureInput by remember { mutableStateOf<CaptureFlowInput?>(null) }
    var manualMode by remember { mutableStateOf<ManualAddMode?>(null) }
    val unreadableFileMessage = Word.app(
        "Fișierul nu se poate deschide. Poate s-a trimis doar pe jumătate; trimite-l din nou.",
    ).written()

    fun removeFromInbox(attachment: Attachment) {
        val toast = intakeInbox.dismissalToast(attachment) { doomed ->
            scope.launch(Dispatchers.IO) {
                runCatching {
                    binder.unit.perform(now = Instant.now()) { step ->
                        step.row(Tables.attachments, doomed.pk)?.let { step.delete(it) }
                    }
                }
            }
        }
        toasts?.show(toast)
    }

    fun openInboxAttachment(attachment: Attachment) {
        if (isOpeningInbox) return
        val digest = attachment.fileData
        if (digest == null) {
            errorMessage = unreadableFileMessage
            return
        }
        isOpeningInbox = true
        errorMessage = null
        scope.launch {
            val loaded = runCatching {
                withContext(Dispatchers.IO) {
                    val bytes = binder.store.files.file(digest).open().use { it.readBytes() }
                    val isPdf = attachment.contentType.contains("pdf", ignoreCase = true) ||
                        attachment.fileName.endsWith(".pdf", ignoreCase = true)
                    if (isPdf) {
                        CapturePayload.Pdf(bytes = bytes, displayName = attachment.fileName)
                    } else {
                        CapturePayload.Images(
                            listOf(
                                CapturePayload.Images.Page(
                                    bytes = bytes,
                                    displayName = attachment.fileName,
                                ),
                            ),
                        )
                    }
                }
            }
            isOpeningInbox = false
            loaded.onSuccess { payload ->
                inboxCaptureInput = CaptureFlowInput(
                    payload = payload,
                    inboxItemTitle = IntakeInbox.rowTitle(attachment),
                    onRemoveFromInbox = {
                        removeFromInbox(attachment)
                        CaptureFlowResult.Dismissed
                    },
                )
            }.onFailure { err ->
                errorMessage = SaveFailureWording.message(err, formKept = true)
            }
        }
    }

    CaptureFlowSheet(
        input = inboxCaptureInput,
        onDismiss = { inboxCaptureInput = null },
    )

    DSSheet(visible = manualMode != null, onDismissRequest = { manualMode = null }) {
        manualMode?.let { mode ->
            ManualAddFlow(initialMode = mode, onDone = { manualMode = null })
        }
    }

    PhotoFirstCaptureHost(
        onError = { errorMessage = it },
    ) { _, startCamera, startPhotos, startFiles ->
        Scaffold(topBar = { DSTopBar(title = Word.app("Adaugă").written()) }) { padding ->
            AddRootBody(
                inbox = inbox,
                errorMessage = errorMessage,
                isBusy = isOpeningInbox,
                hasCamera = hasCamera,
                modifier = Modifier.fillMaxSize().padding(padding),
                onTakePhoto = startCamera,
                onPickImage = startPhotos,
                onPickFile = startFiles,
                onOpenInboxItem = ::openInboxAttachment,
                onOpenSection = { sheets?.present(ShellSheet.AddSection(AddSectionRequest())) },
                onOpenDocument = { sheets?.present(ShellSheet.AddPersonalDocument(holderId = null)) },
                onOpenManual = { manualMode = it },
            )
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun AddRootBody(
    inbox: List<Attachment>,
    errorMessage: String?,
    isBusy: Boolean,
    hasCamera: Boolean,
    modifier: Modifier,
    onTakePhoto: () -> Unit,
    onPickImage: () -> Unit,
    onPickFile: () -> Unit,
    onOpenInboxItem: (Attachment) -> Unit,
    onOpenSection: () -> Unit,
    onOpenDocument: () -> Unit,
    onOpenManual: (ManualAddMode) -> Unit,
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = DSSpace.m, vertical = DSSpace.m)
            .dsReadableWidth(),
        verticalArrangement = Arrangement.spacedBy(DSSpace.m),
    ) {
        DSNotice(
            kind = DSNoticeKind.INFO,
            title = Word.app("Citire cu AI").written(),
            message = Word.app("Pot citi poze, PDF-uri și text. Alege documentul ca poză sau PDF.").written(),
        )
        errorMessage?.let { DSNotice(kind = DSNoticeKind.ERROR, title = it) }
        FileImportCard(
            isBusy = isBusy,
            hasCamera = hasCamera,
            onTakePhoto = onTakePhoto,
            onPickImage = onPickImage,
            onPickFile = onPickFile,
        )
        if (inbox.isNotEmpty()) {
            InboxAttachmentsCard(inbox = inbox, onOpenItem = onOpenInboxItem)
        }
        ManualPathsCard(
            onOpenSection = onOpenSection,
            onOpenDocument = onOpenDocument,
            onOpenManual = onOpenManual,
        )
    }
}

@Composable
private fun FileImportCard(
    isBusy: Boolean,
    hasCamera: Boolean,
    onTakePhoto: () -> Unit,
    onPickImage: () -> Unit,
    onPickFile: () -> Unit,
) {
    val accent = DS.colors.accent
    DSSectionHeader(title = Word.app("Document").written())
    DSCard {
        Column {
            if (hasCamera) {
                DSListRow(
                    title = Word.app("Fotografiază un document").written(),
                    subtitle = Word.app("Poză, PDF sau scanare. Îl citesc și ți-l arăt.").written(),
                    symbol = DSSymbol.CAMERA,
                    tint = accent,
                    showsChevron = !isBusy,
                    modifier = Modifier.clickable(enabled = !isBusy, onClick = onTakePhoto),
                )
                DSRowSeparator()
            }
            DSListRow(
                title = Word.app("Alege din poze").written(),
                subtitle = Word.app("O poză cu documentul, făcută mai demult.").written(),
                symbol = DSSymbol.DOCUMENT,
                tint = accent,
                showsChevron = !isBusy,
                modifier = Modifier.clickable(enabled = !isBusy, onClick = onPickImage),
            )
            DSRowSeparator()
            DSListRow(
                title = Word.app("Din Fișiere").written(),
                subtitle = Word.app("Un PDF sau o poză păstrată în Fișiere.").written(),
                symbol = DSSymbol.FOLDER,
                tint = accent,
                showsChevron = !isBusy,
                modifier = Modifier.clickable(enabled = !isBusy, onClick = onPickFile),
            )
        }
    }
}

@Composable
private fun InboxAttachmentsCard(
    inbox: List<Attachment>,
    onOpenItem: (Attachment) -> Unit,
) {
    DSSectionHeader(title = Word.app("De verificat").written(), count = inbox.size)
    DSCard {
        Column {
            inbox.forEachIndexed { index, attachment ->
                if (index > 0) DSRowSeparator()
                val rowTitle = IntakeInbox.rowTitle(attachment)
                val subtitle = IntakeInbox.receivedLabel(attachment.createdAt)
                DSListRow(
                    title = rowTitle,
                    subtitle = subtitle,
                    symbol = DSSymbol.DOCUMENT,
                    tint = DS.colors.secondaryLabel,
                    showsChevron = true,
                    modifier = Modifier.clickable { onOpenItem(attachment) },
                )
            }
        }
    }
}

@Composable
private fun ManualPathsCard(
    onOpenSection: () -> Unit,
    onOpenDocument: () -> Unit,
    onOpenManual: (ManualAddMode) -> Unit,
) {
    val accent = DS.colors.accent
    DSSectionHeader(title = Word.app("Scriu eu").written())
    DSCard {
        Column {
            DSListRow(
                title = Word.app("Adaugă o secțiune").written(),
                symbol = DSSymbol.FOLDER,
                tint = accent,
                showsChevron = true,
                modifier = Modifier.clickable(onClick = onOpenSection),
            )
            DSRowSeparator()
            DSListRow(
                title = Word.app("Un document nou").written(),
                symbol = DSSymbol.IDENTITY,
                tint = accent,
                showsChevron = true,
                modifier = Modifier.clickable(onClick = onOpenDocument),
            )
            DSRowSeparator()
            DSListRow(
                title = Word.app("Adaugă un termen").written(),
                symbol = DSSymbol.CALENDAR_ADD,
                tint = accent,
                showsChevron = true,
                modifier = Modifier.clickable { onOpenManual(ManualAddMode.PICK_SECTION_FOR_DEADLINE) },
            )
            DSRowSeparator()
            DSListRow(
                title = Word.app("Vizită").written(),
                subtitle = Word.app("Alegi secțiunea, apoi scrii un termen sau o vizită.").written(),
                symbol = DSSymbol.WRENCH,
                tint = accent,
                showsChevron = true,
                modifier = Modifier.clickable { onOpenManual(ManualAddMode.PICK_SECTION_FOR_VISIT) },
            )
            DSRowSeparator()
            DSListRow(
                title = Word.app("Categorie nouă").written(),
                symbol = DSSymbol.ADD_OUTLINE,
                tint = accent,
                showsChevron = true,
                modifier = Modifier.clickable { onOpenManual(ManualAddMode.CUSTOM_CATEGORY) },
            )
        }
    }
}


