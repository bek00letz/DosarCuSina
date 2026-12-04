package com.ar.dosarcusina.ui.dosar

import com.ar.dosarcusina.catalog.BinderBoxID
import com.ar.dosarcusina.catalog.BinderLayout
import com.ar.dosarcusina.catalog.BoxGrouping
import com.ar.dosarcusina.core.attention.AttentionEntry
import com.ar.dosarcusina.core.attention.BoxLine
import com.ar.dosarcusina.core.attention.CountedBoxLine
import com.ar.dosarcusina.core.attention.SectionNoun
import com.ar.dosarcusina.core.urgency.AttentionUrgency
import com.ar.dosarcusina.core.urgency.Consequence
import com.ar.dosarcusina.core.urgency.DeadlineSnapshot
import com.ar.dosarcusina.core.urgency.ReminderProfile
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.ObligationStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class DosarBoxModelTest {
    private val carId = BinderBoxID.Section(UUID.randomUUID())
    private val homeId = BinderBoxID.Section(UUID.randomUUID())
    private val docsId = BinderBoxID.Category("documents")
    private val agendaId = BinderBoxID.Agenda

    @Test
    fun mergedOrderKeepsSavedRelativePositionsAndAppendsNewBoxes() {
        val saved = listOf(homeId, carId, BinderBoxID.Category("removed"))
        val defaults = listOf(carId, homeId, docsId, agendaId)
        assertEquals(listOf(homeId, carId, docsId, agendaId), BinderBoxOrderOps.merged(saved, defaults))
        assertEquals(defaults, BinderBoxOrderOps.merged(emptyList(), defaults))
    }

    @Test
    fun canMoveAndMoveByRespectBounds() {
        val order = listOf(carId, homeId, docsId)
        assertFalse(BinderBoxOrderOps.canMove(order, carId, -1))
        assertTrue(BinderBoxOrderOps.canMove(order, carId, 1))
        assertEquals(listOf(homeId, carId, docsId), BinderBoxOrderOps.moveBy(order, carId, 1))
        assertFalse(BinderBoxOrderOps.canMove(order, docsId, 1))
        assertEquals(order, BinderBoxOrderOps.moveBy(order, docsId, 1))
    }

    @Test
    fun formatAddBoxLineJoinsAndAddsEllipsisWhenMore() {
        assertNull(BinderBoxOrderOps.formatAddBoxLine(BinderLayout.AddBoxNames(emptyList(), more = false)))
        assertEquals(
            "Acte, Garanții",
            BinderBoxOrderOps.formatAddBoxLine(BinderLayout.AddBoxNames(listOf("Acte", "Garanții"), more = false)),
        )
        assertEquals(
            "Acte, Garanții…",
            BinderBoxOrderOps.formatAddBoxLine(BinderLayout.AddBoxNames(listOf("Acte", "Garanții"), more = true)),
        )
    }

    @Test
    fun boxLineWordingHandlesAllGoodOpenAndLockedLinesAndCounts() {
        val today = CalendarDay(2026, 5, 10)
        assertEquals("Totul e în regulă", BoxLineWording.statusText(BoxLine.AllGood, today))

        val deadline = DeadlineSnapshot(
            id = UUID.randomUUID(),
            status = ObligationStatus.ACTIVE,
            dueDay = today.addingDays(5),
            reminders = ReminderProfile(listOf(30, 7, 1, 0), Consequence.LEGAL),
            title = "ITP",
        )
        val entry = AttentionEntry(deadline, daysRemaining = 5, urgency = AttentionUrgency.SOON, score = 10)
        assertEquals("ITP · în 5 zile", BoxLineWording.statusText(BoxLine.Pending(entry, showsTitle = true), today))
        assertEquals(
            "Un termen · în 5 zile",
            BoxLineWording.statusText(BoxLine.Pending(entry, showsTitle = false), today),
        )

        val counted = CountedBoxLine(count = 2, noun = SectionNoun.CAR, line = BoxLine.AllGood)
        assertEquals("2 mașini", BoxLineWording.countedText(counted, today))
        val countedPending = CountedBoxLine(count = 2, noun = SectionNoun.CAR, line = BoxLine.Pending(entry, true))
        assertEquals("2 mașini · ITP · în 5 zile", BoxLineWording.countedText(countedPending, today))
    }

    @Test
    fun groupingActionTitlesArePlainRomanian() {
        assertEquals("Grupează într-o singură cutie", BoxLineWording.groupingActionTitle(BoxGrouping.GROUPED))
        assertEquals("Arată fiecare separat", BoxLineWording.groupingActionTitle(BoxGrouping.SEPARATE))
    }
}
