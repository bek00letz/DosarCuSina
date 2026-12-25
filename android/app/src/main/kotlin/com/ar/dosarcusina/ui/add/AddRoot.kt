package com.ar.dosarcusina.ui.add

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ar.dosarcusina.app.ScreenshotStage
import com.ar.dosarcusina.app.capture.CaptureInput
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.media.PictureDecoding
import com.ar.dosarcusina.app.share.CaptureInboxPreviewer
import com.ar.dosarcusina.app.share.InboxItem
import com.ar.dosarcusina.app.share.UnreadableInboxItem
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.locks.BinderLocks
import com.ar.dosarcusina.store.schema.Attachment
import com.ar.dosarcusina.ui.capture.CaptureFlowInput
import com.ar.dosarcusina.ui.capture.CaptureFlowSheet
import com.ar.dosarcusina.ui.capture.CaptureOrigin
import com.ar.dosarcusina.ui.capture.CapturePayload
import com.ar.dosarcusina.ui.capture.CapturePortsRegistry
import com.ar.dosarcusina.ui.capture.LegacyAttachmentInbox
import com.ar.dosarcusina.ui.capture.PhotoFirstCaptureHost
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSButtonRole
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSControl
import com.ar.dosarcusina.ui.ds.DSIcon
import com.ar.dosarcusina.ui.ds.DSIconWell
import com.ar.dosarcusina.ui.ds.DSListRow
import com.ar.dosarcusina.ui.ds.DSNotice
import com.ar.dosarcusina.ui.ds.DSNoticeKind
import com.ar.dosarcusina.ui.ds.DSRowSeparator
import com.ar.dosarcusina.ui.ds.DSSectionHeader
import com.ar.dosarcusina.ui.ds.DSShapes
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSTopBar
import com.ar.dosarcusina.ui.ds.LocalToastCenter
import com.ar.dosarcusina.ui.ds.decorationSize
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import com.ar.dosarcusina.ui.locks.LocalUnlockSession
import com.ar.dosarcusina.ui.locks.UnlockResult
import com.ar.dosarcusina.ui.shell.AddSectionRequest
import com.ar.dosarcusina.ui.shell.DSDialog
import com.ar.dosarcusina.ui.shell.DSSheet
import com.ar.dosarcusina.ui.shell.LocalAppGraph
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.LocalShellSheets
import com.ar.dosarcusina.ui.shell.SaveKind
import com.ar.dosarcusina.ui.shell.ShellSheet
import com.ar.dosarcusina.ui.shell.rememberBinderView
import com.ar.dosarcusina.ui.shell.rememberDraft
import com.ar.dosarcusina.ui.shell.rememberScreenSaves
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Root screen of the Adaugă tab: lets the user attach photos/PDFs into [binder.store.files],
 * shows the calm Phase 5 AI notice, and offers direct manual paths.
 */
@Suppress("LongMethod", "CyclomaticComplexMethod", "MaxLineLength")
@Composable
fun AddRoot() {
    val binder = LocalOpenBinder.current
    val graph = LocalAppGraph.current
    val session = LocalUnlockSession.current
    val sheets = LocalShellSheets.current
    val toasts = LocalToastCenter.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val saves = rememberScreenSaves()
    val (snap, binderLocks) = rememberBinderView()
    val intake = graph.intake
    val shared by intake.state.collectAsState()
    // What waits is read for the locks of the categories it would go to, whether or not they have a
    // section yet: an item of a locked category names nothing until the lock is opened.
    val lockedCategories = remember(snap, binderLocks, shared.previews, shared.items) {
        val keys = snap.all(Tables.templates).map { it.key } +
            snap.all(Tables.assets).map { it.templateKey } +
            shared.previews.values.mapNotNull { it.categoryKey } +
            shared.items.flatMap { it.capture?.headedFor.orEmpty() }
        val locks = BinderLocks.of(snap.all(Tables.templates), keys, binder.locks)
        keys.filter(locks::isLocked).toSet()
    }
    val isUnlocked = session.isUnlocked
    // What De verificat shows while it is on screen counts as seen: opening the app lands here
    // only for what arrived after (InboxLanding).
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val isOnScreen = lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    LaunchedEffect(shared.waiting, isOnScreen) {
        if (isOnScreen) graph.inboxLanding.markSeen(shared.waiting)
    }
    val legacyInbox = remember { LegacyAttachmentInbox() }
    val legacyLeaving by legacyInbox.leaving.collectAsState()
    val legacyWaiting = remember(snap, legacyLeaving) {
        if (LegacyAttachmentInbox.LISTS_UNFILED_ATTACHMENTS) legacyInbox.waiting(snap) else emptyList()
    }
    val hasCamera = remember(context) { CapturePortsRegistry.isCameraAvailable(context) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isOpeningInbox by remember { mutableStateOf(false) }
    // The review being made of what waits, kept in memory through the activity being made again (it
    // holds the page's bytes). After Android closes the app, a waiting item's review opens again from
    // its id, which is saved.
    var inboxCaptureInput by rememberDraft<CaptureFlowInput?>(INBOX_CAPTURE_DRAFT) { null }
    var reopensItem by rememberSaveable { mutableStateOf<String?>(null) }
    var unreadableToRemove by remember { mutableStateOf<UnreadableInboxItem?>(null) }
    // The store screenshots' capture scene (debug builds only): the practice invoice, read as if just picked.
    LaunchedEffect(Unit) {
        if (inboxCaptureInput == null) {
            withContext(Dispatchers.IO) { ScreenshotStage.captureInput(context) }?.let { inboxCaptureInput = it }
        }
    }
    // Comes back when Android closes the app in the background: a file being picked in it arrives.
    var manualMode by rememberSaveable { mutableStateOf<ManualAddMode?>(null) }
    val unreadableFileMessage = Word.app(
        "Fișierul nu se poate deschide. Poate s-a trimis doar pe jumătate; trimite-l din nou.",
    ).written()

    fun removeLegacy(attachment: Attachment) {
        val toast = legacyInbox.dismissalToast(attachment) { doomed ->
            saves.run(SaveKind.IN_ORDER, binder, { deleteIfThere(binder, doomed) }) { result ->
                result.onFailure { errorMessage = SaveFailureWording.message(it, formKept = false) }
            }
        }
        toasts?.show(toast)
    }

    fun openLegacyAttachment(attachment: Attachment) {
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
                        val page = CapturePayload.Images.Page(bytes = bytes, displayName = attachment.fileName)
                        CapturePayload.Images(listOf(page))
                    }
                }
            }
            isOpeningInbox = false
            loaded.onSuccess { payload ->
                // Opened as a copy of its bytes, as before; see CaptureOrigin.Unfiled for the way it should go.
                inboxCaptureInput = CaptureFlowInput(
                    payload = payload,
                    inboxItemTitle = LegacyAttachmentInbox.rowTitle(attachment),
                    origin = CaptureOrigin.Unfiled(attachment.id),
                )
            }.onFailure { err ->
                errorMessage = SaveFailureWording.message(err, formKept = true)
            }
        }
    }

    /** „Șterge” or „Renunță” on a row: out of De verificat, with „Anulează”. */
    fun dismiss(item: InboxItem) {
        val title = InboxWording.title(item, shared.previews[item.id], lockedCategories, isUnlocked)
        toasts?.show(intake.dismissal(item, title))
    }

    /**
     * Opens an item into capture: its review files it, and it leaves De verificat. One of the app's own
     * goes on as it was started; a section gone since is left out, so its reading suggests the place.
     */
    fun openShared(item: InboxItem) {
        if (isOpeningInbox) return
        isOpeningInbox = true
        errorMessage = null
        scope.launch {
            val row = intake.row(item, lockedCategories, isUnlocked)
            val reason = InboxWording.unlockReason(item)
            if (row.isProtected && session.unlock(reason) != UnlockResult.SUCCESS) {
                isOpeningInbox = false
                reopensItem = null
                return@launch
            }
            val loaded = runCatching { withContext(Dispatchers.IO) { intake.payload(item) } }
            isOpeningInbox = false
            loaded.onSuccess { payload ->
                // Opened, so its lock is open: the review names it as it is.
                val title = InboxWording.title(item, shared.previews[item.id], emptySet(), isSessionUnlocked = true)
                reopensItem = item.id.toString()
                val sections = binder.snapshot.value.all(Tables.assets)
                inboxCaptureInput = CaptureFlowInput(
                    payload = payload,
                    preferredAssetId = item.capture?.sectionId?.takeIf { id -> sections.any { it.id == id } },
                    filesAsPersonalDocument = item.capture?.filesAsPersonalDocument == true,
                    inboxItemTitle = title,
                    origin = CaptureOrigin.Shared(item.id),
                )
            }.onFailure { error ->
                reopensItem = null
                // Text too long or not UTF-8 says so; else the files went (another device, the phone's
                // cleanup), and it is read again, set aside.
                errorMessage = (error as? CaptureInput.InputError)?.message ?: unreadableFileMessage
                scope.launch(Dispatchers.IO) { intake.refresh() }
            }
        }
    }

    // Android closed the app while a shared item's review was open: it opens again once the item is
    // read back as waiting (its lock asked again), and not once it has left De verificat.
    LaunchedEffect(shared.waiting, reopensItem) {
        val id = reopensItem?.let { runCatching { UUID.fromString(it) }.getOrNull() } ?: return@LaunchedEffect
        if (inboxCaptureInput != null || isOpeningInbox) return@LaunchedEffect
        shared.waiting.firstOrNull { it.id == id }?.let(::openShared)
    }

    CaptureFlowSheet(
        input = inboxCaptureInput,
        onDismiss = {
            inboxCaptureInput = null
            reopensItem = null
        },
        onRemoveUnfiled = { id ->
            snap.all(Tables.attachments).firstOrNull { it.id == id }?.let(::removeLegacy)
        },
    )

    DSDialog(
        visible = unreadableToRemove != null,
        title = Word.app("Nu am putut deschide ce ai trimis").written(),
        message = Word.app(
            "S-a stricat pe drum sau vine de la o versiune mai nouă a aplicației. Trimite-l din nou din aplicația din care a venit.",
        ).written(),
        confirmTitle = Word.app("Șterge").written(),
        role = DSButtonRole.DESTRUCTIVE,
        onConfirm = {
            unreadableToRemove?.let(intake::remove)
            unreadableToRemove = null
        },
        onDismissRequest = { unreadableToRemove = null },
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
                inbox = SharedInbox(
                    rows = shared.waiting.map { item ->
                        SharedRow(item, intake.row(item, lockedCategories, isUnlocked), shared.thumbnails[item.id])
                    },
                    unreadable = shared.unreadable,
                    onOpen = ::openShared,
                    onDismiss = ::dismiss,
                    onUnreadable = { unreadableToRemove = it },
                ),
                legacyInbox = legacyWaiting,
                errorMessage = errorMessage,
                isBusy = isOpeningInbox,
                hasCamera = hasCamera,
                modifier = Modifier.fillMaxSize().padding(padding),
                onTakePhoto = startCamera,
                onPickImage = startPhotos,
                onPickFile = startFiles,
                onOpenLegacyItem = ::openLegacyAttachment,
                onOpenSection = { sheets?.present(ShellSheet.AddSection(AddSectionRequest())) },
                onOpenDocument = { sheets?.present(ShellSheet.AddPersonalDocument(holderId = null)) },
                onOpenManual = { manualMode = it },
            )
        }
    }
}

/** De verificat's rows and what they do. */
private class SharedInbox(
    val rows: List<SharedRow>,
    val unreadable: List<UnreadableInboxItem>,
    val onOpen: (InboxItem) -> Unit,
    val onDismiss: (InboxItem) -> Unit,
    val onUnreadable: (UnreadableInboxItem) -> Unit,
) {
    val count: Int get() = rows.size + unreadable.size
}

private class SharedRow(val item: InboxItem, val row: InboxWording.Row, val thumbnail: File?)

@Suppress("LongParameterList")
@Composable
private fun AddRootBody(
    inbox: SharedInbox,
    legacyInbox: List<Attachment>,
    errorMessage: String?,
    isBusy: Boolean,
    hasCamera: Boolean,
    modifier: Modifier,
    onTakePhoto: () -> Unit,
    onPickImage: () -> Unit,
    onPickFile: () -> Unit,
    onOpenLegacyItem: (Attachment) -> Unit,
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
        if (inbox.count > 0) {
            SharedInboxCard(inbox = inbox, isBusy = isBusy)
        }
        // The way back, switched off (LegacyAttachmentInbox.LISTS_UNFILED_ATTACHMENTS): always empty.
        if (legacyInbox.isNotEmpty()) {
            InboxAttachmentsCard(inbox = legacyInbox, onOpenItem = onOpenLegacyItem)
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
                val rowTitle = LegacyAttachmentInbox.rowTitle(attachment)
                val subtitle = LegacyAttachmentInbox.receivedLabel(attachment.createdAt)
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

/**
 * De verificat, as on the iPhone: what was started here and not saved, then what other apps shared, each
 * newest first, each row telling what it is and since when, opening its review; a long press offers
 * „Verifică” and „Renunță” or „Șterge”. What couldn't be opened stays at the end, calmly, until it is removed.
 */
@Composable
private fun SharedInboxCard(inbox: SharedInbox, isBusy: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        DSSectionHeader(title = Word.app("De verificat").written(), count = inbox.count)
        DSText(
            InboxWording.subtitle(inbox.rows.map { it.item }),
            DSTextStyle.FOOTNOTE,
            color = DS.colors.secondaryLabel,
        )
    }
    DSCard {
        Column {
            inbox.rows.forEachIndexed { index, shared ->
                if (index > 0) DSRowSeparator()
                SharedItemRow(
                    shared,
                    isBusy,
                    onOpen = { inbox.onOpen(shared.item) },
                    onDismiss = { inbox.onDismiss(shared.item) },
                )
            }
            inbox.unreadable.forEachIndexed { index, item ->
                if (index > 0 || inbox.rows.isNotEmpty()) DSRowSeparator()
                DSListRow(
                    title = Word.app("Nu am putut deschide").written(),
                    subtitle = InboxWording.received(item.setAsideAt),
                    symbol = DSSymbol.WARNING,
                    tint = DS.colors.status.soon,
                    showsChevron = true,
                    modifier = Modifier.clickable { inbox.onUnreadable(item) },
                )
            }
        }
    }
}

@Composable
private fun SharedItemRow(shared: SharedRow, isBusy: Boolean, onOpen: () -> Unit, onDismiss: () -> Unit) {
    var menuOpen by remember { mutableStateOf(false) }
    val hint = if (shared.row.isProtected) {
        Word.app("Deschide după deblocare, ca să verifici și să salvezi.").written()
    } else {
        Word.app("Deschide ca să verifici și să salvezi.").written()
    }
    val removal = InboxWording.removal(shared.item)
    val thumbnail = rememberThumbnail(shared.thumbnail.takeIf { shared.row.showsThumbnail })
    Box {
        DSListRow(
            title = shared.row.title,
            subtitle = shared.row.detail,
            showsChevron = true,
            leading = { SharedItemPicture(thumbnail, shared.row.symbol) },
            trailing = if (shared.item.isPractice) {
                { DSText(Word.app("Exercițiu").written(), DSTextStyle.FOOTNOTE, color = DS.colors.secondaryLabel) }
            } else {
                null
            },
            modifier = Modifier
                .combinedClickable(
                    enabled = !isBusy,
                    onClickLabel = hint,
                    onClick = onOpen,
                    onLongClick = { menuOpen = true },
                )
                .semantics {
                    customActions = listOf(
                        CustomAccessibilityAction(removal) {
                            onDismiss()
                            true
                        },
                    )
                },
        )
        SharedItemMenu(menuOpen, removal, onClose = { menuOpen = false }, onOpen = onOpen, onDismiss = onDismiss)
    }
}

/** The row's first page when it may show one, else its kind's symbol in the same place. */
@Composable
private fun SharedItemPicture(thumbnail: ImageBitmap?, symbol: DSSymbol) {
    if (thumbnail != null) {
        Image(
            bitmap = thumbnail,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(decorationSize(DSControl.iconWell)).clip(DSShapes.control),
        )
    } else {
        DSIconWell(symbol, DS.colors.secondaryLabel)
    }
}

/** A long press on a row: „Verifică” and what takes it out ([removal]), as the iPhone's context menu. */
@Composable
private fun SharedItemMenu(
    open: Boolean,
    removal: String,
    onClose: () -> Unit,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
) {
    DropdownMenu(expanded = open, onDismissRequest = onClose) {
        DropdownMenuItem(
            text = { DSText(Word.app("Verifică").written(), DSTextStyle.BODY) },
            leadingIcon = { DSIcon(DSSymbol.DOCUMENT, DS.colors.label) },
            onClick = {
                onClose()
                onOpen()
            },
        )
        DropdownMenuItem(
            text = { DSText(removal, DSTextStyle.BODY, color = DS.colors.status.overdue) },
            leadingIcon = { DSIcon(DSSymbol.TRASH, DS.colors.status.overdue) },
            onClick = {
                onClose()
                onDismiss()
            },
        )
    }
}

/** Deletes [attachment]; gone already (deleted on another screen meanwhile) is what was asked. */
private fun deleteIfThere(binder: OpenBinder, attachment: Attachment) {
    runCatching { binder.attachments.delete(attachment) }.onFailure { if (it !is NoSuchElementException) throw it }
}

/** A row's first-page picture, read off the main thread from the file kept beside the item. */
@Composable
private fun rememberThumbnail(file: File?): ImageBitmap? {
    var bitmap by remember(file) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(file) {
        bitmap = file?.let { kept ->
            withContext(Dispatchers.IO) {
                PictureDecoding.shown(kept::inputStream, CaptureInboxPreviewer.THUMBNAIL_LONG_EDGE)?.asImageBitmap()
            }
        }
    }
    return bitmap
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

/** The key the review of what waits in De verificat is kept under while the screen is made again. */
private const val INBOX_CAPTURE_DRAFT = "inbox capture"
