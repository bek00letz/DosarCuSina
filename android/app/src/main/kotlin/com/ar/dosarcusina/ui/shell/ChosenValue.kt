package com.ar.dosarcusina.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.ar.dosarcusina.app.graph.OpenBinder

/**
 * A value the person chose outright on a page that stays (a job's stars, a firm's „Aș chema din
 * nou”): it shows at once ([shown]) and saves [SaveKind.IN_ORDER] through the page's [ScreenSaves],
 * so the choice never lags behind the tap. Once every save of it has ended, the page shows what is
 * stored again, from the snapshot that carries the save, so nothing jumps back for a frame. A failed
 * save puts back what is stored, and the page says why.
 */
@Stable
class ChosenValue<V> internal constructor(private var stored: V) {
    private class Choice<V>(val value: V)

    private var choice by mutableStateOf<Choice<V>?>(null)
    private var running by mutableIntStateOf(0)

    /** Every save has ended well, and the snapshot that carries the last one hasn't come yet. */
    private var awaitingSnapshot = false

    /** What the page shows: the person's choice while it saves (no stars too), else what is stored. */
    val shown: V get() = choice.let { if (it != null) it.value else stored }

    /** Shows [value] now and saves it with [save], after the page's saves before it. */
    fun choose(saves: ScreenSaves, binder: OpenBinder, value: V, save: (V) -> Unit, failed: (Throwable) -> Unit) {
        chosen(value)
        saves.run(SaveKind.IN_ORDER, binder, save = { save(value) }) { result ->
            ended(result.exceptionOrNull(), failed)
        }
    }

    internal fun chosen(value: V) {
        choice = Choice(value)
        running += 1
        awaitingSnapshot = false
    }

    internal fun ended(failure: Throwable?, failed: (Throwable) -> Unit) {
        running -= 1
        when {
            failure != null -> {
                if (running == 0) choice = null
                failed(failure)
            }
            running > 0 -> Unit
            choice?.value == stored -> choice = null
            else -> awaitingSnapshot = true
        }
    }

    /** What is stored now, from the page's snapshot each time it draws. */
    internal fun storedIs(value: V) {
        stored = value
    }

    /** The stored value changed: the snapshot carrying the last save has come, or another device's. */
    internal fun storedChanged() {
        if (running == 0 && awaitingSnapshot) {
            awaitingSnapshot = false
            choice = null
        }
    }
}

/** The page's [ChosenValue] for a value stored as [stored]. */
@Composable
fun <V> rememberChosenValue(stored: V): ChosenValue<V> {
    val chosen = remember { ChosenValue(stored) }
    chosen.storedIs(stored)
    LaunchedEffect(stored) { chosen.storedChanged() }
    return chosen
}
