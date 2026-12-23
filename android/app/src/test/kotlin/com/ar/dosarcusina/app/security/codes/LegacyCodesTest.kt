package com.ar.dosarcusina.app.security.codes

import com.ar.dosarcusina.app.security.KeystoreSecretSealer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The key of the first form goes only when no code needs it and nothing was sealed with it this run. */
class LegacyCodesTest {
    private var forgotten = 0
    private val legacy = LegacyCodes(KeystoreSecretSealer.ephemeral()) { forgotten += 1 }

    @Test
    fun `with no code of the first form left its key goes`() {
        assertTrue(legacy.forgetUnlessNeeded { false })
        assertEquals(1, forgotten)
    }

    @Test
    fun `a code of the first form left keeps its key`() {
        assertFalse(legacy.forgetUnlessNeeded { true })
        assertEquals(0, forgotten)
    }

    @Test
    fun `a code sealed with it this run keeps its key, saved or not`() {
        assertEquals("0000", legacy.open(legacy.seal("0000")))
        assertFalse(legacy.forgetUnlessNeeded { false })
        assertEquals(0, forgotten)
    }
}
