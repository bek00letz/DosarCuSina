package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** What a saved paper teaches, by the iPhone's rules (`CaptureLearnsTests`). Placeholder firm, codes and names only. */
class CaptureLessonsTest {
    private val bill = """
        ENGIE Romania S.A.
        CUI: RO12345674
        FACTURĂ GAZE NATURALE
        Seria EXM nr. 0000001
        Data emiterii: 01.11.2026
        Ultima zi de plată: 15.12.2026
        Următoarea citire: 20.12.2026
        Cod client: 1000000000
        Total de plată: 123,45 lei
    """.trimIndent()
    private val issued = CaptureFieldKeys.ISSUE_DATE to CaptureValue.Day(CalendarDay(2026, 11, 1))
    private val due = CaptureFieldKeys.DUE_DATE to CaptureValue.Day(CalendarDay(2026, 12, 15))
    private val at = CalendarDay(2026, 11, 2).noon(DosarCalendar.zone())

    private fun lesson(field: String, label: String) =
        CaptureLesson(IssuerKey("cui:12345674"), CaptureDocumentKind.UTILITY_INVOICE, field, label)

    private fun learn(text: String, vararg saved: Pair<String, CaptureValue>, knowing: CaptureLesson? = null) =
        CaptureLessonLearner.lessons(
            CaptureReadingSource(
                text = text, pages = emptyList(), barcodes = emptyList(), referenceAt = at,
                modelFields = emptyList(), aiFields = null, isSinglePhoto = false,
                lessons = LessonBook(listOfNotNull(knowing)),
            ),
            CaptureLessonLearner.Saved(CaptureDocumentKind.UTILITY_INVOICE, mapOf(*saved)),
        )

    @Test
    fun ofTwoLessonsThatContradictTheNewerStands() {
        val first = lesson(CaptureFieldKeys.ISSUE_DATE, "Emisă pe")
        val second = lesson(CaptureFieldKeys.DUE_DATE, "Emisă pe")
        val total = lesson(CaptureFieldKeys.TOTAL, "Suma datorată")
        assertEquals(setOf(first), LessonBook.outranked(listOf(first, total, second)))
        assertEquals(setOf(second), LessonBook.outranked(listOf(second, total, first)))
        assertEquals(setOf(first, second), LessonBook.disputed(listOf(first, total, second)))
        val book = LessonBook(listOf(first, total, second))
        assertEquals(listOf(total, second), book.standing(first.issuer, first.kind))
    }

    @Test
    fun aNewerPaperTakesTheLabelFromAnEarlierLesson() {
        val earlier = lesson(CaptureFieldKeys.ISSUE_DATE, "Ultima zi de plată")
        val outcome = learn(bill, issued, due, knowing = earlier)
        assertEquals(listOf(lesson(CaptureFieldKeys.DUE_DATE, "Ultima zi de plată")), outcome?.learned)
        assertEquals(listOf(earlier), outcome?.forgotten)
    }

    @Test
    fun aLabelOnePaperPrintsOverTwoValuesTeachesNeither() {
        val one = bill.replace("Ultima zi de plată:", "Reper:")
        assertEquals(listOf("Reper"), learn(one, issued, due)?.learned?.map { it.label })
        assertNull(learn(one.replace("Data emiterii:", "Reper:"), issued, due))
    }

    @Test
    fun aLessonGoesOnlyWhenItReadTheWrongValueItself() {
        val elsewhere = learn(bill, due, knowing = lesson(CaptureFieldKeys.DUE_DATE, "Termen achitare"))
        assertEquals(emptyList<CaptureLesson>(), elsewhere?.forgotten, "Its label isn't on this page")
        val wrong = lesson(CaptureFieldKeys.DUE_DATE, "Următoarea citire")
        assertEquals(listOf(wrong), learn(bill, due, knowing = wrong)?.forgotten)
    }

    @Test
    fun aNameOrAnEmailAddressIsNoLabel() {
        assertFalse(CaptureLessonLearner.isLabelShaped("nume@exemplu.ro"))
        val labelled = bill.replace("Ultima zi de plată:", "Termen Exempluescu:")
        assertNotNull(learn(labelled, due))
        val withBuyer = labelled.replace("NATURALE", "NATURALE\nclient: ion exempluescu\nnume@adresaexemplu.ro")
        assertNull(learn(withBuyer, due))
        val names = CaptureLessonLearner.buyerBlockNames(CaptureText(withBuyer), CaptureDocumentKind.UTILITY_INVOICE)
        assertTrue(names.containsAll(listOf("ion", "exempluescu", "adresaexemplu")))
        val beside = CaptureText("Cod client: 1000000000 termen achitare: 15.12.2026")
        val none = CaptureLessonLearner.buyerBlockNames(beside, CaptureDocumentKind.UTILITY_INVOICE)
        assertTrue("termen" !in none && "achitare" !in none, "A label after the buyer's code is the issuer's")
    }

    @Test
    fun aValueUnderALearnedLabelPassesItsFieldsOwnCheck() {
        assertEquals("0700 000 000", CaptureFieldRules.checked(CaptureFieldKeys.PHONE_NUMBER, "0700000000"))
        assertNull(CaptureFieldRules.checked(CaptureFieldKeys.PHONE_NUMBER, "vezi contractul"))
        val address = "Strada Exemplu nr. 1, Exempluville"
        assertEquals(address, CaptureFieldRules.checked(CaptureFieldKeys.SUPPLY_ADDRESS, address))
        assertNull(CaptureFieldRules.checked(CaptureFieldKeys.SUPPLY_ADDRESS, "conform contractului"))
        assertNull(CaptureFieldRules.checked(CaptureFieldKeys.DIRECT_DEBIT, "prin card online"))
        val book = LessonBook(listOf(lesson(CaptureFieldKeys.SUPPLY_ADDRESS, "Unde livrăm")))
        val read = CaptureAnalyzer.standard().learning(book).analyze(
            "$bill\nUnde livrăm: conform contractului", referenceAt = at, asKind = CaptureDocumentKind.UTILITY_INVOICE,
        )
        assertNull(read.learnedValues[CaptureFieldKeys.SUPPLY_ADDRESS])
    }

    @Test
    fun aReceiptsIssuerIsItsCompanyNotAProviderAmongItsProducts() {
        fun receipt(shop: String) = CaptureText("$shop\nBON FISCAL\nFANTA ORANGE 7,50\nTOTAL 7,50 lei")
        val shop = "Magazin Exemplu S.R.L."
        val kind = CaptureDocumentKind.FISCAL_RECEIPT
        assertEquals(IssuerKey.byName(shop), IssuerKey.read(receipt(shop), kind))
        val provider = IssuerKey.byName("Orange Romania")
        assertEquals(provider, IssuerKey.read(receipt("Orange Romania S.A."), kind))
        val phoneBill = CaptureText("Factura ta Orange\nTotal de plată: 40,00 lei")
        assertEquals(provider, IssuerKey.read(phoneBill, CaptureDocumentKind.UTILITY_INVOICE))
    }
}
