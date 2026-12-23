@file:Suppress("MatchingDeclarationName") // App locals and undo toast bridges live together.

package com.ar.dosarcusina.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import com.ar.dosarcusina.app.graph.AppGraph
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.UndoReceipt
import com.ar.dosarcusina.store.locks.BinderLocks
import com.ar.dosarcusina.ui.ds.DSToast
import com.ar.dosarcusina.ui.ds.DSToastCenter
import com.ar.dosarcusina.ui.ds.DSToastTone
import com.ar.dosarcusina.ui.ds.DSUndo

/** The app's graph, provided by [AppRoot]. */
val LocalAppGraph = staticCompositionLocalOf<AppGraph> {
    error("No AppGraph: screens draw inside AppRoot")
}

/** The open binder, provided once [BinderState.Ready] is open. */
val LocalOpenBinder = staticCompositionLocalOf<OpenBinder> {
    error("No OpenBinder: screens draw once the binder is ready")
}

/**
 * Observes the current [BinderSnapshot] and [BinderLocks] together, recomposing whenever any save
 * writes to the database or any lock changes on this phone.
 *
 * While [holding] (a page whose own save is ending it, [ScreenSaves.holdsWhatItShowed]), the page
 * keeps the snapshot it last drew, so the record that save takes away still shows while the page
 * leaves. The locks are never held: they are read again for that snapshot whenever a lock changes.
 */
@Composable
fun rememberBinderView(holding: Boolean = false): Pair<BinderSnapshot, BinderLocks> {
    val binder = LocalOpenBinder.current
    val live by binder.snapshot.collectAsState()
    val lockGeneration by binder.locks.choices.generation.collectAsState()
    val drawn = remember { arrayOfNulls<BinderSnapshot>(1) }
    val snap = drawn[0]?.takeIf { holding } ?: live
    drawn[0] = snap
    return remember(snap, lockGeneration) {
        snap to binder.binderLocks(snap)
    }
}

/** Wraps a store [UndoReceipt] for [DSToast]. */
fun UndoReceipt.asDSUndo(): DSUndo = object : DSUndo {
    override val canUndo: Boolean get() = this@asDSUndo.canUndo

    override fun undo() = this@asDSUndo.undo()
}

/** Shows an undoable toast via [DSToastCenter] ([undoToast]). */
fun DSToastCenter.showUndo(
    title: String,
    receipt: UndoReceipt,
    tone: DSToastTone = DSToastTone.DONE,
    offer: DSToast.Offer? = null,
    afterUndo: (() -> Unit)? = null,
) {
    show(undoToast(title, receipt, tone, offer, afterUndo))
}

/**
 * An undoable toast for [receipt], which it discards when the toast leaves unused: what a save hands
 * [ScreenSaves.run] to show on the shell, whether or not its screen is still there.
 */
fun undoToast(
    title: String,
    receipt: UndoReceipt,
    tone: DSToastTone = DSToastTone.DONE,
    offer: DSToast.Offer? = null,
    afterUndo: (() -> Unit)? = null,
): DSToast = DSToast(
    title = title,
    tone = tone,
    undo = receipt.asDSUndo(),
    afterUndo = afterUndo,
    offer = offer,
    whenGone = { receipt.discard() },
    durationMillis = if (tone == DSToastTone.DELETED || offer != null) {
        DSToast.LONGER_MILLIS
    } else {
        DSToast.STANDARD_MILLIS
    },
)
