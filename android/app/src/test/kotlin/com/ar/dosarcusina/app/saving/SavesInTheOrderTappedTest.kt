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

    /** A pool that starts each batch of work handed to it last first, all on the test's thread. */
    private class LastFirst : CoroutineDispatcher() {
        private val handed = ArrayDeque<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            handed += block
        }

        fun runAll() {
            while (handed.isNotEmpty()) {
                val batch = handed.toList().asReversed()
                handed.clear()
                batch.forEach(Runnable::run)
            }
        }
    }

    private companion object {
        val TAPS = listOf(1, 2, 3)
    }
}
