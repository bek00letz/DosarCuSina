package com.ar.dosarcusina.ui.upcoming

import com.ar.dosarcusina.app.saving.BinderSaves
import com.ar.dosarcusina.archive.v3.RecurrenceRule
import com.ar.dosarcusina.catalog.Catalog
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.ObligationKind
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.BinderStore
import com.ar.dosarcusina.store.PersistenceLog
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.UnitOfWork
import com.ar.dosarcusina.store.locks.CategoryLocks
import com.ar.dosarcusina.store.locks.SectionLocks
import com.ar.dosarcusina.store.obligations.ObligationActions
import com.ar.dosarcusina.ui.ds.DSToast
import com.ar.dosarcusina.ui.ds.DSToastCenter
import com.ar.dosarcusina.ui.shell.SaveKind
import com.ar.dosarcusina.ui.shell.ScreenSaves
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Two quick taps on a one-tap „Gata” close its cycle once and say so once: the second finds the cycle
 * closed, so the first tap's toast stays, with its „Anulează”, whether or not Urmează is still shown.
 */
class QuickGataTest {
    @TempDir
    lateinit var root: File

    private val bucharest: ZoneId = ZoneId.of("Europe/Bucharest")
    private val today = CalendarDay(2026, 6, 1)
    private val main = Executors.newSingleThreadExecutor()
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val saves = BinderSaves(appScope, main.asCoroutineDispatcher())
    private val toasts = DSToastCenter(saves.undo)

    @AfterEach
    fun stop() {
        appScope.cancel()
        main.shutdownNow()
    }

    @Test
    fun `a repeating deadline tapped twice`() = tappedTwice(MONTHLY, isShown = true)

    @Test
    fun `a one-time deadline tapped twice`() = tappedTwice(RecurrenceRule.None, isShown = true)

    @Test
    fun `a repeating deadline tapped twice, Urmează left before the saves end`() =
        tappedTwice(MONTHLY, isShown = false)

    @Test
    fun `a one-time deadline tapped twice, Urmează left before the saves end`() =
        tappedTwice(RecurrenceRule.None, isShown = false)

    private fun tappedTwice(recurrence: RecurrenceRule, isShown: Boolean) {
        val store = BinderStore.inMemory(folder("files"), SectionLocks(file = null))
        val locks = CategoryLocks(store.locks, Catalog.builtIn)
        val clock = { today.noon(bucharest) }
        val unit = UnitOfWork(store, locks, PersistenceLog {}, clock = clock, undoRoot = folder("undo"))
        val actions = ObligationActions(unit, now = clock, zone = { bucharest })
        val due = today.addingDays(5)
        actions.create("Udă florile", ObligationKind.ROUTINE, due, asset = null, recurrence = recurrence)
        fun read() = runBlocking { store.reading(BinderSnapshot::read) }
        val row = read().all(Tables.obligations).single()

        val said = ArrayList<DSToast>()
        val failures = ArrayList<Throwable>()
        tapTwice(isShown, { CompletionEntry.completeAtOnce(actions, row, due) }, failures) { outcome ->
            CompletionEntry.toast(row.title, outcome)?.also { said += it }
        }

        assertEquals(1, read().all(Tables.history).size, "One record in Istoric")
        assertTrue(failures.isEmpty(), "No failure is said: $failures")
        val shown = onMain { toasts.toast }
        assertEquals(said.single(), shown, "The first tap's toast stays")
        assertNotNull(shown?.undo, "It still offers „Anulează”")
        store.close()
    }

    /**
     * Both taps land, and Urmează is left when it isn't [isShown], before the first save starts; returns
     * once both ended.
     */
    private fun tapTwice(
        isShown: Boolean,
        save: () -> CompletionEntry.AtOnce,
        failures: MutableList<Throwable>,
        toast: (CompletionEntry.AtOnce) -> DSToast?,
    ) {
        val tapped = CountDownLatch(1)
        val ended = CountDownLatch(1)
        onMain {
            saves.toasts.showing(toasts)
            val screen = ScreenSaves(saves, router = null)
            repeat(2) {
                screen.through<CompletionEntry.AtOnce>(
                    SaveKind.IN_ORDER,
                    door = { work -> work() },
                    save = {
                        tapped.await(WAIT_SECONDS, TimeUnit.SECONDS)
                        save()
                    },
                    ends = null,
                    toast = toast,
                ) { result -> result.onFailure { failures += it } }
            }
            // One more in the same order: once it ends, so did both taps. Its toast hears that even on a
            // screen that was left.
            screen.through<Unit>(
                SaveKind.IN_ORDER,
                door = { work -> work() },
                save = {},
                ends = null,
                toast = {
                    ended.countDown()
                    null
                },
            ) {}
            screen.isShown = isShown
        }
        tapped.countDown()
        assertTrue(ended.await(WAIT_SECONDS, TimeUnit.SECONDS), "The saves ended")
    }

    private fun folder(name: String): File = File(root, name).apply { mkdirs() }

    private fun <T> onMain(work: () -> T): T = main.submit(work).get(WAIT_SECONDS, TimeUnit.SECONDS)

    private companion object {
        const val WAIT_SECONDS = 30L
        val MONTHLY = RecurrenceRule.Interval(1, "month", "dueDate")
    }
}
