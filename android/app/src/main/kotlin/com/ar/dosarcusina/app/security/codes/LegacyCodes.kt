package com.ar.dosarcusina.app.security.codes

import com.ar.dosarcusina.store.security.SecretSealer

/**
 * The codes' sealer of the form before ([com.ar.dosarcusina.core.text.SealedText.PREFIX]), as [CodeVault]
 * uses it: it seals only until the keys are ready, opens what it sealed for [CodeMove], and lets go of
 * its key once no code needs it ([forgetUnlessNeeded]).
 */
class LegacyCodes(private val sealer: SecretSealer, private val forgetKey: () -> Unit) : SecretSealer {
    private val lock = Any()

    /** Whether a code was sealed with the key since the app started: one may be on its way to the binder. */
    private var sealedThisRun = false

    override fun seal(plain: String): String = synchronized(lock) {
        sealedThisRun = true
        sealer.seal(plain)
    }

    override fun open(sealed: String): String = sealer.open(sealed)

    /**
     * Lets go of the key when nothing sealed with it since the app started and [stillNeeded] (read here,
     * so nothing is sealed meanwhile) says no code the binder keeps needs it: at the start of a binder,
     * before any form or undo of this run holds one. Whether it did.
     */
    fun forgetUnlessNeeded(stillNeeded: () -> Boolean): Boolean = synchronized(lock) {
        if (sealedThisRun || stillNeeded()) return@synchronized false
        forgetKey()
        true
    }
}
