package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.values.CalendarDay
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * A numbered layout is read by its printed order: a field whose small number went unread in a photo is
 * read where the numbers read around it, in their column, put it (iOS `SecondLookTests`, the numbers'
 * order). Placeholder data only: the licence of „POPESCU ION”, CNP 1800101990006, number P123456RO.
 */
class NumberedOrderTest {
    private val today = CalendarDay(2026, 11, 2)
    private val licence = requireNotNull(
        IdentityTemplates.all.firstOrNull { it.kind == CaptureDocumentKind.DRIVING_LICENCE },
    )

    /** One piece of the page: where it stands (left, top, width) on rows 0.08 apart, 0.045 high. */
    private data class Piece(val text: String, val x: Double, val y: Double, val width: Double) {
        val line get() = RecognizedLine(text, TextBox(x, y, width, HEIGHT))
    }

    /**
     * The licence's front: the numbers in a column at 0.32, each value beside its number, 4c and 8 in a
     * second column, 7 over the signature (no text), no 6 (the photo).
     */
    private val numbers = mapOf(
        "1" to Piece("1.", 0.32, 0.25, 0.035),
        "2" to Piece("2.", 0.32, 0.33, 0.035),
        "3" to Piece("3.", 0.32, 0.41, 0.035),
        "4a" to Piece("4a.", 0.32, 0.49, 0.05),
        "4b" to Piece("4b.", 0.32, 0.57, 0.05),
        "4c" to Piece("4c.", 0.66, 0.49, 0.05),
        "4d" to Piece("4d.", 0.32, 0.65, 0.05),
        "5" to Piece("5.", 0.32, 0.73, 0.035),
        "7" to Piece("7.", 0.32, 0.81, 0.035),
        "8" to Piece("8.", 0.66, 0.57, 0.035),
        "9" to Piece("9.", 0.32, 0.89, 0.035),
    )
    private val values = mapOf(
        "1" to Piece("POPESCU", 0.38, 0.25, 0.15),
        "2" to Piece("ION", 0.38, 0.33, 0.06),
        "3" to Piece("01.01.1980 BUCUREȘTI", 0.38, 0.41, 0.20),
        "4a" to Piece("15.03.2020", 0.38, 0.49, 0.12),
        "4b" to Piece("14.03.2030", 0.38, 0.57, 0.12),
        "4c" to Piece("SRPCIV BUCUREȘTI", 0.72, 0.49, 0.20),
        "4d" to Piece("1800101990006", 0.38, 0.65, 0.18),
        "5" to Piece("P123456RO", 0.38, 0.73, 0.12),
        "8" to Piece("BUCUREȘTI SECTOR 1", 0.72, 0.57, 0.20),
        "9" to Piece("AM/A1/A2/A/B1/B", 0.38, 0.89, 0.20),
    )
    private val header = listOf(
        Piece("PERMIS DE CONDUCERE", 0.26, 0.07, 0.46),
        Piece("ROMÂNIA", 0.26, 0.15, 0.14),
    )

    /** The page with some numbers lost, and some values. */
    private fun page(losing: Set<String> = emptySet(), lostValues: Set<String> = emptySet()): List<RecognizedLine> {
        val pieces = header + numbers.filterKeys { it !in losing }.values +
            values.filterKeys { it !in lostValues }.values
        return TextLayout.arrange(pieces.map { it.line })
    }

    private fun read(lines: List<RecognizedLine>): Map<String, CaptureField> =
        IdentityDocumentReader.read(CaptureText(listOf(lines)), licence, today).associateBy { it.key }

    @Test
    fun `every number read - each value is read beside its own, trusted`() {
        val fields = read(page())
        val surname = requireNotNull(fields[CaptureFieldKeys.SURNAME])
        assertEquals(CaptureValue.Text("POPESCU"), surname.value)
        assertEquals(IdentityDocumentReader.LABELLED, surname.confidence)
        assertEquals(CaptureValue.Day(CalendarDay(2030, 3, 14)), fields[CaptureFieldKeys.EXPIRY_DATE]?.value)
        assertEquals("P123456RO", fields[CaptureFieldKeys.DOCUMENT_NUMBER]?.value?.text)
    }

    @Test
    fun `a number lost in the middle - its value is the line between its neighbours' rows, marked for a check`() {
        val expiry = requireNotNull(read(page(losing = setOf("4b")))[CaptureFieldKeys.EXPIRY_DATE])
        assertEquals(CaptureValue.Day(CalendarDay(2030, 3, 14)), expiry.value)
        assertEquals(IdentityDocumentReader.BY_ORDER, expiry.confidence)
        assertTrue(expiry.needsCheck)
        // The value beside 8 in the second column, on the same row, isn't taken.
        assertEquals("14.03.2030", expiry.sourceText)
    }

    @Test
    fun `the first number lost - its value is the row above the next number read, read as a name`() {
        val fields = read(page(losing = setOf("1")))
        assertEquals(CaptureValue.Text("POPESCU"), fields[CaptureFieldKeys.SURNAME]?.value)
        assertTrue(fields[CaptureFieldKeys.SURNAME]?.needsCheck == true)
        // The heading above it is never the value.
        assertEquals(CaptureValue.Text("ION POPESCU"), fields[CaptureFieldKeys.HOLDER_NAME]?.value)
    }

    @Test
    fun `the last number lost - its value is the row under the one before it`() {
        val fields = read(page(losing = setOf("9")))
        assertEquals(CaptureValue.Text("AM, A1, A2, A, B1, B"), fields[CaptureFieldKeys.LICENCE_CATEGORIES]?.value)
    }

    @Test
    fun `two adjacent numbers lost - each takes its row in order when the band holds one row for each`() {
        val fields = read(page(losing = setOf("1", "2")))
        assertEquals(CaptureValue.Text("POPESCU"), fields[CaptureFieldKeys.SURNAME]?.value)
        assertEquals(CaptureValue.Text("ION"), fields[CaptureFieldKeys.GIVEN_NAMES]?.value)
        val middle = read(page(losing = setOf("4a", "4b")))
        assertEquals(CaptureValue.Day(CalendarDay(2020, 3, 15)), middle[CaptureFieldKeys.ISSUE_DATE]?.value)
        assertEquals(CaptureValue.Day(CalendarDay(2030, 3, 14)), middle[CaptureFieldKeys.EXPIRY_DATE]?.value)
    }

    @Test
    fun `two adjacent numbers lost and a row fewer - which is which can't be told, so neither is placed`() {
        val fields = read(page(losing = setOf("1", "2"), lostValues = setOf("2")))
        assertNull(fields[CaptureFieldKeys.SURNAME])
        assertNull(fields[CaptureFieldKeys.GIVEN_NAMES])
    }

    @Test
    fun `a number that may print nothing isn't counted - 5 lost still takes the row before 7`() {
        assertEquals("P123456RO", read(page(losing = setOf("5")))[CaptureFieldKeys.DOCUMENT_NUMBER]?.value?.text)
        // 4d is a national field, which may print nothing too: 4d and 5 lost, 5's row is still 5's.
        val both = read(page(losing = setOf("4d", "5"), lostValues = setOf("4d")))
        assertEquals("P123456RO", both[CaptureFieldKeys.DOCUMENT_NUMBER]?.value?.text)
        assertNull(both[CaptureFieldKeys.PERSONAL_NUMBER])
    }

    @Test
    fun `a number of a column with no other read (4c beside 4a) is never guessed from the other column`() {
        val fields = read(page(losing = setOf("4c", "8")))
        assertNull(fields[CaptureFieldKeys.ISSUER])
        assertEquals(IdentityDocumentReader.LABELLED, fields[CaptureFieldKeys.EXPIRY_DATE]?.confidence)
    }

    @Test
    fun `a word over the numbers' column (a misread number) is left out of the value`() {
        val lines = page(losing = setOf("1")).filter { it.text != "POPESCU" } +
            RecognizedLine("l. POPESCU", TextBox(0.32, 0.25, 0.25, HEIGHT))
        assertEquals(CaptureValue.Text("POPESCU"), read(TextLayout.arrange(lines))[CaptureFieldKeys.SURNAME]?.value)
        // A licence's expiry read with its number misread, as one line: the date still counts.
        val expiry = page(losing = setOf("4b")).filter { it.text != "14.03.2030" } +
            RecognizedLine("Ab. 14.03.2030", TextBox(0.32, 0.57, 0.18, HEIGHT))
        assertEquals(
            CaptureValue.Day(CalendarDay(2030, 3, 14)),
            read(TextLayout.arrange(expiry))[CaptureFieldKeys.EXPIRY_DATE]?.value,
        )
    }

    @Test
    fun `a value in its place must still pass its field's format`() {
        val notANumber = Piece("BUCUREȘTI", 0.38, 0.65, 0.15).line
        val fields = read(page(losing = setOf("4d"), lostValues = setOf("4d")) + notANumber)
        assertNull(fields[CaptureFieldKeys.PERSONAL_NUMBER])
    }

    @Test
    fun `without positions the lines are counted - the first number lost is the line before the next`() {
        val text = CaptureText(
            listOf(
                "PERMIS DE CONDUCERE ROMÂNIA",
                "POPESCU",
                "2. ION",
                "3. 01.01.1980",
                "4a. 15.03.2020 4c. SRPCIV BUCUREȘTI",
                "4b. 14.03.2030",
                "4d. 1800101990006",
                "5. P123456RO",
                "9. B",
            ).joinToString("\n"),
        )
        val surname = IdentityDocumentReader.read(text, licence, today)
            .firstOrNull { it.key == CaptureFieldKeys.SURNAME }
        assertEquals(CaptureValue.Text("POPESCU"), surname?.value)
        assertTrue(surname?.needsCheck == true)
    }

    @Test
    fun `a photographed card - numbers read without their dot or glued to their value are still labels`() {
        // As a real licence's photo was read (placeholder values): „1” and „9” lost their dots, 4d's value
        // follows its dot with no space, and „7.” was read as „1” over the signature.
        fun at(text: String, x: Double, y: Double, width: Double, height: Double) =
            RecognizedLine(text, TextBox(x, y, width, height))
        val lines = listOf(
            at("PERMIS DE CONDUCERE", 0.284, 0.000, 0.341, 0.063),
            at("ROMÂNIA", 0.794, 0.000, 0.154, 0.052),
            at("1 POPESCU", 0.298, 0.099, 0.128, 0.053),
            at("2. ION", 0.295, 0.169, 0.137, 0.056),
            at("3. 01.01.1980 BUCUREȘTI", 0.299, 0.235, 0.379, 0.056),
            at("4a. 15.03.2020 4c. SRPCIV BUCUREȘTI", 0.296, 0.305, 0.419, 0.057),
            at("4b. 14.03.2030 4d.1800101990006", 0.297, 0.377, 0.433, 0.053),
            at("5. P123456RO", 0.296, 0.449, 0.191, 0.052),
            at("1", 0.297, 0.526, 0.031, 0.042),
            at("9 AM B1 B C1 C BE C1E CE", 0.040, 0.826, 0.566, 0.070),
        )
        val fields = read(lines)
        assertEquals(CaptureValue.Text("POPESCU"), fields[CaptureFieldKeys.SURNAME]?.value)
        assertEquals(IdentityDocumentReader.LABELLED, fields[CaptureFieldKeys.SURNAME]?.confidence)
        assertEquals(CaptureValue.Day(CalendarDay(2030, 3, 14)), fields[CaptureFieldKeys.EXPIRY_DATE]?.value)
        assertEquals("1800101990006", fields[CaptureFieldKeys.PERSONAL_NUMBER]?.value?.text)
        assertEquals("P123456RO", fields[CaptureFieldKeys.DOCUMENT_NUMBER]?.value?.text)
        assertEquals(
            CaptureValue.Text("AM, B1, B, C1, C, BE, C1E, CE"),
            fields[CaptureFieldKeys.LICENCE_CATEGORIES]?.value,
        )
        // A date at the start of a line is never a number („12.04.1987” isn't field 1).
        assertNull(read(listOf(at("12.04.1987", 0.3, 0.1, 0.2, 0.05)))[CaptureFieldKeys.SURNAME])
    }

    private companion object {
        const val HEIGHT = 0.045
    }
}
