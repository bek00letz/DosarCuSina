package com.ar.dosarcusina.ui.dosar

import com.ar.dosarcusina.archive.v3.CustomFact
import com.ar.dosarcusina.archive.v3.FieldDefinition
import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.DocumentFields
import com.ar.dosarcusina.catalog.SectionPocket
import com.ar.dosarcusina.catalog.VisitKind
import com.ar.dosarcusina.core.text.PaymentCardNetwork
import com.ar.dosarcusina.core.text.SealedText
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.core.values.MoneyTotals
import com.ar.dosarcusina.ui.ds.Clipboard
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

class DosarPocketsAndFactsTest {
    @Test
    fun pagePocketOrderedPlacesCustomCategoryPocketsAfterPlants() {
        val custom = listOf(PagePocket.Category("tires", "Anvelope"))
        val ordered = PagePocket.ordered(
            listed = listOf(SectionPocket.DOCUMENTS, SectionPocket.UPCOMING, SectionPocket.PLANTS),
            categories = custom,
        )
        assertEquals(
            listOf(
                PagePocket.Listed(SectionPocket.UPCOMING),
                PagePocket.Listed(SectionPocket.PLANTS),
                PagePocket.Category("tires", "Anvelope"),
                PagePocket.Listed(SectionPocket.DOCUMENTS),
            ),
            ordered,
        )
    }

    @Test
    fun sectionPageLayoutFoldsEmptyPocketsAndKeepsRevealed() {
        val pockets = listOf(
            PagePocket.Listed(SectionPocket.UPCOMING),
            PagePocket.Listed(SectionPocket.DOCUMENTS),
            PagePocket.Listed(SectionPocket.MONEY),
        )
        val layout = SectionPageLayout.make(
            pockets = pockets,
            revealed = setOf(PagePocket.Listed(SectionPocket.UPCOMING)),
            fill = { pocket ->
                when (pocket) {
                    PagePocket.Listed(SectionPocket.UPCOMING) -> PocketFill.EMPTY
                    PagePocket.Listed(SectionPocket.DOCUMENTS) -> PocketFill.EMPTY
                    else -> PocketFill.NOT_OFFERED
                }
            },
            addition = { pocket ->
                when (pocket) {
                    PagePocket.Listed(SectionPocket.DOCUMENTS) -> PocketAddition.Document
                    else -> null
                }
            },
        )
        assertEquals(listOf(PagePocket.Listed(SectionPocket.UPCOMING)), layout.shown)
        assertEquals(listOf(PocketAddition.Document), layout.additions)
    }

    @Test
    fun documentSummaryFormatsIdAndBankCard() {
        val today = CalendarDay(2026, 5, 10)
        val idValues = FieldValues(
            mapOf(
                "document.type" to FieldValue.Text("documentType.idCard"),
                DocumentFields.EXPIRY to FieldValue.Day(CalendarDay(2028, 8, 12)),
            ),
        )
        assertEquals("Expiră pe 12\u00A0aug. 2028", DocumentSummary.line(idValues, today = today))

        val cardValues = FieldValues(
            mapOf(
                "document.type" to FieldValue.Text("documentType.bankCard"),
                DocumentFields.CARD_NETWORK to FieldValue.Text(PaymentCardNetwork.VISA),
                DocumentFields.CARD_LAST_FOUR to FieldValue.Text("4111 1111 1111 1111"),
                DocumentFields.EXPIRY to FieldValue.Day(CalendarDay(2028, 8, 31)),
            ),
        )
        assertEquals("Visa •••• 1111, expiră 08/28", DocumentSummary.line(cardValues, today = today))
    }

    @Test
    fun documentPageFactsNamesTwoSidesAndChoosesClipboardKind() {
        assertEquals(listOf("Fața", "Spatele"), DocumentPageFacts.pageNames(2))
        assertNull(DocumentPageFacts.pageNames(1))
        assertEquals(
            Clipboard.Kind.PERSONAL,
            DocumentPageFacts.copyKind(isPersonalDocument = true, isLockedCategory = false),
        )
        assertEquals(
            Clipboard.Kind.PERSONAL,
            DocumentPageFacts.copyKind(isPersonalDocument = false, isLockedCategory = true),
        )
        assertEquals(
            Clipboard.Kind.ORDINARY,
            DocumentPageFacts.copyKind(isPersonalDocument = false, isLockedCategory = false),
        )
    }

    @Test
    fun assetFactsExtractsPurchaseSubtitleAndKeyFactsWithMask() {
        val fields = listOf(
            FieldDefinition("vehicle.make", "Marcă", "text", role = "subtitle"),
            FieldDefinition("vehicle.model", "Model", "text", role = "subtitle"),
            FieldDefinition("vehicle.plate", "Număr", "plate", role = "identifier"),
            FieldDefinition("purchase.price", "Preț", "money", role = "purchasePrice"),
            FieldDefinition("purchase.warrantyUntil", "Garanție", "date", role = "warrantyUntil"),
        )
        val values = FieldValues(
            mapOf(
                "vehicle.make" to FieldValue.Text("VW"),
                "vehicle.model" to FieldValue.Text("Golf 2018"),
                "vehicle.plate" to FieldValue.Text("B-123-ABC"),
                "purchase.price" to FieldValue.Amount(Money(BigDecimal("1200"), "EUR")),
                "purchase.warrantyUntil" to FieldValue.Day(CalendarDay(2027, 1, 1)),
            ),
        )
        assertEquals("VW Golf 2018", AssetFacts.subtitle(values, fields))
        val purchase = AssetFacts.purchase(values, fields)
        assertEquals(0, BigDecimal("1200").compareTo(purchase.price?.amount))
        assertTrue(purchase.isUnderWarranty(CalendarDay(2026, 6, 1)) == true)

        val custom = listOf(CustomFact(UUID.randomUUID(), "Cod alarmă", "enc:abc", isSensitive = true, isSecret = true))
        val rows = AssetFacts.factRows(values, custom, fields, leavingOut = emptySet())
        assertEquals(2, rows.size)
        assertEquals(SealedText.MASK, rows[1].text)
    }

    @Test
    fun moneySummaryComputesAllTimeAndRecentYear() {
        val now = Instant.parse("2026-05-10T10:00:00Z")
        val old = Instant.parse("2024-01-10T10:00:00Z")
        val recent = Instant.parse("2026-03-10T10:00:00Z")
        val summary = MoneySummary.make(
            listOf(
                old to MoneyTotals.of(listOf(Money(BigDecimal("200"), "RON"))),
                recent to MoneyTotals.of(listOf(Money(BigDecimal("150"), "RON"))),
            ),
            now,
        )
        assertEquals(2, summary.jobCount)
        assertEquals(BigDecimal("350"), summary.allTime.amount("RON"))
        assertEquals(BigDecimal("150"), summary.lastTwelveMonths.amount("RON"))
    }

    @Test
    fun ageWordingFormatsNewbornMonthsAndYears() {
        val today = CalendarDay(2026, 5, 10)
        assertEquals("sub o lună", SectionWording.ageText(CalendarDay(2026, 5, 1), today))
        assertEquals("3 luni", SectionWording.ageText(CalendarDay(2026, 2, 10), today))
        assertEquals("2 ani", SectionWording.ageText(CalendarDay(2024, 5, 10), today))
        assertNull(SectionWording.ageText(CalendarDay(2027, 1, 1), today))
    }

    @Test
    fun pocketWordingCoversDocumentKindsAndVisitEmptyLines() {
        assertEquals("Poliță", PocketWording.documentKindTitle(DocumentKind.POLICY))
        val serviceEmpty = PocketWording.emptyLine(SectionPocket.HISTORY, VisitKind.SERVICE, emptyList())
        assertTrue(serviceEmpty.contains("service"))
    }
}
