package com.ar.dosarcusina.ui.locks

import javax.crypto.Cipher

/** What the phone's unlock said when asked for a key ([KeyPrompt]). */
sealed interface KeyAnswer {
    /** The person proved who they are: [cipher] may be used, once, for the step asked about. */
    class Authorized(val cipher: Cipher) : KeyAnswer

    /** The question was cancelled or the person wasn't recognised ([result]). */
    class Refused(val result: UnlockResult) : KeyAnswer
}

/**
 * The phone's unlock asked for a key that opens only through it (the codes' phone key): the same
 * question as [LockPrompt]'s, carrying [cipher], which the phone lets through once the person proves who
 * they are. Android's `BiometricPrompt` with a `CryptoObject` on the phone; [Direct] lets the cipher
 * through at once, for the tests and graphs that don't run on a phone.
 */
fun interface KeyPrompt {
    suspend fun authorize(reason: String, cipher: Cipher): KeyAnswer

    companion object {
        val Direct: KeyPrompt = KeyPrompt { _, cipher -> KeyAnswer.Authorized(cipher) }
    }
}
