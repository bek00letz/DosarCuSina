package com.ar.dosarcusina.ui.locks

import com.ar.dosarcusina.app.security.codes.CodeNotOpened
import com.ar.dosarcusina.app.security.codes.CodeOpening
import com.ar.dosarcusina.app.security.codes.CodeVault
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.core.text.SealedText
import com.ar.dosarcusina.store.security.SecretFieldError
import com.ar.dosarcusina.store.security.SecretSealer
import com.ar.dosarcusina.ui.ds.SecretRevealOutcome

/**
 * Opening a secret to show or copy it (an identity card's PIN, an alarm code), the one way every
 * screen does it, as the iOS app's `SecretReveal`: the phone's unlock asked every time, never opening
 * the session. A code sealed to the binder's pair of keys ([SealedText.V2_PREFIX]) opens through the
 * unlock itself, which lets the pair's private half through ([CodeVault.reveal]); one of the form before
 * opens after a fresh unlock ([UnlockSession.confirmFresh]) with this phone's key. A code this phone
 * can't open says so and what to do ([SecretFieldError.Unreadable]), never a save's words.
 */
class SecretReveal(private val session: UnlockSession, private val sealer: SecretSealer) {
    suspend fun open(sealed: String, reason: String): SecretRevealOutcome {
        val vault = sealer as? CodeVault
        return if (vault != null && sealed.startsWith(SealedText.V2_PREFIX)) {
            outcome(vault.reveal(sealed, reason, session))
        } else {
            firstForm(sealed, reason)
        }
    }

    private suspend fun firstForm(sealed: String, reason: String): SecretRevealOutcome =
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

        /** What the screens show for a code sealed to a pair, by how its opening ended. */
        fun outcome(opening: CodeOpening): SecretRevealOutcome = when (opening) {
            is CodeOpening.Opened -> SecretRevealOutcome.Revealed(opening.code)
            CodeOpening.NotAuthenticated -> SecretRevealOutcome.NotAuthenticated
            is CodeOpening.NotOpened ->
                SecretRevealOutcome.Failed(SaveFailureWording.secretMessage(failure(opening.why)))
        }

        /**
         * The words a code that didn't open says, by why. Each says today's words for a code no key here
         * opens; the recovery code's own screens give an older pair and a lost key theirs.
         */
        fun failure(why: CodeNotOpened): SecretFieldError = when (why) {
            CodeNotOpened.OLDER_PAIR,
            CodeNotOpened.KEY_LOST,
            CodeNotOpened.TRY_AGAIN,
            CodeNotOpened.CLOSED_HERE,
            CodeNotOpened.UNKNOWN,
            -> SecretFieldError.Unreadable()
        }
    }
}
