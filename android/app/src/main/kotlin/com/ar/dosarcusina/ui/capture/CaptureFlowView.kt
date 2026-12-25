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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.UndoReceipt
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
import com.ar.dosarcusina.ui.shell.asDSUndo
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
    /** Filed: its [toast] is already on the shell, shown as its save ended. */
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

/** Where a capture's page came from when it waits in De verificat. */
sealed interface CaptureOrigin {
    /** Waiting in De verificat ([IntakeInbox]): shared from another app, or captured here and not saved. */
    data class Shared(val itemId: UUID) : CaptureOrigin

    /**
     * A document an earlier version kept unfiled ([LegacyAttachmentInbox], whose list is switched off,
     * kept as the way back). If that list is turned on again, its review should file this same
     * document (`StoreDocumentRef.Kept`), moving it, rather than a copy of its bytes.
     */
    data class Unfiled(val attachmentId: UUID) : CaptureOrigin
}

/**
 * What a capture opens with: kept in memory beside its review while Android makes the activity again
 * ([rememberCaptureReview]); it holds a page's bytes or a link to it, so it is never saved state.
 */
data class CaptureFlowInput(
    val id: UUID = UUID.randomUUID(),
    val payload: CapturePayload,
    val preferredAssetId: UUID? = null,
    val filesAsPersonalDocument: Boolean = false,
    val inboxItemTitle: String? = null,
    val origin: CaptureOrigin? = null,
    /** Whether the document waits in De verificat if the app stops ([UnsavedCapture]); not the store screenshots'. */
    val keepsUnsaved: Boolean = true,
)

/**
 * Full capture pipeline sheet: delayed progress / skeleton while OCR + interpretation run,
 * then [CaptureReviewView] (or [DSErrorState] with retry on failure). The capture is kept through the
 * activity being made again ([rememberCaptureReview]): it reads once, and comes back as the person
 * left it, its document waiting as [unsaved].
 * [onRemoveUnfiled] takes an earlier version's unfiled document out of De verificat.
 */
@Composable
fun CaptureFlowView(
    input: CaptureFlowInput,
    unsaved: UnsavedCapture,
    onRemoveUnfiled: (UUID) -> Unit = {},
    onClose: (CaptureFlowResult) -> Unit,
) {
    val draft = rememberCaptureReview(input, unsaved)
    val coordinator = draft.coordinator
    val phase by coordinator.phase.collectAsState()
    val review = draft.review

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
        is CapturePhase.Read -> if (review == null) {
            CaptureReadingSkeleton(onClose = { onClose(CaptureFlowResult.Dismissed) })
        } else {
            CaptureFlowReadPhase(draft, review, onRemoveUnfiled, onClose)
        }
    }
}

@Composable
private fun CaptureFlowReadPhase(
    draft: CaptureReviewDraft,
    review: CaptureReviewState,
    onRemoveUnfiled: (UUID) -> Unit,
    onClose: (CaptureFlowResult) -> Unit,
) {
    val coordinator = draft.coordinator
    val rereading by coordinator.rereading.collectAsState()
    val readAgainError by coordinator.readAgainError.collectAsState()
    val cloudFailureMessage by coordinator.cloudFailureMessage.collectAsState()
    val asksToSend by coordinator.asksToSendToProvider.collectAsState()
    val previewPages by coordinator.previewPages.collectAsState()
    val removes: (() -> Unit)? = when (val origin = draft.input.origin) {
        is CaptureOrigin.Shared -> ({ onClose(draft.removeFromInbox()) })
        is CaptureOrigin.Unfiled -> ({
            onRemoveUnfiled(origin.attachmentId)
            onClose(CaptureFlowResult.Dismissed)
        })
        null -> null
    }
    CaptureReviewView(
        draft = draft,
        review = review,
        previewPages = previewPages,
        onReadWithCloud = { coordinator.readWithCloud(sensitiveConfirmed = false) },
        rereading = rereading,
        readAgainError = readAgainError,
        cloudFailureMessage = cloudFailureMessage,
        asksToSendToProvider = asksToSend,
        onAnswerSending = { coordinator.answerSending(it) },
        onRemoveFromInbox = removes,
        onClose = onClose,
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
