package com.ar.dosarcusina.app.saving

import android.os.Looper
import com.ar.dosarcusina.store.PersistenceLog

/**
 * The guard at the binder's door: every outermost step asks it first ([com.ar.dosarcusina.store.UnitOfWork]'s
 * `beforeStep`). A step on the main thread is a save a screen made around [BinderSaves] (its
 * [com.ar.dosarcusina.ui.shell.ScreenSaves]), which would stop the screen answering while the binder
 * is busy. It is logged by its kind. A build the phone can debug ([stops]: the development build,
 * and the one the launch checks open) refuses the step there: where nothing catches it the app stops,
 * and where a screen catches it (`runCatching`) the save fails and the screen says so, with the
 * fault in the log. Either way such a save is found the first time somebody, or a phone test, runs
 * it in that build. The build people get only logs it, so their save still happens.
 */
class MainThreadSaves(
    private val log: PersistenceLog,
    /** Whether a step on the main thread stops the app, after it is logged. */
    private val stops: Boolean,
    /** Whether the step runs on the main thread. */
    private val isMainThread: () -> Boolean,
) {
    fun check() {
        if (!isMainThread()) return
        log.write(PersistenceLog.Entry(PersistenceLog.Level.FAULT, STEP, KIND))
        check(!stops) { "A step ran on the main thread: run it through the screen's saves (ScreenSaves)." }
    }

    companion object {
        /** No guard: the tests that make the graph by hand. */
        val NONE = MainThreadSaves(PersistenceLog {}, stops = false) { false }

        /** The phone's: its main looper's thread, stopping where the app can be debugged ([debuggable]). */
        fun android(log: PersistenceLog, debuggable: Boolean) =
            MainThreadSaves(log, stops = debuggable) { Looper.getMainLooper().isCurrentThread }

        internal const val STEP = "Saving on the main thread"
        internal const val KIND = "MainThread"
    }
}
