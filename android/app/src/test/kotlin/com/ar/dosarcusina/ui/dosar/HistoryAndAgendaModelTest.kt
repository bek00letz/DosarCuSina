package com.ar.dosarcusina.ui.dosar

import com.ar.dosarcusina.catalog.VisitKind
import com.ar.dosarcusina.core.deadlines.HistoryKind
import com.ar.dosarcusina.core.urgency.DuePrecision
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.MeasurementUnit
import com.ar.dosarcusina.store.history.HistoryDeletion
import com.ar.dosarcusina.store.history.HistoryEntryShape
import com.ar.dosarcusina.store.providers.ProviderTrade
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class HistoryAndAgendaModelTest {
    @Test
    fun historyEntryWordingFormatsShapeHeadersAndDeletion() {
        val shape = HistoryEntryShape.of(HistoryKind.REPAIR, VisitKind.SERVICE, listsParts = true)
        assertEquals("Ce s-a făcut", HistoryEntryWording.itemsHeader(shape))
        val plainRepair = HistoryEntryShape.of(HistoryKind.REPAIR, VisitKind.NONE, listsParts = true)
        assertEquals("Ce s-a reparat", HistoryEntryWording.itemsHeader(plainRepair))
        assertEquals("Service-ul", HistoryEntryWording.providerHeader(shape))
        assertEquals("Nr. 0001", HistoryEntryWording.referenceWords(shape, "0001"))
        assertEquals("Cum a lucrat?", HistoryEntryWording.ratingHeader(shape))

        val deletion = HistoryDeletion(
            reopensCycle = CalendarDay(2026, 6, 1),
            keepsDeadline = false,
            removedReading = 120_000.0,
            keptDocuments = 1,
        )
        val msg = HistoryEntryWording.deletionMessage(deletion, shape, MeasurementUnit.KILOMETRES)
        assertTrue(msg.contains("1\u00A0iunie 2026"))
        assertTrue(msg.contains("120.000\u00A0km"))
        assertTrue(msg.contains("Ce ai atașat rămâne în dosar."))

        // Known only by its month (a first-aid kit): the month, never the day it is stored on.
        val kit = deletion.copy(reopensCycle = CalendarDay(2028, 5, 31), reopensPrecision = DuePrecision.MONTH)
        val month = HistoryEntryWording.deletionMessage(kit, shape, MeasurementUnit.KILOMETRES)
        assertTrue(month.contains("mai 2028") && !month.contains("31"))
    }

    @Test
    fun agendaGroupsByTradePutsKnownTradesFirstAndOtherLast() {
        val mech = AgendaGroups.Person(
            id = UUID.randomUUID(),
            name = "Service Exemplu SRL",
            trades = listOf(ProviderTrade.MECHANIC.raw),
            sections = listOf("VW Golf 2018"),
            wouldCallAgain = true,
            rating = 5.0,
        )
        val elec = AgendaGroups.Person(
            id = UUID.randomUUID(),
            name = "Atelier Electric",
            trades = listOf(ProviderTrade.ELECTRICIAN.raw),
            sections = emptyList(),
            wouldCallAgain = false,
            rating = 4.0,
        )
        val plain = AgendaGroups.Person(
            id = UUID.randomUUID(),
            name = "Contact Fără Meserie",
            trades = emptyList(),
            sections = emptyList(),
            wouldCallAgain = null,
            rating = null,
        )
        val groups = AgendaGroups.byTrade(listOf(plain, elec, mech))
        assertEquals(listOf("Mecanic", "Electrician", "Altceva"), groups.map { it.title })
        assertEquals(listOf(mech.id), groups[0].providerIds)
        assertEquals(listOf(plain.id), groups[2].providerIds)
    }

    @Test
    fun agendaGroupsBySectionOrdersAlphabeticallyAndLooseLast() {
        val p1 = AgendaGroups.Person(UUID.randomUUID(), "B", listOf(), listOf("Casa"), true, 5.0)
        val p2 = AgendaGroups.Person(UUID.randomUUID(), "A", listOf(), listOf("VW Golf 2018"), true, 4.0)
        val p3 = AgendaGroups.Person(UUID.randomUUID(), "C", listOf(), emptyList(), null, null)
        val groups = AgendaGroups.bySection(listOf(p3, p2, p1))
        assertEquals(listOf("Casa", "VW Golf 2018", "Fără secțiune"), groups.map { it.title })
    }

    @Test
    fun agendaSortingPrioritizesWouldCallAgainThenRatingThenName() {
        val top = AgendaGroups.Person(UUID.randomUUID(), "Zeta", emptyList(), emptyList(), true, 4.0)
        val high = AgendaGroups.Person(UUID.randomUUID(), "Alfa", emptyList(), emptyList(), false, 5.0)
        val alpha = AgendaGroups.Person(UUID.randomUUID(), "Beta", emptyList(), emptyList(), false, 5.0)
        val sorted = AgendaGroups.sorted(listOf(alpha, high, top))
        assertEquals(listOf(top.id, high.id, alpha.id), sorted.map { it.id })
    }
}
