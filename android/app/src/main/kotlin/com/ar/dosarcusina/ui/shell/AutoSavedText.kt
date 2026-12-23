package com.ar.dosarcusina.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.ar.dosarcusina.app.graph.OpenBinder

/**
 * Text that saves as it is typed („Se salvează pe măsură ce scrii.”, a firm's notes). The field shows
 * and edits [text]. Each pause in typing, the page closing, and a step of the page's that must come
 * after the words (deleting the firm) hand the text as last typed to [send], which saves it
 * [SaveKind.IN_ORDER] through the page's [ScreenSaves], once for each text: the same text sent twice
 * (a pause, then the page closing) saves once, and typing makes no undo receipts. A save that fails
 * leaves its text unsent, so the next pause or the page closing tries it again; once the page has
 * closed, the shell says it didn't save.
 *
 * The field follows what is stored ([storedIs]): when the text changes elsewhere (the edit sheet,
 * another device) and nothing typed here is unsent or still saving, the field takes it up. While
 * something typed waits, what was typed stays, and a snapshot of the page's own earlier save, coming
 * back while the person types on, never replaces newer words.
 */
@Stable
class AutoSavedText internal constructor(stored: String) {
    /** What the field shows and the person edits. */
    var text by mutableStateOf(stored)

    /** The text last handed to a save that hasn't failed: what is, or will be, stored. */
    private var sent = stored

    /** The text the last save that ended well stored (at first, what the page opened with). */
    private var saved = stored

    /** How many of this text's saves are waiting or running. */
    private var saving = 0

    /**
     * What this page sent since the store last showed what it sent last: a snapshot holding one of
     * them is the page's own earlier save coming back, never a change from elsewhere.
     */
    private val ownSince = mutableSetOf<String>()

    /** Saves [text] with [save], unless it is what was last sent. */
    fun send(text: String, saves: ScreenSaves, binder: OpenBinder, save: (String) -> Unit) {
        if (!sends(text)) return
        saves.run(SaveKind.IN_ORDER, binder, save = { save(text) }) { result -> ended(text, result.isSuccess) }
    }

    /** Whether [text] differs from what was last sent, beyond the spaces around it; it is sent from now on. */
    internal fun sends(text: String): Boolean {
        if (text.trim() == sent.trim()) return false
        sent = text
        saving += 1
        ownSince += text.trim()
        return true
    }

    /** The save of [text] ended; a failed one, unless a later text was sent meanwhile, leaves it unsent. */
    internal fun ended(text: String, savedWell: Boolean) {
        saving -= 1
        if (savedWell) saved = text else if (sent == text) sent = saved
    }

    /**
     * The text stored now is [stored]. What the page sent last, stored, means its own saves have all
     * come back; one of its earlier texts is its own save coming back late, and changes nothing. Any
     * other text changed elsewhere: the field takes it up only when nothing typed waits, all of it
     * sent and every save of it ended. Text the same but for the spaces around it (the store keeps it
     * trimmed) leaves the field as typed.
     */
    internal fun storedIs(stored: String) {
        val kept = stored.trim()
        if (kept == sent.trim()) return ownSince.clear()
        if (kept in ownSince) return
        val waiting = text.trim() != sent.trim() || saving > 0
        if (waiting || kept == text.trim()) return
        text = stored
        sent = stored
        saved = stored
    }
}

/** The page's [AutoSavedText] for the text stored as [stored], following it as it changes. */
@Composable
fun rememberAutoSavedText(key: Any, stored: String): AutoSavedText {
    val typed = remember(key) { AutoSavedText(stored) }
    LaunchedEffect(typed, stored) { typed.storedIs(stored) }
    return typed
}
