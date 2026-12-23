package com.ar.dosarcusina.ui.shell

import com.ar.dosarcusina.app.saving.BinderSaves
import com.ar.dosarcusina.store.PersistenceLog
import com.ar.dosarcusina.ui.ds.DSToast
import com.ar.dosarcusina.ui.ds.DSToastCenter
import com.ar.dosarcusina.ui.ds.DSToastTone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * A form's save, kept while Android makes the activity again: it runs once, how it went waits for the
 * form shown next and is taken once, the form keeps saving until it has, and a failure no form will
 * take is said on the shell.
 */
class FormSavesTest {
    private val mainThread = Executors.newSingleThreadExecutor { Thread(it, "main") }
    private val ioThreads = Executors.newCachedThreadPool()
    private val appScope = CoroutineScope(SupervisorJob() + ioThreads.asCoroutineDispatcher())
    private val logged = Collections.synchronizedList(ArrayList<PersistenceLog.Entry>())
    private val saves = BinderSaves(appScope, mainThread.asCoroutineDispatcher(), PersistenceLog { logged += it })
    private val toasts = DSToastCenter(saves.undo)

    /** The binder's door, open: every save runs. */
    private val open: (() -> Int) -> Int? = { it() }

    init {
        saves.toasts.showing(toasts)
    }

    @AfterEach
    fun stop() {
        appScope.cancel()
        mainThread.shutdownNow()
        ioThreads.shutdownNow()
    }

    /** Runs [work] on the main thread and waits for it. */
    private fun <T> onMain(work: () -> T): T = mainThread.submit(work).get(WAIT_SECONDS, TimeUnit.SECONDS)

    /** Taps the form's save on the main thread, as its button does. */
    private fun FormSaves<String>.tap(save: () -> Int, toast: (Int) -> DSToast? = { null }) =
        onMain { through(open, save, toast, keep = { "saved $it" }) }

    private fun FormSaves<String>.waiting(): FormOutcome<String>? = onMain { outcome }

    @Test
    fun `how a save went waits for the form, which takes it once`() {
        val form = FormSaves<String>(saves)
        form.tap(save = { 1 })
        waitFor { form.waiting() != null }
        val outcome = form.waiting()
        assertEquals(FormOutcome.Saved("saved 1"), outcome)
        assertTrue(onMain { form.take(outcome!!) }, "the form shown takes it")
        assertFalse(onMain { form.take(outcome!!) }, "and no form takes it twice")
        assertNull(form.waiting())
    }

    @Test
    fun `a second tap while a save runs does nothing`() {
        val form = FormSaves<String>(saves)
        val hold = CountDownLatch(1)
        val runs = AtomicInteger()
        form.tap(save = { runs.incrementAndGet(); hold.await(WAIT_SECONDS, TimeUnit.SECONDS); 1 })
        form.tap(save = { runs.incrementAndGet(); 2 })
        hold.countDown()
        waitFor { form.waiting() != null }
        assertEquals(1, runs.get())
        assertEquals(FormOutcome.Saved("saved 1"), form.waiting())
    }

    @Test
    fun `the form keeps saving until it takes how it went, and after a save until it goes`() {
        val form = FormSaves<String>(saves)
        form.tap(save = { 1 })
        assertTrue(onMain { form.isSaving }, "while it runs")
        waitFor { form.waiting() != null }
        assertTrue(onMain { form.isSaving }, "while what it saved waits for the form made again")
        onMain { form.take(form.outcome!!) }
        assertTrue(onMain { form.isSaving }, "and once saved, until the form has gone")
    }

    @Test
    fun `a save the step refused lets the form try again once it has taken it`() {
        val form = FormSaves<String>(saves)
        val asked = IllegalStateException("the counter is lower")
        form.tap(save = { throw asked })
        waitFor { form.waiting() != null }
        val outcome = form.waiting()
        assertSame(asked, assertInstanceOf(FormOutcome.Refused::class.java, outcome).reason)
        assertTrue(onMain { form.isSaving }, "not until the form has taken it")
        onMain { form.take(outcome!!) }
        assertFalse(onMain { form.isSaving })
        form.tap(save = { 2 })
        waitFor { form.waiting() != null }
        assertEquals(FormOutcome.Saved("saved 2"), form.waiting())
    }

    @Test
    fun `a saved toast reaches the shell when the save ends, whether or not a form takes it`() {
        val form = FormSaves<String>(saves)
        val shown = DSToast("Am notat vizita.")
        form.tap(save = { 1 }, toast = { shown })
        waitFor { onMain { toasts.toast } != null }
        assertSame(shown, onMain { toasts.toast })
        assertEquals(FormOutcome.Saved("saved 1"), form.waiting(), "the form gets only what it needs")
    }

    @Test
    fun `a failure still waiting when the form goes for good is said on the shell`() {
        val form = FormSaves<String>(saves)
        form.tap(save = { throw IllegalStateException("no room") })
        waitFor { form.waiting() != null }
        onMain { form.onRetired() }
        assertNull(form.waiting())
        waitFor { onMain { toasts.toast } != null }
        assertEquals(DSToastTone.FAILURE, onMain { toasts.toast?.tone })
    }

    @Test
    fun `a save that ends after its form went says a failure on the shell, and a success only its toast`() {
        val failing = FormSaves<String>(saves)
        val hold = CountDownLatch(1)
        failing.tap(save = { hold.await(WAIT_SECONDS, TimeUnit.SECONDS); throw IllegalStateException("no room") })
        onMain { failing.onRetired() }
        hold.countDown()
        waitFor { onMain { toasts.toast } != null }
        assertEquals(DSToastTone.FAILURE, onMain { toasts.toast?.tone })
        assertNull(failing.waiting(), "nothing waits for a form that is gone")

        onMain { toasts.toast?.let { toasts.dismiss(it.id) } }
        val saving = FormSaves<String>(saves)
        val again = CountDownLatch(1)
        saving.tap(save = { again.await(WAIT_SECONDS, TimeUnit.SECONDS); 1 })
        onMain { saving.onUnused() }
        again.countDown()
        waitFor { onMain { !saving.isSaving } }
        assertNull(onMain { toasts.toast }, "a save with no toast of its own says nothing")
        assertNull(saving.waiting())
    }

    @Test
    fun `a save its closing binder never runs still ends, unsaved, and the form is told`() {
        val form = FormSaves<String>(saves)
        val ended = CopyOnWriteArrayList<Boolean>()
        val closing: (() -> Int) -> Int? = { null }
        val ran = AtomicInteger()
        onMain { form.through(closing, { ran.incrementAndGet() }, { null }, { "saved $it" }, ended::add) }
        waitFor { form.waiting() != null }
        assertEquals(listOf(false), ended.toList(), "its paper goes back to the form")
        assertEquals(0, ran.get())
        assertTrue(form.waiting() is FormOutcome.Refused)

        val saving = FormSaves<String>(saves)
        val done = CopyOnWriteArrayList<Boolean>()
        onMain { saving.through(open, { 1 }, { null }, { "saved $it" }, done::add) }
        waitFor { saving.waiting() != null }
        assertEquals(listOf(true), done.toList())
    }

    private fun waitFor(condition: () -> Boolean) {
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS)
        while (!condition()) {
            check(System.nanoTime() < until) { "never came" }
            Thread.onSpinWait()
        }
    }

    private companion object {
        const val WAIT_SECONDS = 5L
    }
}
