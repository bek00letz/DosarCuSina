package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.values.CalendarDay
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.time.Instant

class CaptureCatalogTest {
    @Test
    fun buildCarriesCommittedCaptureCatalog() {
        val shared = System.getProperty("dosar.shared") ?: error("dosar.shared not set")
        val dir = File(shared, "catalog/capture")
        for (name in listOf("lexicon.json", "kinds.json", "templates.json", "providers.json")) {
            val file = File(dir, name)
            assertTrue(file.isFile, "Missing committed $name")
            val resource = CaptureCatalog::class.java
                .getResourceAsStream("/com/ar/dosarcusina/core/capture/$name")
                ?.use { it.readBytes().decodeToString() }
            assertEquals(file.readText(), resource, "$name matches shared/catalog/capture/")
        }
    }

    @Test
    fun everyDocumentKindHasProfileAndLexiconLoads() {
        val catalog = CaptureCatalog.builtIn
        val lexicon = CaptureLexicon.builtIn
        assertFalse(lexicon.labourWords.isEmpty())
        assertFalse(lexicon.companyForms.isEmpty())
        assertEquals(CaptureDocumentKind.entries.size, catalog.profiles.size)
        for (kind in CaptureDocumentKind.entries) {
            assertEquals(kind, catalog.profile(kind).kind)
            assertTrue(kind.profile.modelDescription.isNotEmpty())
        }
    }

    @Test
    fun interpreterDerivedAndReinterpretBehaveDeterministically() {
        val receipt = """
            EXEMPLU ELECTRO S.R.L.
            BON FISCAL
            Data: 15.05.2026
            Aspirator Exemplu
            Garanție: 24 luni
            TOTAL 899,99 LEI
        """.trimIndent()
        val ref = CalendarDay(2026, 11, 2).noon()
        val source = CaptureReadingSource(
            text = receipt,
            pages = emptyList(),
            barcodes = emptyList(),
            referenceAt = ref,
            modelFields = emptyList(),
            aiFields = null,
            isSinglePhoto = false,
        )
        val first = CaptureInterpreter.interpret(source)
        assertEquals(CaptureDocumentKind.FISCAL_RECEIPT, first.kind)
        assertEquals(CalendarDay(2028, 5, 15), first.field(CaptureFieldKeys.WARRANTY_UNTIL)?.value?.day)

        val reinterpreted = CaptureInterpreter.reinterpret(first, CaptureDocumentKind.WARRANTY_CERTIFICATE)
        assertEquals(CaptureDocumentKind.WARRANTY_CERTIFICATE, reinterpreted.kind)
        assertNotNull(reinterpreted.field(CaptureFieldKeys.WARRANTY_UNTIL))

        val second = CaptureInterpreter.withSecondOpinion(
            first,
            CaptureDocumentKind.FISCAL_RECEIPT,
            listOf(
                CaptureField(
                    key = CaptureFieldKeys.SERIAL_NUMBER,
                    value = CaptureValue.Text("SN123456"),
                    confidence = 0.8,
                    tier = CaptureTier.CLOUD_MODEL,
                ),
            ),
        )
        assertEquals("SN123456", second.field(CaptureFieldKeys.SERIAL_NUMBER)?.value?.text)
        assertTrue(second.readWithCloudModel)
    }

    @Test
    fun secondOpinionIsBlockedForPhoneOnlyDocuments() {
        assertTrue(PhoneOnlyReading.isPhoneOnly(CaptureDocumentKind.BANK_CARD))
        assertTrue(PhoneOnlyReading.hasDecisiveWords("VISA DEBIT VALID THRU 08/28"))
        assertFalse(PhoneOnlyReading.isPhoneOnly(CaptureDocumentKind.UTILITY_INVOICE))
    }

    private fun CalendarDay.noon(): Instant = Instant.parse("${isoString}T10:00:00Z")
}
