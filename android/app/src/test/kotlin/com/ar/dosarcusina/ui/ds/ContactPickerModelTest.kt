package com.ar.dosarcusina.ui.ds

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ContactPickerModelTest {
    @Test
    fun `reads contact name, phone, and lookup key from cursor fields`() {
        val value = ContactCursorReader.read(
            displayName = "  Service Auto Exemplu  ",
            number = " 0700 000 000 ",
            lookupKey = " 1234-lookup ",
        )
        assertEquals(
            DSContactValue(
                name = "Service Auto Exemplu",
                phone = "0700 000 000",
                email = null,
                contactIdentifier = "1234-lookup",
            ),
            value,
        )
    }

    @Test
    fun `falls back to phone number when display name is blank and returns null when empty`() {
        assertEquals(
            DSContactValue(name = "0700 000 000", phone = "0700 000 000", contactIdentifier = null),
            ContactCursorReader.read(displayName = "  ", number = "0700 000 000", lookupKey = ""),
        )
        assertNull(ContactCursorReader.read(displayName = null, number = " ", lookupKey = "k"))
    }
}
