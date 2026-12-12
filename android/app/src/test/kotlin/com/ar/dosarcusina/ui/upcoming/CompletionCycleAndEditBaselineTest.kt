package com.ar.dosarcusina.ui.upcoming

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
import com.ar.dosarcusina.store.obligations.DeadlineEdit
import com.ar.dosarcusina.store.obligations.ObligationActionError
import com.ar.dosarcusina.store.obligations.ObligationActions
import com.ar.dosarcusina.store.obligations.dueDay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.ZoneId

/**
 * Completing starts from the cycle the person saw ([CompletionEntry], [CompletionRequest]), and the
 * deadline's „Editează” writes only what was changed from what it opened with.
 */
class CompletionCycleAndEditBaselineTest {
    private val bucharest: ZoneId = ZoneId.of("Europe/Bucharest")
    private val today = CalendarDay(2026, 6, 1)

    private class Binder(val store: BinderStore, val actions: ObligationActions) {
        fun read(): BinderSnapshot = runBlocking { store.reading(BinderSnapshot::read) }
        fun deadline() = read().all(Tables.obligations).single()
        fun records() = read().all(Tables.history).size
    }

    private fun binder(tempDir: Path): Binder {
        val files = tempDir.resolve("files").toFile().apply { mkdirs() }
        val undoDir = tempDir.resolve("undo").toFile().apply { mkdirs() }
        val store = BinderStore.inMemory(files, SectionLocks(file = null))
        val locks = CategoryLocks(store.locks, Catalog.builtIn)
        val unit = UnitOfWork(store, locks, PersistenceLog {}, clock = { today.noon(bucharest) }, undoRoot = undoDir)
        return Binder(store, ObligationActions(unit, now = { today.noon(bucharest) }, zone = { bucharest }))
    }

    @Test
    fun aGataForACycleClosedMeanwhileClosesNothing(@TempDir tempDir: Path) {
        val binder = binder(tempDir)
        val due = today.addingDays(5)
        binder.actions.create(
            title = "Udă florile",
            kind = ObligationKind.ROUTINE,
            dueDay = due,
            asset = null,
            recurrence = RecurrenceRule.Interval(1, "month", "dueDate"),
        )
        // The row showed this cycle; a reminder closes it before the tap lands.
        val shown = binder.deadline()
        CompletionEntry.completeAtOnce(binder.actions, shown, cycle = due)
        val moved = binder.deadline().dueDay(bucharest)
        assertNotEquals(due, moved)
        assertEquals(1, binder.records())

        assertThrows<ObligationActionError.CycleClosed> {
            CompletionEntry.completeAtOnce(binder.actions, shown, cycle = due)
        }
        assertEquals(moved, binder.deadline().dueDay(bucharest), "The next cycle stays as it was")
        assertEquals(1, binder.records(), "Nothing is filed against the next cycle")
    }

    @Test
    fun anEditKeepsADateMovedElsewhereWhileTheSheetWasUp(@TempDir tempDir: Path) {
        val binder = binder(tempDir)
        binder.actions.create(
            title = "Verificare anuală",
            kind = ObligationKind.ROUTINE,
            dueDay = today.addingDays(5),
            asset = null,
        )
        // What the sheet opened with, kept while it is up.
        val opened = binder.deadline()
        val start = DeadlineEdit.of(binder.read(), opened, bucharest)
        // Meanwhile, another device moves the date.
        val elsewhere = today.addingDays(20)
        binder.actions.reschedule(opened, elsewhere)

        // The person changes only the reminder time and saves.
        binder.actions.edit(opened, start.copy(reminderMinuteOfDay = 8 * 60), start)

        val saved = binder.deadline()
        assertEquals(elsewhere, saved.dueDay(bucharest), "A date the person didn't change isn't written back")
        assertEquals(8 * 60, saved.reminderMinuteOfDay)
    }
}
