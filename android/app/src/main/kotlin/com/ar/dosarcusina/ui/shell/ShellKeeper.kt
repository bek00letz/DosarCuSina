package com.ar.dosarcusina.ui.shell

import android.os.Bundle
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import com.ar.dosarcusina.app.graph.OpenBinder

/**
 * What the shell keeps beyond one activity: the [navigator] every way in goes through (a link, a
 * reminder, the widget, a completion, the share's landing), with the routes it holds, and the
 * [router] of the open binder (the tab, each tab's screens, what is up over them). The activity holds
 * it where a new activity finds it again (MainActivity's model), so the activity made again for the
 * app's language on a first launch, or for any other change, loses no route and no place.
 *
 * When Android closes the app in the background, the model goes too: the places are written into
 * the activity's saved state ([keptIn], [places]) and the first router after it starts from them
 * ([restored]), so the person comes back to the tab, the screens and the sheet they left. A screen
 * there (Setări's backup, a form with a photo or a file to pick) is drawn where it was, so what the
 * phone's picker answers reaches it under the same key.
 */
@Stable
class ShellKeeper(
    /** Where the person was when Android last closed the app; null on a fresh start. */
    restored: ShellPlaces? = null,
) {
    /** Whether the app lock is closed now, as the shell last said ([AppRoot]'s `onLockChanged`). */
    var appLocked: Boolean by mutableStateOf(false)

    val navigator: AppNavigator = AppNavigator { appLocked }.apply {
        restored?.waitingRoute?.let { open(it) }
        restored?.waitingBackup?.let { keepWaiting(it) }
    }

    private var routerBinder: OpenBinder? = null
    private var kept: ShellRouter? = null

    /** The places the first router starts from, until it is made. */
    private var restored: ShellPlaces? = restored

    /** The router of [binder]: the same one while that binder stays open, a new one for another. */
    fun router(binder: OpenBinder): ShellRouter {
        kept?.takeIf { routerBinder === binder }?.let { return it }
        return ShellRouter(restored ?: ShellPlaces.START).also {
            kept = it
            routerBinder = binder
            restored = null
        }
    }

    /**
     * Where the person is now, with the route and the backup still waiting: the router's places, or
     * the ones it will start from while the binder is still opening.
     */
    val places: ShellPlaces
        get() = (kept?.places ?: restored ?: ShellPlaces.START)
            .copy(waitingRoute = navigator.pendingRoute, waitingBackup = navigator.pendingBackup)

    companion object {
        private const val KEY = "dosar.shell"
        private const val LINES = "places"

        /**
         * The keeper of an activity's model, from the [handle] Android keeps for it: it starts where
         * the person was when Android last closed the app, and writes its places there each time
         * Android saves the activity's state.
         */
        fun keptIn(handle: SavedStateHandle): ShellKeeper {
            val lines = handle.get<Bundle>(KEY)?.getStringArrayList(LINES)
            val keeper = ShellKeeper(lines?.let(ShellPlaces::read))
            handle.setSavedStateProvider(KEY) {
                Bundle().apply { putStringArrayList(LINES, ArrayList(keeper.places.lines)) }
            }
            return keeper
        }
    }
}
