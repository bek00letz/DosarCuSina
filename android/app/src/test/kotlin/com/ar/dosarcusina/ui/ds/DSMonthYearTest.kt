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
    fun `a month's row says its name in sentence case`() {
        assertEquals("Mai", DSMonthYear.monthTitle(5))
        assertEquals("Ianuarie", DSMonthYear.monthTitle(1))
    }
}
