package com.ar.dosarcusina.ui.ds

import com.ar.dosarcusina.core.text.PaymentCardNumbers
import com.ar.dosarcusina.core.wording.Word
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * A text field says a whole card number in it keeps only its last digits exactly where saving cuts
 * it: in the binder's fields, never in one whose own kind of number is kept whole, never in a search
 * or a setting, and never over what the screen says.
 */
class TextNoteTest {
    private val lastFour =
        DSValidation.Warning(Word.app("Din numărul cardului păstrez doar ultimele patru cifre.").written())
    private val kept = DSCardNumbers.LAST_FOUR_KEPT

    @Test
    fun `a card number in a plain field is noted`() {
        assertEquals(lastFour, textNote("Card 4111 1111 1111 1111 ", DSValidation.Valid, kept, "text"))
        assertEquals(lastFour, textNote("4111 1111 1111 1111", DSValidation.Valid, kept, null))
    }

    @Test
    fun `text with no card number says nothing`() {
        assertEquals(DSValidation.Valid, textNote("Sună înainte", DSValidation.Valid, kept, "text"))
    }

    @Test
    fun `a microchip in its own field is kept whole, so nothing is said`() {
        val digits = "378282246310005"
        assertEquals(
            DSValidation.Valid,
            textNote(digits, DSValidation.Valid, kept, PaymentCardNumbers.FieldTypes.MICROCHIP),
        )
        assertEquals(lastFour, textNote(digits, DSValidation.Valid, kept, "text"), "elsewhere it is cut")
    }

    @Test
    fun `an IBAN in its own field is kept whole, so nothing is said`() {
        assertEquals(
            DSValidation.Valid,
            textNote("RO49 AAAA 1B31 0075 9384 0000", DSValidation.Valid, kept, PaymentCardNumbers.FieldTypes.IBAN),
        )
    }

    @Test
    fun `a field the binder doesn't keep says nothing of a card number`() {
        assertEquals(
            DSValidation.Valid,
            textNote("4111 1111 1111 1111", DSValidation.Valid, DSCardNumbers.NOT_KEPT, null),
        )
    }

    @Test
    fun `what the screen says comes first`() {
        val wrong = DSValidation.Invalid("IBAN-ul nu e corect. Verifică cifrele.")
        assertEquals(wrong, textNote("4111 1111 1111 1111", wrong, kept, "text"))
    }
}
