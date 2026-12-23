package com.ar.dosarcusina.app.security.codes

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.InvalidAlgorithmParameterException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.PrivateKey
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import java.security.spec.X509EncodedKeySpec
import java.util.UUID
import javax.crypto.Cipher

/**
 * The phone's own keys in Android's Keystore: RSA, made for opening with OAEP and SHA-256, each under an
 * alias of its own. A key of [PhoneKeyKind.UNLOCK] opens only through the phone's unlock, for each use
 * (a strong fingerprint or face, or the phone's code); a key of [PhoneKeyKind.OPEN] opens without, for a
 * phone with no screen lock. 3072 bits, or 2048 on a phone whose Keystore refuses that size.
 */
class KeystorePhoneKeys(
    /** How this set's aliases start: the app's own ([PhoneKeys.ALIAS_PREFIX]), or a test's beside it. */
    private val prefix: String = PhoneKeys.ALIAS_PREFIX,
) : PhoneKeys {
    override fun newAlias(): String = prefix + UUID.randomUUID()

    override fun make(alias: String, kind: PhoneKeyKind, size: Int?): PhoneKeyInfo {
        if (size != null) {
            generate(alias, kind, size)
            return PhoneKeyInfo(alias, kind, size)
        }
        val made = try {
            generate(alias, kind, PREFERRED_SIZE)
            PREFERRED_SIZE
        } catch (error: InvalidAlgorithmParameterException) {
            fallBack(alias, kind, error)
        } catch (error: ProviderException) {
            fallBack(alias, kind, error)
        }
        return PhoneKeyInfo(alias, kind, made)
    }

    override fun wrapKey(alias: String, secret: ByteArray): ByteArray {
        val certificate = keyStore().getCertificate(alias) ?: throw PhoneKeyLost()
        // The public half outside the Keystore, so sealing never asks and every phone pads the same way.
        val publicKey = KeyFactory.getInstance(KeyProperties.KEY_ALGORITHM_RSA)
            .generatePublic(X509EncodedKeySpec(certificate.publicKey.encoded))
        return PhoneKeys.seal(publicKey, secret)
    }

    override fun opener(alias: String): Cipher = try {
        PhoneKeys.opener(keyStore().getKey(alias, null) as? PrivateKey ?: throw PhoneKeyLost())
    } catch (error: GeneralSecurityException) {
        throw lostOr(error)
    }

    override fun delete(alias: String) {
        val store = keyStore()
        if (!store.containsAlias(alias)) return
        try {
            store.deleteEntry(alias)
        } catch (error: KeyStoreException) {
            // A key the phone took back with its screen lock can leave an entry it refuses to delete
            // (Android 11): the key is gone all the same. Any other refusal is passed on.
            if (!takenBack(store, alias)) throw error
        }
    }

    override fun ours(): Set<String> =
        keyStore().aliases().toList().filter { it.startsWith(prefix) }.toSet()

    /** Whether the key under [alias] is one the phone took back: nothing left to load, or refused as lost. */
    private fun takenBack(store: KeyStore, alias: String): Boolean = try {
        store.getKey(alias, null) == null
    } catch (error: GeneralSecurityException) {
        isLost(error)
    }

    /** [error] as [PhoneKeyLost] when it says the phone took the key back ([isLost]); as it is otherwise. */
    private fun lostOr(error: GeneralSecurityException): Exception = if (isLost(error)) PhoneKeyLost(error) else error

    /**
     * The smaller size, only when the Keystore refused the larger one's size ([refusesSize]); any other
     * refusal is passed on as it is.
     */
    private fun fallBack(alias: String, kind: PhoneKeyKind, error: Exception): Int {
        if (!refusesSize(error)) throw error
        delete(alias)
        generate(alias, kind, FALLBACK_SIZE)
        return FALLBACK_SIZE
    }

    private fun generate(alias: String, kind: PhoneKeyKind, size: Int) {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(size)
            .setDigests(KeyProperties.DIGEST_SHA256)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
            .apply {
                if (kind == PhoneKeyKind.UNLOCK) {
                    setUserAuthenticationRequired(true)
                    setUserAuthenticationParameters(
                        0,
                        KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL,
                    )
                }
            }
            .build()
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, KEYSTORE)
            .apply { initialize(spec) }
            .generateKeyPair()
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    internal companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val PREFERRED_SIZE = 3072
        const val FALLBACK_SIZE = 2048

        /**
         * Whether [error] says the phone took its key back (its screen lock was taken away, or a new
         * fingerprint or face was added where that counts): the cipher refusing the key for good, or the
         * key refused as it loads with no cause given, as the Keystore turns a key it took back. A key
         * refused as it loads because the Keystore itself failed for a moment carries that failure as
         * its cause: passing, not lost.
         */
        fun isLost(error: Throwable): Boolean =
            error is KeyPermanentlyInvalidatedException || (error is UnrecoverableKeyException && error.cause == null)

        /**
         * Whether [error] is the Keystore refusing the key's size: a reason, anywhere in its chain, that
         * names the key's size, as the Keystore says it ("Unsupported key size", "UNSUPPORTED_KEY_SIZE", "RSA
         * key size must be…"). Any other refusal is not, and the smaller key is never tried for it.
         */
        fun refusesSize(error: Throwable): Boolean = generateSequence(error) { it.cause }.any { cause ->
            cause.message?.replace('_', ' ')?.contains("key size", ignoreCase = true) == true
        }
    }
}
