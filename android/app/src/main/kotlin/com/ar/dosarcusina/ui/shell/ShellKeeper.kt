package com.ar.dosarcusina.ui.shell

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ar.dosarcusina.app.graph.OpenBinder

/**
 * What the shell keeps beyond one activity: the [navigator] every way in goes through (a link, a
 * reminder, the widget, a completion, the share's landing), with the routes it holds, and the
 * [router] of the open binder (the tab, each tab's screens, what is up over them). The activity holds
 * it where a new activity finds it again (MainActivity's model), so the activity made again for the
 * app's language on a first launch, or for any other change, loses no route and no place.
 */
@Stable
class ShellKeeper {
    /** Whether the app lock is closed now, as the shell last said ([AppRoot]'s `onLockChanged`). */
    var appLocked: Boolean by mutableStateOf(false)

    val navigator: AppNavigator = AppNavigator { appLocked }

    private var routerBinder: OpenBinder? = null
    private var kept: ShellRouter? = null

    /** The router of [binder]: the same one while that binder stays open, a new one for another. */
    fun router(binder: OpenBinder): ShellRouter {
        kept?.takeIf { routerBinder === binder }?.let { return it }
        return ShellRouter().also {
            kept = it
            routerBinder = binder
        }
    }
}
