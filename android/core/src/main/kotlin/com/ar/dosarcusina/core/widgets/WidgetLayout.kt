package com.ar.dosarcusina.core.widgets

/**
 * Widget family row-budget rules matching iOS `WidgetLayout` (`ios/Shared/WidgetLayout.swift`):
 * small shows 1 row with its „Gata” target underneath; medium shows 2 rows, each tall enough for a
 * 48dp / 44pt „Gata” capsule.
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
}
