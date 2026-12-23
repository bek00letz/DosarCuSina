package com.ar.dosarcusina.ui.shell

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * A form's work that isn't its save (a paper being read), kept while Android makes the activity again:
 * what it gave waits for the form shown next and is taken once, one runs at a time, and when the form
 * is gone for good it stops and what it made is let go, also what it finished making just then. A
 * time limit inside the work is a failure, never the form going.
 */
class FormWorkTest {
    private val mainThread = Executors.newSingleThreadExecutor { Thread(it, "main") }
    private val main = mainThread.asCoroutineDispatcher()
    private val ioThreads = Executors.newCachedThreadPool()
    private val io = ioThreads.asCoroutineDispatcher()
    private val letGo = CopyOnWriteArrayList<String>()
    private val scope = CoroutineScope(SupervisorJob() + main)
    private val work = FormWork<String>({ error("no screen in these tests") }, { letGo += it }, scope)

    @AfterEach
    fun stop() {
        scope.cancel()
        mainThread.shutdownNow()
        ioThreads.shutdownNow()
    }

    /** Runs [step] on the main thread and waits for it. */
    private fun <T> onMain(step: () -> T): T = mainThread.submit(step).get(WAIT_SECONDS, TimeUnit.SECONDS)

    /** Waits until [condition] holds on the main thread, or fails saying [what] never came. */
    private fun waitUntil(what: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS)
        while (!onMain(condition)) {
            check(System.nanoTime() < deadline) { "Never came: $what" }
            Thread.sleep(POLL_MILLIS)
        }
    }

    @Test
    fun whatTheWorkGaveWaitsForTheFormAndIsTakenOnce() {
        onMain { work.start { "factura.pdf" } }
        waitUntil("the reading to end") { work.ended != null }
        val ended = onMain { work.ended!! }
        assertTrue(onMain { work.isRunning }, "it still runs for the form until a form takes it")
        assertTrue(onMain { work.take(ended) })
        assertFalse(onMain { work.take(ended) }, "a second form takes nothing")
        assertFalse(onMain { work.isRunning })
        assertEquals("factura.pdf", ended.result.getOrNull())
        assertTrue(letGo.isEmpty(), "what the form took is the form's")
    }

    @Test
    fun aSecondPaperPickedWhileOneIsReadNeverGetsTheFirstOnesReading() {
        val reading = CountDownLatch(1)
        onMain { work.start { withContext(io) { reading.await(WAIT_SECONDS, TimeUnit.SECONDS) }; "first" } }
        var secondRan = false
        onMain { work.start { secondRan = true; "second" } }
        reading.countDown()
        waitUntil("the first reading to end") { work.ended != null }
        onMain { work.start { secondRan = true; "third" } }
        assertFalse(secondRan, "nothing else starts while one is read or its reading waits for the form")
        assertEquals("first", onMain { work.ended?.result?.getOrNull() })
    }

    @Test
    fun theFormGoneForGoodStopsTheWorkAndLetsGoOfTheCopyItFinishedJustThen() {
        val copying = CountDownLatch(1)
        val formGone = CountDownLatch(1)
        onMain {
            work.start {
                withContext(io) {
                    copying.countDown()
                    // The copy is still being written as the form goes; it is finished just after.
                    formGone.await(WAIT_SECONDS, TimeUnit.SECONDS)
                    "copy-of-page".also { made(it) }
                }
                error("never read: the form has gone")
            }
        }
        assertTrue(copying.await(WAIT_SECONDS, TimeUnit.SECONDS))
        onMain { work.onRetired() }
        formGone.countDown()
        waitUntil("the copy to be let go") { letGo.isNotEmpty() }
        assertEquals(listOf("copy-of-page"), letGo)
        assertNull(onMain { work.ended }, "nothing waits for a form that has gone")
    }

    @Test
    fun whatWaitsWhenTheFormGoesIsLetGo() {
        onMain { work.start { "factura.pdf" } }
        waitUntil("the reading to end") { work.ended != null }
        onMain { work.onRetired() }
        assertEquals(listOf("factura.pdf"), letGo)
        onMain { work.start { "later.pdf" } }
        assertFalse(onMain { work.isRunning }, "a form that has gone starts nothing")
    }

    @Test
    fun workThatFailsLetsGoOfWhatItMadeAndSaysWhy() {
        onMain { work.start { made("copy-of-page"); error("not a document") } }
        waitUntil("the reading to end") { work.ended != null }
        assertEquals("not a document", onMain { work.ended?.result?.exceptionOrNull()?.message })
        assertEquals(listOf("copy-of-page"), letGo)
    }

    @Test
    fun aTimeLimitInsideTheWorkIsAFailureAndThePaperCanBePickedAgain() {
        onMain { work.start { withTimeout(1) { awaitCancellation() } } }
        waitUntil("the reading to end") { work.ended != null }
        val ended = onMain { work.ended!! }
        assertTrue(ended.result.exceptionOrNull() is TimeoutCancellationException, "a time limit is a failure")
        assertTrue(onMain { work.take(ended) })
        assertFalse(onMain { work.isRunning }, "the picker isn't held for good")

        onMain { work.start { "factura.pdf" } }
        waitUntil("the reading started again to end") { work.ended != null }
        assertEquals("factura.pdf", onMain { work.ended?.result?.getOrNull() })
    }

    @Test
    fun twoRunsThatGiveEqualAnswersEachReachTheFormOnceAndAnOldOneNeverStandsForTheNew() {
        onMain { work.start { "factura.pdf" } }
        waitUntil("the first reading to end") { work.ended != null }
        val first = onMain { work.ended!! }
        assertTrue(onMain { work.take(first) })

        onMain { work.start { "factura.pdf" } }
        waitUntil("the second reading to end") { work.ended != null }
        val second = onMain { work.ended!! }
        assertFalse(onMain { work.take(first) }, "the first run's end, already taken, takes nothing")
        assertTrue(onMain { work.isRunning }, "the second still waits for the form")
        assertTrue(onMain { work.take(second) }, "the second reaches the form, though it gave the same")
        assertFalse(onMain { work.take(second) })
    }

    @Test
    fun aStepStoppedWithItsFormSaysNothingAndOneThatFailsSaysWhy() {
        val said = CopyOnWriteArrayList<Result<String>>()
        val asking = CountDownLatch(1)
        val form = scope.launch { said += attempting { asking.countDown(); awaitCancellation() } }
        assertTrue(asking.await(WAIT_SECONDS, TimeUnit.SECONDS))
        runBlocking { form.cancelAndJoin() }
        assertTrue(said.isEmpty(), "the form shown next reads no failure that didn't happen")

        val failed = runBlocking { attempting<String> { error("no room") } }
        assertEquals("no room", failed.exceptionOrNull()?.message)
        val timedOut = runBlocking { attempting { withTimeout(1) { awaitCancellation() } } }
        assertTrue(timedOut.exceptionOrNull() is TimeoutCancellationException, "a time limit is a failure")
    }

    private companion object {
        const val WAIT_SECONDS = 10L
        const val POLL_MILLIS = 10L
    }
}
