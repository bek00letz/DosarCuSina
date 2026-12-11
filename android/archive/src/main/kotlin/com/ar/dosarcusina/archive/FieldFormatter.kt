package com.ar.dosarcusina.archive

import com.ar.dosarcusina.core.values.RomanianText

/**
 * Typed text cleaned into its stored form, as the iOS app's `FieldFormatter.normalize(_:as:)`
 * (ios/DosarCuSina/Models/Fields/FieldFormatting.swift).
 */
object FieldFormatter {
    /** Romanian county codes used on registration plates (`B` is Bucharest). */
    val countyCodes: Set<String> = setOf(
        "AB", "AR", "AG", "BC", "BH", "BN", "BT", "BV", "BR", "BZ", "CS", "CL", "CJ", "CT", "CV",
        "DB", "DJ", "GL", "GR", "GJ", "HR", "HD", "IL", "IS", "IF", "MM", "MH", "MS", "NT", "OT",
        "PH", "SM", "SJ", "SB", "SV", "TR", "TM", "TL", "VS", "VL", "VN", "B",
    )

    /** Cleans typed text into its stored form for a field type key (`FieldType.raw`). */
    fun normalize(raw: String, type: String): String {
        val trimmed = raw.trim()
        return when (type) {
            "plate" -> formatPlate(trimmed) ?: trimmed.uppercase()
            "vin" -> trimmed.uppercase().filter { !it.isWhitespace() && it != '-' }
            "microchip" -> trimmed.filter(Char::isDigit)
            "iban" -> RomanianText.compact(trimmed)
            "phone" -> normalizePhone(trimmed)
            "email" -> normalizeEmail(trimmed)
            "url" -> {
                if (trimmed.isEmpty()) trimmed
                else if (trimmed.lowercase().let { it.startsWith("http://") || it.startsWith("https://") }) trimmed
                else "https://$trimmed"
            }
            else -> trimmed
        }
    }

    /** Formats a Romanian plate as `B-123-ABC` / `CJ-12-XYZ`, or null if it isn't one. */
    fun formatPlate(raw: String): String? {
        val compact = RomanianText.compact(raw)
        if (!compact.all { it.code < ASCII_END }) return null
        val letters = compact.takeWhile(Char::isLetter)
        val rest = compact.drop(letters.length)
        val digits = rest.takeWhile(Char::isDigit)
        val suffix = rest.drop(digits.length)
        if (letters !in countyCodes || suffix.length != PLATE_SUFFIX || !suffix.all(Char::isLetter)) return null
        val digitRange = if (letters == "B") BUCHAREST_DIGITS else COUNTY_DIGITS
        if (digits.length !in digitRange) return null
        return "$letters-$digits-$suffix"
    }

    /** Groups an IBAN in blocks of four characters for reading. */
    fun groupIBAN(raw: String): String = RomanianText.compact(raw).chunked(IBAN_GROUP).joinToString(" ")

    /** A phone number as stored: its digits, a leading `+` kept, a leading `00` read as `+`. */
    fun normalizePhone(raw: String): String {
        val trimmed = raw.trim()
        val hasPlus = trimmed.startsWith("+")
        val digits = trimmed.filter(Char::isDigit)
        if (!hasPlus && digits.startsWith("00")) return "+" + digits.drop(2)
        return (if (hasPlus) "+" else "") + digits
    }

    /** An e-mail address as stored: trimmed, in lower case. */
    fun normalizeEmail(raw: String): String = raw.trim().lowercase()

    private const val ASCII_END = 0x80
    private const val PLATE_SUFFIX = 3
    private val BUCHAREST_DIGITS = 2..3
    private val COUNTY_DIGITS = 2..2
    private const val IBAN_GROUP = 4
}
