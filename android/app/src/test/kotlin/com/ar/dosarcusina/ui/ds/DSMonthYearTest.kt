package com.ar.dosarcusina.ui.ds

import com.ar.dosarcusina.core.values.CalendarDay
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The month-and-year picker's rules, as the iOS app's `DSMonthYearPicker` tests. */
class DSMonthYearTest {
    private val today = CalendarDay(2026, 12, 20)

    @Test
    fun `a month picked keeps a day already in it, else takes its last day`() {
        val typed = CalendarDay(2028, 5, 12)
        assertEquals(typed, DSMonthYear.picking(5, 2028, typed), "A day typed before is never moved later")
        assertEquals(CalendarDay(2028, 6, 30), DSMonthYear.picking(6, 2028, typed))
        assertEquals(CalendarDay(2029, 2, 28), DSMonthYear.picking(2, 2029, typed))
        assertEquals(CalendarDay(2028, 2, 29), DSMonthYear.picking(2, 2028, typed))
    }

    @Test
    fun `the years reach a few back, well ahead, and always the one shown`() {
        val years = DSMonthYear.years(around = CalendarDay(2010, 3, 31), today = today)
        assertTrue(2010 in years && 2021 in years && 2046 in years)
        assertEquals(2021..2046, DSMonthYear.years(around = CalendarDay(2028, 5, 31), today = today))
    }

    @Test
    fun `only the months allowed are offered, and always the one shown`() {
        val limits = DSMonthYear.Limits(CalendarDay(2026, 11, 17), CalendarDay(2028, 3, 2))
        assertEquals(2026..2028, DSMonthYear.years(CalendarDay(2027, 5, 31), today, limits))
        assertEquals(listOf(11, 12), DSMonthYear.months(CalendarDay(2026, 11, 30), limits))
        assertEquals((1..12).toList(), DSMonthYear.months(CalendarDay(2027, 5, 31), limits))
        assertEquals(listOf(1, 2, 3), DSMonthYear.months(CalendarDay(2028, 2, 29), limits))
        assertEquals(listOf(4, 11, 12), DSMonthYear.months(CalendarDay(2026, 4, 30), limits))
        assertEquals((1..12).toList(), DSMonthYear.months(CalendarDay(2026, 4, 30)))
        // A step to a year where the month isn't allowed lands on the nearest one that is.
        val opened = CalendarDay(2027, 5, 31)
        assertEquals(CalendarDay(2026, 11, 30), DSMonthYear.picking(5, 2026, opened, limits))
        assertEquals(CalendarDay(2028, 3, 31), DSMonthYear.picking(5, 2028, opened, limits))
    }

    @Test
    fun `a month's row says its name in sentence case`() {
        assertEquals("Mai", DSMonthYear.monthTitle(5))
        assertEquals("Ianuarie", DSMonthYear.monthTitle(1))
    }
}
