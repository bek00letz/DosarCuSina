package com.ar.dosarcusina.app.ai

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AIKeyStoreTest {
    private class MapBlobStorage : KeyBlobStorage {
        val blobs = HashMap<String, ByteArray>()

        override fun read(account: String): ByteArray? = blobs[account]?.copyOf()

        override fun write(account: String, blob: ByteArray): Boolean {
            blobs[account] = blob.copyOf()
            return true
        }

        override fun delete(account: String) {
            blobs.remove(account)
        }
    }

    @Test
    fun `encrypts and decrypts key round trip via AES-GCM`() {
        val storage = MapBlobStorage()
        val store = EncryptedAIKeyStore(storage, JvmAesGcmCipher())

        assertTrue(store.save("  test-key-gemini-01  ", AIProvider.GEMINI))
        assertEquals("test-key-gemini-01", store.key(AIProvider.GEMINI))
        assertNull(store.key(AIProvider.OPEN_AI))

        val blob = storage.blobs[AIProvider.GEMINI.accountKey]!!
        assertFalse(blob.toString(Charsets.UTF_8).contains("test-key-gemini-01"))
    }

    @Test
    fun `fresh IV produces distinct ciphertext blobs for identical keys`() {
        val storage = MapBlobStorage()
        val store = EncryptedAIKeyStore(storage, JvmAesGcmCipher())

        assertTrue(store.save("same-secret-key", AIProvider.OPEN_AI))
        val firstBlob = storage.blobs[AIProvider.OPEN_AI.accountKey]!!.copyOf()

        assertTrue(store.save("same-secret-key", AIProvider.OPEN_AI))
        val secondBlob = storage.blobs[AIProvider.OPEN_AI.accountKey]!!.copyOf()

        assertFalse(firstBlob.contentEquals(secondBlob))
        assertEquals("same-secret-key", store.key(AIProvider.OPEN_AI))
    }

    @Test
    fun `tampered ciphertext returns null instead of crashing`() {
        val storage = MapBlobStorage()
        val store = EncryptedAIKeyStore(storage, JvmAesGcmCipher())

        assertTrue(store.save("sk-test-anthropic", AIProvider.ANTHROPIC))
        val corrupted = storage.blobs[AIProvider.ANTHROPIC.accountKey]!!.copyOf()
        corrupted[corrupted.lastIndex] = (corrupted.last().toInt() xor 0xFF).toByte()
        storage.blobs[AIProvider.ANTHROPIC.accountKey] = corrupted

        assertNull(store.key(AIProvider.ANTHROPIC))
    }

    @Test
    fun `blank key is rejected and delete removes stored key`() {
        val storage = MapBlobStorage()
        val store = EncryptedAIKeyStore(storage, JvmAesGcmCipher())

        assertFalse(store.save("   ", AIProvider.GEMINI))
        assertNull(store.key(AIProvider.GEMINI))

        assertTrue(store.save("sk-valid-key", AIProvider.GEMINI))
        assertNotEquals(null, store.key(AIProvider.GEMINI))

        store.delete(AIProvider.GEMINI)
        assertNull(store.key(AIProvider.GEMINI))
    }
}
