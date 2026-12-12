package com.ar.dosarcusina.core.widgets

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The medium widget's rows grow with the text size and only as many as fit are shown. */
class WidgetLayoutTest {
    @Test
    fun `a row is never shorter than its Gata and grows with the text size`() {
        assertEquals(WidgetLayout.DONE_SIDE_DP.toFloat(), WidgetLayout.mediumRowHeightDp(1f))
        assertTrue(WidgetLayout.mediumRowHeightDp(2f) > WidgetLayout.DONE_SIDE_DP)
    }

    @Test
    fun `two rows at the standard text size, one when larger text leaves room for one`() {
        assertEquals(2, WidgetLayout.mediumRows(heightDp = 180, fontScale = 1f))
        assertEquals(1, WidgetLayout.mediumRows(heightDp = 180, fontScale = 2f))
        assertEquals(1, WidgetLayout.mediumRows(heightDp = 110, fontScale = 1f))
    }

    @Test
    fun `always one row, and all of them when the height isn't known`() {
        assertEquals(1, WidgetLayout.mediumRows(heightDp = 40, fontScale = 2f))
        assertEquals(WidgetLayout.MEDIUM_ROWS, WidgetLayout.mediumRows(heightDp = 0, fontScale = 1.3f))
    }
}
