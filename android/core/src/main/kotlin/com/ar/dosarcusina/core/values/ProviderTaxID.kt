package com.ar.dosarcusina.core.values

/**
 * A firm's tax ID (CUI or CIF) as the binder keeps it: digits only, without the "RO" a VAT payer prints in front,
 * so "RO 12345678" and "12345678" are the same firm, matching the iOS app's `ProviderTaxID`.
 */
object ProviderTaxID {
    private val DIGIT_COUNT = 2..10

    /** The stored form of a CUI as read or typed, or null when it isn't one (2 to 10 digits). */
    fun normalized(text: String?): String? {
        var rest = text?.trim()?.uppercase() ?: return null
        if (rest.startsWith("RO")) rest = rest.drop(2)
        val digits = rest.filter { !it.isWhitespace() && it != '.' && it != '-' }
        if (digits.length !in DIGIT_COUNT || !digits.all { it in '0'..'9' }) return null
        return digits.trimStart('0').ifEmpty { null }
    }
}
