package com.ar.dosarcusina.app.saving

import com.ar.dosarcusina.ui.ds.DSToast
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlin.coroutines.CoroutineContext

/**
 * Saves and „Anulează”s run in the order they were tapped, whatever order their threads start in: here
 * each batch of work handed to the pool starts last first, which a turn taken once a save has started
 * would follow.
 */
class SavesInTheOrderTappedTest {
    private val pool = LastFirst()
    private val saves = BinderSaves(CoroutineScope(SupervisorJob() + pool), Dispatchers.Unconfined)
    private val open: (() -> Int) -> Int? = { it() }

    @Test
    fun `saves run and end in the order tapped, however the pool starts them`() {
        val order = SaveTurns()
        val ran = mutableListOf<Int>()
        val ended = mutableListOf<Int>()
        TAPS.forEach { n -> saves.launch(open, order, { ran += n; n }) { ended += it.getOrThrow() } }
        pool.runAll()
        assertEquals(TAPS, ran)
        assertEquals(TAPS, ended)
    }

    @Test
    fun `the main thread hears each save in its turn, even when the next save runs at once`() {
        // A pool that runs the next save the moment its turn is passed, as a free thread can.
        val main = LastFirst()
        val atOnce = BinderSaves(CoroutineScope(SupervisorJob() + AtOnce), main)
        val order = SaveTurns()
        val before = order.take()
        val heard = mutableListOf<Int>()
        TAPS.forEach { n -> atOnce.launch(open, order, { n }) { heard += it.getOrThrow() } }
        before.pass()
        main.runInOrder()
        assertEquals(TAPS, heard)
    }

    @Test
    fun `a save that fails passes its turn on to the next one`() {
        val order = SaveTurns()
        val ran = mutableListOf<Int>()
        TAPS.forEach { n -> saves.launch(open, order, { ran += n; check(n != 1) { "refused" }; n }) {} }
        pool.runAll()
        assertEquals(TAPS, ran)
    }

    @Test
    fun `undos run in the order tapped, however the pool starts them`() {
        val ran = mutableListOf<Int>()
        val undone = mutableListOf<Int>()
        TAPS.forEach { n -> saves.undo.run({ ran += n }, { undone += n }, DSToast.failure("Nu s-a anulat")) }
        pool.runAll()
        assertEquals(TAPS, ran)
        assertEquals(TAPS, undone)
    }

    @Test
    fun `a step cancelled while it waits passes its turn on only once the one before it has`() = runBlocking {
        val turns = SaveTurns()
        val first = turns.take()
        val second = turns.take()
        val third = turns.take()
        val steps = mutableListOf<String>()
        val waiting = launch {
            try {
                second.await()
                steps += "second"
            } finally {
                second.pass()
            }
        }
        val next = launch {
            third.await()
            steps += "third"
            third.pass()
        }
        yield()
        waiting.cancelAndJoin()
        yield()
        assertEquals(emptyList<String>(), steps, "Nothing runs while the first turn is still out")
        steps += "first"
        first.pass()
        next.join()
        assertEquals(listOf("first", "third"), steps)
    }

    /**
     * A pool that starts each batch of work handed to it last first ([runAll]), all on the test's
     * thread; or, standing for the main thread, in the order handed ([runInOrder]).
     */
    private class LastFirst : CoroutineDispatcher() {
        private val handed = ArrayDeque<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            handed += block
        }

        /** Runs what was handed in the order it was handed, as the main thread does. */
        fun runInOrder() {
            while (handed.isNotEmpty()) handed.removeFirst().run()
        }

        fun runAll() {
            while (handed.isNotEmpty()) {
                val batch = handed.toList().asReversed()
                handed.clear()
                batch.forEach(Runnable::run)
            }
        }
    }

    /** A pool that runs what it is handed right away, inside whatever handed it. */
    private object AtOnce : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) = block.run()
    }

    private companion object {
        val TAPS = listOf(1, 2, 3)
    }
}
