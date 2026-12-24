package com.ar.dosarcusina.app.security.codes

import com.ar.dosarcusina.app.security.KeystoreSecretSealer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The key of the first form goes only while it is there, no code needs it, nothing was sealed with it
 * this run, and what the binder kept is written through to its file first.
 */
class LegacyCodesTest {
    private val asked = mutableListOf<String>()
    private var kept = true
    private val legacy = LegacyCodes(
        KeystoreSecretSealer.ephemeral(),
        keyKept = { asked += KEY_KEPT; kept },
        forgetKey = { asked += FORGET; kept = false },
    )

    private fun forget(needed: Boolean = false, written: Boolean = true) = legacy.forgetUnlessNeeded(
        stillNeeded = { asked += NEEDED; needed },
        writtenThrough = { asked += WRITTEN; written },
    )

    @Test
    fun `with no code of the first form left, the binder is written through and then its key goes`() {
        assertTrue(forget())
        assertEquals(listOf(KEY_KEPT, NEEDED, WRITTEN, FORGET), asked)
    }

    @Test
    fun `a code of the first form left keeps its key, and the store isn't asked`() {
        assertFalse(forget(needed = true))
        assertEquals(listOf(KEY_KEPT, NEEDED), asked)
    }

    @Test
    fun `a write-through that didn't finish keeps the key for the next start`() {
        assertFalse(forget(written = false))
        assertEquals(listOf(KEY_KEPT, NEEDED, WRITTEN), asked)
        assertTrue(forget())
        assertEquals(FORGET, asked.last())
    }

    @Test
    fun `with the key gone, nothing more is asked`() {
        kept = false
        assertFalse(forget())
        assertEquals(listOf(KEY_KEPT), asked)
    }

    @Test
    fun `a code sealed with it this run keeps its key, saved or not`() {
        assertEquals("0000", legacy.open(legacy.seal("0000")))
        assertFalse(forget())
        assertFalse(FORGET in asked)
        assertFalse(WRITTEN in asked)
    }

    private companion object {
        const val KEY_KEPT = "key kept"
        const val NEEDED = "still needed"
        const val WRITTEN = "written through"
        const val FORGET = "forget"
    }
}
