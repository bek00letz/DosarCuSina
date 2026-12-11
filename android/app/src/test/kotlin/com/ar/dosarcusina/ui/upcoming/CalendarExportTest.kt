package com.ar.dosarcusina.ui.upcoming

import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.ObligationKind
import com.ar.dosarcusina.store.schema.Obligation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.ZoneId

class CalendarExportTest {
    private val bucharest: ZoneId = ZoneId.of("Europe/Bucharest")

    @Test
    fun buildsAllDayEventSpecUsingZoneStartAndNextDayBoundaries() {
        val due = CalendarDay(2026, 7, 15)
        val obligation = Obligation(
            title = "ITP",
            notes = "De făcut înainte de concediu.",
            kindRaw = ObligationKind.LEGAL.raw,
            dueDayISO = due.isoString,
        )

        val spec = CalendarExport.spec(
            obligation = obligation,
            assetName = "VW Golf 2018",
            zone = bucharest,
        )

        assertTrue(spec.allDay)
        assertEquals("ITP — VW Golf 2018", spec.title)
        assertEquals("VW Golf 2018\nDe făcut înainte de concediu.", spec.description)
        assertEquals(due.startOfDay(bucharest).toEpochMilli(), spec.beginMillis)
        assertEquals(due.addingDays(1).startOfDay(bucharest).toEpochMilli(), spec.endMillis)
    }

    @Test
    fun handlesMissingAssetAndDstTransitionDayCleanly() {
        // Clocks spring forward on 2026-03-29 in Europe/Bucharest (23-hour day)
        val dstDay = CalendarDay(2026, 3, 29)
        val spec = CalendarExport.spec(
            title = "Declarația unică",
            dueDay = dstDay,
            assetName = null,
            note = "   ",
            zone = bucharest,
        )

        assertEquals("Declarația unică", spec.title)
        assertEquals("", spec.description)
        assertEquals(23 * 60 * 60 * 1000L, spec.endMillis - spec.beginMillis)
    }
}
