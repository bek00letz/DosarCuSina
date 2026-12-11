package com.ar.dosarcusina.ui.add

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.schema.Attachment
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
import com.ar.dosarcusina.ui.shell.showUndo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Whether Adaugă offers „Alege din poze” and „Din Fișiere”, and lists under „De verificat” the documents
 * they kept. Off: those pickers kept a document belonging to no section (no parent), which De verificat
 * then listed as a row that couldn't be opened, filed or deleted. The iOS app never keeps a document
 * that isn't filed (capture reads it and its review files it, `CaptureFiler`), and its De verificat is
 * only what other apps shared (`ShareInbox`). Kept switched off, as a way back, until capture (Phase 5)
 * files what is picked.
 */
internal const val ADD_KEEPS_UNFILED_DOCUMENTS = false

/**
 * Root screen of the Adaugă tab: the direct manual paths („Scriu eu”); the document pickers wait for
 * capture ([ADD_KEEPS_UNFILED_DOCUMENTS]).
 */
@Composable
fun AddRoot() {
    val binder = LocalOpenBinder.current
    val sheets = LocalShellSheets.current
    val toasts = LocalToastCenter.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val (snap, _) = rememberBinderView()
    val inbox = remember(snap) { if (ADD_KEEPS_UNFILED_DOCUMENTS) inboxAttachments(snap) else emptyList() }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isStoring by remember { mutableStateOf(false) }
    var manualMode by remember { mutableStateOf<ManualAddMode?>(null) }

    fun importPickedUri(uri: Uri?) {
        if (!ADD_KEEPS_UNFILED_DOCUMENTS || uri == null || isStoring) return
        isStoring = true
        errorMessage = null
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { PickedFileStorage.storeStandalone(context, binder, uri) }
            }
            isStoring = false
            result.onSuccess { undoable ->
                toasts?.showUndo(title = Word.app("Documentul e salvat.").written(), receipt = undoable.receipt)
            }.onFailure { err ->
                errorMessage = SaveFailureWording.message(err, formKept = true)
            }
        }
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent(), ::importPickedUri)
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), ::importPickedUri)

    DSSheet(visible = manualMode != null, onDismissRequest = { manualMode = null }) {
        manualMode?.let { mode ->
            ManualAddFlow(initialMode = mode, onDone = { manualMode = null })
        }
    }

    Scaffold(topBar = { DSTopBar(title = Word.app("Adaugă").written()) }) { padding ->
        AddRootBody(
            inbox = inbox,
            errorMessage = errorMessage,
            isStoring = isStoring,
            modifier = Modifier.fillMaxSize().padding(padding),
            onPickImage = { imagePicker.launch(PickedFileStorage.IMAGE_MIME_TYPE) },
            onPickFile = { filePicker.launch(PickedFileStorage.DOCUMENT_MIME_TYPES) },
            onOpenSection = { sheets?.present(ShellSheet.AddSection(AddSectionRequest())) },
            onOpenDocument = { sheets?.present(ShellSheet.AddPersonalDocument(holderId = null)) },
            onOpenManual = { manualMode = it },
        )
    }
}

@Suppress("LongParameterList")
@Composable
private fun AddRootBody(
    inbox: List<Attachment>,
    errorMessage: String?,
    isStoring: Boolean,
    modifier: Modifier,
    onPickImage: () -> Unit,
    onPickFile: () -> Unit,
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
        if (ADD_KEEPS_UNFILED_DOCUMENTS) {
            DSNotice(
                kind = DSNoticeKind.INFO,
                title = Word.app("Citire cu AI").written(),
                message = Word.app("Pot citi poze, PDF-uri și text. Alege documentul ca poză sau PDF.").written(),
            )
            errorMessage?.let { DSNotice(kind = DSNoticeKind.ERROR, title = it) }
            FileImportCard(isStoring = isStoring, onPickImage = onPickImage, onPickFile = onPickFile)
            if (inbox.isNotEmpty()) {
                InboxAttachmentsCard(inbox = inbox)
            }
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
    isStoring: Boolean,
    onPickImage: () -> Unit,
    onPickFile: () -> Unit,
) {
    val accent = DS.colors.accent
    DSSectionHeader(title = Word.app("Document").written())
    DSCard {
        Column {
            DSListRow(
                title = Word.app("Alege din poze").written(),
                subtitle = Word.app("O poză cu documentul, făcută mai demult.").written(),
                symbol = DSSymbol.CAMERA,
                tint = accent,
                showsChevron = !isStoring,
                modifier = Modifier.clickable(enabled = !isStoring, onClick = onPickImage),
            )
            DSRowSeparator()
            DSListRow(
                title = Word.app("Din Fișiere").written(),
                subtitle = Word.app("Un PDF sau o poză păstrată în Fișiere.").written(),
                symbol = DSSymbol.DOCUMENT,
                tint = accent,
                showsChevron = !isStoring,
                modifier = Modifier.clickable(enabled = !isStoring, onClick = onPickFile),
            )
        }
    }
}

@Composable
private fun InboxAttachmentsCard(inbox: List<Attachment>) {
    DSSectionHeader(title = Word.app("De verificat").written(), count = inbox.size)
    DSCard {
        Column {
            inbox.forEachIndexed { index, attachment ->
                if (index > 0) DSRowSeparator()
                val rowTitle = attachment.title.orEmpty().ifBlank { attachment.fileName }
                DSListRow(
                    title = rowTitle,
                    subtitle = attachment.fileName.takeIf { it.isNotBlank() && it != rowTitle },
                    symbol = DSSymbol.DOCUMENT,
                    tint = DS.colors.secondaryLabel,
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

/** Documents with no parent, which only the switched-off pickers kept ([ADD_KEEPS_UNFILED_DOCUMENTS]). */
private fun inboxAttachments(snap: BinderSnapshot): List<Attachment> =
    snap.all(Tables.attachments)
        .filter {
            it.asset == null &&
                it.historyEntry == null &&
                it.obligation == null &&
                it.serviceItem == null &&
                it.measurement == null &&
                it.provider == null
        }
        .sortedByDescending { it.createdAt }
