package com.ar.dosarcusina.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember

/**
 * What the person typed into a screen's search (Caută, Agendă), kept by the open binder's router, above
 * the tabs: it stays while the person switches tabs and while Android makes the activity again, and
 * only in memory, never in what Android saves of the screen. When Android closes the app it goes.
 *
 * Each text belongs to the place it was typed: a tab's first screen ([AppTab]) for as long as the
 * binder is open, a pushed screen ([AppRoute]) until it is taken off every tab ([keepOnly]), so a
 * screen opened again later starts empty, as before.
 */
@Stable
class TypedSearches internal constructor() {
    private val texts = mutableStateMapOf<Any, String>()

    /** The text typed at [place]: an [AppTab] for a tab's first screen, else the pushed [AppRoute]. */
    fun at(place: Any): MutableState<String> = Typed(place)

    /** Lets go of the texts of pushed screens no longer on any tab ([stacks]). */
    internal fun keepOnly(stacks: Collection<List<AppRoute>>) {
        texts.keys.filter { it is AppRoute && stacks.none { stack -> it in stack } }.forEach(texts::remove)
    }

    private inner class Typed(private val place: Any) : MutableState<String> {
        override var value: String
            get() = texts[place].orEmpty()
            set(typed) {
                if (typed.isEmpty()) texts.remove(place) else texts[place] = typed
            }

        override fun component1(): String = value

        override fun component2(): (String) -> Unit = { value = it }
    }
}

/** The text typed into the search at [place], as the router keeps it ([TypedSearches]). */
@Composable
fun rememberTypedSearch(place: Any): MutableState<String> {
    val router = LocalShellRouter.current
    return remember(router, place) { router.typed.at(place) }
}
