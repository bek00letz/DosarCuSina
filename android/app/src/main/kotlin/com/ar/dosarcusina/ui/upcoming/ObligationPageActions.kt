package com.ar.dosarcusina.ui.upcoming

import com.ar.dosarcusina.core.deadlines.CompletionShape
import com.ar.dosarcusina.core.values.ObligationStatus
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.UndoReceipt
import com.ar.dosarcusina.store.obligations.ObligationActions
import com.ar.dosarcusina.store.obligations.status
import com.ar.dosarcusina.store.schema.Obligation

// What a deadline's page decides away from drawing it.

/** Pauses a deadline that runs, or brings back a paused one, with its toast; the page stays. */
internal fun togglePause(
    obligations: ObligationActions,
    obligation: Obligation,
    runAction: (String, Boolean, () -> UndoReceipt) -> Unit,
) {
    val paused = obligation.status == ObligationStatus.PAUSED
    runAction(pauseStatusMessage(paused, obligation.title), false) {
        if (paused) obligations.resume(obligation) else obligations.pause(obligation)
    }
}

/** Whether a closed deadline that replaces a document still offers its new one: not once it is in the binder. */
internal fun offersReplacement(snap: BinderSnapshot, obligation: Obligation, shape: CompletionShape): Boolean =
    obligation.status == ObligationStatus.DONE &&
        shape.replacement?.let { !ObligationRequirements.hasSuccessor(snap, obligation, it) } == true
