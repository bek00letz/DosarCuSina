@file:Suppress("LongMethod")

package com.ar.dosarcusina.ui.capture

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ar.dosarcusina.app.ai.AISettingsStore
import com.ar.dosarcusina.app.ai.CloudCaptureExtractor
import com.ar.dosarcusina.core.capture.PhoneOnlyReading
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.UndoReceipt
import com.ar.dosarcusina.store.locks.BinderLocks
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSContinuousShape
import com.ar.dosarcusina.ui.ds.DSDelayedProgress
import com.ar.dosarcusina.ui.ds.DSErrorState
import com.ar.dosarcusina.ui.ds.DSLinkButton
import com.ar.dosarcusina.ui.ds.DSSheetTopBar
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSToast
import com.ar.dosarcusina.ui.ds.DSToastTone
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import com.ar.dosarcusina.ui.shell.LocalAppGraph
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.asDSUndo
import com.ar.dosarcusina.ui.shell.rememberBinderView
import java.util.UUID

private val SKELETON_THUMB_W = 64.dp
private val SKELETON_THUMB_H = 84.dp
private val SKELETON_RADIUS = 10.dp
private val SKELETON_LINE_W = 140.dp
private val SKELETON_LINE_H = 14.dp
private val SKELETON_VALUE_W = 200.dp
private val SKELETON_VALUE_H = 18.dp
private const val SKELETON_ROWS = 4

/** Outcome returned when [CaptureFlowView] closes. */
sealed interface CaptureFlowResult {
    data class Filed(val toast: DSToast, val assetId: UUID?) : CaptureFlowResult
    data class VisitSaved(val toast: DSToast) : CaptureFlowResult
    data class RemovedFromInbox(val toast: DSToast) : CaptureFlowResult
    data object Dismissed : CaptureFlowResult

    companion object {
        fun filing(place: String?, assetId: UUID?, receipt: UndoReceipt?): CaptureFlowResult {
            val message = CaptureReviewWording.savedIn(place)
            val toast = DSToast(
                title = message,
                tone = DSToastTone.DONE,
                undo = receipt?.asDSUndo(),
                whenGone = { receipt?.discard() },
            )
            return Filed(toast, assetId)
        }
    }
}

/** Input passed to [CaptureFlowView]. */
data class CaptureFlowInput(
    val id: UUID = UUID.randomUUID(),
    val payload: CapturePayload,
    val preferredAssetId: UUID? = null,
    val filesAsPersonalDocument: Boolean = false,
    val inboxItemTitle: String? = null,
    val onRemoveFromInbox: (() -> CaptureFlowResult)? = null,
)

/**
 * Full capture pipeline sheet: delayed progress / skeleton while OCR + interpretation run,
 * then [CaptureReviewView] (or [DSErrorState] with retry on failure).
 */
@Composable
fun CaptureFlowView(
    input: CaptureFlowInput,
    onClose: (CaptureFlowResult) -> Unit,
) {
    val context = LocalContext.current
    val graph = LocalAppGraph.current
    val binder = LocalOpenBinder.current
    val scope = rememberCoroutineScope()
    val (snap, binderLocks) = rememberBinderView()

    val aiSettings = remember(context, graph.preferences) {
        AISettingsStore.forGraph(context, graph.preferences)
    }
    val lessonBook = remember(snap, binderLocks) { binder.issuerLessons.book(snap, binderLocks) }
    val processingPort = remember { CapturePortsRegistry.processingPort }
    val filingPort = remember(binder) { CapturePortsRegistry.filingPortFactory(binder) }
    val cloudExtractor = remember(aiSettings) { CloudCaptureExtractor(aiSettings) }

    val coordinator = remember(input.id) {
        CaptureCoordinator(
            context = context,
            scope = scope,
            processingPort = processingPort,
            aiSettings = aiSettings,
            cloudExtractor = cloudExtractor,
            ownerId = input.preferredAssetId,
            lessons = lessonBook,
        )
    }

    DisposableEffect(coordinator) {
        onDispose { coordinator.close() }
    }

    val startsOnPhoneOnly = remember(snap, input.preferredAssetId) {
        val asset = input.preferredAssetId?.let { id -> snap.all(Tables.assets).firstOrNull { it.id == id } }
        val texts = asset?.keptValues?.value?.storage
            ?.mapNotNull { (k, v) -> v.textValue?.let { k to it } }
            ?.toMap()
            .orEmpty()
        PhoneOnlyReading.holdsOne(texts)
    }

    val headsForProtected = remember(snap, binderLocks, input.preferredAssetId, input.filesAsPersonalDocument) {
        input.filesAsPersonalDocument ||
            headsForLocked(
                input.preferredAssetId?.let { CaptureDestination.ExistingAsset(it) } ?: CaptureDestination.None,
                snap,
                binderLocks,
            )
    }

    LaunchedEffect(input.id) {
        coordinator.destinationProtected = headsForProtected
        coordinator.destinationStaysOnPhone = startsOnPhoneOnly
        coordinator.start(input.payload)
    }

    val phase by coordinator.phase.collectAsState()

    when (val currentPhase = phase) {
        CapturePhase.Idle, CapturePhase.Reading -> {
            CaptureReadingSkeleton(onClose = { onClose(CaptureFlowResult.Dismissed) })
        }
        is CapturePhase.Failed -> {
            Column(modifier = Modifier.fillMaxSize().background(DS.colors.background)) {
                DSSheetTopBar(
                    title = Word.app("Citesc documentul").written(),
                    cancelTitle = Word.app("Închide").written(),
                )
                DSErrorState(
                    title = Word.app("Nu am putut citi documentul").written(),
                    message = currentPhase.refusal ?: Word.app(
                        "Încearcă din nou. Dacă tot nu merge, fă o poză mai clară, cu documentul întins și fără umbre.",
                    ).written(),
                    // What was refused for what it is stays refused: trying again is offered only otherwise.
                    onRetry = if (currentPhase.refusal == null) ({ coordinator.start(input.payload) }) else null,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        is CapturePhase.Read -> {
            CaptureFlowReadPhase(
                result = currentPhase.result,
                input = input,
                coordinator = coordinator,
                snap = snap,
                processingPort = processingPort,
                filingPort = filingPort,
                aiSettings = aiSettings,
                startsOnPhoneOnly = startsOnPhoneOnly,
                headsForProtected = headsForProtected,
                binderLocks = binderLocks,
                onClose = onClose,
            )
        }
    }
}

/**
 * Whether [destination] is a locked section, or under one, or a new section of a locked category:
 * what reading with the AI provider asks about first, by the one lock rule ([BinderLocks]).
 */
private fun headsForLocked(
    destination: CaptureDestination,
    snap: com.ar.dosarcusina.store.BinderSnapshot,
    binderLocks: BinderLocks,
): Boolean = when (destination) {
    CaptureDestination.None -> false
    is CaptureDestination.NewAsset -> binderLocks.isLocked(destination.templateKey)
    is CaptureDestination.ExistingAsset -> {
        val assets = snap.all(Tables.assets)
        generateSequence(assets.firstOrNull { it.id == destination.assetId }) { node ->
            node.parent?.let { parentPk -> assets.firstOrNull { it.pk == parentPk } }
        }.any { binderLocks.isLocked(it.templateKey) }
    }
}

@Suppress("LongParameterList")
@Composable
private fun CaptureFlowReadPhase(
    result: com.ar.dosarcusina.core.capture.CaptureResult,
    input: CaptureFlowInput,
    coordinator: CaptureCoordinator,
    snap: com.ar.dosarcusina.store.BinderSnapshot,
    processingPort: CaptureProcessingPort,
    filingPort: CaptureFilingPort,
    aiSettings: AISettingsStore,
    startsOnPhoneOnly: Boolean,
    headsForProtected: Boolean,
    binderLocks: BinderLocks,
    onClose: (CaptureFlowResult) -> Unit,
) {
    val rereading by coordinator.rereading.collectAsState()
    val rereadResult by coordinator.rereadResult.collectAsState()
    val readAgainError by coordinator.readAgainError.collectAsState()
    val cloudFailureMessage by coordinator.cloudFailureMessage.collectAsState()
    val asksToSend by coordinator.asksToSendToProvider.collectAsState()
    val previewPages by coordinator.previewPages.collectAsState()

    var review by remember(result.id) {
        mutableStateOf(
            CaptureReviewState.fromResult(
                result = result,
                filingPort = filingPort,
                snap = snap,
                preferredAssetId = input.preferredAssetId,
                filesAsPersonalDocument = input.filesAsPersonalDocument,
                staysOnPhone = startsOnPhoneOnly,
            ),
        )
    }
    LaunchedEffect(rereadResult?.id) {
        val freshResult = rereadResult ?: return@LaunchedEffect
        if (freshResult.id != review.result.id || freshResult.readWithCloudModel != review.usedCloudModel) {
            val freshReview = CaptureReviewState.fromResult(
                result = freshResult,
                filingPort = filingPort,
                snap = snap,
                preferredAssetId = input.preferredAssetId,
                filesAsPersonalDocument = input.filesAsPersonalDocument,
                staysOnPhone = startsOnPhoneOnly,
            )
            review = freshReview.carryingEdits(previous = review, filingPort = filingPort, snap = snap)
        }
    }
    // Reading with the AI provider asks about the section the person chose in the review, not only
    // the one the capture started from.
    val chosenIsProtected = remember(review.destination, snap, binderLocks) {
        headsForLocked(review.destination, snap, binderLocks)
    }
    LaunchedEffect(chosenIsProtected, headsForProtected) {
        coordinator.destinationProtected = headsForProtected || chosenIsProtected
    }
    CaptureReviewView(
        review = review,
        onReviewChange = { review = it },
        payload = coordinator.currentPayload ?: input.payload,
        previewPages = previewPages,
        processingPort = processingPort,
        filingPort = filingPort,
        aiSettings = aiSettings,
        onReadWithCloud = { coordinator.readWithCloud(sensitiveConfirmed = false) },
        onAddPages = if (input.payload is CapturePayload.Images) {
            { added -> coordinator.addPages(added) }
        } else {
            null
        },
        rereading = rereading,
        readAgainError = readAgainError,
        cloudFailureMessage = cloudFailureMessage,
        asksToSendToProvider = asksToSend,
        onAnswerSending = { coordinator.answerSending(it) },
        onRemoveFromInbox = input.onRemoveFromInbox?.let { remove ->
            { onClose(remove()) }
        },
        onClose = { flowResult ->
            coordinator.close()
            onClose(flowResult)
        },
    )
}

@Composable
private fun CaptureReadingSkeleton(onClose: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize().background(DS.colors.background)) {
        DSSheetTopBar(
            title = Word.app("Citesc documentul").written(),
            cancelTitle = Word.app("Închide").written(),
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(DSSpace.m)
                .dsReadableWidth(),
            verticalArrangement = Arrangement.spacedBy(DSSpace.l),
        ) {
            DSCard {
                Row(horizontalArrangement = Arrangement.spacedBy(DSSpace.s)) {
                    Box(
                        modifier = Modifier
                            .size(width = SKELETON_THUMB_W, height = SKELETON_THUMB_H)
                            .clip(DSContinuousShape(SKELETON_RADIUS))
                            .background(DS.colors.fill),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
                        Box(
                            modifier = Modifier
                                .size(width = SKELETON_VALUE_W, height = SKELETON_VALUE_H)
                                .clip(DSContinuousShape(SKELETON_RADIUS))
                                .background(DS.colors.fill),
                        )
                        Box(
                            modifier = Modifier
                                .size(width = SKELETON_LINE_W, height = SKELETON_LINE_H)
                                .clip(DSContinuousShape(SKELETON_RADIUS))
                                .background(DS.colors.fill),
                        )
                    }
                }
            }
            DSCard {
                Column(verticalArrangement = Arrangement.spacedBy(DSSpace.m)) {
                    repeat(SKELETON_ROWS) {
                        Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xxs)) {
                            Box(
                                modifier = Modifier
                                    .size(width = SKELETON_LINE_W, height = SKELETON_LINE_H)
                                    .clip(DSContinuousShape(SKELETON_RADIUS))
                                    .background(DS.colors.fill),
                            )
                            Box(
                                modifier = Modifier
                                    .size(width = SKELETON_VALUE_W, height = SKELETON_VALUE_H)
                                    .clip(DSContinuousShape(SKELETON_RADIUS))
                                    .background(DS.colors.fill),
                            )
                        }
                    }
                }
            }
            DSDelayedProgress(
                label = Word.app("Citesc documentul…").written(),
                modifier = Modifier.fillMaxWidth().padding(top = DSSpace.m),
            )
            DSLinkButton(
                title = Word.app("Închide").written(),
                onClick = onClose,
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = DSSpace.xs),
            )
        }
    }
}
