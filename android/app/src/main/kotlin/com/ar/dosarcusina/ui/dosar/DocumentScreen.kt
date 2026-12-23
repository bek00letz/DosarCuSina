// Document viewer for PDF and scanned images, rename, rotate, archive, delete, share.
@file:Suppress("TooManyFunctions")

package com.ar.dosarcusina.ui.dosar

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.schema.Attachment
import com.ar.dosarcusina.store.schema.documentDay
import com.ar.dosarcusina.store.schema.keptFraming
import com.ar.dosarcusina.ui.ds.Clipboard
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSActionValueRow
import com.ar.dosarcusina.ui.ds.DSButtonRole
import com.ar.dosarcusina.ui.ds.DSCancelButton
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSCompactButton
import com.ar.dosarcusina.ui.ds.DSContinuousShape
import com.ar.dosarcusina.ui.ds.DSDelayedProgress
import com.ar.dosarcusina.ui.ds.DSErrorState
import com.ar.dosarcusina.ui.ds.DSIcon
import com.ar.dosarcusina.ui.ds.DSIconSize
import com.ar.dosarcusina.ui.ds.DSMoreAction
import com.ar.dosarcusina.ui.ds.DSMoreActionsToolbar
import com.ar.dosarcusina.ui.ds.DSNotice
import com.ar.dosarcusina.ui.ds.DSNoticeKind
import com.ar.dosarcusina.ui.ds.DSPinnedActionScaffold
import com.ar.dosarcusina.ui.ds.DSPrimaryButton
import com.ar.dosarcusina.ui.ds.DSReadOnlyValueRow
import com.ar.dosarcusina.ui.ds.DSRowSeparator
import com.ar.dosarcusina.ui.ds.DSSecondaryButton
import com.ar.dosarcusina.ui.ds.DSSectionHeader
import com.ar.dosarcusina.ui.ds.DSSheetTopBar
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextField
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSToastTone
import com.ar.dosarcusina.ui.ds.DSTopBar
import com.ar.dosarcusina.ui.ds.DSValueAction
import com.ar.dosarcusina.ui.ds.LocalToastCenter
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import com.ar.dosarcusina.ui.locks.LocalUnlockSession
import com.ar.dosarcusina.ui.shell.AppRoute
import com.ar.dosarcusina.ui.shell.DSDialog
import com.ar.dosarcusina.ui.shell.DSSheet
import com.ar.dosarcusina.ui.shell.LocalAppGraph
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.LocalShellRouter
import com.ar.dosarcusina.ui.shell.RouteLockGate
import com.ar.dosarcusina.ui.shell.SaveKind
import com.ar.dosarcusina.ui.shell.ScreenSaves
import com.ar.dosarcusina.ui.shell.rememberBinderView
import com.ar.dosarcusina.ui.shell.rememberScreenSaves
import com.ar.dosarcusina.ui.shell.undoToast
import kotlinx.coroutines.launch
import java.util.UUID

private const val PAGE_RATIO = 0.72f
private val VIEWER_RADIUS = 12.dp
private const val ACTION_RENAME = "rename"
private const val ACTION_ROTATE = "rotate"
private const val ACTION_ARCHIVE = "archive"
private const val ACTION_DELETE = "delete"

/**
 * Document viewer for PDFs (`PdfRenderer`) and scanned image pages (`PictureDecoding`, upright, then framing),
 * behind [RouteLockGate] for the sections the document belongs to.
 */
@Composable
fun DocumentScreen(attachmentId: UUID) {
    val router = LocalShellRouter.current
    val saves = rememberScreenSaves()
    val (snap, binderLocks) = rememberBinderView(holding = saves.holdsWhatItShowed)
    val attachment = remember(snap, attachmentId) {
        snap.all(Tables.attachments).firstOrNull { it.id == attachmentId }
    }
    if (attachment == null) {
        Column(modifier = Modifier.fillMaxSize().background(DS.colors.background)) {
            DSTopBar(title = "", onBack = router::pop)
            DSErrorState(
                title = Word.app("Nu mai e aici").written(),
                message = Word.app("A fost șters sau mutat. Găsești restul în Dosar.").written(),
            )
        }
        return
    }
    val lock = remember(attachment, snap, binderLocks) {
        DosarSnapshotQueries.routeLockFor(attachment, snap, binderLocks)
    }
    RouteLockGate(lock) {
        DocumentViewerContent(attachment, snap, saves)
    }
}

@Suppress("MaxLineLength")
@Composable
private fun DocumentViewerContent(attachment: Attachment, snap: BinderSnapshot, saves: ScreenSaves) {
    val binder = LocalOpenBinder.current
    val graph = LocalAppGraph.current
    val unlockSession = LocalUnlockSession.current
    val router = LocalShellRouter.current
    val toasts = LocalToastCenter.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val displayTitle = attachment.title?.takeIf { it.isNotBlank() }
        ?: PocketWording.documentKindTitle(DocumentKind.stored(attachment.kindRaw))
    val pages = remember(snap, attachment) { DosarSnapshotQueries.pagesOf(snap, attachment) }
    val isPdf = remember(attachment) { DocumentPageFacts.isPdf(attachment) }
    var pageIndex by remember(attachment.id) { mutableIntStateOf(0) }
    var pdfCount by remember(attachment.id, attachment.fileData) { mutableIntStateOf(0) }
    var pageBitmap by remember(attachment.id, pageIndex, attachment.framingData) { mutableStateOf<ImageBitmap?>(null) }
    var isLoading by remember(attachment.id, pageIndex) { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(attachment.id, attachment.fileData, isPdf) {
        if (isPdf && attachment.fileData != null) {
            pdfCount = DocumentMedia.renderPdfPageCount(binder, attachment.fileData!!, context.cacheDir)
        }
    }
    LaunchedEffect(attachment.id, attachment.framingData, pageIndex, isPdf, pages.size) {
        isLoading = true
        pageBitmap = loadDisplayedPage(binder, attachment, pages, isPdf, pageIndex, context.cacheDir)
        isLoading = false
    }
    val totalPages = if (isPdf) pdfCount else pages.size.coerceAtLeast(if (attachment.fileData != null) 1 else 0)
    DocumentViewerScaffold(
        attachment = attachment, snap = snap, displayTitle = displayTitle,
        canRotate = !isPdf && pages.isNotEmpty(), pageBitmap = pageBitmap, isLoading = isLoading,
        pageIndex = pageIndex, totalPages = totalPages, errorMessage = errorMessage,
        onBack = router::pop, onPrevious = { if (pageIndex > 0) pageIndex -= 1 },
        onNext = { if (pageIndex + 1 < totalPages) pageIndex += 1 },
        onShare = {
            scope.launch {
                val outcome = DocumentSharer.share(
                    context, toasts, binder, unlockSession, graph.places.share, attachment, snap, Word.app("Trimite").written(),
                )
                if (outcome == DocumentSharer.Outcome.FAILED) {
                    errorMessage = Word.app("Încearcă din nou. Dacă nu merge, verifică dacă telefonul mai are spațiu liber.").written()
                }
            }
        },
        onError = { errorMessage = it },
        saves = saves,
    )
}

@Suppress("LongParameterList", "MaxLineLength")
@Composable
private fun DocumentViewerScaffold(
    attachment: Attachment,
    snap: BinderSnapshot,
    displayTitle: String,
    canRotate: Boolean,
    pageBitmap: ImageBitmap?,
    isLoading: Boolean,
    pageIndex: Int,
    totalPages: Int,
    errorMessage: String?,
    onBack: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onShare: () -> Unit,
    onError: (String?) -> Unit,
    saves: ScreenSaves,
) {
    val binder = LocalOpenBinder.current
    var isRenaming by remember { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf(false) }
    var confirmingCareShare by remember { mutableStateOf(false) }
    val actions = remember(attachment.id, attachment.isArchived, canRotate, pageIndex) {
        buildDocumentActions(
            attachment, canRotate, binder, saves, pageIndex,
            { isRenaming = true }, { confirmingDelete = true }, { onError(it) },
        )
    }
    Column(modifier = Modifier.fillMaxSize().background(DS.colors.background)) {
        DSTopBar(
            title = displayTitle,
            onBack = onBack,
            trailing = {
                DSCompactButton(
                    title = Word.app("Trimite").written(),
                    symbol = DSSymbol.SHARE,
                    onClick = { if (DocumentSharer.needsCare(snap, attachment)) confirmingCareShare = true else onShare() },
                )
                DSMoreActionsToolbar(actions, enabled = !saves.isSaving)
            },
        )
        DocumentViewerBody(attachment, snap, pageBitmap, isLoading, pageIndex, totalPages, onPrevious, onNext) { confirmingDelete = true }
    }
    DocumentViewerOverlays(
        displayTitle = displayTitle, isRenaming = isRenaming, saving = saves.isSaving,
        confirmingCareShare = confirmingCareShare,
        confirmingDelete = confirmingDelete, errorMessage = errorMessage,
        onRenameDismiss = { isRenaming = false },
        onRenameSave = { newTitle -> renameDocument(saves, binder, attachment, newTitle, { isRenaming = false }, onError) },
        onConfirmCareShare = { confirmingCareShare = false; onShare() },
        onDismissCareShare = { confirmingCareShare = false },
        onConfirmDelete = {
            confirmingDelete = false
            deleteDocument(saves, binder, attachment, onError)
        },
        onDismissDelete = { confirmingDelete = false },
        onDismissError = { onError(null) },
    )
}

/** Renames [attachment], with „Anulează”; [renamed] closes the sheet, [onError] says why it didn't. */
@Suppress("LongParameterList")
private fun renameDocument(
    saves: ScreenSaves,
    binder: OpenBinder,
    attachment: Attachment,
    title: String,
    renamed: () -> Unit,
    onError: (String?) -> Unit,
) = saves.run(
    SaveKind.ONCE,
    binder,
    save = { binder.attachments.rename(attachment, title) },
    toast = { receipt -> undoToast(Word.app("Salvează").written(), receipt) },
) { result ->
    result.onSuccess { renamed() }
        .onFailure { onError(SaveFailureWording.message(it, formKept = true)) }
}

/** Deletes [attachment], with „Anulează”, ending its page wherever it is ([ScreenSaves.run]'s `ends`). */
private fun deleteDocument(saves: ScreenSaves, binder: OpenBinder, attachment: Attachment, onError: (String?) -> Unit) =
    saves.run(
        SaveKind.ONCE,
        binder,
        save = { binder.attachments.delete(attachment) },
        ends = AppRoute.Document(attachment.id),
        toast = { receipt -> undoToast(Word.app("Șterge documentul").written(), receipt, tone = DSToastTone.DELETED) },
    ) { result -> result.onFailure { onError(SaveFailureWording.message(it, formKept = false)) } }

@Suppress("LongParameterList")
@Composable
private fun DocumentViewerBody(
    attachment: Attachment,
    snap: BinderSnapshot,
    pageBitmap: ImageBitmap?,
    isLoading: Boolean,
    pageIndex: Int,
    totalPages: Int,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onRequestDelete: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .dsReadableWidth()
            .padding(DSSpace.m),
        verticalArrangement = Arrangement.spacedBy(DSSpace.xl),
    ) {
        if (attachment.isArchived) {
            DSNotice(kind = DSNoticeKind.INFO, title = Word.app("Arhivat").written())
        }
        DocumentPreviewCard(pageBitmap, isLoading, pageIndex, totalPages, onPrevious, onNext)
        DocumentMetadataCard(attachment, snap)
        attachment.extractedText?.takeIf { it.isNotBlank() }?.let { ocrText ->
            Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
                DSSectionHeader(Word.app("Textul citit din document").written())
                DSCard {
                    DSActionValueRow(
                        title = Word.app("Textul citit din document").written(),
                        value = ocrText,
                        action = DSValueAction.COPY,
                        copyKind = Clipboard.Kind.PERSONAL,
                    )
                }
            }
        }
        DSSecondaryButton(
            title = Word.app("Șterge documentul").written(),
            onClick = onRequestDelete,
            symbol = DSSymbol.TRASH,
            role = DSButtonRole.DESTRUCTIVE,
        )
    }
}

@Suppress("LongParameterList", "MaxLineLength")
@Composable
private fun DocumentViewerOverlays(
    displayTitle: String,
    isRenaming: Boolean,
    /** The rename (or another of the page's saves) is running: the sheet takes no edits meanwhile. */
    saving: Boolean,
    confirmingCareShare: Boolean,
    confirmingDelete: Boolean,
    errorMessage: String?,
    onRenameDismiss: () -> Unit,
    onRenameSave: (String) -> Unit,
    onConfirmCareShare: () -> Unit,
    onDismissCareShare: () -> Unit,
    onConfirmDelete: () -> Unit,
    onDismissDelete: () -> Unit,
    onDismissError: () -> Unit,
) {
    DSSheet(visible = isRenaming, onDismissRequest = onRenameDismiss) {
        RenameDocumentSheet(initialTitle = displayTitle, saving = saving, onSave = onRenameSave)
    }
    DSDialog(
        visible = confirmingCareShare,
        title = Word.app("Poza arată numărul întreg al cardului").written(),
        message = Word.app("Trimite-o doar cuiva în care ai încredere. Banca nu îți cere niciodată poza cardului.").written(),
        confirmTitle = Word.app("Trimite").written(),
        dismissTitle = Word.app("Renunță").written(),
        onConfirm = onConfirmCareShare,
        onDismissRequest = onDismissCareShare,
    )
    DSDialog(
        visible = confirmingDelete,
        title = Word.app("Ștergi documentul?").written(),
        message = Word.app("Fișierul se șterge de pe acest telefon. Dacă vrei doar să nu-l mai vezi, mută-l în arhivă.").written(),
        confirmTitle = Word.app("Șterge").written(),
        dismissTitle = Word.app("Păstrează").written(),
        role = DSButtonRole.DESTRUCTIVE,
        onConfirm = onConfirmDelete,
        onDismissRequest = onDismissDelete,
    )
    errorMessage?.let { msg ->
        DSDialog(
            visible = true,
            title = Word.app("Nu am putut salva. Încearcă din nou; dacă tot nu merge, repornește aplicația.").written(),
            message = msg,
            confirmTitle = Word.app("Închide").written(),
            onConfirm = onDismissError,
            onDismissRequest = onDismissError,
        )
    }
}

/**
 * „Rotește”: page [pageIndex] of [attachment] turns a quarter from how it is stored when its turn
 * comes ([SaveKind.IN_ORDER]), so quick taps all count; its „Anulează” takes back that one turn.
 * One way for the document page and a personal document's page alike.
 */
internal fun turnPage(
    saves: ScreenSaves,
    binder: OpenBinder,
    attachment: Attachment,
    pageIndex: Int,
    onError: (String) -> Unit,
) {
    saves.run(
        SaveKind.IN_ORDER,
        binder,
        save = { binder.attachments.turnPage(attachment, pageIndex) },
        toast = { receipt -> undoToast(Word.app("Rotește").written(), receipt) },
    ) { result -> result.onFailure { onError(SaveFailureWording.message(it, formKept = false)) } }
}


@Suppress("LongParameterList")
private fun buildDocumentActions(
    attachment: Attachment,
    canRotate: Boolean,
    binder: OpenBinder,
    saves: ScreenSaves,
    pageIndex: Int,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onError: (String) -> Unit,
): List<DSMoreAction> = buildList {
    add(DSMoreAction(ACTION_RENAME, Word.app("Editează").written(), DSSymbol.EDIT, onClick = onRename))
    if (canRotate) {
        add(
            DSMoreAction(
                id = ACTION_ROTATE,
                title = Word.app("Rotește").written(),
                symbol = DSSymbol.ROTATE,
                onClick = { turnPage(saves, binder, attachment, pageIndex, onError) },
            ),
        )
    }
    add(
        DSMoreAction(
            id = ACTION_ARCHIVE,
            title = if (attachment.isArchived) {
                Word.app("Scoate din arhivă").written()
            } else {
                Word.app("Mută în arhivă").written()
            },
            symbol = DSSymbol.FOLDER,
            onClick = {
                val next = !attachment.isArchived
                val msg = if (next) {
                    Word.app("Mutat în arhivă").written()
                } else {
                    Word.app("Scos din arhivă").written()
                }
                saves.run(
                    SaveKind.ONCE,
                    binder,
                    save = { binder.attachments.setArchived(attachment, next) },
                    toast = { receipt -> undoToast(msg, receipt) },
                ) { result -> result.onFailure { onError(SaveFailureWording.message(it, formKept = false)) } }
            },
        ),
    )
    add(
        DSMoreAction(
            id = ACTION_DELETE,
            title = Word.app("Șterge documentul").written(),
            symbol = DSSymbol.TRASH,
            role = DSButtonRole.DESTRUCTIVE,
            onClick = onDelete,
        ),
    )
}

private suspend fun loadDisplayedPage(
    binder: OpenBinder,
    attachment: Attachment,
    pages: List<com.ar.dosarcusina.store.schema.AttachmentPage>,
    isPdf: Boolean,
    pageIndex: Int,
    cacheDir: java.io.File,
): ImageBitmap? = when {
    isPdf && attachment.fileData != null ->
        DocumentMedia.renderPdfPage(binder, attachment.fileData!!, pageIndex, cacheDir)
    pages.isNotEmpty() -> {
        val digest = pages.getOrNull(pageIndex)?.imageData
        val framing = attachment.keptFraming?.value?.pages?.getOrNull(pageIndex)
        DocumentMedia.loadPageBitmap(binder, digest, framing)
    }
    attachment.fileData != null -> DocumentMedia.loadPageBitmap(binder, attachment.fileData, null)
    else -> null
}

@Composable
private fun DocumentPreviewCard(
    bitmap: ImageBitmap?,
    isLoading: Boolean,
    pageIndex: Int,
    totalPages: Int,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    DSCard {
        Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(PAGE_RATIO)
                    .clip(DSContinuousShape(VIEWER_RADIUS))
                    .background(DS.colors.fill),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    bitmap != null -> Image(
                        bitmap = bitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                    isLoading -> DSDelayedProgress()
                    else -> Column(
                        modifier = Modifier.padding(DSSpace.l),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(DSSpace.s),
                    ) {
                        DSIcon(DSSymbol.DOCUMENT, DS.colors.secondaryLabel, size = DSIconSize.hero)
                        DSText(Word.app("Nu am o previzualizare").written(), DSTextStyle.HEADLINE)
                        DSText(
                            Word.app("Documentul e păstrat, dar nu îl pot arăta aici.").written(),
                            DSTextStyle.SUBHEADLINE,
                            color = DS.colors.secondaryLabel,
                        )
                    }
                }
            }
            if (totalPages > 1) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DSCompactButton(Word.app("Mută mai în față").written(), onPrevious, symbol = DSSymbol.BACK)
                    DSText(
                        Word.app("Pagina %lld din %lld", Word.count(pageIndex + 1), Word.count(totalPages)).written(),
                        DSTextStyle.SUBHEADLINE,
                        numeric = true,
                    )
                    DSCompactButton(Word.app("Mută mai în spate").written(), onNext, symbol = DSSymbol.CHEVRON)
                }
            }
        }
    }
}

@Composable
private fun DocumentMetadataCard(attachment: Attachment, snap: BinderSnapshot) {
    val sectionName = remember(snap, attachment) {
        attachment.asset?.let { snap.row(Tables.assets, it) }?.name
    }
    val docDay = attachment.documentDay
    if (sectionName == null && docDay == null) return
    DSCard(padding = DSSpace.xs) {
        var hasRow = false
        docDay?.let { day ->
            DSReadOnlyValueRow(
                label = Word.app("Data de pe document").written(),
                value = DosarFormat.day(day),
                modifier = Modifier.padding(horizontal = DSSpace.m, vertical = DSSpace.s),
            )
            hasRow = true
        }
        sectionName?.let { name ->
            if (hasRow) DSRowSeparator()
            DSReadOnlyValueRow(
                label = Word.app("Unde e păstrat").written(),
                value = name,
                modifier = Modifier.padding(horizontal = DSSpace.m, vertical = DSSpace.s),
            )
        }
    }
}

@Composable
private fun RenameDocumentSheet(initialTitle: String, saving: Boolean, onSave: (String) -> Unit) {
    var title by remember(initialTitle) { mutableStateOf(initialTitle) }
    DSPinnedActionScaffold(
        action = {
            DSPrimaryButton(
                Word.app("Salvează").written(),
                enabled = title.isNotBlank() && !saving,
                onClick = { onSave(title) },
            )
        },
        saving = saving,
    ) { clearOfBar ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
            .padding(clearOfBar)
                .dsReadableWidth()
                .padding(DSSpace.m),
            verticalArrangement = Arrangement.spacedBy(DSSpace.m),
        ) {
            DSSheetTopBar(title = Word.app("Editează").written(), trailing = { DSCancelButton() })
            DSCard {
                DSTextField(title = Word.app("Nume").written(), value = title, onValueChange = { title = it })
            }
        }
    }
}
