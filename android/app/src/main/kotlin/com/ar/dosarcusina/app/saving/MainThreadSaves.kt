package com.ar.dosarcusina.app.saving

import android.os.Looper
import com.ar.dosarcusina.store.PersistenceLog

/**
 * The guard at the binder's door: every outermost step asks it first ([com.ar.dosarcusina.store.UnitOfWork]'s
 * `beforeStep`). A step on the main thread is a save a screen made around [BinderSaves]; it is
 * logged by its kind, never stopped, so a person's save still happens.
 */
class MainThreadSaves(
    private val log: PersistenceLog,
    /** Whether the step runs on the main thread. */
    private val isMainThread: () -> Boolean,
) {
    fun check() {
        if (isMainThread()) log.write(PersistenceLog.Entry(PersistenceLog.Level.FAULT, STEP, KIND))
    }

    companion object {
        /** No guard: the tests that make the graph by hand. */
        val NONE = MainThreadSaves(PersistenceLog {}) { false }

        /** The phone's: its main looper's thread. */
        fun android(log: PersistenceLog) = MainThreadSaves(log) { Looper.getMainLooper().isCurrentThread }

        internal const val STEP = "Saving on the main thread"
        internal const val KIND = "MainThread"
    }
}
