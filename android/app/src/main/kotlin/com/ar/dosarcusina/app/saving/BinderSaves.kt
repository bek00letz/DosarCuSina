package com.ar.dosarcusina.app.saving

import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.store.BinderClosed
import com.ar.dosarcusina.store.PersistenceLog
import com.ar.dosarcusina.ui.ds.DSToast
import com.ar.dosarcusina.ui.ds.DSToastCenter
import com.ar.dosarcusina.ui.ds.UndoRunner
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Where the person's saves run: away from the main thread, on a scope that lives as long as the app,
 * so a save tapped on a screen that closes, or in a sheet Android makes again, still happens. A screen
 * reaches it through its [ScreenSaves]; „Anulează” through [undo].
 *
 * Each save holds its binder while it runs ([OpenBinder.whileOpen]): a restore or „Începe din nou”
 * that closes the binder waits for it, and one that starts once the binder is closing saves nothing and
 * says so ([BinderClosed]). A toast is shown on the shell that is there when the save ends ([toasts]),
 * so a screen made again by Android still shows it.
 */
class BinderSaves(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val main: CoroutineDispatcher = Dispatchers.Main,
    /** Where a failure no shell was there to say is written, by its kind. */
    private val log: PersistenceLog = PersistenceLog {},
) {
    /** The shell's toasts while a shell is shown ([ShellToasts.showing]). */
    val toasts = ShellToasts()

    /** „Anulează”s, one after the other, in the order tapped. */
    private val undoing = SaveTurns()

    /**
     * Runs [save] through [door] in its turn of [order], taken now, at the tap; then [ended] on the main
     * thread with how it went. The door is the binder's [OpenBinder.whileOpen]: none once the binder is
     * closing, which fails the save with [BinderClosed].
     */
    internal fun <T : Any> launch(
        door: (() -> T) -> T?,
        order: SaveTurns,
        save: () -> T,
        ended: suspend (Result<T>) -> Unit,
    ) {
        inTurn(order.take(), { runCatching { door(save) ?: throw BinderClosed() } }, ended)
    }

    /**
     * Runs [step] away from the main thread once [turn] comes, hands [ended] how it went to the main
     * thread, then passes the turn on without waiting for [ended]: the main thread hears each step in
     * its turn, so a later save's toast never comes before an earlier one's. A step that never ran
     * (cancelled while it waited, or its scope cancelled first) passes the turn on as its job ends.
     */
    private fun <R> inTurn(turn: SaveTurns.Turn, step: () -> R, ended: suspend (R) -> Unit) {
        scope.launch {
            turn.await()
            val result = step()
            launch(main) { ended(result) }
            turn.pass()
        }.invokeOnCompletion { turn.pass() }
    }

    /**
     * Takes a toast's step back ([UndoRunner]), after any undo tapped before it: [undone] on the main
     * thread, or [failed] on the shell shown when it ends.
     */
    val undo = UndoRunner { step, undone, failed ->
        inTurn(undoing.take(), { runCatching(step) }) { result ->
            result.onSuccess { undone() }.onFailure { error -> say(failed, error) }
        }
    }

    /** Says [failure] as a toast on the shell shown now, for a save whose screen has gone. */
    internal fun sayFailure(failure: Throwable) {
        say(DSToast.failure(SaveFailureWording.message(failure, formKept = false)), failure)
    }

    /** Shows [toast] for [failure]; with no shell to show it, the failure is written to the log. */
    private fun say(toast: DSToast, failure: Throwable) {
        if (!toasts.show(toast)) log.failed(UNSAID, failure)
    }

    internal companion object {
        /** The log's step for a failure no shell was there to say. */
        const val UNSAID = "Save ended with no screen to say it"
    }
}

/**
 * The toast center of the shell shown now: the app's, or onboarding's. Each registers its own while it
 * is shown and lets go of it when it goes; a toast a save shows once it ends goes to whichever is there.
 */
class ShellToasts {
    @Volatile
    private var center: DSToastCenter? = null

    /** [shown] is the shell's center now. */
    fun showing(shown: DSToastCenter) {
        center = shown
    }

    /** [gone]'s shell went; nothing, if another took its place meanwhile. */
    fun gone(gone: DSToastCenter) {
        if (center === gone) center = null
    }

    /**
     * Shows [toast] on the shell's center; false when no shell is shown, and then the toast is gone
     * at once ([DSToast.whenGone]), so a receipt it carried is let go of.
     */
    fun show(toast: DSToast): Boolean {
        val shown = center ?: run {
            toast.whenGone?.invoke()
            return false
        }
        shown.show(toast)
        return true
    }
}
