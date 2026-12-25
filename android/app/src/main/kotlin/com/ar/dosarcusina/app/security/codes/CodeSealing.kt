package com.ar.dosarcusina.app.security.codes

import com.ar.dosarcusina.core.text.SealedText
import com.ar.dosarcusina.core.values.MachineText
import com.ar.dosarcusina.store.security.SecretFieldError
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPrivateKeySpec
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Which pair of keys a code is sealed to: the first bytes of its public half's digest, as hex. */
data class PairId(val hex: String) {
    val bytes: ByteArray get() = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(HEX).toByte() }

    private companion object {
        const val HEX = 16
    }
}

/**
 * One pair of keys for the binder's codes, in memory: its public half ([point], uncompressed) and its
 * private half ([scalar]), which only the phone's unlock or the recovery code gives. [close] wipes the
 * private half once it has been used.
 */
class CodePair(val point: ByteArray, val scalar: ByteArray) : AutoCloseable {
    val id: PairId get() = CodeSealing.pairId(point)

    override fun close() {
        scalar.fill(0)
    }
}

/**
 * How a code is sealed to a pair of keys and opened again ([SealedText.V2_PREFIX]): anyone with the
 * public half seals, and only the private half opens. Each code is sealed with a key of its own,
 * agreed between a one-time pair and the binder's pair on the P-256 curve ([P256]), drawn out with
 * HKDF-SHA256 and used once with AES-256-GCM:
 * `sealed:v2:` + base64(pair id[8] ‖ one-time public half[65] ‖ nonce[12] ‖ sealed code ‖ tag[16]).
 */
object CodeSealing {
    /** A pair's private half, as kept: its scalar, in 32 bytes. */
    const val SCALAR_BYTES = 32
    private const val ID_BYTES = 8
    private const val NONCE_BYTES = 12
    private const val TAG_BITS = 128
    private const val TAG_BYTES = 16
    private const val HMAC = "HmacSHA256"
    private const val AES_GCM = "AES/GCM/NoPadding"
    private val INFO = "dosar secrets v2".toByteArray(Charsets.US_ASCII)
    private val PREFIX = SealedText.V2_PREFIX.toByteArray(Charsets.US_ASCII)

    /** A new pair of keys for the binder's codes. */
    fun newPair(random: SecureRandom): CodePair {
        val pair = P256.generator(random).generateKeyPair()
        return CodePair(P256.encode((pair.public as ECPublicKey).w), P256.fixed((pair.private as ECPrivateKey).s))
    }

    /** The pair [point] is the public half of. */
    fun pairId(point: ByteArray): PairId = PairId(MachineText.hex(idOf(point)))

    /** The pair [sealed] is sealed to, when it is a code of this form; none otherwise. */
    fun pairIdOf(sealed: String): PairId? = Parts.read(sealed)?.let { PairId(MachineText.hex(it.id)) }

    /** [plain] sealed to the pair whose public half is [point]. */
    fun seal(plain: String, point: ByteArray, random: SecureRandom): String {
        val recipient = P256.publicKey(point) ?: throw SecretFieldError.KeyUnavailable()
        val id = idOf(point)
        return try {
            val oneTime = P256.generator(random).generateKeyPair()
            val oneTimePoint = P256.encode((oneTime.public as ECPublicKey).w)
            val key = key(P256.agree(oneTime.private, recipient), id, oneTimePoint, point)
            val nonce = ByteArray(NONCE_BYTES).also { random.nextBytes(it) }
            val box = try {
                gcm(Cipher.ENCRYPT_MODE, key, nonce, id).doFinal(plain.toByteArray(Charsets.UTF_8))
            } finally {
                key.fill(0)
            }
            SealedText.V2_PREFIX + Base64.getEncoder().withoutPadding().encodeToString(id + oneTimePoint + nonce + box)
        } catch (error: GeneralSecurityException) {
            throw SecretFieldError.KeyUnavailable().apply { initCause(error) }
        }
    }

    /** What [sealed] holds, opened with [pair]; [SecretFieldError.Unreadable] when [pair] doesn't open it. */
    fun open(sealed: String, pair: CodePair): String {
        val (parts, oneTime) = opening(sealed, pair) ?: throw SecretFieldError.Unreadable()
        return try {
            val key = key(P256.agree(P256.privateKey(pair.scalar), oneTime), parts.id, parts.oneTime, pair.point)
            val plain = try {
                gcm(Cipher.DECRYPT_MODE, key, parts.nonce, parts.id).doFinal(parts.box)
            } finally {
                key.fill(0)
            }
            plain.toString(Charsets.UTF_8).also { plain.fill(0) }
        } catch (error: GeneralSecurityException) {
            throw SecretFieldError.Unreadable().apply { initCause(error) }
        }
    }

    /**
     * [sealed]'s parts with its one-time half, when it is sealed to [pair] and that half is a point of
     * the curve: a half that isn't is refused here, before any agreement.
     */
    private fun opening(sealed: String, pair: CodePair): Pair<Parts, PublicKey>? {
        val parts = Parts.read(sealed)?.takeIf { it.id.contentEquals(idOf(pair.point)) } ?: return null
        return P256.publicKey(parts.oneTime)?.let { parts to it }
    }

    private fun idOf(point: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(point).copyOf(ID_BYTES)

    /**
     * HKDF-SHA256 (RFC 5869) with no salt: the agreed secret drawn out into one AES-256 key, tied to the
     * pair, the one-time half and the pair's public half. The agreed secret is wiped here.
     */
    private fun key(shared: ByteArray, id: ByteArray, oneTime: ByteArray, point: ByteArray): ByteArray {
        val mac = Mac.getInstance(HMAC)
        mac.init(SecretKeySpec(ByteArray(mac.macLength), HMAC))
        val extracted = mac.doFinal(shared)
        shared.fill(0)
        mac.init(SecretKeySpec(extracted, HMAC))
        extracted.fill(0)
        mac.update(INFO)
        mac.update(id)
        mac.update(oneTime)
        mac.update(point)
        mac.update(1.toByte())
        return mac.doFinal()
    }

    private fun gcm(mode: Int, key: ByteArray, nonce: ByteArray, id: ByteArray): Cipher =
        Cipher.getInstance(AES_GCM).apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            updateAAD(PREFIX + id)
        }

    /** A sealed code's parts, as written. */
    private class Parts(val id: ByteArray, val oneTime: ByteArray, val nonce: ByteArray, val box: ByteArray) {
        companion object {
            fun read(sealed: String): Parts? {
                val bytes = bytesOf(sealed) ?: return null
                val oneTimeEnd = ID_BYTES + P256.POINT_BYTES
                val boxStart = oneTimeEnd + NONCE_BYTES
                return if (bytes.size < boxStart + TAG_BYTES) {
                    null
                } else {
                    Parts(
                        id = bytes.copyOfRange(0, ID_BYTES),
                        oneTime = bytes.copyOfRange(ID_BYTES, oneTimeEnd),
                        nonce = bytes.copyOfRange(oneTimeEnd, boxStart),
                        box = bytes.copyOfRange(boxStart, bytes.size),
                    )
                }
            }

            private fun bytesOf(sealed: String): ByteArray? = if (!sealed.startsWith(SealedText.V2_PREFIX)) {
                null
            } else {
                try {
                    Base64.getDecoder().decode(sealed.substring(SealedText.V2_PREFIX.length))
                } catch (_: IllegalArgumentException) {
                    null
                }
            }
        }
    }
}

/** The P-256 curve's points and keys, as the codes' pairs use them: public halves written uncompressed. */
internal object P256 {
    const val POINT_BYTES = 65
    private const val COORDINATE_BYTES = 32
    private const val UNCOMPRESSED: Byte = 4
    private const val CURVE_NAME = "secp256r1"

    private val curve: ECParameterSpec by lazy {
        AlgorithmParameters.getInstance("EC")
            .apply { init(ECGenParameterSpec(CURVE_NAME)) }
            .getParameterSpec(ECParameterSpec::class.java)
    }

    /**
     * The public half [point] stands for, when it is an uncompressed point of the curve: both
     * coordinates below the field's prime and the curve's equation holding. None otherwise.
     */
    fun publicKey(point: ByteArray): PublicKey? {
        val onCurve = coordinates(point) ?: return null
        return try {
            KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(onCurve, curve))
        } catch (_: GeneralSecurityException) {
            null
        }
    }

    private fun coordinates(point: ByteArray): ECPoint? {
        if (point.size != POINT_BYTES || point[0] != UNCOMPRESSED) return null
        val x = BigInteger(1, point.copyOfRange(1, 1 + COORDINATE_BYTES))
        val y = BigInteger(1, point.copyOfRange(1 + COORDINATE_BYTES, POINT_BYTES))
        val prime = (curve.curve.field as ECFieldFp).p
        val left = y.multiply(y).mod(prime)
        val right = x.multiply(x).multiply(x).add(curve.curve.a.multiply(x)).add(curve.curve.b).mod(prime)
        val onCurve = x < prime && y < prime && left == right
        return if (onCurve) ECPoint(x, y) else null
    }

    fun privateKey(scalar: ByteArray): PrivateKey =
        KeyFactory.getInstance("EC").generatePrivate(ECPrivateKeySpec(BigInteger(1, scalar), curve))

    fun generator(random: SecureRandom): KeyPairGenerator =
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec(CURVE_NAME), random) }

    fun agree(own: PrivateKey, other: PublicKey): ByteArray =
        KeyAgreement.getInstance("ECDH").run {
            init(own)
            doPhase(other, true)
            generateSecret()
        }

    fun encode(point: ECPoint): ByteArray = byteArrayOf(UNCOMPRESSED) + fixed(point.affineX) + fixed(point.affineY)

    /** A coordinate or scalar written in exactly 32 bytes, big-endian. */
    fun fixed(value: BigInteger): ByteArray {
        val bytes = value.toByteArray()
        return when {
            bytes.size == COORDINATE_BYTES -> bytes
            bytes.size > COORDINATE_BYTES -> bytes.copyOfRange(bytes.size - COORDINATE_BYTES, bytes.size)
            else -> ByteArray(COORDINATE_BYTES - bytes.size) + bytes
        }
    }
}
