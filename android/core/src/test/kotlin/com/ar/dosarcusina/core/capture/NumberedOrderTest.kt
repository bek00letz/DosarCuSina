package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.values.CalendarDay
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * A numbered layout is read by its printed order: a field whose small number went unread in a photo
 * is read from the row standing in its place: the first after the number before it, or the last before
 * the number after it. The lines are placeholder ones laid out as a photographed licence gave them.
 */
class NumberedOrderTest {
    private val today = CalendarDay(2026, 11, 2)
    private val licence = requireNotNull(
        IdentityTemplates.all.firstOrNull { it.kind == CaptureDocumentKind.DRIVING_LICENCE },
    )

    private fun line(text: String, x: Double, y: Double, width: Double, height: Double = 0.056) =
        RecognizedLine(text, TextBox(x, y, width, height))

    private val header = listOf(
        line("PERMIS DE CONDUCERE", 0.263, 0.059, 0.449, 0.074),
        line("RO", 0.094, 0.118, 0.060, 0.062),
        line("ROMÂNIA", 0.265, 0.142, 0.138),
    )
    private val surname = line("1. POPESCU", 0.330, 0.237, 0.205, 0.057)
    private val surnameAlone = line("POPESCU", 0.380, 0.237, 0.155, 0.057)
    private val given = line("2. ION", 0.330, 0.315, 0.112, 0.054)
    private val middle = listOf(
        line("3. 01.01.1980 BUCUREȘTI", 0.332, 0.389, 0.393, 0.074),
        line("4a. 15.03.2020", 0.327, 0.466, 0.213, 0.067),
        line("4c. SRPCIV BUCUREȘTI", 0.634, 0.485, 0.335, 0.069),
        line("4b. 14.03.2030", 0.327, 0.543, 0.212, 0.066),
    )
    private val personalNumber = line("4d. 1800101990006", 0.326, 0.621, 0.282, 0.072)
    private val number = line("5. P123456RO", 0.330, 0.702, 0.224, 0.065)
    private val categories = line("9. AM/A1/A2/A/B1/B", 0.330, 0.858, 0.298, 0.076)

    private fun read(lines: List<RecognizedLine>): Map<String, CaptureField> =
        IdentityDocumentReader.read(CaptureText(listOf(lines)), licence, today).associateBy { it.key }

    private fun licence(vararg replacing: Pair<RecognizedLine, RecognizedLine?>): List<RecognizedLine> {
        val swaps = replacing.toMap()
        return (header + surname + given + middle + personalNumber + number + categories)
            .mapNotNull { if (it in swaps) swaps[it] else it }
    }

    @Test
    fun `the first field's value is read in its place when its number went unread`() {
        val fields = read(licence(surname to surnameAlone))
        assertEquals(CaptureValue.Text("POPESCU"), fields[CaptureFieldKeys.SURNAME]?.value)
        assertEquals(IdentityDocumentReader.IN_NUMBERED_PLACE, fields[CaptureFieldKeys.SURNAME]?.confidence)
        assertEquals(CaptureValue.Text("ION POPESCU"), fields[CaptureFieldKeys.HOLDER_NAME]?.value)
    }

    @Test
    fun `a value read beside its own number keeps the higher confidence`() {
        val fields = read(licence())
        assertEquals(IdentityDocumentReader.LABELLED, fields[CaptureFieldKeys.SURNAME]?.confidence)
    }

    @Test
    fun `a field between two found numbers is read from the row between them`() {
        val fields = read(licence(number to line("P123456RO", 0.372, 0.702, 0.182, 0.065)))
        assertEquals("P123456RO", fields[CaptureFieldKeys.DOCUMENT_NUMBER]?.value?.text)
        assertEquals(IdentityDocumentReader.IN_NUMBERED_PLACE, fields[CaptureFieldKeys.DOCUMENT_NUMBER]?.confidence)
    }

    @Test
    fun `a value in its place must still pass its field's format`() {
        val fields = read(licence(personalNumber to line("1800101990006", 0.372, 0.621, 0.236, 0.072)))
        assertEquals("1800101990006", fields[CaptureFieldKeys.PERSONAL_NUMBER]?.value?.text)
        val notANumber = read(licence(personalNumber to line("BUCUREȘTI", 0.372, 0.621, 0.236, 0.072)))
        assertNull(notANumber[CaptureFieldKeys.PERSONAL_NUMBER])
    }

    @Test
    fun `nothing is read where no row stands in a lost number's place`() {
        // Field 1 lost whole: the heading stands in the numbers' column, not the values'.
        assertNull(read(licence(surname to null))[CaptureFieldKeys.SURNAME])
        // Too far above „2.” to be the row before it.
        assertNull(read(licence(surname to line("POPESCU", 0.380, 0.120, 0.155, 0.057)))[CaptureFieldKeys.SURNAME])
        // A lost number with lost numbers on both sides: rows a number doesn't print would shift it.
        val three = licence(
            middle[1] to line("15.03.2020", 0.372, 0.466, 0.168, 0.067),
            middle[3] to line("14.03.2030", 0.372, 0.543, 0.167, 0.066),
            middle[2] to line("SRPCIV BUCUREȘTI", 0.679, 0.485, 0.290, 0.069),
        )
        assertNull(read(three)[CaptureFieldKeys.EXPIRY_DATE])
    }

    @Test
    fun `without positions nothing is read in a lost number's place`() {
        val text = CaptureText("PERMIS DE CONDUCERE\nROMÂNIA\nPOPESCU\n2. ION\n3. 01.01.1980\n5. P123456RO")
        assertNull(IdentityDocumentReader.read(text, licence, today).firstOrNull { it.key == CaptureFieldKeys.SURNAME })
    }
}
