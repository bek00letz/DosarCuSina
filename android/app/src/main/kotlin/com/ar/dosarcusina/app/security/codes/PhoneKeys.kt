package com.ar.dosarcusina.app.security.codes

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.spec.MGF1ParameterSpec
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource

/** Whether the phone's own key asks for the phone's unlock before it opens, or opens without. */
enum class PhoneKeyKind(val written: String) {
    /** The phone has a screen lock: only its unlock (a fingerprint, a face or the code) opens the key. */
    UNLOCK("unlock"),

    /** The phone has no screen lock to ask with, so its key opens without one. */
    OPEN("open"),
    ;

    companion object {
        fun read(written: String): PhoneKeyKind? = entries.firstOrNull { it.written == written }
    }
}

/** One of the phone's own keys: where it is kept, its kind and its size. */
data class PhoneKeyInfo(val alias: String, val kind: PhoneKeyKind, val size: Int)

/** The phone's own key under an alias isn't there any more, or the phone took it back. */
class PhoneKeyLost(cause: Throwable? = null) : Exception("The phone's key is gone", cause)

/**
 * The phone's own keys for the codes' pairs: RSA keys that never leave the phone, each under an alias of
 * its own ([ALIAS_PREFIX]). Anyone seals a key to one with its public half ([wrapKey]), which never asks;
 * only the phone opens it again ([opener]), through its unlock for a key of [PhoneKeyKind.UNLOCK].
 */
interface PhoneKeys {
    /** A new key under [alias], of [kind]: of [size] bits, or, with none, the largest this phone makes. */
    fun make(alias: String, kind: PhoneKeyKind, size: Int? = null): PhoneKeyInfo

    /** [secret] sealed to the key under [alias]; [PhoneKeyLost] when it isn't there. */
    fun wrapKey(alias: String, secret: ByteArray): ByteArray

    /**
     * A cipher ready to open what was sealed to the key under [alias], still to be let through the
     * phone's unlock for a key that asks; [PhoneKeyLost] when the key isn't there or the phone took it back.
     */
    fun opener(alias: String): Cipher

    /** Takes the key under [alias] away; nothing when it isn't there. */
    fun delete(alias: String)

    /** The aliases of every key of these kept here, so leftovers can go. */
    fun ours(): Set<String>

    /** An alias no key has had: each phone key has one of its own. */
    fun newAlias(): String = ALIAS_PREFIX + UUID.randomUUID()

    companion object {
        /** How every alias of a phone key for the codes starts; each key's own id follows. */
        const val ALIAS_PREFIX = "com.ar.dosarcusina.app.secrets.v2.phone."

        /** OAEP with SHA-256 and MGF1 with SHA-1, said in full on both sides so every phone agrees. */
        val OAEP: OAEPParameterSpec =
            OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT)
        const val TRANSFORMATION = "RSA/ECB/OAEPPadding"

        /** [secret] sealed with [publicKey], as every [PhoneKeys] seals. */
        fun seal(publicKey: PublicKey, secret: ByteArray): ByteArray =
            Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, publicKey, OAEP) }.doFinal(secret)

        /** A cipher that opens what was sealed to [privateKey]. */
        fun opener(privateKey: PrivateKey): Cipher =
            Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.DECRYPT_MODE, privateKey, OAEP) }
    }
}

/**
 * Keys kept in memory, for the tests and graphs that don't run on a phone: a key of either kind opens
 * without asking. [lose] stands for the phone taking a key back.
 */
class SoftwarePhoneKeys(private val size: Int = TEST_SIZE) : PhoneKeys {
    private val keys = mutableMapOf<String, KeyPair>()

    override fun make(alias: String, kind: PhoneKeyKind, size: Int?): PhoneKeyInfo = synchronized(keys) {
        val bits = size ?: this.size
        keys[alias] = KeyPairGenerator.getInstance("RSA").apply { initialize(bits) }.generateKeyPair()
        PhoneKeyInfo(alias, kind, bits)
    }

    override fun wrapKey(alias: String, secret: ByteArray): ByteArray =
        PhoneKeys.seal(pair(alias).public, secret)

    override fun opener(alias: String): Cipher = PhoneKeys.opener(pair(alias).private)

    override fun delete(alias: String) {
        synchronized(keys) { keys.remove(alias) }
    }

    override fun ours(): Set<String> = synchronized(keys) { keys.keys.toSet() }

    /** The key under [alias] is gone, as the phone takes one back. */
    fun lose(alias: String) = delete(alias)

    private fun pair(alias: String): KeyPair = synchronized(keys) { keys[alias] } ?: throw PhoneKeyLost()

    private companion object {
        /** Small, so the tests stay quick; the phone's keys are 3072 bits. */
        const val TEST_SIZE = 2048
    }
}
