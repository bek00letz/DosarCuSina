package com.ar.dosarcusina.core.text

/**
 * A secret as the binder keeps it: sealed on the phone (an identity card's PIN, an alarm code), and
 * known by its own form whatever its field says, as the iOS app's `SecretSealer.prefix` and
 * `isSealed` (ios/DosarCuSina/Services/Security/SecretFields.swift). The one place the form is
 * written: what an archive carries (`SecretRules`) and what search keeps both read it. Sealing
 * itself comes with the locks (Phase 6).
 */
object SealedText {
    /** Marks sealed text, with the format's version. */
    const val PREFIX = "sealed:v1:"

    /**
     * Marks a code sealed to the phone's pair of keys for codes (Android's `CodeVault`): anyone may
     * seal one, and only the phone's unlock opens it.
     */
    const val V2_PREFIX = "sealed:v2:"

    /** How every sealed value starts, whatever its version (`sealed:v<digits>:`, [isSealed]). */
    const val FORM_START = "sealed:v"

    /** What a secret looks like wherever it isn't opened: the iOS app's `SecretFields.mask`. */
    const val MASK = "••••"

    /**
     * Whether [text] is a sealed value, whatever its version: `sealed:v`, one or more ASCII digits,
     * then `:`, at its very start, in these letters exactly, as the iOS app's `isSealed`. One this
     * app can't open is still sealed. shared/test-vectors/sealed/ holds the cases both apps check.
     */
    fun isSealed(text: String): Boolean {
        if (!text.startsWith(FORM_START)) return false
        val digits = text.drop(FORM_START.length).takeWhile { it in '0'..'9' }
        return digits.isNotEmpty() && text.getOrNull(FORM_START.length + digits.length) == ':'
    }
}
