package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.capture.CaptureFieldKeys.BIRTH_DATE
import com.ar.dosarcusina.core.capture.CaptureFieldKeys.DOCUMENT_NUMBER
import com.ar.dosarcusina.core.capture.CaptureFieldKeys.EXPIRY_DATE
import com.ar.dosarcusina.core.capture.CaptureFieldKeys.GIVEN_NAMES
import com.ar.dosarcusina.core.capture.CaptureFieldKeys.ISSUER
import com.ar.dosarcusina.core.capture.CaptureFieldKeys.ISSUE_DATE
import com.ar.dosarcusina.core.capture.CaptureFieldKeys.LICENCE_CATEGORIES
import com.ar.dosarcusina.core.capture.CaptureFieldKeys.NATIONALITY
import com.ar.dosarcusina.core.capture.CaptureFieldKeys.SEX
import com.ar.dosarcusina.core.capture.CaptureFieldKeys.SURNAME
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * What a second look at a photo is for, as the iPhone's `SecondLookTests.missingExpectedFields`: the fields every
 * document of its kind prints that its reading lacks, a guessed value counted as missed. Other kinds print what their
 * issuer chooses, so they never ask for a second look.
 */
class MissingExpectedFieldsTest {
    private fun field(key: String, confidence: Double = 0.9) =
        CaptureField(key, CaptureValue.Text("x"), confidence, tier = CaptureTier.DETERMINISTIC)

    @Test
    fun `the fields every document of a kind prints come from its templates`() {
        assertEquals(
            listOf(
                SURNAME, GIVEN_NAMES, BIRTH_DATE, ISSUE_DATE, EXPIRY_DATE, ISSUER, DOCUMENT_NUMBER, LICENCE_CATEGORIES,
            ),
            CaptureFieldRules.alwaysPrintedKeys(CaptureDocumentKind.DRIVING_LICENCE),
        )
        assertEquals(
            listOf(SURNAME, GIVEN_NAMES, SEX, NATIONALITY, DOCUMENT_NUMBER, EXPIRY_DATE),
            CaptureFieldRules.alwaysPrintedKeys(CaptureDocumentKind.IDENTITY_CARD),
        )
    }

    @Test
    fun `a licence whose surname was only placed by order still lacks it`() {
        val kind = CaptureDocumentKind.DRIVING_LICENCE
        val read = CaptureFieldRules.alwaysPrintedKeys(kind).filterNot { it == SURNAME }.map { field(it) }
        assertEquals(listOf(SURNAME), CaptureFieldRules.missingExpectedFields(kind, read + field(SURNAME, 0.55)))
        assertTrue(CaptureFieldRules.missingExpectedFields(kind, read + field(SURNAME)).isEmpty())
    }

    @Test
    fun `a paper that isn't a personal document never asks for a second look`() {
        assertTrue(CaptureFieldRules.missingExpectedFields(CaptureDocumentKind.UTILITY_INVOICE, emptyList()).isEmpty())
        assertTrue(CaptureFieldRules.missingExpectedFields(CaptureDocumentKind.BANK_CARD, emptyList()).isEmpty())
    }
}
