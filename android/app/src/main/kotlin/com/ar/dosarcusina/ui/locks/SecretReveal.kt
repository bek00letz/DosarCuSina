package com.ar.dosarcusina.ui.locks

import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.store.security.SecretFieldError
import com.ar.dosarcusina.store.security.SecretSealer
import com.ar.dosarcusina.ui.ds.SecretRevealOutcome

/**
 * Opening a secret to show or copy it (an identity card's PIN, an alarm code), the one way every
 * screen does it, as the iOS app's `SecretReveal`: a fresh unlock every time ([UnlockSession.confirmFresh],
 * which never opens the session), then the code opened with this phone's key. A code this phone can't
 * open, sealed on another phone (a transfer brings the binder, never the key), says so and what to do
 * ([SecretFieldError.Unreadable]); so does any other failure to open it, never a save's words.
 */
class SecretReveal(private val session: UnlockSession, private val sealer: SecretSealer) {
    suspend fun open(sealed: String, reason: String): SecretRevealOutcome =
        if (session.confirmFresh(reason) != UnlockResult.SUCCESS) {
            SecretRevealOutcome.NotAuthenticated
        } else {
            runCatching { sealer.open(sealed) }.fold(
                onSuccess = { SecretRevealOutcome.Revealed(it) },
                onFailure = { SecretRevealOutcome.Failed(SaveFailureWording.secretMessage(failure(it))) },
            )
        }

    companion object {
        /** Why a code didn't open: the sealer's own reason, else that no key here opens it. */
        fun failure(error: Throwable): SecretFieldError = error as? SecretFieldError ?: SecretFieldError.Unreadable()
    }
}
