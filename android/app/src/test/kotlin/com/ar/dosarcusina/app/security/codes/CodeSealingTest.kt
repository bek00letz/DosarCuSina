package com.ar.dosarcusina.app.security.codes

import com.ar.dosarcusina.core.text.SealedText
import com.ar.dosarcusina.store.security.SecretFieldError
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.security.SecureRandom
import java.util.Base64

/** A code sealed to a pair of keys opens only with that pair, and only as it was sealed. */
class CodeSealingTest {
    private val random = SecureRandom()

    @Test
    fun `a code sealed to a pair opens with it and reads differently each time`() {
        CodeSealing.newPair(random).use { pair ->
            val first = CodeSealing.seal("0000", pair.point, random)
            val second = CodeSealing.seal("0000", pair.point, random)
            assertTrue(first.startsWith(SealedText.V2_PREFIX))
            assertTrue(SealedText.isSealed(first))
            assertNotEquals(first, second)
            assertEquals("0000", CodeSealing.open(first, pair))
            assertEquals("0000", CodeSealing.open(second, pair))
            assertEquals(pair.id, CodeSealing.pairIdOf(first))
        }
    }

    @Test
    fun `another pair doesn't open it`() {
        val sealed = CodeSealing.newPair(random).use { CodeSealing.seal("0000", it.point, random) }
        CodeSealing.newPair(random).use { other ->
            assertThrows(SecretFieldError.Unreadable::class.java) { CodeSealing.open(sealed, other) }
        }
    }

    @Test
    fun `a code changed after it was sealed doesn't open`() {
        CodeSealing.newPair(random).use { pair ->
            val sealed = CodeSealing.seal("0000", pair.point, random)
            val changed = changed(sealed) { bytes -> bytes[bytes.size - 1] = (bytes[bytes.size - 1] + 1).toByte() }
            assertThrows(SecretFieldError.Unreadable::class.java) { CodeSealing.open(changed, pair) }
        }
    }

    @Test
    fun `a one-time half that isn't a point of the curve is refused`() {
        CodeSealing.newPair(random).use { pair ->
            val sealed = CodeSealing.seal("0000", pair.point, random)
            // The last byte of the one-time half's y coordinate, eight bytes of the pair's id before it.
            val lastOfY = ID_BYTES + P256.POINT_BYTES - 1
            val offCurve = changed(sealed) { bytes -> bytes[lastOfY] = flipped(bytes, lastOfY) }
            assertThrows(SecretFieldError.Unreadable::class.java) { CodeSealing.open(offCurve, pair) }
        }
    }

    @Test
    fun `only an uncompressed point of the curve is a public half`() {
        CodeSealing.newPair(random).use { pair ->
            assertNotNull(P256.publicKey(pair.point))
            val offCurve = pair.point.copyOf().also { it[it.size - 1] = flipped(it, it.size - 1) }
            assertNull(P256.publicKey(offCurve))
            assertNull(P256.publicKey(pair.point.copyOf().also { it[0] = 2 }))
            assertNull(P256.publicKey(pair.point.copyOf(P256.POINT_BYTES - 1)))
            val beyondThePrime = ByteArray(P256.POINT_BYTES) { 0xFF.toByte() }.also { it[0] = 4 }
            assertNull(P256.publicKey(beyondThePrime))
        }
    }

    @Test
    fun `text that isn't a code of this form names no pair`() {
        assertNull(CodeSealing.pairIdOf(SealedText.PREFIX + "AAAA"))
        assertNull(CodeSealing.pairIdOf(SealedText.V2_PREFIX + "%%%"))
        assertNull(CodeSealing.pairIdOf(SealedText.V2_PREFIX + "AAAA"))
    }

    private fun flipped(bytes: ByteArray, index: Int): Byte = (bytes[index].toInt() xor 1).toByte()

    private fun changed(sealed: String, change: (ByteArray) -> Unit): String {
        val bytes = Base64.getDecoder().decode(sealed.removePrefix(SealedText.V2_PREFIX))
        change(bytes)
        return SealedText.V2_PREFIX + Base64.getEncoder().withoutPadding().encodeToString(bytes)
    }

    private companion object {
        const val ID_BYTES = 8
    }
}
