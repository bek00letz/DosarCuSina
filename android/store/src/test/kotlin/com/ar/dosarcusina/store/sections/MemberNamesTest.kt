package com.ar.dosarcusina.store.sections

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * Which of the household's people a name on a paper is: one rule (iOS `CaptureMapping.matchingMember`)
 * for filing a holder's document and for who a policy insures. Every name is a placeholder.
 */
class MemberNamesTest {
    private val corina = UUID.randomUUID() to "Manole Corina Ioana"
    private val ion = UUID.randomUUID() to "Popescu Ion"
    private val people = listOf(corina, ion)

    @Test
    fun `the same names in any order, with or without diacritics or case, are that person`() {
        assertEquals(ion.first, MemberNames.matching(null, "ION POPESCU", people))
        assertEquals(corina.first, MemberNames.matching(null, "Corina-Ioana Manole", people))
    }

    @Test
    fun `a paper that prints more names finds the only person whose names are all on it`() {
        val household = listOf(UUID.randomUUID() to "Manole Corina", ion)
        assertEquals(household[0].first, MemberNames.matching("MANOLE", "Manole Corina Ioana", household))
    }

    @Test
    fun `one name alone, a surname that isn't theirs, or two people who fit match no one`() {
        assertNull(MemberNames.matching(null, "Ion", people))
        val household = listOf(UUID.randomUUID() to "Manole Corina", ion)
        assertNull(MemberNames.matching("Ionescu", "Ionescu Manole Corina", household))
        val twins = listOf(UUID.randomUUID() to "Popescu Ion", UUID.randomUUID() to "Popescu Ana")
        assertNull(MemberNames.matching(null, "Popescu Ion Ana", twins))
        assertNull(MemberNames.matching(null, "  ", people))
    }
}
