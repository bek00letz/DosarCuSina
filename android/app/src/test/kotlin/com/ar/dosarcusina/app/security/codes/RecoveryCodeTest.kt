package com.ar.dosarcusina.app.security.codes

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.security.SecureRandom

/** The recovery code: 24 symbols nobody misreads, read loosely, and the one key to its pair's private half. */
class RecoveryCodeTest {
    private val random = SecureRandom()

    @Test
    fun `a new code is 24 symbols of Crockford's base 32, different each time`() {
        val first = RecoveryCode.random(random)
        val second = RecoveryCode.random(random)
        assertEquals(RecoveryCode.LENGTH, first.written.length)
        assertTrue(first.written.all { it in "0123456789ABCDEFGHJKMNPQRSTVWXYZ" })
        assertNotEquals(first, second)
    }

    @Test
    fun `a code is read in any case, with spaces and dashes, O as 0 and I or L as 1`() {
        val code = RecoveryCode.read("0123456789ABCDEFGHJKMNPQ")
        assertEquals(code, RecoveryCode.read("o123-4567 89ab-cdef ghjk-mnpq"))
        assertEquals(RecoveryCode.read("1111222233334444555566 66"), RecoveryCode.read("ILil222233334444555566-66"))
        assertEquals(code, RecoveryCode.read("0123\u20134567\u201489AB\u2011CDEF\u2212GHJK\u00A0MNPQ"))
    }

    @Test
    fun `a code is shown in six groups of four, which read back as the same code`() {
        val code = checkNotNull(RecoveryCode.read("0123456789ABCDEFGHJKMNPQ"))
        assertEquals("0123 4567 89AB CDEF GHJK MNPQ", code.grouped)
        assertEquals(code, RecoveryCode.read(code.grouped))
    }

    @Test
    fun `what isn't a code reads as none`() {
        assertNull(RecoveryCode.read("0123456789ABCDEFGHJKMNP"))
        assertNull(RecoveryCode.read("0123456789ABCDEFGHJKMNPQR"))
        assertNull(RecoveryCode.read("0123456789ABCDEFGHJKMNPU"))
        assertNull(RecoveryCode.read(""))
    }

    @Test
    fun `the private half opens with its recovery code and no other`() {
        CodeSealing.newPair(random).use { pair ->
            val code = RecoveryCode.random(random)
            val box = RecoveryBox.seal(pair.scalar, code, pair.id, random, iterations = FEW)
            assertArrayEquals(pair.scalar, box.open(code, pair.id))
            assertNull(box.open(RecoveryCode.random(random), pair.id))
            assertNull(box.open(code, CodeSealing.newPair(random).use { it.id }))
        }
    }

    @Test
    fun `a code typed by hand is drawn out with 210 000 rounds`() {
        assertEquals(210_000, RecoveryBox.ITERATIONS)
    }

    private companion object {
        /** Few rounds, so the tests stay quick; what is stored is what is read. */
        const val FEW = 1000
    }
}
