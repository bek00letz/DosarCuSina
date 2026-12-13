package com.ar.dosarcusina.core.capture

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Where only letters stand in the zone, a digit is the letter it looks like; digits elsewhere stay digits. */
class MRZLettersTest {
    @Test
    fun `a digit where only letters stand is its look-alike letter`() {
        assertEquals("ROU", MRZRepair.letters("R0U"))
        assertEquals("POPESCU<<ION", MRZRepair.letters("P0PESCU<<I0N"))
        assertEquals("BSZG", MRZRepair.letters("8526"))
        // A digit no letter looks like is left as read.
        assertEquals("R3U", MRZRepair.letters("R3U"))
    }

    @Test
    fun `the zone's countries and names are read as letters, its numbers as numbers`() {
        val zone = "I<R0UXY123456<7<<<<<<<<<<<<<<<\n8001012M3203156R0U<<<<<<<<<<<4\nP0PESCU<<I0N<<<<<<<<<<<<<<<<<<"
        val parsed = requireNotNull(MRZParser.parse(zone))
        assertEquals("ROU", parsed.issuingCountry)
        assertEquals("ROU", parsed.nationality)
        assertEquals("POPESCU", parsed.surname)
        assertEquals("ION", parsed.givenNames)
        assertEquals("XY123456", parsed.documentNumber)
    }
}
