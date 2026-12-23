package com.ar.dosarcusina.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.saving.BinderSaves
import com.ar.dosarcusina.app.saving.SaveTurns
import com.ar.dosarcusina.ui.ds.DSToast

/** How a screen's save meets a tap that comes while it runs. Every save says which. */
enum class SaveKind {
    /**
     * Files something or ends the screen („Salvează”, deleting, moving, archiving): a second tap while
     * one runs does nothing.
     */
    ONCE,

    /**
     * A small change on a screen that stays (stars, „Rotește”, a switch): each waits for the one before
     * and none is lost. A step that builds on a value reads it from the store when its turn comes.
     */
    IN_ORDER,
}

/**
 * A screen's saves ([BinderSaves]): every tap that changes the binder goes through [run], so a save
 * that waits for the binder (an import, a large delete) never stops the screen answering. The
 * screen's saves run one after the other, in the order tapped.
 *
 * A save that was tapped always runs, even when its screen closes before or while it does. A save
 * that ends a page says which ([run]'s `ends`): once it has saved, the router takes that page off its
 * tab wherever the person is ([ShellRouter.leave]), whether or not the screen is still drawn, and the
 * page keeps what it showed until it goes ([holdsWhatItShowed]), never „Nu mai e aici” for a record
 * its own save took away. What else the screen does after it ([run]'s `then`: close a sheet, show
 * its error) happens only while the screen is there; what the person must still see ([run]'s
 * `toast`, with its „Anulează”, and a failure the screen can no longer show) goes to the shell shown
 * when it ends. A question a step asks (a lower counter, an example) comes back to `then` before
 * anything is written: with the screen gone, nothing is saved and the failure says so.
 */
@Stable
class ScreenSaves internal constructor(
    private val saves: BinderSaves,
    /** The router of the shell the screen is drawn in: where a page a save ends is taken off. */
    private val router: ShellRouter?,
) {
    private val order = SaveTurns()
    private var onceRunning by mutableIntStateOf(0)
    private var ending by mutableIntStateOf(0)
    private var ended by mutableStateOf(false)

    /** Whether the screen is still shown: what follows a save comes back only then. */
    internal var isShown = true

    /**
     * A [SaveKind.ONCE] save of this screen is waiting or running: its button is off and its form
     * takes no edits ([com.ar.dosarcusina.ui.ds.DSHoldsInput]), since what it saves was read at the tap.
     */
    val isSaving: Boolean get() = onceRunning > 0

    /**
     * A save that ends this page runs, or has ended it: the page draws what it showed before it, so
     * the record its own save takes away never shows as gone while the page leaves.
     */
    val holdsWhatItShowed: Boolean get() = ending > 0 || ended

    /**
     * Runs [save] on [binder] away from the main thread, as [kind] says. Then, on the main thread:
     * the page [ends] taken off its tab, once saved; [toast] for what was saved, on the shell shown
     * then; and [then] with how it went, while the screen is still there. A failure the screen is gone
     * for is said as a toast.
     */
    fun <T : Any> run(
        kind: SaveKind,
        binder: OpenBinder,
        save: () -> T,
        ends: AppRoute? = null,
        toast: ((T) -> DSToast?)? = null,
        then: (Result<T>) -> Unit = {},
    ) = through(kind, { work -> binder.whileOpen(work) }, save, ends, toast, then)

    /** [run], through [door] in place of a binder's: the tests' way in. */
    internal fun <T : Any> through(
        kind: SaveKind,
        door: (() -> T) -> T?,
        save: () -> T,
        ends: AppRoute?,
        toast: ((T) -> DSToast?)?,
        then: (Result<T>) -> Unit,
    ) {
        if (kind == SaveKind.ONCE) {
            if (isSaving) return
            onceRunning += 1
        }
        if (ends != null) ending += 1
        saves.launch(door, order, save) { result ->
            if (kind == SaveKind.ONCE) onceRunning -= 1
            if (ends != null) {
                if (result.isSuccess) ended = true
                ending -= 1
                if (result.isSuccess) router?.leave(ends)
            }
            result.getOrNull()?.let { saved -> toast?.invoke(saved)?.let(saves.toasts::show) }
            when {
                isShown -> then(result)
                result.isFailure -> result.exceptionOrNull()?.let(saves::sayFailure)
            }
        }
    }
}

/** The screen's [ScreenSaves], for as long as it is shown; drawn inside the shell, with its router. */
@Composable
fun rememberScreenSaves(): ScreenSaves {
    val saves = LocalAppGraph.current.saves
    val router = LocalShellRouter.current
    val screen = remember(saves, router) { ScreenSaves(saves, router) }
    DisposableEffect(screen) {
        screen.isShown = true
        onDispose { screen.isShown = false }
    }
    return screen
}
