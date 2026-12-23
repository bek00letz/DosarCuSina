package com.ar.dosarcusina.core.wording

import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.core.values.MoneyTotals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/** Sums of money are written as each amount is, in lei for the leu, never „RON”, the leu first. */
class MoneyTotalsWordingTest {
    private fun lei(amount: String) = Money(BigDecimal(amount))

    @Test
    fun `a sum in lei is written as one amount is`() {
        val sum = MoneyTotals.of(listOf(lei("200"), lei("150")))
        assertEquals(lei("350").formattedCompact(), sum.formatted())
        assertEquals("350\u00A0de\u00A0lei", sum.formatted())
    }

    @Test
    fun `sums in several currencies are joined, the leu first`() {
        val sum = MoneyTotals.of(listOf(Money(BigDecimal("15"), "EUR"), lei("1.50")))
        assertEquals("1,50\u00A0lei · 15\u00A0EUR", sum.formatted())
        assertFalse(sum.formatted().contains("RON"))
    }
}
