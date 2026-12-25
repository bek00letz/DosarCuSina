package com.ar.dosarcusina.app.security.codes

import com.ar.dosarcusina.archive.PhoneCodes
import com.ar.dosarcusina.store.security.SecretFieldError
import com.ar.dosarcusina.store.security.SecretSealer

/**
 * The binder's codes as a backup brought in asks about them: a code the backup carries sealed as this
 * phone seals every code ([sealer]: to the current pair, or as before while there is none), none while
 * it refuses (only the recovery code opens the pair, its keys can't be used here); and whether a code
 * the phone keeps still opens here ([CodeVault.Backups.opensHere]), so only one no key here opens takes
 * the backup's in its place.
 */
class SealerPhoneCodes(private val sealer: SecretSealer) : PhoneCodes {
    override fun seal(plain: String): String? = try {
        sealer.seal(plain)
    } catch (_: SecretFieldError) {
        null
    }

    override fun opens(sealed: String): Boolean = when (sealer) {
        is CodeVault -> sealer.backups.opensHere(sealed)
        else -> opensWith(sealer, sealed)
    }

    private fun opensWith(sealer: SecretSealer, sealed: String): Boolean = try {
        sealer.open(sealed)
        true
    } catch (_: SecretFieldError.Unreadable) {
        false
    } catch (_: SecretFieldError) {
        // A key the phone doesn't give just now can't tell: the phone's code stays.
        true
    }
}
