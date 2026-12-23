package com.ar.dosarcusina.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.ar.dosarcusina.app.graph.OpenBinder

/**
 * Text that saves as it is typed („Se salvează pe măsură ce scrii.”, a firm's notes): each pause in
 * typing, and the page closing, hands the text as last typed to [send], which saves it
 * [SaveKind.IN_ORDER] through the page's [ScreenSaves], once for each text: the same text sent twice
 * (a pause, then the page closing) saves once, and typing makes no undo receipts. A save that fails
 * leaves its text unsent, so the next pause or the page closing tries it again; once the page has
 * closed, the shell says it didn't save.
 */
class AutoSavedText internal constructor(stored: String) {
    /** The text last handed to a save that hasn't failed: what is, or will be, stored. */
    private var sent = stored

    /** The text the last save that ended well stored (at first, what the page opened with). */
    private var saved = stored

    /** Saves [text] with [save], unless it is what was last sent. */
    fun send(text: String, saves: ScreenSaves, binder: OpenBinder, save: (String) -> Unit) {
        if (!sends(text)) return
        saves.run(SaveKind.IN_ORDER, binder, save = { save(text) }) { result -> ended(text, result.isSuccess) }
    }

    /** Whether [text] differs from what was last sent, beyond the spaces around it; it is sent from now on. */
    internal fun sends(text: String): Boolean {
        if (text.trim() == sent.trim()) return false
        sent = text
        return true
    }

    /** The save of [text] ended; a failed one, unless a later text was sent meanwhile, leaves it unsent. */
    internal fun ended(text: String, savedWell: Boolean) {
        if (savedWell) saved = text else if (sent == text) sent = saved
    }
}

/** The page's [AutoSavedText] for text stored as [stored] when the page opened. */
@Composable
fun rememberAutoSavedText(key: Any, stored: String): AutoSavedText = remember(key) { AutoSavedText(stored) }
