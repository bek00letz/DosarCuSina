package com.ar.dosarcusina.ui.shell

import com.ar.dosarcusina.app.saving.BinderSaves
import com.ar.dosarcusina.store.BinderClosed
import com.ar.dosarcusina.ui.ds.DSToast
import com.ar.dosarcusina.ui.ds.DSToastCenter
import com.ar.dosarcusina.ui.ds.DSToastTone
import com.ar.dosarcusina.ui.ds.DSUndo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * A screen's saves run away from the main thread, as their kind says when a tap comes while one runs;
 * a save tapped always runs, whatever happens to its screen, and what the person must still see reaches
 * the shell shown when it ends.
 */
class ScreenSavesTest {
    private val mainThread = Executors.newSingleThreadExecutor { Thread(it, "main") }
    private val ioThreads = Executors.newCachedThreadPool()
    private val appScope = CoroutineScope(SupervisorJob() + ioThreads.asCoroutineDispatcher())
    private val saves = BinderSaves(appScope, mainThread.asCoroutineDispatcher())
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

    /** Taps a save on the main thread, as a button does. */
    private fun ScreenSaves.tap(
        kind: SaveKind,
        door: (() -> Int) -> Int? = open,
        save: () -> Int,
        toast: ((Int) -> DSToast?)? = null,
        then: (Result<Int>) -> Unit = {},
    ) = onMain { through(kind, door, save, toast, then) }

    @Test
    fun `a save runs away from the main thread, and the screen hears how it went there`() {
        val screen = ScreenSaves(saves)
        var savedOn = ""
        var heardOn = ""
        screen.tap(SaveKind.ONCE, save = { savedOn = Thread.currentThread().name; 1 }) {
            heardOn = Thread.currentThread().name
        }
        waitFor { heardOn.isNotEmpty() }
        assertFalse(savedOn == "main", "the save ran on the main thread")
        assertEquals("main", heardOn)
    }

    @Test
    fun `a second tap of a save that files something does nothing while the first runs`() {
        val screen = ScreenSaves(saves)
        val hold = CountDownLatch(1)
        val runs = Collections.synchronizedList(ArrayList<Int>())
        screen.tap(SaveKind.ONCE, save = { hold.await(WAIT_SECONDS, TimeUnit.SECONDS); runs += 1; 1 })
        assertTrue(onMain { screen.isSaving })
        screen.tap(SaveKind.ONCE, save = { runs += 2; 2 })
        hold.countDown()
        waitFor { onMain { !screen.isSaving } }
        assertEquals(listOf(1), runs.toList())
    }

    @Test
    fun `two quick taps of a small change both count, in the order tapped`() {
        val screen = ScreenSaves(saves)
        val hold = CountDownLatch(1)
        val stars = Collections.synchronizedList(ArrayList<Int>())
        screen.tap(SaveKind.IN_ORDER, save = { hold.await(WAIT_SECONDS, TimeUnit.SECONDS); stars += 3; 3 })
        screen.tap(SaveKind.IN_ORDER, save = { stars += 4; 4 })
        assertFalse(onMain { screen.isSaving }, "a small change never shows as busy")
        hold.countDown()
        waitFor { stars.size == 2 }
        assertEquals(listOf(3, 4), stars.toList())
    }

    @Test
    fun `a screen closed while its save runs: the save ends, its toast shows, the screen hears nothing`() {
        val screen = ScreenSaves(saves)
        val hold = CountDownLatch(1)
        var heard = false
        val shown = DSToast("Am șters „VW Golf 2018”.")
        screen.tap(SaveKind.ONCE, save = { hold.await(WAIT_SECONDS, TimeUnit.SECONDS); 1 }, toast = { shown }) {
            heard = true
        }
        onMain { screen.isShown = false }
        hold.countDown()
        waitFor { onMain { toasts.toast } != null }
        assertEquals(shown, onMain { toasts.toast })
        assertFalse(onMain { heard })
    }

    @Test
    fun `a save queued behind another still runs once its screen has closed`() {
        val screen = ScreenSaves(saves)
        val hold = CountDownLatch(1)
        val runs = Collections.synchronizedList(ArrayList<Int>())
        screen.tap(SaveKind.IN_ORDER, save = { hold.await(WAIT_SECONDS, TimeUnit.SECONDS); runs += 1; 1 })
        screen.tap(SaveKind.IN_ORDER, save = { runs += 2; 2 })
        onMain { screen.isShown = false }
        hold.countDown()
        waitFor { runs.size == 2 }
        assertEquals(listOf(1, 2), runs.toList())
    }

    @Test
    fun `a failure its screen closed for is said on the shell shown when it ends`() {
        val screen = ScreenSaves(saves)
        val hold = CountDownLatch(1)
        screen.tap(SaveKind.ONCE, save = { hold.await(WAIT_SECONDS, TimeUnit.SECONDS); error("refused") })
        onMain { screen.isShown = false }
        // Android made the activity again meanwhile: a new shell, with toasts of its own.
        val again = DSToastCenter(saves.undo)
        onMain {
            saves.toasts.gone(toasts)
            saves.toasts.showing(again)
        }
        hold.countDown()
        waitFor { onMain { again.toast } != null }
        assertEquals(DSToastTone.FAILURE, onMain { again.toast?.tone })
        assertNull(onMain { toasts.toast })
    }

    @Test
    fun `a failure while the screen is there is the screen's to say`() {
        val screen = ScreenSaves(saves)
        var heard: Result<Int>? = null
        screen.tap(SaveKind.ONCE, save = { error("refused") }) { heard = it }
        waitFor { onMain { heard } != null }
        assertTrue(onMain { heard?.isFailure == true })
        assertNull(onMain { toasts.toast })
    }

    @Test
    fun `a save whose binder closed before its turn saves nothing and says so`() {
        val screen = ScreenSaves(saves)
        var ran = false
        var heard: Result<Int>? = null
        screen.tap(SaveKind.ONCE, door = { null }, save = { ran = true; 1 }) { heard = it }
        waitFor { onMain { heard } != null }
        assertFalse(ran)
        assertInstanceOf(BinderClosed::class.java, onMain { heard?.exceptionOrNull() })
    }

    @Test
    fun `Anulează closes its toast at once and takes the step back once, however often it is tapped`() {
        val hold = CountDownLatch(1)
        var undone = 0
        val receipt = object : DSUndo {
            override val canUndo = true
            override fun undo() {
                hold.await(WAIT_SECONDS, TimeUnit.SECONDS)
                synchronized(this) { undone += 1 }
            }
        }
        var after = 0
        val toast = DSToast.undo("ITP: gata", receipt) { after += 1 }
        onMain {
            toasts.show(toast)
            toasts.takeBack(toast)
            assertNull(toasts.toast, "the toast closed at once")
            toasts.takeBack(toast)
        }
        hold.countDown()
        waitFor { onMain { after } == 1 }
        assertEquals(1, synchronized(receipt) { undone })
    }

    @Test
    fun `an undo that fails says so in a toast of its own`() {
        val receipt = object : DSUndo {
            override val canUndo = true
            override fun undo() = error("refused")
        }
        val toast = DSToast.undo("ITP: gata", receipt)
        onMain {
            toasts.show(toast)
            toasts.takeBack(toast)
        }
        waitFor { onMain { toasts.toast } != null }
        assertEquals(DSToastTone.FAILURE, onMain { toasts.toast?.tone })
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
