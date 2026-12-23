package com.ar.dosarcusina.ui.locks

import com.ar.dosarcusina.app.security.codes.ClosedWhy
import com.ar.dosarcusina.app.security.codes.CodeNotOpened
import com.ar.dosarcusina.app.security.codes.CodeOpening
import com.ar.dosarcusina.app.security.codes.CodeVault
import com.ar.dosarcusina.app.security.codes.RecoveryStatus
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.core.text.SealedText
import com.ar.dosarcusina.store.security.SecretFieldError
import com.ar.dosarcusina.store.security.SecretSealer
import com.ar.dosarcusina.ui.codes.RecoveryScreen
import com.ar.dosarcusina.ui.codes.RecoveryWording
import com.ar.dosarcusina.ui.ds.SecretRevealOutcome
import com.ar.dosarcusina.ui.ds.SecretRowAction

/**
 * Opening a secret to show or copy it (an identity card's PIN, an alarm code), the one way every
 * screen does it, as the iOS app's `SecretReveal`: the phone's unlock asked every time, never opening
 * the session. A code sealed to the binder's pair of keys ([SealedText.V2_PREFIX]) opens through the
 * unlock itself, which lets the pair's private half through ([CodeVault.reveal]); one of the form before
 * opens after a fresh unlock ([UnlockSession.confirmFresh]) with this phone's key. A code this phone
 * can't open says so and what to do ([SecretFieldError.Unreadable]), never a save's words; one that only
 * the recovery code opens offers the recovery code's screen that opens it ([onRecovery]).
 */
class SecretReveal(
    private val session: UnlockSession,
    private val sealer: SecretSealer,
    /** Opens the recovery code's screen a code that didn't open asks for („Deschide”). */
    private val onRecovery: (RecoveryScreen) -> Unit = {},
) {
    suspend fun open(sealed: String, reason: String): SecretRevealOutcome {
        val vault = sealer as? CodeVault
        return if (vault != null && sealed.startsWith(SealedText.V2_PREFIX)) {
            val closed = (vault.recovery.status.value as? RecoveryStatus.Closed)?.why
            outcome(vault.reveal(sealed, reason, session), closed, onRecovery)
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

        /**
         * What the screens show for a code sealed to a pair, by how its opening ended and, when the codes
         * are closed here, why ([closed]).
         */
        fun outcome(
            opening: CodeOpening,
            closed: ClosedWhy?,
            onRecovery: (RecoveryScreen) -> Unit,
        ): SecretRevealOutcome = when (opening) {
            is CodeOpening.Opened -> SecretRevealOutcome.Revealed(opening.code)
            CodeOpening.NotAuthenticated -> SecretRevealOutcome.NotAuthenticated
            is CodeOpening.NotOpened -> notOpened(opening.why, closed, onRecovery)
        }

        /**
         * The words a code that didn't open says, by why, and the recovery code's screen that opens it:
         * typing the code once the phone's key is gone, the old code for one sealed before a new one, the
         * page for keys that can't be read. Keys a later build wrote, and a reason not known, have nothing
         * to open here.
         */
        fun notOpened(
            why: CodeNotOpened,
            closed: ClosedWhy?,
            onRecovery: (RecoveryScreen) -> Unit,
        ): SecretRevealOutcome.Failed {
            fun opening(message: String, screen: RecoveryScreen) = SecretRevealOutcome.Failed(
                message,
                SecretRowAction(RecoveryWording.open) { onRecovery(screen) },
            )
            return when (why) {
                CodeNotOpened.KEY_LOST -> opening(RecoveryWording.opensWithCode, RecoveryScreen.TYPE)
                CodeNotOpened.OLDER_PAIR -> opening(RecoveryWording.opensWithOldCode, RecoveryScreen.TYPE_OLD)
                CodeNotOpened.TRY_AGAIN -> SecretRevealOutcome.Failed(RecoveryWording.tryAgain)
                CodeNotOpened.CLOSED_HERE -> when (closed) {
                    ClosedWhy.LOST -> opening(RecoveryWording.closedHere, RecoveryScreen.PAGE)
                    ClosedWhy.NEWER -> SecretRevealOutcome.Failed(RecoveryWording.closedHere)
                    ClosedWhy.NOT_NOW, null -> SecretRevealOutcome.Failed(RecoveryWording.tryAgain)
                }
                CodeNotOpened.UNKNOWN ->
                    SecretRevealOutcome.Failed(SaveFailureWording.secretMessage(SecretFieldError.Unreadable()))
            }
        }
    }
}
