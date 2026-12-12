package com.ar.dosarcusina.ui.upcoming

import com.ar.dosarcusina.archive.v3.RecurrenceRule
import com.ar.dosarcusina.archive.v3.ReminderProfile
import com.ar.dosarcusina.catalog.Catalog
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.ObligationKind
import com.ar.dosarcusina.core.values.ObligationStatus
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.BinderStore
import com.ar.dosarcusina.store.PersistenceLog
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.UnitOfWork
import com.ar.dosarcusina.store.locks.CategoryLocks
import com.ar.dosarcusina.store.locks.SectionLocks
import com.ar.dosarcusina.store.obligations.DeadlineChoice
import com.ar.dosarcusina.store.obligations.DeadlineEdit
import com.ar.dosarcusina.store.obligations.ObligationActions
import com.ar.dosarcusina.store.obligations.dueDay
import com.ar.dosarcusina.store.obligations.recurrence
import com.ar.dosarcusina.store.obligations.status
import com.ar.dosarcusina.store.schema.snoozedUntil
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.ZoneId

class ReminderAndEditLogicTest {
    private val bucharest: ZoneId = ZoneId.of("Europe/Bucharest")
    private val today = CalendarDay(2026, 6, 1)

    @Test
    fun reminderPresetsToggleAndKeepDescendingOrder() {
        val initial = listOf(30, 7, 0)
        assertTrue(45 in ReminderPreset.rows(listOf(45, 7)))
        assertEquals(listOf(30, 14, 7, 0), ReminderPreset.toggling(14, initial))
        assertEquals(listOf(30, 0), ReminderPreset.toggling(7, initial))
        assertEquals(listOf(45), ReminderPreset.customDays(listOf(45, 30, 0)))
    }

    @Test
    fun reminderWordingFormatsLeadsTimeAndSpringForward() {
        assertEquals("În ziua termenului", ReminderWording.rowTitle(0))
        assertEquals("Cu 7 zile înainte", ReminderWording.rowTitle(7))
        assertEquals("Nu te anunț dinainte", ReminderWording.summary(emptyList()))
        assertEquals("7 zile înainte și în ziua termenului", ReminderWording.summary(listOf(7, 0)))
        assertEquals("Ora obișnuită (09:00)", ReminderWording.time(null, 9 * 60))
        assertEquals("08:15", ReminderWording.time(8 * 60 + 15, 9 * 60))

        val sentence = ReminderWording.sentence(
            ReminderProfile(leadDays = listOf(7, 0), consequence = "comfort", followUpAfterLapse = true),
            ownMinuteOfDay = null,
            usualMinuteOfDay = 9 * 60,
        )
        assertTrue(sentence.contains("Ora obișnuită (09:00)", ignoreCase = true))
        assertTrue(sentence.contains("a doua zi"))

        // 03:30 is skipped in Romania when DST starts (last Sunday of March)
        val springNote = ReminderWording.springForward(
            minuteOfDay = 3 * 60 + 30,
            now = CalendarDay(2026, 1, 15).noon(bucharest),
            zone = bucharest,
        )
        assertNotNull(springNote)
        assertTrue(springNote!!.contains("04:00"))
        assertNull(
            ReminderWording.springForward(
                minuteOfDay = 10 * 60,
                now = CalendarDay(2026, 1, 15).noon(bucharest),
                zone = bucharest,
            ),
        )
    }

    @Test
    fun editSnoozePauseArchiveAndDeleteOperateThroughObligationActions(@TempDir tempDir: Path) {
        val files = tempDir.resolve("files").toFile().apply { mkdirs() }
        val undoDir = tempDir.resolve("undo").toFile().apply { mkdirs() }
        val store = BinderStore.inMemory(files, SectionLocks(file = null))
        val locks = CategoryLocks(store.locks, Catalog.builtIn)
        val unit = UnitOfWork(store, locks, PersistenceLog {}, clock = { today.noon(bucharest) }, undoRoot = undoDir)
        val actions = ObligationActions(unit, now = { today.noon(bucharest) }, zone = { bucharest })

        fun readSnap() = runBlocking { store.reading(BinderSnapshot::read) }

        val created = actions.create(
            title = "Verificare anuală",
            kind = ObligationKind.ROUTINE,
            dueDay = today.addingDays(5),
            asset = null,
        )
        val startEdit = DeadlineEdit.of(readSnap(), created, bucharest)
        assertTrue(startEdit.isPersonsOwn)
        assertTrue(startEdit.offersImportance)
        assertTrue(startEdit.offersRepeat)

        val edited = startEdit
            .copy(
                title = "Control anual",
                dueDay = today.addingDays(12),
                recurrence = RecurrenceRule.Interval(1, "year", "dueDate"),
                reminderMinuteOfDay = 8 * 60 + 30,
            )
            .choosing(DeadlineChoice.Importance.HEALTH)
        val editReceipt = actions.edit(created, edited, startEdit)
        assertNotNull(editReceipt)

        val afterEdit = readSnap().all(Tables.obligations).single()
        assertEquals("Control anual", afterEdit.title)
        assertEquals(today.addingDays(12), afterEdit.dueDay(bucharest))
        assertEquals(8 * 60 + 30, afterEdit.reminderMinuteOfDay)
        assertTrue(afterEdit.recurrence is RecurrenceRule.Interval)

        val snoozeReceipt = actions.snooze(afterEdit, 3)
        assertEquals(today.addingDays(3), readSnap().all(Tables.obligations).single().snoozedUntil)
        snoozeReceipt.undo()
        assertNull(readSnap().all(Tables.obligations).single().snoozedUntil)

        val pauseReceipt = actions.pause(readSnap().all(Tables.obligations).single())
        assertEquals(ObligationStatus.PAUSED, readSnap().all(Tables.obligations).single().status)
        pauseReceipt.undo()
        assertEquals(ObligationStatus.ACTIVE, readSnap().all(Tables.obligations).single().status)

        val deleteReceipt = actions.delete(readSnap().all(Tables.obligations).single())
        assertTrue(readSnap().all(Tables.obligations).isEmpty())
        deleteReceipt.undo()
        assertFalse(readSnap().all(Tables.obligations).isEmpty())
    }
}
