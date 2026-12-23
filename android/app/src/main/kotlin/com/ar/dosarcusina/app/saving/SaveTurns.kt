package com.ar.dosarcusina.app.saving

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job

/**
 * Turns for steps that run one after the other in the order they were tapped. A turn is taken at the
 * tap, on the tapping thread ([take]), before anything goes to another thread, so the order is the
 * taps' whatever order the threads then start in. Each step waits for the turn before its own
 * ([Turn.await]) and passes its own on once it has run ([Turn.pass]), whether it saved, failed or was
 * cancelled; one cancelled while it waits passes its turn on only once the turn before it has passed,
 * so two steps never run at once.
 */
class SaveTurns {
    private val lock = Any()
    private var last: Job? = null

    /** The next turn, after every turn taken before it. */
    fun take(): Turn = synchronized(lock) {
        val mine = CompletableDeferred<Unit>()
        val before = last
        last = mine
        Turn(before, mine)
    }

    /** One step's turn: it waits for [before] and is passed on through [mine]. */
    class Turn internal constructor(private val before: Job?, private val mine: CompletableDeferred<Unit>) {
        /** Waits until every turn taken before this one has been passed on. */
        suspend fun await() {
            before?.join()
        }

        /** Passes the turn on to the next one, once the turn before it has passed; again, nothing. */
        fun pass() {
            val prior = before
            if (prior == null || prior.isCompleted) {
                mine.complete(Unit)
            } else {
                prior.invokeOnCompletion { mine.complete(Unit) }
            }
        }
    }
}
