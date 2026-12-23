package com.ar.dosarcusina.ui.ds

import com.ar.dosarcusina.core.wording.Word
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * What a secret field says under a code, by what it holds: a PIN with anything but digits in it is
 * noted in the iPhone's words and still saves; a code the binder keeps notes a card number, which
 * saving cuts; a password the binder never keeps says nothing; what the screen says comes first.
 */
class SecretNoteTest {
    private val digitsOnly = DSValidation.Warning(Word.app("Codurile PIN au de obicei doar cifre.").written())
    private val lastFour =
        DSValidation.Warning(Word.app("Din numărul cardului păstrez doar ultimele patru cifre.").written())
    private val card = "4111 1111 1111 1111"

    @Test
    fun `a PIN of digits, or none typed yet, says nothing`() {
        assertEquals(DSValidation.Valid, secretNote("0000", DSValidation.Valid, DSSecretKind.PIN))
        assertEquals(DSValidation.Valid, secretNote("", DSValidation.Valid, DSSecretKind.PIN))
    }

    @Test
    fun `a PIN with letters in it is a warning, so it can still be saved`() {
        assertEquals(digitsOnly, secretNote("00a0", DSValidation.Valid, DSSecretKind.PIN))
    }

    @Test
    fun `a code that isn't a PIN takes any characters`() {
        assertEquals(DSValidation.Valid, secretNote("wifi-0000", DSValidation.Valid, DSSecretKind.CODE))
        assertEquals(DSValidation.Valid, secretNote("wifi-0000", DSValidation.Valid, DSSecretKind.PASSWORD))
    }

    @Test
    fun `a code under Date importante with a card number in it says only its last digits are kept`() {
        assertEquals(lastFour, secretNote("card $card", DSValidation.Valid, DSSecretKind.CODE))
        assertEquals(lastFour, secretNote(card, DSValidation.Valid, DSSecretKind.PIN))
    }

    @Test
    fun `a password the binder never keeps says nothing of a card number`() {
        assertEquals(DSValidation.Valid, secretNote(card, DSValidation.Valid, DSSecretKind.PASSWORD))
    }

    @Test
    fun `what the screen says comes before the note`() {
        val missing = DSValidation.requiredMissing
        assertEquals(missing, secretNote("", missing, DSSecretKind.PIN))
    }
}
