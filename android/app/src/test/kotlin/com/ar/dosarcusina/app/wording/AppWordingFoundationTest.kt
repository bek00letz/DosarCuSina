package com.ar.dosarcusina.app.wording

import com.ar.dosarcusina.archive.v3.ChoiceOption
import com.ar.dosarcusina.archive.v3.FieldDefinition
import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.core.text.SealedText
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.MeasurementUnit
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.store.obligations.ObligationActionError
import com.ar.dosarcusina.store.providers.ProviderTrade
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/** Verifies [AppFieldFormatter], [AppSearchWording], and [SaveFailureWording] on the JVM. */
class AppWordingFoundationTest {
    @Test
    fun `field formatter formats values, sealed secrets, and Romanian lists`() {
        assertEquals("B-123-ABC", AppFieldFormatter.display(FieldValue.Text("B123ABC"), "plate"))
        assertEquals(SealedText.MASK, AppFieldFormatter.display(FieldValue.Text("0000"), "secret"))
        assertEquals(SealedText.MASK, AppFieldFormatter.display(FieldValue.Text("${SealedText.PREFIX}abc"), "text"))
        assertEquals(
            "200,00\u00A0lei",
            AppFieldFormatter.display(FieldValue.Amount(Money(BigDecimal("200"), "RON")), "money"),
        )
        assertEquals(
            "84.200\u00A0km",
            AppFieldFormatter.display(FieldValue.Number(84200.0), "metric", MeasurementUnit.KILOMETRES),
        )
        assertEquals("14\u00A0mar. 2026", AppFieldFormatter.display(FieldValue.Day(CalendarDay(2026, 3, 14)), "date"))
        val choicesField = FieldDefinition(
            key = "fuel",
            label = "Combustibil",
            type = FieldDefinition.MULTI_CHOICE,
            options = listOf(ChoiceOption("petrol", "Benzină"), ChoiceOption("hybrid", "Hibrid")),
        )
        assertEquals(
            "Benzină și Hibrid",
            AppFieldFormatter.display(FieldValue.Choices(listOf("petrol", "hybrid")), choicesField),
        )
    }

    @Test
    fun `field formatter validates IBAN, VIN, email and year`() {
        assertEquals(FieldValidation.Valid, AppFieldFormatter.validate("RO49 AAAA 1B31 0075 9384 0000", "iban"))
        assertInstanceOf(FieldValidation.Invalid::class.java, AppFieldFormatter.validate("RO00 AAAA", "iban"))
        assertEquals(FieldValidation.Valid, AppFieldFormatter.validate("nume@exemplu.ro", "email"))
        assertInstanceOf(FieldValidation.Invalid::class.java, AppFieldFormatter.validate("invalid", "email"))
        assertInstanceOf(FieldValidation.Warning::class.java, AppFieldFormatter.validate("123", "vin"))
        assertEquals(FieldValidation.Valid, AppFieldFormatter.validate("2018", "year"))
    }

    @Test
    fun `every ProviderTrade resolves to a Romanian catalog title`() {
        for (trade in ProviderTrade.entries) {
            val title = AppSearchWording.trade(trade.raw)
            assertTrue(title.isNotBlank() && title != trade.raw, "Missing title for $trade")
        }
    }

    @Test
    fun `save failure wording translates domain errors cleanly`() {
        val msg = SaveFailureWording.message(ObligationActionError.CycleClosed(), formKept = true)
        assertTrue(msg.contains("Termenul a fost bifat"))
    }
}
