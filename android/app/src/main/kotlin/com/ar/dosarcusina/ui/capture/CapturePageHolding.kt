package com.ar.dosarcusina.ui.capture

import com.ar.dosarcusina.core.capture.CapturedDocumentRef

/**
 * The one owner of the pages a capture staged, as the iOS app's `Holdings`: the pages of the reading
 * shown now ([hold]), let go when a newer reading replaces them or the capture ends ([close]). While a
 * save reads them ([lend]) they are the save's: nothing else lets go of them, not a newer reading, not
 * the capture ending under it. They go when the save says how it went ([giveBack]): kept by a save that
 * worked (the filing let go of them, or they are in the binder now), let go after one that didn't once
 * the capture has ended or a newer reading replaced them, else held again for the next save.
 *
 * Used on the main thread only.
 */
internal class CapturePageHolding(private val release: (CapturedDocumentRef) -> Unit) {
    private var held: CapturedDocumentRef? = null
    private var lent: CapturedDocumentRef? = null
    private var closed = false

    /** Holds [document], the pages of the reading shown now, letting go of the ones held before. */
    fun hold(document: CapturedDocumentRef?) {
        if (document == held) return
        val before = held
        held = document
        if (closed) {
            held = null
            document?.takeIf { it != lent }?.let(release)
        }
        before?.takeIf { it != lent }?.let(release)
    }

    /** A save reads [document] now: it is the save's until [giveBack]. */
    fun lend(document: CapturedDocumentRef?) {
        lent = document
    }

    /** The save that read the pages ended: [saved] when it filed them. */
    fun giveBack(saved: Boolean) {
        val document = lent ?: return
        lent = null
        when {
            saved -> if (held == document) held = null
            closed || held != document -> release(document)
        }
    }

    /** The capture ended: its pages go, unless a save is reading them, which lets go of them when it ends. */
    fun close() {
        closed = true
        val document = held
        held = null
        document?.takeIf { it != lent }?.let(release)
    }
}
