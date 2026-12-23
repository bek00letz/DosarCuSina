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
 * A save holds it ([hold]) until it ends, run or not (a binder closing runs none): saved, the file
 * goes; asked something (a lower counter, an example), failed or never run, the paper is the form's
 * again, so the next try keeps it. A paper picked in its place,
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
     * The paper the form shows now, handed to a save (call it as the save is tapped, only when the
     * form's save will run), held until the save tells how it [ended][Held.ended].
     */
    fun hold(): Held = Held(synchronized(this) { picked.also { withSave = it } })

    /** The paper one save holds, [paper], none when the form has none. */
    inner class Held internal constructor(val paper: PickedDocument?) {
        /**
         * The save ended, every way it can, run or not: [saved], the paper's temporary copy goes;
         * else the paper is the form's again while the form still shows it, and goes when it was
         * taken off meanwhile or the form has gone.
         */
        fun ended(saved: Boolean) {
            synchronized(this@DraftPaper) {
                if (withSave === paper) withSave = null
                val formLetGo = gone || paper !== picked
                if (saved || formLetGo) paper?.deleteTemp()
            }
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
