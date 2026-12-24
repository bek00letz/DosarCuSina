package com.ar.dosarcusina.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.retain.RetainObserver
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.setValue
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.saving.BinderSaves
import com.ar.dosarcusina.app.saving.SaveTurns
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.ui.ds.DSToast

/** How a form's save went, as the form shown takes it: only what the form needs of it. */
sealed interface FormOutcome<out T> {
    /** Saved: what the form needs of what was saved (a new record's id), never its undo receipt. */
    data class Saved<out T>(val value: T) : FormOutcome<T>

    /** Not saved: what the step asked (a lower counter, an example) or why it failed. */
    data class Refused(val reason: Throwable) : FormOutcome<Nothing>
}

/**
 * How a save went, said on its form: [onSaved] with what it kept, else why it didn't work in plain words
 * ([onRefused]). A form whose save can also ask something (a lower counter, an example) reads
 * [FormOutcome.Refused] itself.
 */
fun <T> FormOutcome<T>.handled(onSaved: (T) -> Unit, onRefused: (String) -> Unit) = when (this) {
    is FormOutcome.Saved -> onSaved(value)
    is FormOutcome.Refused -> onRefused(SaveFailureWording.message(reason, formKept = true))
}

/**
 * A form's „Salvează”, kept through the activity being made again, as its draft is ([rememberDraft]).
 * A save runs once ([SaveKind.ONCE]: a tap while one runs does nothing), away from the main thread, by
 * the screens' one way of saving ([BinderSaves.launch]); a save tapped always runs.
 *
 * How it went is held until a form takes it ([Outcome]): the form shown when it ends, or the one Android
 * draws again after it, so the form made again closes after its save, or shows what the step asked.
 * Until then, and after a save until the form has gone, [isSaving] stays on, so a form that comes back
 * full never offers to save again. What the person must see whatever happens to the form ([run]'s
 * `toast`, with its „Anulează”) goes to the shell shown when the save ends; when the form is gone for
 * good (closed, or its lock came back while Android made it again), a failure is said there too.
 *
 * It holds nothing of a screen (no context, launcher or callback): only the app's saves.
 */
@Stable
class FormSaves<T : Any> internal constructor(private val saves: BinderSaves) : RetainObserver {
    private val order = SaveTurns()
    private var running by mutableStateOf(false)
    private var waiting by mutableStateOf<FormOutcome<T>?>(null)
    private var saved by mutableStateOf(false)
    private var gone = false

    /** A save runs, its outcome waits for the form, or it saved and the form is leaving. */
    val isSaving: Boolean get() = running || waiting != null || saved

    /**
     * Runs [save] on [binder] away from the main thread, unless one runs. Then, on the main thread:
     * [toast] for what was saved, on the shell shown then, and what the form needs of it ([keep]) held
     * for the form.
     */
    fun <R : Any> run(
        binder: OpenBinder,
        save: () -> R,
        toast: (R) -> DSToast? = { null },
        keep: (R) -> T,
        ended: (saved: Boolean) -> Unit = {},
    ) = through({ work -> binder.whileOpen(work) }, save, toast, keep, ended)

    /** [run], through [door] in place of a binder's: the tests' way in. */
    internal fun <R : Any> through(
        door: (() -> R) -> R?,
        save: () -> R,
        toast: (R) -> DSToast?,
        keep: (R) -> T,
        ended: (saved: Boolean) -> Unit = {},
    ) {
        if (isSaving) return
        running = true
        saves.launch(door, order, save) { result ->
            running = false
            ended(result.isSuccess)
            val outcome = result.fold(
                onSuccess = { done ->
                    toast(done)?.let(saves.toasts::show)
                    FormOutcome.Saved(keep(done))
                },
                onFailure = { FormOutcome.Refused(it) },
            )
            if (gone) say(outcome) else waiting = outcome
        }
    }

    /** Takes [outcome] for the form, once: false when another form took it first. */
    internal fun take(outcome: FormOutcome<T>): Boolean {
        if (waiting !== outcome) return false
        waiting = null
        if (outcome is FormOutcome.Saved) saved = true
        return true
    }

    /** What waits for the form, if anything: the tests' way to look. */
    internal val outcome: FormOutcome<T>? get() = waiting

    /**
     * Hands how the save went to [handle], in this form: once, after the form is drawn, even when the
     * save ended while Android was making the form again.
     */
    @Composable
    fun Outcome(handle: (FormOutcome<T>) -> Unit) {
        val shown = waiting
        val latest by rememberUpdatedState(handle)
        LaunchedEffect(shown) {
            if (shown != null && take(shown)) latest(shown)
        }
    }

    /** A failure no form will take is said on the shell shown now; a save already had its toast. */
    private fun say(outcome: FormOutcome<T>) {
        if (outcome is FormOutcome.Refused) saves.sayFailure(outcome.reason)
    }

    override fun onRetained() = Unit

    override fun onEnteredComposition() = Unit

    override fun onExitedComposition() = Unit

    /** The form is gone for good: what waits, and what a running save ends with, is said as a toast. */
    override fun onRetired() {
        gone = true
        waiting?.let(::say)
        waiting = null
    }

    /** Made and never kept: gone as a retired one is. */
    override fun onUnused() = onRetired()
}

/**
 * The form's [FormSaves], kept through the activity being made again for what [keys] name (the record
 * the form is for), with the open binder beside them as [rememberDraft]'s are.
 */
@Composable
fun <T : Any> rememberFormSaves(vararg keys: Any?): FormSaves<T> {
    val saves = LocalAppGraph.current.saves
    val binder = LocalOpenBinder.current
    return retain(saves, binder, *keys) { FormSaves(saves) }
}
