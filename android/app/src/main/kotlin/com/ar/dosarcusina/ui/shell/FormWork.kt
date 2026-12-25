package com.ar.dosarcusina.ui.shell

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.retain.RetainObserver
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.cancellation.CancellationException

/**
 * Work a form starts that isn't its save (a paper being read), kept through the activity being made
 * again, as the form's draft is ([rememberDraft]) and its save ([FormSaves]): it goes on while Android
 * makes the screen again, [isRunning] stays on, and what it gave (or why it failed) reaches the form
 * shown when it ends, or the one drawn after it, once ([Outcome]). One runs at a time: work started
 * while one runs, or while what it gave waits for the form, does nothing, so a form never shows one
 * paper's reading for another.
 *
 * When the form is gone for good the work stops, and what it made that no form took is let go
 * ([discard]: a paper's temporary copy deleted then, not at the next launch), also what it finished
 * making just as it was stopped ([Doing.made]). A time limit inside the work ends it as a failure
 * ([attempting]), so the form can start it again.
 *
 * A save is never this: once tapped it finishes, through [FormSaves]. The work is handed the app's
 * context ([Doing.appContext]), never a screen's, and holds nothing else of a screen.
 */
@Stable
class FormWork<T : Any> internal constructor(
    private val appContext: () -> Context,
    private val discard: (T) -> Unit,
    private val scope: CoroutineScope,
) : RetainObserver {
    private var job: Job? = null
    private var running by mutableStateOf(false)
    private var waiting by mutableStateOf<Ended<T>?>(null)
    private var gone = false

    /**
     * How one run of the work ended, waiting for the form: known by itself, never by what it gave, so
     * two runs that gave equal answers each reach the form once and an older one never stands for a newer.
     */
    internal class Ended<T>(val result: Result<T>)

    /** What one run of the work is handed: the app's context, and where it says what it made. */
    inner class Doing internal constructor(private val kept: AtomicReference<T?>) {
        val appContext: Context get() = this@FormWork.appContext()

        /**
         * What the work made, said as soon as it is made (a paper copied, before it is read, on the
         * thread that copied it): let go when the work stops or fails before it hands it back.
         */
        fun made(value: T) = kept.set(value)
    }

    /** The work runs, or what it gave waits for the form. */
    val isRunning: Boolean get() = running || waiting != null

    /** Runs [work], unless work runs, or what it gave still waits for the form, or the form has gone. */
    fun start(work: suspend Doing.() -> T) {
        if (isRunning || gone) return
        running = true
        val kept = AtomicReference<T?>(null)
        job = scope.launch {
            val result = try {
                attempting { Doing(kept).work() }
            } catch (stopped: CancellationException) {
                kept.getAndSet(null)?.let(discard)
                throw stopped
            }
            if (result.isFailure) kept.getAndSet(null)?.let(discard)
            running = false
            if (gone) result.onSuccess(discard) else waiting = Ended(result)
        }
    }

    /**
     * Stops what runs and lets go of what it made, and of what waits for the form: the form went on without
     * it (a draft put back over what a paper was read for). Work can start again at once.
     */
    fun stop() {
        job?.cancel()
        waiting?.result?.onSuccess(discard)
        waiting = null
        running = false
    }

    /** Takes [ended] for the form, once: false when another form took it first, or a newer run's waits. */
    internal fun take(ended: Ended<T>): Boolean {
        if (waiting !== ended) return false
        waiting = null
        return true
    }

    /** How the run that waits for the form ended, if one does: the tests' way to look. */
    internal val ended: Ended<T>? get() = waiting

    /**
     * Hands what the work gave to [handle], in this form: once, after the form is drawn, even when the
     * work ended while Android was making the form again.
     */
    @Composable
    fun Outcome(handle: (Result<T>) -> Unit) {
        val shown = waiting
        val latest by rememberUpdatedState(handle)
        LaunchedEffect(shown) {
            if (shown != null && take(shown)) latest(shown.result)
        }
    }

    override fun onRetained() = Unit

    override fun onEnteredComposition() = Unit

    override fun onExitedComposition() = Unit

    /** The form is gone for good: the work stops, and what it made that waits for it is let go. */
    override fun onRetired() {
        gone = true
        stop()
        scope.cancel()
    }

    /** Made and never kept: gone as a retired one is. */
    override fun onUnused() = onRetired()
}

/**
 * Runs [step], a part of a form's work that takes time (a paper read, Face ID asked, what a change
 * would pause read), and says how it went. When the work it runs in is stopped (the form gone for good,
 * or the screen made again) the stop goes on and nothing is said of it, so the form shown next never
 * reads a failure that didn't happen. A stop the step meets on its own, a time limit inside it
 * (`withTimeout`), is a failure like any other.
 */
suspend fun <R> attempting(step: suspend () -> R): Result<R> = try {
    Result.success(step())
} catch (stopped: CancellationException) {
    currentCoroutineContext().ensureActive()
    Result.failure(stopped)
} catch (@Suppress("TooGenericExceptionCaught") failed: Exception) {
    Result.failure(failed)
}

/**
 * The form's [FormWork], kept through the activity being made again for what [keys] name (the record
 * the form is for), with the open binder beside them as [rememberDraft]'s are. It runs on the main
 * thread, as the form's own state is written; [discard] lets go of what it made that no form takes.
 */
@Composable
fun <T : Any> rememberFormWork(vararg keys: Any?, discard: (T) -> Unit = {}): FormWork<T> {
    val binder = LocalOpenBinder.current
    val app = LocalContext.current.applicationContext
    return retain(binder, *keys) { FormWork({ app }, discard, MainScope()) }
}
