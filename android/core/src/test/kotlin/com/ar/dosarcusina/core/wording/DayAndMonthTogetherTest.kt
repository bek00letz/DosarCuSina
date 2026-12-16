package com.ar.dosarcusina.core.wording

import com.ar.dosarcusina.core.search.SearchPrivacy
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.RomanianText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.ZoneOffset

/**
 * A date's day and month stay on one line, as the iOS app's `DayAndMonthTogetherTests`: every style
 * the formatter writes with a day joins it to its month with a space that doesn't break, on every day
 * of a leap year and on a day only an older build kept; search still finds the date typed with an
 * ordinary space, and a line that loses a value keeps the date joined.
 */
class DayAndMonthTogetherTest {
    private val withADay = listOf(DateStyle.DAY, DateStyle.LONG_DAY, DateStyle.DAY_MONTH)

    /** Every day of 2028, 29 February and each month's end among them, and days the calendar doesn't have. */
    private val days: List<CalendarDay> =
        (0 until DAYS_IN_2028).map { CalendarDay(2028, 1, 1).addingDays(it) } +
            listOf(CalendarDay(2026, 2, 30), CalendarDay(2026, 4, 31))

    @Test
    fun `every style with a day joins it to its month with a space that doesn't break`() {
        for (style in withADay) {
            for (day in days) {
                assertTrue(joinsDayAndMonth(DosarFormat.write(day, style), day.day), "$style $day")
            }
        }
    }

    @Test
    fun `a moment's day is joined to its month too`() {
        for (style in withADay) {
            for (day in days.filter { it.isOnCalendar }) {
                val noon = day.localDate().atTime(NOON, 0).toInstant(ZoneOffset.UTC)
                assertTrue(joinsDayAndMonth(DosarFormat.write(noon, style, ZoneOffset.UTC), day.day), "$style $day")
            }
        }
    }

    @Test
    fun `the month and the year may still part, and the styles without a day stay as they were`() {
        val day = CalendarDay(2027, 1, 8)
        assertEquals("8 ianuarie 2027", DosarFormat.longDay(day))
        assertEquals("8 ian. 2027", DosarFormat.day(day))
        assertEquals("8 ianuarie", DosarFormat.dayMonth(day))
        assertEquals("ianuarie 2027", DosarFormat.monthYear(day))
        assertEquals("8.01.2027", DosarFormat.write(day, DateStyle.NUMERIC_DAY))
    }

    @Test
    fun `search reads the date typed with an ordinary space, and a line that loses a value keeps it joined`() {
        val date = DosarFormat.longDay(CalendarDay(2027, 1, 8))
        assertEquals(RomanianText.fold("RCA · 8 ianuarie 2027"), RomanianText.fold("RCA · $date"))
        val line = "Pașaport 1800101990006 · $date"
        assertEquals("Pașaport · $date", SearchPrivacy.shown(line))
        assertEquals("Pașaport · $date", SearchPrivacy.outsideText(line))
    }

    /** Whether [text] starts with [day]'s number joined to a month's name by a space that doesn't break. */
    private fun joinsDayAndMonth(text: String, day: Int): Boolean {
        val number = day.toString()
        if (!text.startsWith(number)) return false
        val rest = text.substring(number.length)
        return rest.length > 1 && rest[0] == DosarFormat.DAY_AND_MONTH && rest[1].isLetter()
    }

    private companion object {
        const val DAYS_IN_2028 = 366
        const val NOON = 12
    }
}
