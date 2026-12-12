package com.ar.dosarcusina.app.capture

import com.ar.dosarcusina.core.capture.RecognizedLine
import com.ar.dosarcusina.core.capture.TextBox
import com.ar.dosarcusina.core.capture.TextLayout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.cos
import kotlin.math.sin

/**
 * Which lines the machine-readable zone takes from the page: only those its own lines cover,
 * along their slant. A card photographed at an angle keeps its address, issuer and validity.
 */
class MachineReadableBandTest {
    private val pageWidth = 1600.0
    private val pageHeight = 1200.0

    /** A line on a card 1000 × 630 centred on the page and turned [degrees], from [x0] to [x1] at [y]. */
    private fun line(
        text: String,
        x0: Double,
        x1: Double,
        y: Double,
        degrees: Double,
        thickness: Double = 30.0,
    ): ReadFragment {
        val angle = Math.toRadians(degrees)
        fun place(x: Double, yy: Double): Point2D {
            val lx = x - 500.0
            val ly = yy - 315.0
            return Point2D(
                (pageWidth / 2 + lx * cos(angle) - ly * sin(angle)) / pageWidth,
                (pageHeight / 2 + lx * sin(angle) + ly * cos(angle)) / pageHeight,
            )
        }
        val quad = DocumentQuad(
            place(x0, y - thickness / 2), place(x1, y - thickness / 2),
            place(x1, y + thickness / 2), place(x0, y + thickness / 2),
        )
        val xs = quad.corners.map { it.x }
        val ys = quad.corners.map { it.y }
        val box = TextBox(xs.min(), ys.min(), xs.max() - xs.min(), ys.max() - ys.min())
        return ReadFragment(RecognizedLine(text, box), quad)
    }

    private val mrzTop = "IDROUPOPESCU<<ION<<<<<<<<<<<<<<<<<<<"
    private val mrzBottom = "XT123456<9ROU8001014M300101919900069"

    private fun card(degrees: Double): List<ReadFragment> = listOf(
        line("Domiciliu/Adresse/Address", 330.0, 640.0, 380.0, degrees, 18.0),
        line("Mun.București Sec.1 Str.Exemplu nr.1", 330.0, 900.0, 410.0, degrees),
        line("Emisă de/Délivrée par/Issued by", 330.0, 620.0, 445.0, degrees, 18.0),
        line("SPCLEP Sector 1", 330.0, 560.0, 480.0, degrees),
        line("15.03.20-01.01.2030", 700.0, 950.0, 480.0, degrees),
        line(mrzTop, 40.0, 960.0, 555.0, degrees, 40.0),
        line(mrzBottom, 40.0, 960.0, 600.0, degrees, 40.0),
    )

    private fun read(fragments: List<ReadFragment>): List<String> {
        val arranged = TextLayout.arrange(fragments.map { it.line })
        val zone = MachineReadableBand.Zone.of(fragments, arranged, pageWidth / pageHeight)
        return MachineReadableBand.arrangeWithMrz(arranged, zone).map { it.text }
    }

    @Test
    fun `a card turned in the photo keeps the lines above its zone`() {
        val fragments = card(degrees = -14.0)
        val arranged = TextLayout.arrange(fragments.map { it.line })
        // The cause: the band across the page, padded by a line, holds the address and the issuer.
        val band = requireNotNull(MachineReadableBand.find(arranged))
        assertTrue(fragments.take(5).any { requireNotNull(it.line.box) in band })

        val lines = read(fragments)
        for (body in fragments.take(5).map { it.line.text }) {
            assertTrue(lines.any { body in it }, "Expected \"$body\" kept in $lines")
        }
        assertEquals(listOf(mrzTop, mrzBottom), lines.takeLast(2))
    }

    @Test
    fun `a level card keeps its lines and the zone stays last without positions`() {
        val fragments = card(degrees = 0.0)
        val arranged = TextLayout.arrange(fragments.map { it.line })
        val lines = MachineReadableBand.arrangeWithMrz(
            arranged,
            MachineReadableBand.Zone.of(fragments, arranged, pageWidth / pageHeight),
        )
        assertEquals(7, lines.size)
        assertEquals(listOf(mrzTop, mrzBottom), lines.takeLast(2).map { it.text })
        assertTrue(lines.takeLast(2).all { it.box == null })
    }

    @Test
    fun `a line of the zone read without its fillers is still the zone's`() {
        val turned = -9.0
        val fragments = card(turned) + line("XT123456 9ROU8001014M3001019", 40.0, 960.0, 645.0, turned, 40.0)
        val lines = read(fragments)
        assertFalse(lines.any { it.startsWith("XT123456 9ROU") }, "Expected the zone's line dropped in $lines")
        assertTrue("SPCLEP Sector 1" in lines)
    }

    @Test
    fun `a zone line read in pieces counts as one of the zone's lines`() {
        val tilted = 1.5
        val pieces = card(tilted).dropLast(1) + listOf(
            line("XT123456<9ROU800", 40.0, 470.0, 600.0, tilted, 40.0),
            line("4", 520.0, 540.0, 600.0, tilted, 20.0),
            line("9900069", 780.0, 960.0, 600.0, tilted, 30.0),
        )
        val piece = pieces[pieces.size - 3].line
        assertTrue(MachineReadableBand.looksLikePieceOfZone(piece))
        assertFalse(MachineReadableBand.looksLikeZone(piece))

        // Taken for a zone of one line, the band is padded to reach a line it may have missed,
        // and takes the issuer and the validity printed just above it.
        val lines = read(pieces)
        for (body in listOf("SPCLEP Sector 1", "15.03.20-01.01.2030")) {
            assertTrue(lines.any { body in it }, "Expected \"$body\" kept in $lines")
        }
        assertFalse(lines.any { "XT123456<" in it && it != mrzTop }, "Expected the zone's pieces dropped in $lines")
    }

    @Test
    fun `a line of the page's own text is no piece of the zone`() {
        for (text in listOf("SPCLEP Sector 1", "15.03.20-01.01.2030", "Mun.București Sec.1 Str.Exemplu nr.1")) {
            val box = TextBox(0.2, 0.8, 0.4, 0.04)
            assertFalse(MachineReadableBand.looksLikePieceOfZone(RecognizedLine(text, box)), text)
        }
        val upper = RecognizedLine("XT123456<9ROU800", TextBox(0.2, 0.2, 0.4, 0.04))
        assertFalse(MachineReadableBand.looksLikePieceOfZone(upper), "Only in the page's lower half")
    }

    @Test
    fun `no zone on a page without one`() {
        val fragments = card(-10.0).take(5)
        val arranged = TextLayout.arrange(fragments.map { it.line })
        assertEquals(null, MachineReadableBand.Zone.of(fragments, arranged, pageWidth / pageHeight))
        val lines = read(fragments)
        assertTrue(fragments.all { fragment -> lines.any { fragment.line.text in it } }, "Expected all in $lines")
    }
}
