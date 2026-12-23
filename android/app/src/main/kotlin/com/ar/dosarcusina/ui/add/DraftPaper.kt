package com.ar.dosarcusina.ui.add

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.retain.RetainObserver
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.setValue
import com.ar.dosarcusina.ui.shell.LocalOpenBinder

/**
 * The paper picked for a form (an invoice, the new document): its file, read once into the app's own
 * temporary folder ([PickedFileStorage.prepare]), kept as the form's draft is, through the activity
 * being made again, and taken away once nothing needs it.
 *
 * A save takes it ([savingWith]): saved, the file goes; asked something (a lower counter, an example)
 * or failed, the paper is the form's again, so the next try keeps it. A paper picked in its place,
 * taken off, or left when the form goes for good is deleted then, unless a save still holds it; that
 * save deletes it when it ends.
 */
@Stable
class DraftPaper internal constructor() : RetainObserver {
    /** The paper the form shows, or none. */
    var picked: PickedDocument? by mutableStateOf(null)
        private set

    private var withSave: PickedDocument? = null
    private var gone = false

    /** The form shows [paper] in place of the one before, which goes unless a save holds it. */
    fun put(paper: PickedDocument?) {
        val before = picked
        picked = paper
        if (before == null || before === paper) return
        synchronized(this) { if (before !== withSave) before.deleteTemp() }
    }

    /**
     * The save [work], handed the paper the form shows now (call it as the save is tapped, only when
     * the form's save will run): saved, the paper's temporary copy goes; asked something or failed, the
     * paper is the form's again while the form still shows it, else (taken off meanwhile, or the form
     * gone) it goes.
     */
    fun <R> savingWith(work: (PickedDocument?) -> R): () -> R {
        val paper = synchronized(this) { picked.also { withSave = it } }
        return {
            val result = runCatching { work(paper) }
            synchronized(this) {
                if (withSave === paper) withSave = null
                if (paper != null && (result.isSuccess || gone || paper !== picked)) paper.deleteTemp()
            }
            result.getOrThrow()
        }
    }

    override fun onRetained() = Unit

    override fun onEnteredComposition() = Unit

    override fun onExitedComposition() = Unit

    /** The form is gone for good: its paper goes, unless a save holds it. */
    override fun onRetired() = synchronized(this) {
        gone = true
        picked?.takeIf { it !== withSave }?.deleteTemp()
        Unit
    }

    /** Made and never kept: gone as a retired one is. */
    override fun onUnused() = onRetired()
}

/** The form's [DraftPaper] for what [keys] name, with the open binder beside them, as its draft's. */
@Composable
fun rememberDraftPaper(vararg keys: Any?): DraftPaper {
    val binder = LocalOpenBinder.current
    return retain(binder, *keys) { DraftPaper() }
}
