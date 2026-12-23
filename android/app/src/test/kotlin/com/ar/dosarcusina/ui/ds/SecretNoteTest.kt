package com.ar.dosarcusina.ui.ds

import com.ar.dosarcusina.core.wording.Word
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * A PIN with anything but digits in it is noted in the iPhone's words and still saves; any other
 * code is never noted, and what the screen says comes first.
 */
class SecretNoteTest {
    private val note = DSValidation.Warning(Word.app("Codurile PIN au de obicei doar cifre.").written())

    @Test
    fun `a PIN of digits, or none typed yet, says nothing`() {
        assertEquals(DSValidation.Valid, secretNote("0000", DSValidation.Valid, isPIN = true))
        assertEquals(DSValidation.Valid, secretNote("", DSValidation.Valid, isPIN = true))
    }

    @Test
    fun `a PIN with letters in it is a warning, so it can still be saved`() {
        assertEquals(note, secretNote("00a0", DSValidation.Valid, isPIN = true))
    }

    @Test
    fun `a code that isn't a PIN takes any characters`() {
        assertEquals(DSValidation.Valid, secretNote("wifi-0000", DSValidation.Valid, isPIN = false))
    }

    @Test
    fun `what the screen says comes before the note`() {
        val missing = DSValidation.requiredMissing
        assertEquals(missing, secretNote("", missing, isPIN = true))
    }
}
