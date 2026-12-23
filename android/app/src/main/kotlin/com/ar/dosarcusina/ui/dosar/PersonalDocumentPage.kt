// Personal document page: replacement card, picture pager, values, secrets, older photos.
@file:Suppress("TooManyFunctions")

package com.ar.dosarcusina.ui.dosar

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.catalog.SectionPocket
import com.ar.dosarcusina.core.documents.DocumentTypeCatalog
import com.ar.dosarcusina.core.urgency.DateUrgency
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.locks.BinderLocks
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Attachment
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.schema.keptFraming
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.sections.ChildrenOnDelete
import com.ar.dosarcusina.store.sections.SectionPlaces
import com.ar.dosarcusina.ui.capture.PhotoFirstCaptureHost
import com.ar.dosarcusina.ui.ds.Clipboard
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSActionValueRow
import com.ar.dosarcusina.ui.ds.DSButtonRole
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSCompactButton
import com.ar.dosarcusina.ui.ds.DSContinuousShape
import com.ar.dosarcusina.ui.ds.DSDelayedProgress
import com.ar.dosarcusina.ui.ds.DSExpiryBadge
import com.ar.dosarcusina.ui.ds.DSIcon
import com.ar.dosarcusina.ui.ds.DSIconSize
import com.ar.dosarcusina.ui.ds.DSMoreAction
import com.ar.dosarcusina.ui.ds.DSMoreActionsToolbar
import com.ar.dosarcusina.ui.ds.DSNotice
import com.ar.dosarcusina.ui.ds.DSNoticeKind
import com.ar.dosarcusina.ui.ds.DSPrimaryButton
import com.ar.dosarcusina.ui.ds.DSRowSeparator
import com.ar.dosarcusina.ui.ds.DSSecondaryButton
import com.ar.dosarcusina.ui.ds.DSSectionHeader
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSToastTone
import com.ar.dosarcusina.ui.ds.DSTopBar
import com.ar.dosarcusina.ui.ds.DSValueAction
import com.ar.dosarcusina.ui.ds.LocalToastCenter
import com.ar.dosarcusina.ui.ds.LocalToday
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import com.ar.dosarcusina.ui.locks.LocalUnlockSession
import com.ar.dosarcusina.ui.shell.AppRoute
import com.ar.dosarcusina.ui.shell.DSDialog
import com.ar.dosarcusina.ui.shell.DSSheet
import com.ar.dosarcusina.ui.shell.LocalAppGraph
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.LocalShellRouter
import com.ar.dosarcusina.ui.shell.SaveKind
import com.ar.dosarcusina.ui.shell.ScreenSaves
import com.ar.dosarcusina.ui.shell.showUndo
import com.ar.dosarcusina.ui.shell.undoToast
import kotlinx.coroutines.launch
import java.util.UUID

private const val CARD_PREVIEW_RATIO = 1.58f
private const val ACTION_DOC_MOVE = "move"
private const val ACTION_DOC_DELETE = "delete"
private val PREVIEW_RADIUS = 12.dp

@Suppress("LongMethod")
@Composable
fun PersonalDocumentPage(
    document: Asset,
    template: CategoryTemplate?,
    snap: BinderSnapshot,
    locks: BinderLocks,
    /** The page's saves, the section page's own ([SectionScreen]). */
    saves: ScreenSaves,
) {
    val binder = LocalOpenBinder.current
    val router = LocalShellRouter.current
    val templates = remember(snap) { DosarSnapshotQueries.templatesByKey(snap) }
    val fields = remember(snap, document) { DosarSnapshotQueries.categoryFields(snap, document) }
    val picture = remember(snap, document) { DocumentPageFacts.currentPicture(snap, document) }
    val olderPictures = remember(snap, document) { DocumentPageFacts.olderPictures(snap, document) }
    val replacement = remember(snap, document, templates) {
        DocumentPageFacts.replacement(snap, document, templates)
    }
    val holder = remember(snap, document) {
        document.parent?.let { snap.row(Tables.assets, it) }
    }
    val canMove = remember(snap, document) { SectionPlaces.canMove(snap, document) }

    // Comes back with the page when Android closes the app in the background (SectionScreen).
    var isEditing by rememberSaveable { mutableStateOf(false) }
    var isMoving by remember { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf(false) }
    var activeDialog by rememberSaveable(stateSaver = SectionSheetState.saver) { mutableStateOf(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var captureTargetId by remember(document.id) { mutableStateOf<UUID?>(document.id) }
    val keepsBackSide = remember(document) {
        val docType = document.keptValues.value[DocumentTypeCatalog.builtIn.typeField]?.textValue
        DocumentTypeCatalog.builtIn.keepsBackSide(docType)
    }

    val toolbarActions = remember(canMove) {
        buildList {
            if (canMove) {
                add(
                    DSMoreAction(
                        id = ACTION_DOC_MOVE,
                        title = Word.app("Mută la…").written(),
                        symbol = DSSymbol.FORWARD_CIRCLE,
                        onClick = { isMoving = true },
                    ),
                )
            }
            add(
                DSMoreAction(
                    id = ACTION_DOC_DELETE,
                    title = Word.app("Șterge actul").written(),
                    symbol = DSSymbol.TRASH,
                    role = DSButtonRole.DESTRUCTIVE,
                    onClick = { confirmingDelete = true },
                ),
            )
        }
    }

    PhotoFirstCaptureHost(
        preferredAssetId = captureTargetId,
        filesAsPersonalDocument = true,
        onError = { errorMessage = it },
    ) { openCaptureChooser, _, _, _ ->
        Column(modifier = Modifier.fillMaxSize().background(DS.colors.background)) {
            DSTopBar(
                title = document.name,
                onBack = router::pop,
                trailing = {
                    DSCompactButton(Word.app("Editează").written(), onClick = { isEditing = true })
                    DSMoreActionsToolbar(toolbarActions, enabled = !saves.isSaving)
                },
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .dsReadableWidth()
                    .padding(DSSpace.m),
                verticalArrangement = Arrangement.spacedBy(DSSpace.xl),
            ) {
                replacement?.let { info ->
                    DocumentReplacementCard(
                        info = info,
                        hasSuccessor = DocumentPageFacts.hasSuccessor(snap, document, templates),
                        onAddReplacement = {
                            captureTargetId = holder?.id
                            openCaptureChooser()
                        },
                        onDeleteOld = { confirmingDelete = true },
                    )
                }
                if (picture != null) {
                    DocumentPictureSection(
                        attachment = picture,
                        snap = snap,
                        canAddBackSide = keepsBackSide,
                        onAddBackSide = {
                            captureTargetId = document.id
                            openCaptureChooser()
                        },
                        onError = { errorMessage = it },
                    )
                } else {
                    DocumentPhotoPromptCard(
                        onAddPhoto = {
                            captureTargetId = document.id
                            openCaptureChooser()
                        },
                    )
                }
                DocumentValuesCard(document, fields, snap, locks) { isEditing = true }
                SecretFieldsCard(document, fields) { isEditing = true }
                val otherPockets = template.orderedPockets().filter { it != SectionPocket.DOCUMENTS }
                if (otherPockets.isNotEmpty()) {
                    SectionPocketList(
                        asset = document,
                        template = template,
                        snap = snap,
                        locks = locks,
                        pockets = otherPockets,
                        revealed = emptySet(),
                        onAddition = { add ->
                            handlePocketAddition(add, document, holder?.id, router) { activeDialog = it }
                        },
                        onSeeAll = { pocket -> activeDialog = SectionSheetState.FullList(pocket) },
                        onEditFact = { row ->
                            activeDialog = SectionSheetState.KeyFact(
                                row.id.let { raw -> runCatching { UUID.fromString(raw) }.getOrNull() },
                            )
                        },
                    )
                }
                OlderPicturesCard(olderPictures) { att -> router.push(AppRoute.Document(att.id)) }
                DSSecondaryButton(
                    title = Word.app("Șterge actul").written(),
                    onClick = { confirmingDelete = true },
                    symbol = DSSymbol.TRASH,
                    role = DSButtonRole.DESTRUCTIVE,
                )
            }
        }
    }

    DSSheet(visible = isEditing, onDismissRequest = { isEditing = false }) {
        AssetEditSheet(document, template, snap) { isEditing = false }
    }
    DSSheet(visible = isMoving, onDismissRequest = { isMoving = false }) {
        MoveAssetSheet(document, snap) { isMoving = false }
    }
    SectionAuxiliarySheets(document, snap, locks, activeDialog) { activeDialog = null }

    DSDialog(
        visible = confirmingDelete,
        title = Word.app("Ștergi „%@”?", Word.text(document.name)).written(),
        message = Word.app(
            "Poza actului, ce ai scris despre el și reînnoirea lui se șterg de pe acest telefon.",
        ).written(),
        confirmTitle = Word.app("Șterge").written(),
        dismissTitle = Word.app("Păstrează").written(),
        role = DSButtonRole.DESTRUCTIVE,
        onConfirm = {
            confirmingDelete = false
            saves.run(
                SaveKind.ONCE,
                binder,
                save = { binder.assets.delete(document, ChildrenOnDelete.KEEP) },
                ends = AppRoute.Asset(document.id),
                toast = { receipt ->
                    undoToast(Word.app("Șterge actul").written(), receipt, tone = DSToastTone.DELETED)
                },
            ) { result -> result.onFailure { errorMessage = SaveFailureWording.message(it, formKept = false) } }
        },
        onDismissRequest = { confirmingDelete = false },
    )
    errorMessage?.let { msg ->
        DSDialog(
            visible = true,
            title = Word.app("Nu am putut salva. Încearcă din nou; dacă tot nu merge, repornește aplicația.").written(),
            message = msg,
            confirmTitle = Word.app("Închide").written(),
            onConfirm = { errorMessage = null },
            onDismissRequest = { errorMessage = null },
        )
    }
}

@Composable
private fun DocumentReplacementCard(
    info: DocumentPageFacts.ReplacementInfo,
    hasSuccessor: Boolean,
    onAddReplacement: () -> Unit,
    onDeleteOld: () -> Unit,
) {
    DSCard {
        Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
            DSText(info.title, DSTextStyle.HEADLINE)
            DSText(info.message, DSTextStyle.SUBHEADLINE, color = DS.colors.secondaryLabel)
            if (!hasSuccessor) {
                DSPrimaryButton(
                    title = info.addTitle,
                    onClick = onAddReplacement,
                    symbol = DSSymbol.ADD,
                )
            }
            info.deleteTitle?.let { deleteLabel ->
                DSSecondaryButton(
                    title = deleteLabel,
                    onClick = onDeleteOld,
                    symbol = DSSymbol.TRASH,
                    role = DSButtonRole.DESTRUCTIVE,
                )
            }
        }
    }
}

@Suppress("LongMethod", "MaxLineLength")
@Composable
private fun DocumentPictureSection(
    attachment: Attachment,
    snap: BinderSnapshot,
    canAddBackSide: Boolean,
    onAddBackSide: () -> Unit,
    onError: (String) -> Unit,
) {
    val binder = LocalOpenBinder.current
    val graph = LocalAppGraph.current
    val unlockSession = LocalUnlockSession.current
    val router = LocalShellRouter.current
    val toasts = LocalToastCenter.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pages = remember(snap, attachment) { DosarSnapshotQueries.pagesOf(snap, attachment) }
    val isPdf = remember(attachment) { DocumentPageFacts.isPdf(attachment) }
    var selectedPage by remember(attachment.id) { mutableIntStateOf(0) }
    var previewBitmap by remember(attachment.id, selectedPage, attachment.framingData) {
        mutableStateOf<ImageBitmap?>(null)
    }
    var isLoading by remember(attachment.id, selectedPage) { mutableStateOf(true) }
    var confirmingCareShare by remember { mutableStateOf(false) }

    val totalPages = pages.size
    val pageNames = remember(totalPages) { DocumentPageFacts.pageNames(totalPages) }

    LaunchedEffect(attachment.id, attachment.framingData, selectedPage, pages.size) {
        isLoading = true
        previewBitmap = if (isPdf && attachment.fileData != null) {
            DocumentMedia.renderPdfPage(binder, attachment.fileData!!, selectedPage, context.cacheDir)
        } else {
            val digest = pages.getOrNull(selectedPage)?.imageData ?: attachment.fileData
            val framing = attachment.keptFraming?.value?.pages?.getOrNull(selectedPage)
            DocumentMedia.loadPageBitmap(binder, digest, framing)
        }
        isLoading = false
    }

    fun launchShare() {
        scope.launch {
            val outcome = DocumentSharer.share(
                context = context,
                toasts = toasts,
                binder = binder,
                session = unlockSession,
                shareFolder = graph.places.share,
                attachment = attachment,
                snap = snap,
                chooserTitle = Word.app("Trimite actul").written(),
            )
            if (outcome == DocumentSharer.Outcome.FAILED) {
                onError(
                    Word.app("Încearcă din nou. Dacă nu merge, verifică dacă telefonul mai are spațiu liber.").written(),
                )
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        DSSectionHeader(Word.app("Poza actului").written())
        DSCard {
            Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(CARD_PREVIEW_RATIO)
                        .clip(DSContinuousShape(PREVIEW_RADIUS))
                        .background(DS.colors.fill)
                        .clickable { router.push(AppRoute.Document(attachment.id)) },
                    contentAlignment = Alignment.Center,
                ) {
                    val bmp = previewBitmap
                    when {
                        bmp != null -> Image(
                            bitmap = bmp,
                            contentDescription = Word.app("Poza actului").written(),
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize(),
                        )
                        isLoading -> DSDelayedProgress()
                        else -> DSIcon(DSSymbol.DOCUMENT, DS.colors.secondaryLabel, size = DSIconSize.hero)
                    }
                }
                if (pageNames != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(DSSpace.s)) {
                        pageNames.forEachIndexed { idx, label ->
                            if (selectedPage == idx) {
                                DSPrimaryButton(label, onClick = {}, modifier = Modifier.weight(1f))
                            } else {
                                DSSecondaryButton(label, onClick = { selectedPage = idx }, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(DSSpace.s)) {
                    DSPrimaryButton(
                        title = Word.app("Trimite").written(),
                        onClick = {
                            if (DocumentSharer.needsCare(snap, attachment)) {
                                confirmingCareShare = true
                            } else {
                                launchShare()
                            }
                        },
                        symbol = DSSymbol.SHARE,
                        modifier = Modifier.weight(1f),
                    )
                    if (!isPdf && pages.isNotEmpty()) {
                        DSSecondaryButton(
                            title = Word.app("Rotește").written(),
                            onClick = {
                                runCatching { binder.attachments.turnPage(attachment, selectedPage) }
                                    .onSuccess { receipt ->
                                        toasts?.showUndo(Word.app("Rotește").written(), receipt)
                                    }
                                    .onFailure { onError(SaveFailureWording.message(it, formKept = false)) }
                            },
                            symbol = DSSymbol.ROTATE,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                DocumentBackSidePrompt(
                    visible = !isPdf && canAddBackSide && totalPages <= 1,
                    onAddBackSide = onAddBackSide,
                )
            }
        }
    }

    DSDialog(
        visible = confirmingCareShare,
        title = Word.app("Poza arată numărul întreg al cardului").written(),
        message = Word.app("Trimite-o doar cuiva în care ai încredere. Banca nu îți cere niciodată poza cardului.").written(),
        confirmTitle = Word.app("Trimite").written(),
        dismissTitle = Word.app("Renunță").written(),
        onConfirm = {
            confirmingCareShare = false
            launchShare()
        },
        onDismissRequest = { confirmingCareShare = false },
    )
}

@Composable
private fun DocumentBackSidePrompt(
    visible: Boolean,
    onAddBackSide: () -> Unit,
) {
    if (!visible) return
    DSSecondaryButton(
        title = Word.app("Adaugă spatele").written(),
        onClick = onAddBackSide,
        symbol = DSSymbol.CAMERA,
    )
    DSText(
        text = Word.app("Ai și o poză cu spatele? Acolo e codul care confirmă datele.").written(),
        style = DSTextStyle.FOOTNOTE,
        color = DS.colors.secondaryLabel,
    )
}

@Suppress("MaxLineLength")
@Composable
private fun DocumentPhotoPromptCard(onAddPhoto: () -> Unit) {
    DSCard {
        Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
            DSText(Word.app("Adaugă poza actului").written(), DSTextStyle.HEADLINE)
            DSText(
                Word.app("Cu poza la îndemână nu mai cauți actul prin casă. Ce citesc din ea completez aici.").written(),
                DSTextStyle.SUBHEADLINE,
                color = DS.colors.secondaryLabel,
            )
            DSPrimaryButton(
                title = Word.app("Adaugă poza actului").written(),
                onClick = onAddPhoto,
                symbol = DSSymbol.CAMERA,
            )
        }
    }
}

@Suppress("MaxLineLength")
@Composable
private fun DocumentValuesCard(
    document: Asset,
    fields: List<com.ar.dosarcusina.archive.v3.FieldDefinition>,
    snap: BinderSnapshot,
    locks: BinderLocks,
    onEdit: () -> Unit,
) {
    val rows = remember(document.keptValues, fields) {
        DocumentPageFacts.rows(document.keptValues.value, fields)
    }
    val copyKind = DocumentPageFacts.copyKind(
        isPersonalDocument = true,
        isLockedCategory = locks.isLocked(document.templateKey),
    )
    val today = LocalToday.current.day
    val deadlines = remember(snap, locks) { DosarSnapshotQueries.deadlines(snap, locks) }
    val expiry = remember(document.keptValues, fields) { AssetFacts.expiry(document.keptValues.value, fields) }
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        DSSectionHeader(Word.app("Date de pe act").written())
        DSCard(padding = DSSpace.xs) {
            if (rows.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(DSSpace.m),
                    verticalArrangement = Arrangement.spacedBy(DSSpace.s),
                ) {
                    DSText(
                        Word.app("Nu am încă date de pe act. Le poți scrie din Editează sau din poza actului.").written(),
                        DSTextStyle.SUBHEADLINE,
                        color = DS.colors.secondaryLabel,
                    )
                    DSSecondaryButton(Word.app("Editează").written(), onClick = onEdit, symbol = DSSymbol.EDIT)
                }
            } else {
                rows.forEachIndexed { idx, row ->
                    if (idx > 0) DSRowSeparator()
                    val rule = if (row.isExpiry && expiry != null) {
                        DateUrgency.rule(expiry, deadlines.filter { it.sectionId == document.id })
                    } else {
                        null
                    }
                    val badge: (@Composable () -> Unit)? = if (expiry != null && rule != null) {
                        { DSExpiryBadge(rule.urgency(expiry, today), today.daysTo(expiry), today = today) }
                    } else {
                        null
                    }
                    DSActionValueRow(
                        title = row.label,
                        value = row.text,
                        action = DSValueAction.COPY,
                        copyKind = copyKind,
                        badge = badge,
                        modifier = Modifier.padding(horizontal = DSSpace.m, vertical = DSSpace.s),
                    )
                }
            }
        }
    }
}

@Composable
private fun OlderPicturesCard(pictures: List<Attachment>, onOpen: (Attachment) -> Unit) {
    if (pictures.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        DSSectionHeader(Word.app("Poze mai vechi").written(), count = pictures.size)
        DSCard(padding = DSSpace.xs) {
            pictures.forEachIndexed { idx, pic ->
                if (idx > 0) DSRowSeparator()
                AttachmentRow(pic) { onOpen(pic) }
            }
        }
    }
}
