package com.ar.dosarcusina.archive

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** Unit tests for [FieldFormatter] normalization, plate formatting, and IBAN grouping. */
class FieldFormatterTest {
    @Test
    fun `plates, VINs, IBANs, phones and emails normalize to stored forms`() {
        assertEquals("B-123-ABC", FieldFormatter.formatPlate("b 123 abc"))
        assertEquals("CJ-12-XYZ", FieldFormatter.formatPlate("cj12xyz"))
        assertNull(FieldFormatter.formatPlate("XX-123-ABC"))

        assertEquals("WVWZZZ1KZ9W000001", FieldFormatter.normalize(" wvwzzz-1kz9w 000001 ", "vin"))
        assertEquals("RO49 AAAA 1B31 0075 9384 0000", FieldFormatter.groupIBAN("ro49aaaa1b31007593840000"))
        assertEquals("+40700000000", FieldFormatter.normalizePhone("0040 700 000 000"))
        assertEquals("nume@exemplu.ro", FieldFormatter.normalizeEmail("  Nume@Exemplu.RO "))
    }
}
