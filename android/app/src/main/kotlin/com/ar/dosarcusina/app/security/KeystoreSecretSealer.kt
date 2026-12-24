package com.ar.dosarcusina.app.security

import com.ar.dosarcusina.app.ai.AndroidKeystoreCipher
import com.ar.dosarcusina.app.ai.JvmAesGcmCipher
import com.ar.dosarcusina.app.ai.KeyCipher
import com.ar.dosarcusina.core.text.SealedText
import com.ar.dosarcusina.store.security.SecretFieldError
import com.ar.dosarcusina.store.security.SecretSealer
import java.security.GeneralSecurityException
import java.util.Base64

/**
 * [SecretSealer] backed by a [KeyCipher] (hardware-backed Android Keystore AES-256-GCM on device,
 * ephemeral AES-256-GCM in JVM unit tests). Sealed text carries [SealedText.PREFIX]. Its key never
 * leaves this phone: sealed text that reaches another one (a transfer to a new phone carries the
 * binder) can't be opened there, and says so where it is shown (`SecretReveal`).
 */
class CipherSecretSealer(private val cipher: KeyCipher) : SecretSealer {
    override fun seal(plain: String): String {
        val blob = try {
            cipher.encrypt(plain.toByteArray(Charsets.UTF_8))
        } catch (
            @Suppress("TooGenericExceptionCaught") error: Exception,
        ) {
            throw SecretFieldError.KeyUnavailable().apply { initCause(error) }
        }
        val encoded = Base64.getEncoder().withoutPadding().encodeToString(blob)
        return SealedText.PREFIX + encoded
    }

    override fun open(sealed: String): String {
        if (!SealedText.isSealed(sealed)) throw SecretFieldError.Unreadable()
        return decrypt(sealed.removePrefix(SealedText.PREFIX))
    }

    private fun decrypt(encoded: String): String {
        val plain = try {
            val blob = Base64.getDecoder().decode(encoded)
            cipher.decrypt(blob)
        } catch (error: GeneralSecurityException) {
            throw SecretFieldError.Unreadable().apply { initCause(error) }
        } catch (error: IllegalArgumentException) {
            throw SecretFieldError.Unreadable().apply { initCause(error) }
        }
        return plain.toString(Charsets.UTF_8)
    }
}

/** Factory for the device Keystore sealer and a pure-JVM test sealer. */
object KeystoreSecretSealer {
    private const val SECRET_KEY_ALIAS = "com.ar.dosarcusina.app.secrets.v1"

    /** Hardware-backed Android Keystore AES-256-GCM sealer for this phone's PIN and secret codes. */
    fun android(): SecretSealer = CipherSecretSealer(AndroidKeystoreCipher(alias = SECRET_KEY_ALIAS))

    /**
     * Takes the key of [android]'s sealer off the phone, once no code needs it (`LegacyCodes`): codes are
     * sealed to the binder's pair since, and the codes it sealed before have moved to it (`CodeMove`).
     */
    fun forgetAndroidKey() = AndroidKeystoreCipher(alias = SECRET_KEY_ALIAS).forget()

    /** Whether the key of [android]'s sealer is on the phone: once it went, nothing is asked about it again. */
    fun androidKeyKept(): Boolean = AndroidKeystoreCipher(alias = SECRET_KEY_ALIAS).isKept()

    /** Ephemeral pure-JVM AES-256-GCM sealer for unit tests and in-memory graphs. */
    fun ephemeral(): SecretSealer = CipherSecretSealer(JvmAesGcmCipher())
}
