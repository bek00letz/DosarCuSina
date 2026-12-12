package com.ar.dosarcusina.core.widgets

/**
 * Widget family row-budget rules matching iOS `WidgetLayout` (`ios/Shared/WidgetLayout.swift`):
 * small shows 1 row with its „Gata” target underneath; medium shows up to 2 rows, each tall enough for a
 * 48dp / 44pt „Gata” capsule and growing with the phone's text size ([mediumRows]).
 */
object WidgetLayout {
    enum class Family {
        SMALL,
        MEDIUM,
    }

    private const val MEDIUM_WIDTH_THRESHOLD_DP = 220

    const val SMALL_ROWS: Int = 1
    const val MEDIUM_ROWS: Int = 2
    const val ROW_LIMIT: Int = MEDIUM_ROWS

    fun rows(family: Family): Int = when (family) {
        Family.SMALL -> SMALL_ROWS
        Family.MEDIUM -> MEDIUM_ROWS
    }

    fun familyForWidthDp(minWidthDp: Int): Family =
        if (minWidthDp < MEDIUM_WIDTH_THRESHOLD_DP) Family.SMALL else Family.MEDIUM

    /** The height of every „Gata”, and the least a medium row takes: a full tap target. */
    const val DONE_SIDE_DP: Int = 48

    /** The medium widget's padding all round, its rows' gap, and its text sizes (`widget_upcoming_medium.xml`). */
    const val MEDIUM_PADDING_DP: Int = 14
    const val ROW_SPACING_DP: Int = 6
    const val HEADING_SP: Float = 12f
    const val TITLE_SP: Float = 14f
    const val WHEN_SP: Float = 12f

    /** A line's height for its text size: the system font's, with its padding, a little over. */
    private const val LINE_HEIGHT_EM: Float = 1.2f

    /**
     * A medium row's height at the phone's text size ([fontScale]): its title and its when, never less
     * than its „Gata”. A larger text size makes the row taller, never clips it.
     */
    fun mediumRowHeightDp(fontScale: Float): Float =
        maxOf(DONE_SIDE_DP.toFloat(), (TITLE_SP + WHEN_SP) * LINE_HEIGHT_EM * fontScale)

    /**
     * How many rows the medium widget shows in a widget [heightDp] tall at [fontScale]: as many of
     * [MEDIUM_ROWS] as fit whole under its heading, and always one. An unknown height (0) shows them all.
     */
    fun mediumRows(heightDp: Int, fontScale: Float): Int {
        if (heightDp <= 0) return MEDIUM_ROWS
        val heading = HEADING_SP * LINE_HEIGHT_EM * fontScale
        val room = heightDp - 2 * MEDIUM_PADDING_DP - heading
        val fits = (room / (ROW_SPACING_DP + mediumRowHeightDp(fontScale))).toInt()
        return fits.coerceIn(1, MEDIUM_ROWS)
    }
}
