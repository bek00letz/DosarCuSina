package com.ar.dosarcusina.app.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Where BYOK AI keys are kept. Hardware-backed Android Keystore in the app; in-memory in tests. */
interface AIKeyStoring {
    fun key(provider: AIProvider): String?
    fun save(key: String, provider: AIProvider): Boolean
    fun delete(provider: AIProvider)
}

/** Symmetric cipher abstraction so AES-GCM key storage is unit-testable on the pure JVM. */
interface KeyCipher {
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(blob: ByteArray): ByteArray
}

/** Raw encrypted blob persistence keyed by [AIProvider.accountKey]. */
interface KeyBlobStorage {
    fun read(account: String): ByteArray?
    fun write(account: String, blob: ByteArray): Boolean
    fun delete(account: String)
}

/**
 * Hardware-backed Android Keystore AES-256-GCM cipher for encrypting BYOK AI API keys at rest.
 * Each key is encrypted with a fresh 12-byte random IV prepended to the GCM ciphertext+tag.
 */
class AndroidKeystoreCipher(private val alias: String = KEY_ALIAS) : KeyCipher {
    override fun encrypt(plain: ByteArray): ByteArray {
        val secretKey = getOrCreateKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
        require(iv.size == GCM_IV_BYTES) { "Unexpected GCM IV length: ${iv.size}" }
        val ciphertext = cipher.doFinal(plain)
        return ByteArray(iv.size + ciphertext.size).apply {
            System.arraycopy(iv, 0, this, 0, iv.size)
            System.arraycopy(ciphertext, 0, this, iv.size, ciphertext.size)
        }
    }

    override fun decrypt(blob: ByteArray): ByteArray {
        if (blob.size <= GCM_IV_BYTES) throw GeneralSecurityException("Truncated encrypted blob")
        val iv = blob.copyOfRange(0, GCM_IV_BYTES)
        val ciphertext = blob.copyOfRange(GCM_IV_BYTES, blob.size)
        val secretKey = getExistingKey() ?: throw GeneralSecurityException("Missing keystore key")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(ciphertext)
    }

    /** Whether this cipher's key is on the phone. */
    fun isKept(): Boolean = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }.containsAlias(alias)

    /** Takes this cipher's key off the phone: what it sealed no longer opens. Nothing when there is none. */
    fun forget() {
        val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        if (store.containsAlias(alias)) store.deleteEntry(alias)
    }

    private fun getExistingKey(): SecretKey? {
        val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return (store.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.secretKey
    }

    private fun getOrCreateKey(): SecretKey {
        getExistingKey()?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(KEY_BITS)
            .setRandomizedEncryptionRequired(true)
            // Never `setUserAuthenticationRequired` or `setUnlockedDeviceRequired`: a phone with no screen lock
            // keeps its sealed codes and its AI keys (the app's locks are the phone's, DECISIONS 2026-12-14).
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "com.ar.dosarcusina.app.ai.keys"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_BITS = 256
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
    }
}

/**
 * Stores base64-encoded AES-GCM ciphertext blobs in the app's private preferences ([PREFS_NAME]). They
 * go in no backup and no transfer to a new phone (res/xml/data_extraction_rules.xml and
 * backup_rules.xml leave this file out): the Keystore key that opens them never leaves this phone, so
 * a new phone starts with no key and asks for it again.
 */
class SharedPreferencesKeyBlobStorage(context: Context) : KeyBlobStorage {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun read(account: String): ByteArray? {
        val encoded = prefs.getString(account, null) ?: return null
        return runCatching { Base64.decode(encoded, Base64.NO_WRAP) }.getOrNull()
    }

    override fun write(account: String, blob: ByteArray): Boolean {
        val encoded = Base64.encodeToString(blob, Base64.NO_WRAP)
        prefs.edit { putString(account, encoded) }
        return true
    }

    override fun delete(account: String) {
        prefs.edit { remove(account) }
    }

    companion object {
        /** The preferences file the keys are kept in, which the transfer rules name to leave out. */
        const val PREFS_NAME = "dosar_ai_keys_encrypted"
    }
}

/**
 * Encrypts and persists per-provider BYOK API keys using [KeyCipher] + [KeyBlobStorage]. Keys stay on
 * this phone: never in `.dosar` backups, logs, Android's backup or a transfer to a new phone. A key that
 * can't be opened here (its blob from another phone, or its Keystore key gone) reads as no key, so the
 * settings simply ask for it again.
 */
class EncryptedAIKeyStore(
    private val storage: KeyBlobStorage,
    private val cipher: KeyCipher,
) : AIKeyStoring {
    override fun key(provider: AIProvider): String? {
        val blob = storage.read(provider.accountKey) ?: return null
        val plain = runCatching { cipher.decrypt(blob) }.getOrNull() ?: return null
        val text = plain.toString(Charsets.UTF_8).trim()
        return text.ifEmpty { null }
    }

    override fun save(key: String, provider: AIProvider): Boolean {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) return false
        val encrypted = runCatching { cipher.encrypt(trimmed.toByteArray(Charsets.UTF_8)) }.getOrNull() ?: return false
        return storage.write(provider.accountKey, encrypted)
    }

    override fun delete(provider: AIProvider) {
        storage.delete(provider.accountKey)
    }

    companion object {
        fun android(context: Context): EncryptedAIKeyStore =
            EncryptedAIKeyStore(
                storage = SharedPreferencesKeyBlobStorage(context),
                cipher = AndroidKeystoreCipher(),
            )
    }
}

/** Pure JVM AES-256-GCM cipher using a caller-supplied or random key; useful for unit tests. */
class JvmAesGcmCipher(
    private val secretKey: SecretKey = generateEphemeralKey(),
    private val random: SecureRandom = SecureRandom(),
) : KeyCipher {
    override fun encrypt(plain: ByteArray): ByteArray {
        val iv = ByteArray(GCM_IV_BYTES).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        val ciphertext = cipher.doFinal(plain)
        return ByteArray(iv.size + ciphertext.size).apply {
            System.arraycopy(iv, 0, this, 0, iv.size)
            System.arraycopy(ciphertext, 0, this, iv.size, ciphertext.size)
        }
    }

    override fun decrypt(blob: ByteArray): ByteArray {
        if (blob.size <= GCM_IV_BYTES) throw GeneralSecurityException("Truncated encrypted blob")
        val iv = blob.copyOfRange(0, GCM_IV_BYTES)
        val ciphertext = blob.copyOfRange(GCM_IV_BYTES, blob.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(ciphertext)
    }

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
        private const val KEY_BITS = 256

        fun generateEphemeralKey(): SecretKey =
            KeyGenerator.getInstance("AES").apply { init(KEY_BITS) }.generateKey()
    }
}

/** In-memory [AIKeyStoring] for unit tests. */
class InMemoryAIKeyStore(initial: Map<AIProvider, String> = emptyMap()) : AIKeyStoring {
    private val keys = initial.toMutableMap()

    override fun key(provider: AIProvider): String? = keys[provider]?.trim()?.ifEmpty { null }

    override fun save(key: String, provider: AIProvider): Boolean {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) return false
        keys[provider] = trimmed
        return true
    }

    override fun delete(provider: AIProvider) {
        keys.remove(provider)
    }
}
