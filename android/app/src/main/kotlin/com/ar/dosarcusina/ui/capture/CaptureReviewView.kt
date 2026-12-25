@file:Suppress("TooManyFunctions", "LongMethod", "MaxLineLength")

package com.ar.dosarcusina.ui.capture

import android.content.Context
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ar.dosarcusina.app.ai.AIProvider
import com.ar.dosarcusina.app.ai.AISettingsStore
import com.ar.dosarcusina.app.drafts.FormDrafts
import com.ar.dosarcusina.app.media.PictureDecoding
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.core.capture.CaptureAlternative
import com.ar.dosarcusina.core.capture.CaptureAlternativeSource
import com.ar.dosarcusina.core.capture.CaptureCardMask
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.capture.CaptureNotice
import com.ar.dosarcusina.core.capture.CaptureTier
import com.ar.dosarcusina.core.capture.CaptureValue
import com.ar.dosarcusina.core.capture.ModelFieldFormat
import com.ar.dosarcusina.core.capture.ModelQuestions
import com.ar.dosarcusina.core.readings.LowerReadingAnswer
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.MeasurementUnit
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.templates.behavior
import com.ar.dosarcusina.store.templates.byKey
import com.ar.dosarcusina.ui.add.PickedFileStorage
import com.ar.dosarcusina.ui.dosar.DocumentMedia
import com.ar.dosarcusina.ui.drafts.CaptureReviewKept
import com.ar.dosarcusina.ui.drafts.FormDraft
import com.ar.dosarcusina.ui.drafts.FormDraftColumn
import com.ar.dosarcusina.ui.drafts.KeepsDraft
import com.ar.dosarcusina.ui.drafts.rememberFormDraft
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSAdaptiveStack
import com.ar.dosarcusina.ui.ds.DSAnimatedVisibility
import com.ar.dosarcusina.ui.ds.DSButtonRole
import com.ar.dosarcusina.ui.ds.DSCancelButton
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSCheckRow
import com.ar.dosarcusina.ui.ds.DSChoiceField
import com.ar.dosarcusina.ui.ds.DSCompactButton
import com.ar.dosarcusina.ui.ds.DSContinuousShape
import com.ar.dosarcusina.ui.ds.DSControl
import com.ar.dosarcusina.ui.ds.DSDateField
import com.ar.dosarcusina.ui.ds.DSDelayedProgress
import com.ar.dosarcusina.ui.ds.DSDiscardGuard
import com.ar.dosarcusina.ui.ds.DSExamplePrompt
import com.ar.dosarcusina.ui.ds.DSHairline
import com.ar.dosarcusina.ui.ds.DSIcon
import com.ar.dosarcusina.ui.ds.DSIconSize
import com.ar.dosarcusina.ui.ds.DSLinkButton
import com.ar.dosarcusina.ui.ds.DSListRow
import com.ar.dosarcusina.ui.ds.DSMoneyField
import com.ar.dosarcusina.ui.ds.DSNotice
import com.ar.dosarcusina.ui.ds.DSNoticeKind
import com.ar.dosarcusina.ui.ds.DSNumberField
import com.ar.dosarcusina.ui.ds.DSPinnedActionScaffold
import com.ar.dosarcusina.ui.ds.DSPrimaryButton
import com.ar.dosarcusina.ui.ds.DSReadingPrompt
import com.ar.dosarcusina.ui.ds.DSRowSeparator
import com.ar.dosarcusina.ui.ds.DSSecondaryButton
import com.ar.dosarcusina.ui.ds.DSSectionHeader
import com.ar.dosarcusina.ui.ds.DSSheetTopBar
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextField
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.LocalToastCenter
import com.ar.dosarcusina.ui.ds.LocalToday
import com.ar.dosarcusina.ui.ds.OtherAppTask
import com.ar.dosarcusina.ui.ds.OtherApps
import com.ar.dosarcusina.ui.ds.dsAnimateContentSize
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import com.ar.dosarcusina.ui.ds.rememberOtherAppLauncher
import com.ar.dosarcusina.ui.locks.LocalUnlockSession
import com.ar.dosarcusina.ui.locks.SectionRowGate
import com.ar.dosarcusina.ui.locks.UnlockResult
import com.ar.dosarcusina.ui.shell.DSSheet
import com.ar.dosarcusina.ui.shell.FormOutcome
import com.ar.dosarcusina.ui.shell.LocalAppGraph
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.attempting
import com.ar.dosarcusina.ui.shell.rememberBinderView
import com.ar.dosarcusina.ui.upcoming.ReminderPermissionExplanation
import com.ar.dosarcusina.ui.upcoming.rememberReminderPermissionGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigDecimal

private val THUMB_WIDTH = 64.dp
private val THUMB_HEIGHT = 84.dp
private val THUMB_RADIUS = 10.dp
private const val FULL_PAGE_RATIO = 0.72f

/** Ordered notice items shown on [CaptureReviewView]. */
private sealed interface ReviewNotice {
    data object AskToSend : ReviewNotice
    data class BackPage(val isReading: Boolean, val error: String?) : ReviewNotice
    data object CheckNumbers : ReviewNotice
    data class CloudFailed(val message: String) : ReviewNotice
    data object HardToRead : ReviewNotice
    data class PagesTruncated(val readPages: Int) : ReviewNotice

    companion object {
        fun build(
            asksToSend: Boolean,
            asksForBackPage: Boolean,
            readingBackPage: Boolean,
            backPageError: String?,
            notices: List<CaptureNotice>,
            cloudMessage: String?,
        ): List<ReviewNotice> = buildList {
            if (asksToSend) add(AskToSend)
            if (asksForBackPage) add(BackPage(readingBackPage, backPageError))
            if (CaptureNotice.MachineReadableZoneUnverified in notices) add(CheckNumbers)
            if (!cloudMessage.isNullOrBlank()) add(CloudFailed(cloudMessage))
            if (CaptureNotice.LittleTextRecognized in notices) add(HardToRead)
            notices.filterIsInstance<CaptureNotice.PagesTruncated>().firstOrNull()?.let {
                add(PagesTruncated(it.readPages))
            }
        }
    }
}

/**
 * The confirm step of capture: what the document is, the values read from it (uncertain ones
 * marked with `Verifică` and alternative chips), where it goes, and the reminder it sets.
 */
@Suppress("CyclomaticComplexMethod")
@Composable
fun CaptureReviewView(
    draft: CaptureReviewDraft,
    review: CaptureReviewState,
    previewPages: List<ByteArray>,
    onReadWithCloud: (() -> Unit)?,
    rereading: CaptureReread?,
    readAgainError: String?,
    cloudFailureMessage: String?,
    asksToSendToProvider: Boolean,
    onAnswerSending: ((Boolean) -> Unit)?,
    onRemoveFromInbox: (() -> Unit)?,
    onClose: (CaptureFlowResult) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val (snap, _) = rememberBinderView()
    val onReviewChange = draft::change
    val processingPort = draft.processingPort
    val filingPort = draft.filingPort
    val aiSettings = draft.aiSettings
    val canAddPages = draft.addsPages
    val session = LocalUnlockSession.current
    val templatesByKey = remember(snap) { snap.all(Tables.templates).byKey() }
    val assets = remember(snap) { snap.all(Tables.assets) }
    val today = LocalToday.current.day
    val plan = remember(review, snap, today) { filingPort.plan(review, snap, today) }

    var isPickingDestination by remember { mutableStateOf(false) }
    var isShowingPages by remember { mutableStateOf(false) }
    var isPickingBackCamera by remember { mutableStateOf(false) }
    // This screen's step before the save (Face ID): made again meanwhile, the new screen starts without it.
    var preparing by remember { mutableStateOf(false) }
    val isSaving = preparing || draft.saves.isSaving
    var showsEveryNotice by remember { mutableStateOf(false) }
    // The person's changes, kept with the document while it waits in De verificat, wherever it came from.
    val kept = rememberFormDraft(draft.unsaved.draftKey(FormDrafts.Form.CAPTURE_REVIEW), CaptureReviewKept.codec)
    KeepsDraft(
        kept,
        FormDraft.Shown(
            value = remember(review) { CaptureReviewKept.of(review) },
            hasChanges = review.hasPersonsChanges && draft.unsaved.isWaiting,
            kept = { it.kept(review.kind) },
            putBack = draft::putBack,
            hasTyped = review.hasPersonsChanges,
        ),
    )
    draft.saves.Outcome { outcome ->
        if (outcome is FormOutcome.Saved) kept.finish()
        draft.took(outcome, onClose)
    }

    val scrollState = rememberScrollState()
    val backPhotosLauncher = rememberOtherAppLauncher(
        OtherAppTask.PHOTOS,
        ActivityResultContracts.GetMultipleContents(),
    ) { uris -> draft.addPicked(uris) }

    /**
     * „Salvează”: first, while this screen is here, the locks the filing goes through, opened with Face
     * ID; made again meanwhile, that step stops, says nothing, and the review can save. Then the filing
     * itself, once, kept through the activity being made again ([CaptureReviewDraft.file]).
     */
    fun performSave(lowerReading: LowerReadingAnswer? = null) {
        if (isSaving) return
        preparing = true
        val tapped = review
        // Started at once, so the tapped review's pages are the save's before anything else can run.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            draft.startSaving(tapped)
            val payload = draft.coordinator.currentPayload ?: draft.input.payload
            val prepared = try {
                attempting {
                    filingPort.prepare(tapped, payload) {
                        session.isUnlocked || withContext(Dispatchers.Main) {
                            session.unlock(CaptureReviewWording.openToSave)
                        } == UnlockResult.SUCCESS
                    }
                }
            } catch (gone: CancellationException) {
                // The screen went (made again, closed): the pages go back to the review.
                draft.notSaved()
                throw gone
            }
            preparing = false
            prepared.onSuccess { draft.file(it, lowerReading) }.onFailure(draft::notSaved)
        }
    }

    // A paper that makes or moves a deadline reminds: the first one explains the notification question first.
    val permissionGate = rememberReminderPermissionGate()
    ReminderPermissionExplanation(permissionGate)
    DSDiscardGuard(
        hasChanges = review.hasPersonsChanges && !isSaving,
        message = if (onRemoveFromInbox != null) CaptureReviewWording.discardFromInbox else null,
    )
    DSExamplePrompt(
        question = draft.exampleQuestion,
        onDismiss = { draft.exampleQuestion = null },
        onKeep = { performSave() },
    )
    DSReadingPrompt(
        question = draft.readingQuestion,
        onDismiss = { draft.readingQuestion = null },
        onAnswer = { performSave(it) },
    )

    Column(modifier = Modifier.fillMaxSize().background(DS.colors.background)) {
        DSSheetTopBar(
            title = CaptureReviewWording.title,
            cancelTitle = if (onRemoveFromInbox != null) CaptureReviewWording.later else Word.app("Renunță").written(),
            trailing = if (onRemoveFromInbox != null) {
                {
                    DSCompactButton(
                        title = CaptureReviewWording.removeFromInbox,
                        symbol = DSSymbol.TRASH,
                        onClick = { if (!isSaving) onRemoveFromInbox() },
                    )
                }
            } else {
                null
            },
        )
        DSPinnedActionScaffold(
            modifier = Modifier.weight(1f),
            action = {
                DSPrimaryButton(
                    title = CaptureReviewWording.save,
                    symbol = DSSymbol.DONE,
                    enabled = !isSaving,
                    onClick = { permissionGate.beforeSaving(reminds = plan.schedulesReminder) { performSave() } },
                )
            },
            note = draft.saveError?.let { msg ->
                { DSNotice(DSNoticeKind.ERROR, CaptureReviewWording.notSaved, message = msg) }
            },
        ) { innerPadding ->
            FormDraftColumn(
                draft = kept,
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(innerPadding)
                    .padding(DSSpace.m)
                    .dsReadableWidth()
                    .dsAnimateContentSize(),
                spacing = DSSpace.xl,
            ) {
                ReviewSummaryCard(
                    review = review,
                    previewPages = previewPages,
                    assets = assets,
                    templatesByKey = templatesByKey,
                    plan = plan,
                    cloudProvider = aiSettings.provider,
                    onOpenPages = { isShowingPages = true },
                    onChooseKind = { newKind, alt ->
                        onReviewChange(review.choosingKind(newKind, alt, processingPort, filingPort, snap))
                    },
                    onPickDestination = { isPickingDestination = true },
                    onNewAssetNameChange = { onReviewChange(review.copy(newAssetName = it)) },
                    onToggleRemindsToPay = { onReviewChange(review.copy(remindsToPay = it)) },
                    onToggleDirectDebit = { onReviewChange(review.copy(turnsOnDirectDebit = it)) },
                    onScrollToDeadline = {
                        scope.launch { scrollState.animateScrollTo(scrollState.maxValue / 2) }
                    },
                )

                val notices = ReviewNotice.build(
                    asksToSend = asksToSendToProvider && onAnswerSending != null,
                    asksForBackPage = review.asksForBackPage,
                    readingBackPage = rereading == CaptureReread.PAGES,
                    backPageError = draft.backError ?: if (rereading == null) readAgainError else null,
                    notices = review.result.notices,
                    cloudMessage = cloudFailureMessage,
                )
                if (notices.isNotEmpty()) {
                    ReviewNoticesSection(
                        notices = notices,
                        cloudProvider = aiSettings.provider,
                        showsAll = showsEveryNotice,
                        canAddPages = canAddPages,
                        onExpandAll = { showsEveryNotice = true },
                        onAnswerSending = onAnswerSending,
                        onCameraBack = { isPickingBackCamera = true },
                        onPhotosBack = { backPhotosLauncher.launch(PickedFileStorage.IMAGE_MIME_TYPE) },
                    )
                }

                ReviewFieldsSection(
                    review = review,
                    cloudProvider = aiSettings.provider,
                    onReviewChange = onReviewChange,
                )

                if (review.photoIsOnRequest) {
                    KeepPhotoChoice(
                        keepsPhoto = review.keepsPhotoOnRequest,
                        onKeepsPhotoChange = { onReviewChange(review.copy(keepsPhotoOnRequest = it)) },
                        kind = review.kind,
                    )
                }

                ReviewReadingOffer(
                    review = review,
                    aiSettings = aiSettings,
                    rereading = rereading,
                    asksToSendToProvider = asksToSendToProvider,
                    onReadWithCloud = onReadWithCloud,
                )
            }
        }
    }

    DSSheet(visible = isPickingDestination, onDismissRequest = { isPickingDestination = false }) {
        CaptureDestinationPickerSheet(
            title = CaptureNounWording.wherePutWords(review.kind.profile.noun),
            destination = review.destination,
            assets = assets,
            templatesByKey = templatesByKey,
            onChoose = { dest ->
                onReviewChange(review.choosingPlace(dest))
                isPickingDestination = false
            },
            onDismiss = { isPickingDestination = false },
        )
    }

    DSSheet(visible = isShowingPages, onDismissRequest = { isShowingPages = false }) {
        CapturePagesPreviewSheet(
            pages = previewPages,
            onDismiss = { isShowingPages = false },
        )
    }

    DSSheet(visible = isPickingBackCamera, onDismissRequest = { isPickingBackCamera = false }) {
        CapturePortsRegistry.cameraPreviewSlot.Content(
            onPagesCaptured = { captured ->
                isPickingBackCamera = false
                if (captured.isNotEmpty() && canAddPages) {
                    draft.addPages(CapturePayload.Images(captured.map { CapturePayload.Images.Page(it, true) }))
                }
            },
            onCancel = { isPickingBackCamera = false },
            onError = { msg ->
                isPickingBackCamera = false
                draft.backError = msg
            },
        )
    }
}

@Suppress("CyclomaticComplexMethod")
@Composable
private fun ReviewSummaryCard(
    review: CaptureReviewState,
    previewPages: List<ByteArray>,
    assets: List<Asset>,
    templatesByKey: Map<String, CategoryTemplate>,
    plan: CaptureFilingPlanSummary,
    cloudProvider: AIProvider,
    onOpenPages: () -> Unit,
    onChooseKind: (CaptureDocumentKind, CaptureAlternative<CaptureDocumentKind>?) -> Unit,
    onPickDestination: () -> Unit,
    onNewAssetNameChange: (String) -> Unit,
    onToggleRemindsToPay: (Boolean) -> Unit,
    onToggleDirectDebit: (Boolean) -> Unit,
    onScrollToDeadline: () -> Unit,
) {
    var kindMenuOpen by remember { mutableStateOf(false) }
    val thumbEdge = with(LocalDensity.current) { maxOf(THUMB_WIDTH, THUMB_HEIGHT).roundToPx() }
    val thumb = rememberPagePicture(previewPages.firstOrNull(), thumbEdge)

    DSCard {
        Column(verticalArrangement = Arrangement.spacedBy(DSSpace.m)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(DSSpace.s),
                verticalAlignment = Alignment.Top,
            ) {
                Box(
                    modifier = Modifier
                        .size(width = THUMB_WIDTH, height = THUMB_HEIGHT)
                        .clip(DSContinuousShape(THUMB_RADIUS))
                        .background(DS.colors.fill)
                        .clickable(enabled = previewPages.isNotEmpty(), onClick = onOpenPages)
                        .semantics { contentDescription = CaptureReviewWording.seeLarge },
                    contentAlignment = Alignment.Center,
                ) {
                    when (thumb) {
                        is PagePicture.Shown -> Image(
                            bitmap = thumb.bitmap,
                            contentDescription = CaptureReviewWording.seeLarge,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        PagePicture.Unreadable ->
                            DSIcon(DSSymbol.DOCUMENT, DS.colors.secondaryLabel, size = DSIconSize.large)
                        // Its place is held, filled, until the picture arrives.
                        PagePicture.Reading -> Unit
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(DSSpace.xxs)) {
                    DSText(CaptureMapping.kindTitle(review.kind), DSTextStyle.TITLE)
                    Box {
                        DSLinkButton(
                            title = CaptureReviewWording.notThis,
                            onClick = { kindMenuOpen = true },
                        )
                        DropdownMenu(expanded = kindMenuOpen, onDismissRequest = { kindMenuOpen = false }) {
                            CaptureDocumentKind.entries.forEach { kind ->
                                DropdownMenuItem(
                                    text = { DSText(CaptureMapping.kindTitle(kind), DSTextStyle.BODY) },
                                    trailingIcon = if (kind == review.kind) {
                                        { DSIcon(DSSymbol.DONE, DS.colors.accent) }
                                    } else {
                                        null
                                    },
                                    onClick = {
                                        kindMenuOpen = false
                                        onChooseKind(kind, null)
                                    },
                                )
                            }
                        }
                    }
                    review.kindAlternatives.forEach { alt ->
                        val kindLabel = CaptureMapping.kindTitle(alt.value)
                        val note = when (alt.source) {
                            CaptureAlternativeSource.Phone -> CaptureReviewWording.phoneSawKind(kindLabel)
                            CaptureAlternativeSource.CloudModel -> CaptureReviewWording.readBy(cloudProvider, kindLabel)
                            is CaptureAlternativeSource.Checked -> CaptureReviewWording.checkedKind(kindLabel)
                        }
                        CaptureAlternativeNote(text = note) { onChooseKind(alt.value, alt) }
                    }
                    val tierNote = if (review.usedCloudModel) {
                        CaptureReviewWording.readWithProvider(cloudProvider.shortName)
                    } else {
                        CaptureReviewWording.readOnPhone
                    }
                    DSText(tierNote, DSTextStyle.FOOTNOTE, color = DS.colors.secondaryLabel)
                }
            }

            DSHairline()
            ReviewDestinationPart(
                review = review,
                assets = assets,
                templatesByKey = templatesByKey,
                onPickDestination = onPickDestination,
                onNewAssetNameChange = onNewAssetNameChange,
            )

            val reminderText = plan.reminderSummary
            if (reminderText != null || review.kind.profile.isBill) {
                DSHairline()
                Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
                    DSText(
                        CaptureReviewWording.whenHeading,
                        DSTextStyle.CAPTION_EMPHASIZED,
                        Modifier.semantics { heading() },
                        color = DS.colors.secondaryLabel,
                    )
                    if (reminderText != null) {
                        val hasDeadlineField = review.kind.profile.deadlineField?.let { key ->
                            review.visibleFields.any { it.key == key }
                        } == true
                        DSListRow(
                            title = reminderText,
                            symbol = DSSymbol.CALENDAR,
                            modifier = if (hasDeadlineField) Modifier.clickable(onClick = onScrollToDeadline) else Modifier,
                            trailing = if (hasDeadlineField) {
                                {
                                    DSText(
                                        CaptureReviewWording.changeDay,
                                        DSTextStyle.SUBHEADLINE,
                                        color = DS.colors.accent,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            } else {
                                null
                            },
                        )
                    }
                    val directDebitStmt = review.value(CaptureFieldKeys.DIRECT_DEBIT)?.text
                    if (directDebitStmt != null && review.kind.profile.filing == com.ar.dosarcusina.core.capture.CaptureFiling.SUBSCRIPTION) {
                        DSCheckRow(
                            title = CaptureReviewWording.directDebit,
                            subtitle = CaptureNounWording.directDebitWords(
                                review.kind.profile.noun,
                                directDebitStmt,
                            ),
                            isOn = review.turnsOnDirectDebit,
                            onToggle = onToggleDirectDebit,
                        )
                    }
                    if (review.kind.profile.isBill && review.reminderDay != null && !review.turnsOnDirectDebit) {
                        DSCheckRow(
                            title = CaptureNounWording.remindToPayWords(review.kind.profile.noun),
                            isOn = review.remindsToPay,
                            onToggle = onToggleRemindsToPay,
                        )
                    }
                    DSText(
                        CaptureReviewWording.changeLater,
                        DSTextStyle.FOOTNOTE,
                        color = DS.colors.secondaryLabel,
                    )
                }
            }
        }
    }
}

@Composable
private fun ReviewDestinationPart(
    review: CaptureReviewState,
    assets: List<Asset>,
    templatesByKey: Map<String, CategoryTemplate>,
    onPickDestination: () -> Unit,
    onNewAssetNameChange: (String) -> Unit,
) {
    val placeTitle: String
    val placeSubtitle: String
    val symbol: DSSymbol
    var newNameTitle: String? = null

    when (val dest = review.destination) {
        CaptureDestination.None -> {
            placeTitle = CaptureReviewWording.keepOnly
            placeSubtitle = CaptureReviewWording.foundInSearch
            symbol = DSSymbol.FOLDER
        }
        is CaptureDestination.ExistingAsset -> {
            val asset = assets.firstOrNull { it.id == dest.assetId }
            val tpl = asset?.let { templatesByKey[it.templateKey] }
            placeTitle = asset?.name ?: CaptureReviewWording.sectionGone
            placeSubtitle = if (tpl?.behavior?.role == Role.HOLDER) {
                CaptureReviewWording.withPersonsDocuments
            } else {
                tpl?.name.orEmpty()
            }
            symbol = DSSymbol.of(asset?.symbolOverride ?: tpl?.symbol)
        }
        is CaptureDestination.NewAsset -> {
            val tpl = templatesByKey[dest.templateKey]
            val role = tpl?.behavior?.role
            if (role == Role.HOLDER) {
                placeTitle = CaptureReviewWording.newPerson(review.newAssetName)
                placeSubtitle = CaptureReviewWording.addedToDocuments
                symbol = DSSymbol.PERSON_CIRCLE
                newNameTitle = CaptureReviewWording.personName
            } else {
                placeTitle = CaptureReviewWording.newSection(tpl?.name ?: dest.templateKey)
                placeSubtitle = CaptureReviewWording.madeWhenSaved
                symbol = DSSymbol.of(tpl?.symbol)
                newNameTitle = CaptureReviewWording.newSectionName
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        DSText(
            CaptureNounWording.wherePutWords(review.kind.profile.noun),
            DSTextStyle.CAPTION_EMPHASIZED,
            Modifier.semantics { heading() },
            color = DS.colors.secondaryLabel,
        )
        val placeRow: @Composable (String, String?, DSSymbol) -> Unit = { title, subtitle, rowSymbol ->
            DSListRow(
                title = title,
                subtitle = subtitle,
                symbol = rowSymbol,
                showsChevron = true,
                modifier = Modifier.clickable(onClick = onPickDestination),
                trailing = {
                    DSText(
                        CaptureReviewWording.chooseAnother,
                        DSTextStyle.SUBHEADLINE,
                        color = DS.colors.accent,
                    )
                },
            )
        }
        val chosen = (review.destination as? CaptureDestination.ExistingAsset)
            ?.let { dest -> assets.firstOrNull { it.id == dest.assetId } }
        if (chosen != null) {
            // A locked section is named only as locked, by the one rule for rows naming another section.
            SectionRowGate(
                asset = chosen,
                locked = { lockedTitle -> placeRow(lockedTitle, null, DSSymbol.LOCK) },
            ) {
                placeRow(placeTitle, placeSubtitle.takeIf { it.isNotEmpty() }, symbol)
            }
        } else {
            placeRow(placeTitle, placeSubtitle.takeIf { it.isNotEmpty() }, symbol)
        }
        review.placeCheck?.let { check ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(DSSpace.xxs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DSIcon(DSSymbol.OVERDUE, DS.colors.statusText.soon, size = DSIconSize.small)
                DSText(CaptureReviewWording.check, DSTextStyle.CAPTION_EMPHASIZED, color = DS.colors.statusText.soon)
            }
            DSText(
                CaptureReviewWording.placeCheck(check, review.placeAddressKey),
                DSTextStyle.FOOTNOTE,
                color = DS.colors.secondaryLabel,
            )
        }
        if (newNameTitle != null) {
            DSTextField(
                title = newNameTitle,
                value = review.newAssetName,
                onValueChange = onNewAssetNameChange,
            )
        }
    }
}

@Composable
private fun ReviewNoticesSection(
    notices: List<ReviewNotice>,
    cloudProvider: AIProvider,
    showsAll: Boolean,
    canAddPages: Boolean,
    onExpandAll: () -> Unit,
    onAnswerSending: ((Boolean) -> Unit)?,
    onCameraBack: () -> Unit,
    onPhotosBack: () -> Unit,
) {
    val context = LocalContext.current
    val cameraAvailable = remember { CapturePortsRegistry.isCameraAvailable(context) }

    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
        val visible = if (showsAll) notices else notices.take(1)
        visible.forEach { notice ->
            ReviewNoticeItem(
                notice = notice,
                cloudProvider = cloudProvider,
                canAddPages = canAddPages,
                cameraAvailable = cameraAvailable,
                onAnswerSending = onAnswerSending,
                onCameraBack = onCameraBack,
                onPhotosBack = onPhotosBack,
                context = context,
            )
        }
        if (!showsAll && notices.size > 1) {
            DSLinkButton(
                title = CaptureReviewWording.moreNotices(notices.size - 1),
                onClick = onExpandAll,
            )
        }
    }
}

@Composable
private fun ReviewNoticeItem(
    notice: ReviewNotice,
    cloudProvider: AIProvider,
    canAddPages: Boolean,
    cameraAvailable: Boolean,
    onAnswerSending: ((Boolean) -> Unit)?,
    onCameraBack: () -> Unit,
    onPhotosBack: () -> Unit,
    context: Context,
) {
    when (notice) {
        ReviewNotice.AskToSend -> if (onAnswerSending != null) {
            Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
                DSNotice(
                    kind = DSNoticeKind.INFO,
                    title = CaptureReviewWording.sendPhotoQuestion(cloudProvider.displayName),
                    message = CaptureReviewWording.sendPhotoMessage(cloudProvider.displayName),
                )
                DSSecondaryButton(
                    title = CaptureReviewWording.sendPhoto,
                    symbol = DSSymbol.STAR,
                    onClick = { onAnswerSending(true) },
                )
                DSSecondaryButton(
                    title = CaptureReviewWording.keepOnPhone,
                    onClick = { onAnswerSending(false) },
                )
                ProviderDataPolicyFootnote(cloudProvider, context)
            }
        }
        is ReviewNotice.BackPage -> {
            Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
                DSNotice(DSNoticeKind.INFO, CaptureReviewWording.backPage)
                when {
                    notice.isReading -> DSDelayedProgress(
                        label = CaptureReviewWording.readingBack,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    canAddPages -> {
                        if (cameraAvailable) {
                            DSSecondaryButton(
                                title = CaptureReviewWording.photographBack,
                                symbol = DSSymbol.CAMERA,
                                onClick = onCameraBack,
                            )
                        }
                        DSSecondaryButton(
                            title = CaptureReviewWording.choosePhotos,
                            symbol = DSSymbol.DOCUMENT,
                            onClick = onPhotosBack,
                        )
                    }
                }
                notice.error?.let { err ->
                    DSNotice(DSNoticeKind.ERROR, CaptureReviewWording.backNotRead, message = err)
                }
            }
        }
        ReviewNotice.CheckNumbers -> DSNotice(
            DSNoticeKind.WARNING,
            CaptureReviewWording.checkNumbers,
            message = CaptureReviewWording.checkNumbersMessage,
        )
        is ReviewNotice.CloudFailed -> DSNotice(
            DSNoticeKind.WARNING,
            CaptureReviewWording.providerDidNotRead(cloudProvider.displayName),
            message = notice.message,
        )
        ReviewNotice.HardToRead -> DSNotice(
            DSNoticeKind.INFO,
            CaptureReviewWording.hardToRead,
            message = CaptureReviewWording.hardToReadMessage,
        )
        is ReviewNotice.PagesTruncated -> DSNotice(
            DSNoticeKind.INFO,
            CaptureReviewWording.firstPagesRead(notice.readPages),
            message = CaptureReviewWording.longDocument,
        )
    }
}

@Composable
private fun ReviewFieldsSection(
    review: CaptureReviewState,
    cloudProvider: AIProvider,
    onReviewChange: (CaptureReviewState) -> Unit,
) {
    val visible = review.visibleFields
    val needsAnyCheck = visible.any { it.needsCheck }

    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
        DSSectionHeader(title = CaptureReviewWording.whatWasRead)
        if (needsAnyCheck) {
            DSText(
                text = CaptureReviewWording.checkMarked,
                style = DSTextStyle.FOOTNOTE,
                color = DS.colors.secondaryLabel,
            )
        }
        DSCard {
            Column(verticalArrangement = Arrangement.spacedBy(DSSpace.m)) {
                DSTextField(
                    title = CaptureReviewWording.documentName,
                    value = review.title,
                    onValueChange = { onReviewChange(review.copy(title = it)) },
                )
                if (visible.isEmpty()) {
                    DSText(
                        CaptureNounWording.nothingReadWords(review.kind.profile.noun),
                        DSTextStyle.SUBHEADLINE,
                        color = DS.colors.secondaryLabel,
                    )
                }
                visible.forEach { field ->
                    CaptureFieldEditor(
                        field = field,
                        kind = review.kind,
                        cloudProvider = cloudProvider,
                        onFieldChange = { updated ->
                            onReviewChange(review.updatingField(field.key) { updated })
                        },
                    )
                }
                val addable = review.addableKeys
                if (addable.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xxs)) {
                        DSText(
                            CaptureReviewWording.notFound,
                            DSTextStyle.FOOTNOTE,
                            color = DS.colors.secondaryLabel,
                        )
                        addable.forEach { key ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = DSControl.minimumHitTarget)
                                    .clickable { onReviewChange(review.addingEmptyField(key)) }
                                    .padding(vertical = DSSpace.xxs),
                                horizontalArrangement = Arrangement.spacedBy(DSSpace.xs),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                DSIcon(DSSymbol.ADD_OUTLINE, DS.colors.accent)
                                DSText(
                                    CaptureReviewWording.add(CaptureMapping.label(key)),
                                    DSTextStyle.SUBHEADLINE,
                                    color = DS.colors.accent,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                }
                if (review.showsLineItems) {
                    val currency = review.value(CaptureFieldKeys.TOTAL)?.money?.currency ?: Money.DEFAULT_CURRENCY
                    CaptureLineItemsEditor(
                        lines = review.lineItems,
                        currency = currency,
                        onLinesChange = { onReviewChange(review.withLineItems(it)) },
                    )
                }
            }
        }
    }
}

@Composable
private fun CaptureFieldEditor(
    field: CaptureReviewState.Field,
    kind: CaptureDocumentKind,
    cloudProvider: AIProvider,
    onFieldChange: (CaptureReviewState.Field) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xxs)) {
        val choices = remember(field.key, kind) { CaptureMapping.choices(field.key, kind) }
        if (choices != null) {
            val selected = field.value?.text?.let { current -> choices.firstOrNull { it.key == current } }
            DSChoiceField(
                title = field.label,
                options = choices,
                optionTitle = { it.label },
                selection = selected,
                onChoose = { option -> onFieldChange(field.confirmed(option?.let { CaptureValue.Text(it.key) })) },
                allowsNone = true,
            )
        } else {
            CaptureTypedFieldEditor(field = field, onFieldChange = onFieldChange)
        }

        if (field.needsCheck) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(DSSpace.xxs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DSIcon(DSSymbol.OVERDUE, DS.colors.statusText.soon, size = DSIconSize.small)
                DSText(CaptureReviewWording.check, DSTextStyle.CAPTION_EMPHASIZED, color = DS.colors.statusText.soon)
            }
        }

        field.alternatives.forEach { alt ->
            val valueText = CaptureMapping.displayText(alt.value)
            val note = when (val src = alt.source) {
                CaptureAlternativeSource.Phone -> CaptureReviewWording.phoneRead(valueText)
                CaptureAlternativeSource.CloudModel -> CaptureReviewWording.readBy(cloudProvider, valueText)
                is CaptureAlternativeSource.Checked -> if (src.machineReadable) {
                    CaptureNounWording.machineReadableWords(kind.profile, valueText)
                } else {
                    CaptureNounWording.printedWords(kind.profile.noun, valueText)
                }
            }
            CaptureAlternativeNote(text = note) { onFieldChange(field.using(alt)) }
        }

        field.sourceText?.trim()?.takeIf { it.isNotEmpty() }?.let { src ->
            DSText(
                text = CaptureReviewWording.fromDocument(src),
                style = DSTextStyle.FOOTNOTE,
                color = DS.colors.secondaryLabel,
                maxLines = 2,
                modifier = Modifier.semantics { contentDescription = CaptureReviewWording.readFrom(src) },
            )
        }
    }
}

@Composable
private fun CaptureAlternativeNote(text: String, onUse: () -> Unit) {
    DSAdaptiveStack(spacing = DSSpace.s, stackedSpacing = DSSpace.xxs) {
        DSText(text, DSTextStyle.FOOTNOTE, color = DS.colors.secondaryLabel)
        DSLinkButton(title = CaptureReviewWording.use, onClick = onUse)
    }
}

@Composable
private fun ReviewReadingOffer(
    review: CaptureReviewState,
    aiSettings: AISettingsStore,
    rereading: CaptureReread?,
    asksToSendToProvider: Boolean,
    onReadWithCloud: (() -> Unit)?,
) {
    if (onReadWithCloud == null || !aiSettings.isReady) return
    if (review.usedCloudModel || asksToSendToProvider) return
    val context = LocalContext.current
    val provider = aiSettings.provider
    if (!review.providerMayRead) {
        DSText(
            CaptureReviewWording.cardsStayOnPhone,
            DSTextStyle.FOOTNOTE,
            color = DS.colors.secondaryLabel,
        )
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
            if (rereading == CaptureReread.CLOUD) {
                DSDelayedProgress(
                    label = CaptureReviewWording.readingWith(provider.shortName),
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                DSSecondaryButton(
                    title = CaptureReviewWording.readBetter(provider.shortName),
                    symbol = DSSymbol.STAR,
                    enabled = rereading == null,
                    onClick = onReadWithCloud,
                )
            }
            DSText(
                CaptureNounWording.sentToProviderWords(review.kind.profile, provider.displayName),
                DSTextStyle.FOOTNOTE,
                color = DS.colors.secondaryLabel,
            )
            ProviderDataPolicyFootnote(provider, context)
        }
    }
}

@Composable
private fun ProviderDataPolicyFootnote(provider: AIProvider, context: Context) {
    val policyUrl = provider.dataPolicyURL
    val toasts = LocalToastCenter.current
    if (policyUrl != null) {
        DSLinkButton(
            title = CaptureReviewWording.dataPolicy(provider.displayName),
            onClick = { OtherApps.webPage(context, toasts, policyUrl) },
        )
    } else {
        DSText(
            CaptureReviewWording.ownServiceRules,
            DSTextStyle.FOOTNOTE,
            color = DS.colors.secondaryLabel,
        )
    }
}

@Composable
private fun CaptureDestinationPickerSheet(
    title: String,
    destination: CaptureDestination,
    assets: List<Asset>,
    templatesByKey: Map<String, CategoryTemplate>,
    onChoose: (CaptureDestination) -> Unit,
    onDismiss: () -> Unit,
) {
    val nonExampleAssets = remember(assets) { assets.filter { !it.isExample } }
    val session = LocalUnlockSession.current
    val scope = rememberCoroutineScope()
    val holderTemplate = remember(templatesByKey) {
        templatesByKey.values.firstOrNull { it.behavior.role == Role.HOLDER }
    }
    Column(modifier = Modifier.fillMaxSize()) {
        DSSheetTopBar(title = title, cancelTitle = CaptureReviewWording.close)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(DSSpace.m)
                .dsReadableWidth(),
            verticalArrangement = Arrangement.spacedBy(DSSpace.l),
        ) {
            DSCard {
                Column {
                    DestinationChoiceRow(
                        title = CaptureReviewWording.keepOnly,
                        subtitle = CaptureReviewWording.keepOnlySubtitle,
                        symbol = DSSymbol.FOLDER,
                        selected = destination == CaptureDestination.None,
                        onClick = { onChoose(CaptureDestination.None) },
                    )
                    if (holderTemplate != null) {
                        DSRowSeparator()
                        DestinationChoiceRow(
                            title = CaptureReviewWording.newPersonChoice,
                            subtitle = CaptureReviewWording.groupedByPerson,
                            symbol = DSSymbol.PERSON_CIRCLE,
                            selected = destination == CaptureDestination.NewAsset(holderTemplate.key),
                            onClick = { onChoose(CaptureDestination.NewAsset(holderTemplate.key)) },
                        )
                    }
                }
            }

            if (nonExampleAssets.isNotEmpty()) {
                DSSectionHeader(CaptureReviewWording.everySection)
                DSCard {
                    Column {
                        nonExampleAssets.forEachIndexed { idx, asset ->
                            if (idx > 0) DSRowSeparator()
                            val tpl = templatesByKey[asset.templateKey]
                            val choice = CaptureDestination.ExistingAsset(asset.id)
                            // A locked section shows only that it is locked; choosing it opens it first.
                            SectionRowGate(
                                asset = asset,
                                locked = { lockedTitle ->
                                    DestinationChoiceRow(
                                        title = lockedTitle,
                                        subtitle = null,
                                        symbol = DSSymbol.LOCK,
                                        selected = destination == choice,
                                        onClick = {
                                            scope.launch {
                                                if (session.unlock(CaptureReviewWording.openLockedSection) ==
                                                    UnlockResult.SUCCESS
                                                ) {
                                                    onChoose(choice)
                                                }
                                            }
                                        },
                                    )
                                },
                            ) {
                                DestinationChoiceRow(
                                    title = asset.name,
                                    subtitle = tpl?.name,
                                    symbol = DSSymbol.of(asset.symbolOverride ?: tpl?.symbol),
                                    selected = destination == choice,
                                    onClick = { onChoose(choice) },
                                )
                            }
                        }
                    }
                }
            }

            DSSectionHeader(CaptureReviewWording.whatSection)
            DSCard {
                Column {
                    val catalogTemplates = remember(templatesByKey) {
                        templatesByKey.values.filter { it.behavior.role != Role.HOLDER }.sortedBy { it.homeOrder }
                    }
                    catalogTemplates.forEachIndexed { idx, tpl ->
                        if (idx > 0) DSRowSeparator()
                        DestinationChoiceRow(
                            title = CaptureReviewWording.newSectionChoice(tpl.name),
                            subtitle = tpl.summary,
                            symbol = DSSymbol.of(tpl.symbol),
                            selected = destination == CaptureDestination.NewAsset(tpl.key),
                            onClick = { onChoose(CaptureDestination.NewAsset(tpl.key)) },
                        )
                    }
                }
            }

            DSSecondaryButton(title = CaptureReviewWording.close, onClick = onDismiss)
        }
    }
}

@Composable
private fun DestinationChoiceRow(
    title: String,
    subtitle: String?,
    symbol: DSSymbol,
    selected: Boolean,
    onClick: () -> Unit,
) {
    DSListRow(
        title = title,
        subtitle = subtitle,
        symbol = symbol,
        modifier = Modifier.clickable(onClick = onClick),
        trailing = if (selected) {
            { DSIcon(DSSymbol.DONE, DS.colors.accent) }
        } else {
            null
        },
    )
}

@Composable
private fun CapturePagesPreviewSheet(
    pages: List<ByteArray>,
    onDismiss: () -> Unit,
) {
    var pageIndex by remember { mutableIntStateOf(0) }
    val currentBytes = pages.getOrNull(pageIndex)
    val picture = rememberPagePicture(currentBytes, DocumentMedia.PAGE_SIDE)
    Column(modifier = Modifier.fillMaxSize()) {
        DSSheetTopBar(title = CaptureReviewWording.seeLarge, cancelTitle = CaptureReviewWording.close)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(DSSpace.m)
                .dsReadableWidth(),
            verticalArrangement = Arrangement.spacedBy(DSSpace.m),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(FULL_PAGE_RATIO)
                    .clip(DSContinuousShape(THUMB_RADIUS))
                    .background(DS.colors.fill),
                contentAlignment = Alignment.Center,
            ) {
                when (picture) {
                    is PagePicture.Shown -> Image(
                        bitmap = picture.bitmap,
                        contentDescription = CaptureReviewWording.seeLarge,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                    PagePicture.Unreadable ->
                        DSIcon(DSSymbol.DOCUMENT, DS.colors.secondaryLabel, size = DSIconSize.hero)
                    // The page before stays until the next one arrives; the first holds its place, filled.
                    PagePicture.Reading -> Unit
                }
            }
            if (pages.size > 1) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DSCompactButton(
                        title = Word.app("Mută mai în față").written(),
                        symbol = DSSymbol.BACK,
                        onClick = { if (pageIndex > 0) pageIndex -= 1 },
                    )
                    DSText(
                        Word.app("Pagina %lld din %lld", Word.count(pageIndex + 1), Word.count(pages.size)).written(),
                        DSTextStyle.SUBHEADLINE,
                        numeric = true,
                    )
                    DSCompactButton(
                        title = Word.app("Mută mai în spate").written(),
                        symbol = DSSymbol.CHEVRON,
                        onClick = { if (pageIndex + 1 < pages.size) pageIndex += 1 },
                    )
                }
            }
            DSSecondaryButton(title = CaptureReviewWording.close, onClick = onDismiss)
        }
    }
}

@Composable
private fun CaptureTypedFieldEditor(
    field: CaptureReviewState.Field,
    onFieldChange: (CaptureReviewState.Field) -> Unit,
) {
    val format = remember(field.key) { ModelQuestions.format(field.key) }
    val isDate = field.value is CaptureValue.Day || (field.value == null && format == ModelFieldFormat.DATE)
    val isMoney = field.value is CaptureValue.MoneyValue || (field.value == null && format == ModelFieldFormat.MONEY)
    val isNumber = field.value is CaptureValue.NumberValue ||
        field.value is CaptureValue.Metric ||
        (field.value == null && (format == ModelFieldFormat.INTEGER || format == ModelFieldFormat.METER_INDEX))

    when {
        isDate -> DSDateField(
            title = field.label,
            day = field.value?.day,
            onDayChange = { day -> onFieldChange(field.confirmed(day?.let { CaptureValue.Day(it) })) },
        )
        isMoney -> CaptureMoneyFieldEditor(field = field, onFieldChange = onFieldChange)
        isNumber -> CaptureNumericFieldEditor(field = field, onFieldChange = onFieldChange)
        else -> DSTextField(
            title = field.label,
            value = CaptureMapping.editableText(field.value),
            onValueChange = { raw ->
                val trimmed = raw.trim()
                onFieldChange(field.confirmed(if (trimmed.isEmpty()) null else CaptureValue.Text(trimmed)))
            },
            type = CaptureCardMask.typeKeptWhole(field.key),
        )
    }
}

@Composable
private fun CaptureMoneyFieldEditor(
    field: CaptureReviewState.Field,
    onFieldChange: (CaptureReviewState.Field) -> Unit,
) {
    val money = field.value?.money
    DSMoneyField(
        title = field.label,
        amount = money?.amount,
        onAmountChange = { amt ->
            val curr = money?.currency ?: Money.DEFAULT_CURRENCY
            onFieldChange(field.confirmed(amt?.let { CaptureValue.MoneyValue(Money(it, curr)) }))
        },
        currencyCode = money?.currency ?: Money.DEFAULT_CURRENCY,
        onCurrencyChange = { code ->
            money?.amount?.let { amt ->
                onFieldChange(field.confirmed(CaptureValue.MoneyValue(Money(amt, code))))
            }
        },
    )
}

@Composable
private fun CaptureNumericFieldEditor(
    field: CaptureReviewState.Field,
    onFieldChange: (CaptureReviewState.Field) -> Unit,
) {
    val unit = when (val v = field.value) {
        is CaptureValue.Metric -> v.unit
        null if field.key == CaptureFieldKeys.ODOMETER -> MeasurementUnit.KILOMETRES
        else -> null
    }
    val currentNum = when (val v = field.value) {
        is CaptureValue.NumberValue -> v.value.toDouble()
        is CaptureValue.Metric -> v.value.toDouble()
        else -> null
    }
    DSNumberField(
        title = field.label,
        value = currentNum,
        onValueChange = { num ->
            val nextVal = num?.let { n ->
                val bd = BigDecimal.valueOf(n)
                if (unit != null) CaptureValue.Metric(bd, unit) else CaptureValue.NumberValue(bd)
            }
            onFieldChange(field.confirmed(nextVal))
        },
        unit = unit,
        fractionDigits = 0..3,
    )
}

/** A review's page picture: being read, shown, or not one the phone could open. */
private sealed interface PagePicture {
    data object Reading : PagePicture

    data class Shown(val bitmap: ImageBitmap) : PagePicture

    data object Unreadable : PagePicture
}

/**
 * [bytes] drawn upright at [longEdge], read away from the main thread ([PictureDecoding]): reading
 * until it arrives, and the picture before kept meanwhile when [bytes] change.
 */
@Composable
private fun rememberPagePicture(bytes: ByteArray?, longEdge: Int): PagePicture {
    val picture by produceState<PagePicture>(
        if (bytes == null) PagePicture.Unreadable else PagePicture.Reading,
        bytes,
        longEdge,
    ) {
        val shown = bytes?.let { withContext(Dispatchers.IO) { PictureDecoding.shown(it, longEdge) } }
        value = shown?.let { PagePicture.Shown(it.asImageBitmap()) } ?: PagePicture.Unreadable
    }
    return picture
}
