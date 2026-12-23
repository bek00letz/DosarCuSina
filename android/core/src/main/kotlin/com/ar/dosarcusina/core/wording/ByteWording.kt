package com.ar.dosarcusina.core.wording

import com.ar.dosarcusina.core.values.RomanianNumber
import java.math.BigDecimal
import java.math.MathContext

/**
 * A size in bytes, as the iPhone app's `ByteCountFormatStyle(style: .memory)` writes it in
 * Romanian: counted in 1 024s, in the largest unit it reaches, with at most one decimal and none
 * when it is whole („1 MB”, „128 MB”, „1,5 GB”). What the app says of a limit („cel mult 128 MB”).
 */
object ByteWording {
    private const val STEP = 1024L
    private val UNITS = listOf("KB", "MB", "GB", "TB")

    /** [bytes] written: below a kilobyte still in kilobytes („0,5 KB”), never in bytes. */
    fun memory(bytes: Long): String {
        require(bytes >= 0) { "a size is never below nothing" }
        var unit = 0
        var size = STEP
        while (unit < UNITS.lastIndex && bytes >= size * STEP) {
            unit += 1
            size *= STEP
        }
        val value = BigDecimal(bytes).divide(BigDecimal(size), MathContext.DECIMAL64)
        return "${RomanianNumber.format(value, mostFractionDigits = 1)} ${UNITS[unit]}"
    }
}
