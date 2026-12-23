package com.ar.dosarcusina.app.security.codes

import com.ar.dosarcusina.store.security.SecretSealer

/**
 * The codes' sealer of the form before ([com.ar.dosarcusina.core.text.SealedText.PREFIX]), as [CodeVault]
 * uses it: it seals only until the keys are ready, opens what it sealed for [CodeMove], and lets go of
 * its key once no code needs it ([forgetUnlessNeeded]).
 */
class LegacyCodes(
    private val sealer: SecretSealer,
    /** Whether the key is still on the phone. */
    private val keyKept: () -> Boolean,
    /** Takes the key off the phone. */
    private val forgetKey: () -> Unit,
) : SecretSealer {
    private val lock = Any()

    /** Whether a code was sealed with the key since the app started: one may be on its way to the binder. */
    private var sealedThisRun = false

    override fun seal(plain: String): String = synchronized(lock) {
        sealedThisRun = true
        sealer.seal(plain)
    }

    override fun open(sealed: String): String = sealer.open(sealed)

    /**
     * Lets go of the key at the start of a binder, before any form or undo of this run holds a code,
     * asking in this order and stopping at the first no: whether the key is still here (else nothing
     * more is asked, at this start or any after); whether nothing sealed with it since the app started
     * and [stillNeeded] says no code the binder keeps needs it; whether what the binder kept is written
     * through to its file ([writtenThrough]), so the codes moved from it survive the phone losing power.
     * Then the key goes. A no keeps it for the next start. Whether it went.
     */
    fun forgetUnlessNeeded(stillNeeded: () -> Boolean, writtenThrough: () -> Boolean): Boolean = synchronized(lock) {
        val goes = keyKept() && !sealedThisRun && !stillNeeded() && writtenThrough()
        if (goes) forgetKey()
        goes
    }
}
