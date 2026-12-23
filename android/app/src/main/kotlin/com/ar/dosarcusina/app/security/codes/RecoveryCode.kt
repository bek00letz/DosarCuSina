package com.ar.dosarcusina.app.security.codes

import java.security.SecureRandom
import java.util.Locale
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * The code the person writes down for a pair of keys: 120 random bits in 24 letters and digits of
 * Crockford's base 32 (no I, L, O or U, so nothing reads as another). It opens the pair's private half
 * where the phone's own key can't: on a new phone, or once the phone's key is gone. Read loosely
 * ([read]): any case, spaces and any kind of dash left out, an O read as 0 and an I or L as 1. Shown in
 * six groups of four ([grouped]), which reads back as it is.
 */
class RecoveryCode private constructor(
    /** The 24 symbols, in capitals, nothing between them. */
    val written: String,
) {
    /** The code as the person reads and copies it: six groups of four symbols, a space between them. */
    val grouped: String get() = written.chunked(GROUP).joinToString(" ")

    override fun toString(): String = "RecoveryCode"

    override fun equals(other: Any?): Boolean = other is RecoveryCode && other.written == written

    override fun hashCode(): Int = written.hashCode()

    companion object {
        const val LENGTH = 24
        private const val BYTES = 15
        private const val SYMBOL_BITS = 5
        private const val BYTE_BITS = 8
        private const val SYMBOL_MASK = 0x1F
        private const val BYTE_MASK = 0xFF
        private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
        private const val GROUP = 4
        private const val MINUS_SIGN = '\u2212'

        /** A new code, from [random]. */
        fun random(random: SecureRandom): RecoveryCode {
            val bytes = ByteArray(BYTES).also { random.nextBytes(it) }
            val text = StringBuilder(LENGTH)
            var buffer = 0
            var bits = 0
            for (byte in bytes) {
                buffer = (buffer shl BYTE_BITS) or (byte.toInt() and BYTE_MASK)
                bits += BYTE_BITS
                while (bits >= SYMBOL_BITS) {
                    bits -= SYMBOL_BITS
                    text.append(ALPHABET[(buffer shr bits) and SYMBOL_MASK])
                }
                buffer = buffer and ((1 shl bits) - 1)
            }
            bytes.fill(0)
            return RecoveryCode(text.toString())
        }

        /** The code [typed] says, read loosely; none when it isn't one. */
        fun read(typed: String): RecoveryCode? {
            val symbols = typed.uppercase(Locale.ROOT)
                .filterNot { it.isWhitespace() || isDash(it) }
                .map { symbol(it) }
            val valid = symbols.size == LENGTH && symbols.all { it in ALPHABET }
            return if (valid) RecoveryCode(symbols.joinToString("")) else null
        }

        /** A hyphen or any dash a keyboard or a password manager types (–, —, ‑), or a minus sign. */
        private fun isDash(char: Char): Boolean =
            Character.getType(char) == Character.DASH_PUNCTUATION.toInt() || char == MINUS_SIGN

        private fun symbol(char: Char): Char = when (char) {
            'O' -> '0'
            'I', 'L' -> '1'
            else -> char
        }
    }
}

/**
 * A pair's private half sealed with its recovery code: a key drawn from the code with
 * PBKDF2-HMAC-SHA256 ([iterations], over a [salt] of its own), then AES-256-GCM tied to the pair.
 */
class RecoveryBox(val salt: ByteArray, val iterations: Int, val nonce: ByteArray, val box: ByteArray) {
    /** The private half, when [code] is this pair's; none for any other code. */
    fun open(code: RecoveryCode, id: PairId): ByteArray? {
        val key = key(code, salt, iterations)
        return try {
            gcm(Cipher.DECRYPT_MODE, key, nonce, id).doFinal(box)
        } catch (_: AEADBadTagException) {
            null
        } finally {
            key.fill(0)
        }
    }

    companion object {
        /** What the agreed design asks of a code typed by hand: 210 000 rounds. */
        const val ITERATIONS = 210_000
        private const val SALT_BYTES = 16
        private const val NONCE_BYTES = 12
        private const val KEY_BITS = 256
        private const val TAG_BITS = 128
        private val CONTEXT = "dosar recovery v2".toByteArray(Charsets.US_ASCII)

        /** [scalar], the private half of pair [id], sealed with [code]. */
        fun seal(
            scalar: ByteArray,
            code: RecoveryCode,
            id: PairId,
            random: SecureRandom,
            iterations: Int = ITERATIONS,
        ): RecoveryBox {
            val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
            val nonce = ByteArray(NONCE_BYTES).also { random.nextBytes(it) }
            val key = key(code, salt, iterations)
            return try {
                RecoveryBox(salt, iterations, nonce, gcm(Cipher.ENCRYPT_MODE, key, nonce, id).doFinal(scalar))
            } finally {
                key.fill(0)
            }
        }

        private fun key(code: RecoveryCode, salt: ByteArray, iterations: Int): ByteArray {
            val spec = PBEKeySpec(code.written.toCharArray(), salt, iterations, KEY_BITS)
            return try {
                SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            } finally {
                spec.clearPassword()
            }
        }

        private fun gcm(mode: Int, key: ByteArray, nonce: ByteArray, id: PairId): Cipher =
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
                updateAAD(CONTEXT + id.bytes)
            }
    }
}
