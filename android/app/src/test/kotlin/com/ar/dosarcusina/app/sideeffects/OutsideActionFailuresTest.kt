package com.ar.dosarcusina.app.sideeffects

import com.ar.dosarcusina.core.deadlines.DeadlineChange
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.ObligationStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.Instant
import java.util.UUID

/**
 * „Nu s-a salvat” is about the cycle a tap was for, as on the iPhone: it is forgotten once that cycle
 * has closed, wherever it closed, and what an earlier version kept (bare ids) still reads.
 */
class OutsideActionFailuresTest {
    @TempDir
    lateinit var tempDir: File

    private val due = CalendarDay(2026, 11, 12)
    private val next = CalendarDay(2027, 11, 12)
    private val at = Instant.parse("2026-11-10T07:00:00Z")
    private val itp = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val rca = UUID.fromString("00000000-0000-4000-8000-000000000002")

    private fun failures(file: File = File(tempDir, "outside-failures.json")) = OutsideActionFailures(file) { }

    @Test
    fun `a failure stays while its cycle is open and goes once it closed`() {
        val failures = failures()
        failures.record(OutsideAction.Complete(itp, due), OutsideSurface.WIDGET, at)
        failures.record(OutsideAction.Snooze(rca, due, days = 3), OutsideSurface.NOTIFICATION, at)

        failures.settle(mapOf(itp to due, rca to due))
        assertEquals(setOf(itp, rca), failures.failures.value.map { it.obligationId }.toSet())

        // The ITP moved on to its next cycle (closed on its page, on another phone, by an import); the
        // RCA is no longer active at all.
        failures.settle(mapOf(itp to next))
        assertTrue(failures.failures.value.isEmpty())
    }

    @Test
    fun `it is kept with what was tapped, where and when, across launches`() {
        val file = File(tempDir, "kept.json")
        failures(file).record(OutsideAction.Snooze(itp, due, days = 3), OutsideSurface.NOTIFICATION, at)
        val read = failures(file).failures.value.single()
        val expected = OutsideActionFailures.Failure(itp, due, DeadlineChange.SNOOZE, OutsideSurface.NOTIFICATION, at)
        assertEquals(expected, read)
    }

    @Test
    fun `one per deadline, the latest`() {
        val failures = failures()
        failures.record(OutsideAction.Complete(itp, due), OutsideSurface.WIDGET, at)
        failures.record(OutsideAction.Snooze(itp, due, days = 3), OutsideSurface.NOTIFICATION, at.plusSeconds(60))
        assertEquals(DeadlineChange.SNOOZE, failures.failures.value.single().change)
    }

    @Test
    fun `failures kept before they carried their cycle still read and take the open one`() {
        val file = File(tempDir, "legacy.json")
        file.writeText("""["$itp","not an id"]""")
        val failures = failures(file)
        val legacy = failures.failures.value.single()
        assertEquals(itp, legacy.obligationId)
        assertEquals(null, legacy.cycle)
        // Shown while its deadline is active, as before.
        assertTrue(legacy.isFor(ObligationStatus.ACTIVE, due))
        assertFalse(legacy.isFor(ObligationStatus.DONE, due))

        failures.settle(mapOf(itp to due))
        assertEquals(due, failures.failures.value.single().cycle)
        failures.settle(mapOf(itp to next))
        assertTrue(failures.failures.value.isEmpty())
    }

    @Test
    fun `a failure for another cycle isn't shown`() {
        val failure = OutsideActionFailures.Failure(itp, due, DeadlineChange.CLOSE, OutsideSurface.WIDGET, at)
        assertTrue(failure.isFor(ObligationStatus.ACTIVE, due))
        assertFalse(failure.isFor(ObligationStatus.ACTIVE, next))
    }
}
