package com.ar.dosarcusina.app.wording

import com.ar.dosarcusina.archive.FieldFormatter
import com.ar.dosarcusina.archive.v3.FieldDefinition
import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.core.text.IBAN
import com.ar.dosarcusina.core.text.SealedText
import com.ar.dosarcusina.core.text.UnicodePattern
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.MeasurementUnit
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.core.values.NumberKind
import com.ar.dosarcusina.core.values.RomanianNumber
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.UnitWording
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.core.wording.formatted
import java.math.BigDecimal
import java.time.ZoneId

/** Result of checking what someone typed into a field, as the iOS app's `FieldValidation`. */
sealed interface FieldValidation {
    data object Empty : FieldValidation
    data object Valid : FieldValidation
    data class Warning(override val message: String) : FieldValidation
    data class Invalid(override val message: String) : FieldValidation

    val allowsSaving: Boolean get() = this !is Invalid
    val message: String?
        get() = when (this) {
            is Warning -> message
            is Invalid -> message
            Empty, Valid -> null
        }
}

/**
 * Validation, parsing and display for every `FieldType`, matching the iOS app's `FieldFormatter`
 * (ios/DosarCuSina/Models/Fields/FieldFormatting.swift).
 */
object AppFieldFormatter {
    private val EMAIL_REGEX = UnicodePattern.regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]{2,}$")
    private val URL_HOST_REGEX = UnicodePattern.regex("^https?://[^/]+\\.[^/]+", caseInsensitive = true)
    private const val VIN_LENGTH = 17
    private const val MICROCHIP_LENGTH = 15
    private val PHONE_DIGIT_RANGE = 7..15
    private const val EARLIEST_YEAR = 1900

    /** Joins [items] as a Romanian list in pure Kotlin so JVM unit tests run cleanly. */
    fun formatList(items: List<String>): String = when {
        items.isEmpty() -> ""
        items.drop(1).isEmpty() -> items.first()
        else -> "${items.dropLast(1).joinToString(", ")} și ${items.last()}"
    }

    /** Human-readable text for a stored [value] of [field]. Choice keys show their labels. */
    fun display(value: FieldValue, field: FieldDefinition): String {
        if (isSealed(value)) return SealedText.MASK
        return when {
            field.type == FieldDefinition.CHOICE && value is FieldValue.Text ->
                choiceLabel(field, value.value)
            field.type == FieldDefinition.MULTI_CHOICE && value is FieldValue.Choices ->
                formatList(value.value.map { choiceLabel(field, it) })
            else -> display(value, field.type, MeasurementUnit.of(field.unit))
        }
    }

    /** Human-readable text for a stored [value] using [type] and [unit]. */
    fun display(value: FieldValue, type: String, unit: MeasurementUnit? = null): String {
        if (isSealed(value)) return SealedText.MASK
        return when (value) {
            is FieldValue.Text -> when (type) {
                FieldDefinition.SECRET -> SealedText.MASK
                "iban" -> FieldFormatter.groupIBAN(value.value)
                "plate" -> FieldFormatter.formatPlate(value.value) ?: value.value
                else -> value.value
            }
            is FieldValue.Number -> if (type == "year") {
                RomanianNumber.format(BigDecimal.valueOf(value.value), 0, 0, groupsDigits = false)
            } else {
                UnitWording.written(value.value, unit, fewestFractionDigits = 0, mostFractionDigits = 2)
            }
            is FieldValue.Amount -> value.value.formatted()
            is FieldValue.Day -> DosarFormat.day(value.value)
            is FieldValue.Toggle -> Word.app(if (value.value) "Da" else "Nu").written()
            is FieldValue.Choices -> formatList(value.value)
        }
    }

    fun choiceLabel(field: FieldDefinition, key: String): String =
        field.options?.firstOrNull { it.key == key }?.label ?: key

    /** Cleans typed text into a stored [FieldValue], or null when empty or unreadable. */
    fun valueFrom(
        raw: String,
        type: String,
        currency: String = Money.DEFAULT_CURRENCY,
        unit: MeasurementUnit? = null,
    ): FieldValue? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        return when (type) {
            "number", "metric", "year" ->
                RomanianNumber.value(text, numberKind(type, unit), unit = unit)
                    ?.let { FieldValue.Number(it.toDouble()) }
            "money" ->
                RomanianNumber.value(text, NumberKind.MONEY)
                    ?.let { FieldValue.Amount(Money(it, currency)) }
            "date", "expiryDate" ->
                CalendarDay.parse(text)?.let(FieldValue::Day)
            "toggle", "choice", "multiChoice" -> null
            else -> FieldValue.Text(FieldFormatter.normalize(text, type))
        }
    }

    fun numberKind(type: String, unit: MeasurementUnit?): NumberKind =
        if (type == "year") NumberKind.COUNT else NumberKind.forField(unit)

    /** Validates typed [raw] text for [type], returning warning/invalid messages from the String Catalog. */
    @Suppress("CyclomaticComplexMethod") // One branch per FieldType, matching iOS FieldFormatter.validate.
    fun validate(raw: String, type: String, zone: ZoneId = DosarCalendar.zone()): FieldValidation {
        val text = raw.trim()
        if (text.isEmpty()) return FieldValidation.Empty
        return when (type) {
            "plate" -> if (FieldFormatter.formatPlate(text) != null) FieldValidation.Valid
            else FieldValidation.Warning(Word.app("Nu arată ca un număr românesc, de forma B-123-ABC.").written())
            "vin" -> {
                val vin = FieldFormatter.normalize(text, "vin")
                val validChars = vin.all { it.code < 0x80 && (it.isLetter() || it.isDigit()) && it !in "IOQ" }
                if (vin.length == VIN_LENGTH && validChars) FieldValidation.Valid
                else FieldValidation.Warning(
                    Word.app("Seria de șasiu are de obicei 17 caractere, fără I, O sau Q.").written(),
                )
            }
            "microchip" -> if (
                FieldFormatter.normalize(text, "microchip").length == MICROCHIP_LENGTH
            ) {
                FieldValidation.Valid
            } else {
                FieldValidation.Warning(Word.app("Microcipurile au de obicei 15 cifre.").written())
            }
            "iban" -> if (IBAN.isValid(FieldFormatter.normalize(text, "iban"))) FieldValidation.Valid
            else FieldValidation.Invalid(Word.app("IBAN-ul nu e corect. Verifică cifrele.").written())
            "email" -> if (EMAIL_REGEX.matches(text)) FieldValidation.Valid
            else FieldValidation.Invalid(Word.app("Adresa de e-mail nu e completă.").written())
            "url" -> if (URL_HOST_REGEX.containsMatchIn(FieldFormatter.normalize(text, "url"))) FieldValidation.Valid
            else FieldValidation.Invalid(Word.app("Adresa web nu e completă.").written())
            "phone" -> {
                val digits = FieldFormatter.normalizePhone(text).count(Char::isDigit)
                if (digits in PHONE_DIGIT_RANGE) FieldValidation.Valid
                else FieldValidation.Invalid(Word.app("Numărul de telefon nu e complet.").written())
            }
            "year" -> {
                val latest = DosarCalendar.today(zone = zone).year + 1
                val parsed = RomanianNumber.value(text, NumberKind.COUNT)?.toDouble()
                if (parsed != null && parsed in EARLIEST_YEAR.toDouble()..latest.toDouble()) FieldValidation.Valid
                else FieldValidation.Invalid(Word.app("Scrie anul cu patru cifre, de exemplu 2018.").written())
            }
            "number", "metric" -> validateNumber(text, NumberKind.METER_INDEX)
            "money" -> validateNumber(text, NumberKind.MONEY)
            "secret" -> if (text.all(Char::isDigit)) FieldValidation.Valid
            else FieldValidation.Warning(Word.app("Codurile PIN au de obicei doar cifre.").written())
            else -> FieldValidation.Valid
        }
    }

    /** Formats a [RomanianNumber.Problem] for [kind] using the String Catalog. */
    fun numberProblemMessage(problem: RomanianNumber.Problem, kind: NumberKind): String = when (problem) {
        RomanianNumber.Problem.TOO_MANY_DIGITS ->
            Word.app("Scrie suma cu cel mult %lld cifre.", Word.count(Money.MOST_DIGITS)).written()
        RomanianNumber.Problem.NEGATIVE -> when (kind) {
            NumberKind.MONEY -> Word.app("Suma nu poate fi negativă.").written()
            else -> Word.app("Numărul nu poate fi negativ.").written()
        }
        RomanianNumber.Problem.NOT_WHOLE -> when (kind) {
            NumberKind.KILOMETRES -> Word.app("Scrie kilometrii fără zecimale.").written()
            else -> Word.app("Scrie un număr întreg, fără zecimale.").written()
        }
        RomanianNumber.Problem.EMPTY, RomanianNumber.Problem.UNREADABLE -> when (kind) {
            NumberKind.MONEY -> Word.app("Scrie suma doar cu cifre, de exemplu 1.250,50.").written()
            NumberKind.KILOMETRES -> Word.app("Scrie kilometrii doar cu cifre, de exemplu 84.200.").written()
            NumberKind.METER_INDEX -> Word.app("Scrie doar cifre, de exemplu 12.345 sau 4,5.").written()
            NumberKind.COUNT -> Word.app("Scrie doar cifre, de exemplu 12.").written()
        }
    }

    private fun validateNumber(text: String, kind: NumberKind): FieldValidation =
        when (val outcome = RomanianNumber.read(text, kind)) {
            is RomanianNumber.Outcome.Read -> FieldValidation.Valid
            is RomanianNumber.Outcome.Refused ->
                if (outcome.problem == RomanianNumber.Problem.EMPTY) FieldValidation.Empty
                else FieldValidation.Invalid(numberProblemMessage(outcome.problem, kind))
        }

    private fun isSealed(value: FieldValue): Boolean = when (value) {
        is FieldValue.Text -> SealedText.isSealed(value.value)
        is FieldValue.Choices -> value.value.any(SealedText::isSealed)
        else -> false
    }
}
