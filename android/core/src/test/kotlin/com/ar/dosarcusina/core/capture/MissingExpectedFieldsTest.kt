package com.ar.dosarcusina.core.capture

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * What a second look at a photo is for: the fields a personal document's templates list that its
 * reading lacks. Other kinds' expected fields are what a model is asked, not what each paper prints,
 * so they never ask for a second look.
 */
class MissingExpectedFieldsTest {
    private fun field(key: String) = CaptureField(key, CaptureValue.Text("x"), 0.9, tier = CaptureTier.DETERMINISTIC)

    @Test
    fun `a licence read without its surname lacks only that`() {
        val kind = CaptureDocumentKind.DRIVING_LICENCE
        val read = kind.profile.expectedKeys.filterNot { it == CaptureFieldKeys.SURNAME }.map(::field)
        assertEquals(listOf(CaptureFieldKeys.SURNAME), CaptureFieldRules.missingExpectedFields(kind, read))
        assertTrue(CaptureFieldRules.missingExpectedFields(kind, read + field(CaptureFieldKeys.SURNAME)).isEmpty())
    }

    @Test
    fun `a paper that isn't a personal document never asks for a second look`() {
        assertTrue(CaptureFieldRules.missingExpectedFields(CaptureDocumentKind.UTILITY_INVOICE, emptyList()).isEmpty())
    }
}
