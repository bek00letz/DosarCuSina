package com.ar.dosarcusina.ui.ds

import androidx.compose.ui.text.input.KeyboardType
import com.ar.dosarcusina.app.wording.AppFieldFormatter
import com.ar.dosarcusina.app.wording.FieldValidation
import com.ar.dosarcusina.archive.v3.FieldDefinition
import com.ar.dosarcusina.core.text.PaymentCardNumbers
import com.ar.dosarcusina.core.wording.Word

/**
 * What saving does with a bank card's number typed into a field, which is what the field may say
 * about it: a field never says something its save won't do.
 */
enum class DSCardNumbers {
    /**
     * The binder keeps the text: saving keeps only a card number's last four digits, and the
     * field says so.
     */
    LAST_FOUR_KEPT,

    /**
     * The binder doesn't keep the text (a search, a setting, a trip's destination, which this phone
     * forgets when it holds one): the field says nothing about a card number.
     */
    NOT_KEPT,
}

/** What a [DSSecretField] holds, which decides its keyboard and what it says under the code. */
enum class DSSecretKind(
    /** Whether the binder keeps the code, sealed with any card number in it masked first. */
    val cardNumbers: DSCardNumbers,
    val keyboard: KeyboardType,
) {
    /** A section's secret field, such as an electronic identity card's codes: digits, on the number pad. */
    PIN(DSCardNumbers.LAST_FOUR_KEPT, KeyboardType.NumberPassword),

    /** Any other code the binder keeps: a code under Date importante (an alarm's, a Wi-Fi password). */
    CODE(DSCardNumbers.LAST_FOUR_KEPT, KeyboardType.Password),

    /** What the binder never keeps: a backup's password, an AI provider's key. */
    PASSWORD(DSCardNumbers.NOT_KEPT, KeyboardType.Password),
}

/**
 * The note under a field whose [text] holds a whole bank card number („Din numărul cardului păstrez
 * doar ultimele patru cifre.”), as the iPhone app's `DSValidation.keepingCardNumberOut`: by the
 * same rule saving masks with ([PaymentCardNumbers.containsCardNumber]), so a value its field's
 * [type] keeps whole ([PaymentCardNumbers.keepsWhole]: an IBAN, a microchip) is never noted. Null
 * when saving masks nothing.
 */
internal fun cardNumberNote(text: String, type: String? = null): DSValidation? {
    if (!PaymentCardNumbers.containsCardNumber(text) || PaymentCardNumbers.keepsWhole(text, type)) return null
    return DSValidation.Warning(Word.app("Din numărul cardului păstrez doar ultimele patru cifre.").written())
}

/**
 * What a text field says under [text], as the iPhone app's `DSValidation.notingCardNumber`: what the
 * screen says ([validation]) when it has something to say, else the card number note where the
 * binder keeps the text ([cardNumbers]).
 */
internal fun textNote(
    text: String,
    validation: DSValidation,
    cardNumbers: DSCardNumbers,
    type: String?,
): DSValidation {
    if (validation != DSValidation.Valid || cardNumbers == DSCardNumbers.NOT_KEPT) return validation
    return cardNumberNote(text.trim(), type) ?: validation
}

/**
 * What a [DSSecretField] says under a code, as the iPhone app's `DSSecretField`: what the screen says
 * ([validation]) when it has something to say; else, where the binder keeps the code, the card
 * number note; else, for a PIN, the field type's own note (`secret` in [AppFieldFormatter.validate]:
 * „Codurile PIN au de obicei doar cifre.”), a warning that still lets the code be saved.
 */
internal fun secretNote(value: String, validation: DSValidation, kind: DSSecretKind): DSValidation {
    if (validation != DSValidation.Valid) return validation
    val card = if (kind.cardNumbers == DSCardNumbers.LAST_FOUR_KEPT) cardNumberNote(value) else null
    return card ?: if (kind == DSSecretKind.PIN) pinNote(value) else validation
}

/** A PIN's own note, from the field type's rule: anything but digits is a warning, never a refusal. */
private fun pinNote(value: String): DSValidation = when (
    val note = AppFieldFormatter.validate(value, FieldDefinition.SECRET)
) {
    is FieldValidation.Warning -> DSValidation.Warning(note.message)
    is FieldValidation.Invalid -> DSValidation.Invalid(note.message)
    FieldValidation.Empty, FieldValidation.Valid -> DSValidation.Valid
}
