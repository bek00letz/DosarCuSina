package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.values.CalendarDay
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * A caption printed in several languages reads as a caption whatever became of its slashes, so it is never
 * read as the value of the caption beside it. The lines are placeholder ones, laid out as a photographed
 * identity card's lower rows.
 */
class CaptionTranslationsTest {
    private val today = CalendarDay(2026, 12, 14)
    /** The card that prints its captions in three languages (the electronic card prints them in two). */
    private val card = requireNotNull(
        IdentityTemplates.all.firstOrNull { template ->
            template.kind == CaptureDocumentKind.IDENTITY_CARD &&
                template.fields.any { LabelWording.Words("valabilitate") in it.labels }
        },
    )

    private fun line(text: String, x: Double, y: Double, width: Double) =
        RecognizedLine(text, TextBox(x, y, width, 0.04))

    private fun lowerRows(validityCaption: String) = listOf(
        line("Emisă de/Délivrée par/Issued by", 0.33, 0.78, 0.24),
        line(validityCaption, 0.62, 0.78, 0.26),
        line("SPCLEP Sector 1", 0.33, 0.83, 0.18),
        line("15.03.20-15.03.30", 0.62, 0.83, 0.20),
    )

    @Test
    fun `a caption whose slashes went unread is still a caption`() {
        val captions = listOf(
            "Valabilitate/Validité/Validity",
            "ValabilitateValiditeValidity",
            "Valabilitate Validité Validity",
        )
        for (caption in captions) {
            val fields = IdentityDocumentReader.read(CaptureText(listOf(lowerRows(caption))), card, today)
                .associateBy { it.key }
            assertEquals(CaptureValue.Text("SPCLEP Sector 1"), fields[CaptureFieldKeys.ISSUER]?.value, caption)
        }
    }

    @Test
    fun `every slash of a wording may be printed, spaced or left out`() {
        val pattern = LabelWording.Words("cnp / pin").pattern
        for (printed in listOf("cnp / pin", "cnp/pin", "cnppin", "cnp pin")) {
            assertTrue(Regex(pattern).containsMatchIn(printed), printed)
        }
        assertTrue(!Regex(pattern).containsMatchIn("cnp/pinul"))
    }

    @Test
    fun `a caption read with a few letters wrong is still a caption, and no value comes near one`() {
        val misread = listOf(
            line("Emisd de/Dalveo perilssued by", 0.33, 0.78, 0.24),
            line("VolabilitatefValidile/Validity", 0.62, 0.78, 0.26),
            line("SPCLEP Sector 1", 0.33, 0.83, 0.18),
            line("15.03.20-15.03.30", 0.62, 0.83, 0.20),
        )
        val fields = IdentityDocumentReader.read(CaptureText(listOf(misread)), card, today).associateBy { it.key }
        assertEquals(CaptureValue.Text("SPCLEP Sector 1"), fields[CaptureFieldKeys.ISSUER]?.value)

        val values = listOf("Mun.București Sec.1 Str.Exemplu nr.1", "SPCLEP Sector 1", "POPESCU ION")
        val layout = LabelledLayout(
            CaptureText(listOf(values.mapIndexed { i, v -> line(v, 0.1, 0.1 + i * 0.1, 0.5) })),
            card.fields.map { (it.key as Any?) to it.labels } + listOf(null to card.otherLabels),
        )
        assertTrue(values.indices.none(layout::isLabelLine))
    }
}
