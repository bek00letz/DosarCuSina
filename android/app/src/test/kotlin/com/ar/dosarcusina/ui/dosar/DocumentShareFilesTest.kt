package com.ar.dosarcusina.ui.dosar

import com.ar.dosarcusina.archive.v3.DocumentFraming
import com.ar.dosarcusina.archive.v3.PageFraming
import com.ar.dosarcusina.store.schema.Attachment
import com.ar.dosarcusina.store.schema.AttachmentPage
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDMetadata
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Calendar
import javax.imageio.ImageIO

/**
 * What a „Trimite” sends (iOS `DocumentShareFiles`): every picture drawn afresh, a PDF without its own
 * details, each file with the type its bytes are; and nothing at all when a file would carry details.
 */
class DocumentShareFilesTest {
    @TempDir
    lateinit var folder: File

    private val camera = "Placeholder Camera 1"
    private val author = "Nume Prenume"

    @Test
    fun `a document kept as one photo is drawn afresh as PNG, never copied as it was kept`() {
        val photo = Attachment(fileName = "poza.jpg", contentType = "public.jpeg", fileData = "photo")
        val framing = DocumentFraming(pages = listOf(PageFraming(quarterTurns = 1)))
        val planned = DocumentShareFiles.plan(photo, emptyList(), framing, "Buletin", "ab12")

        val picture = planned.single().source as DocumentShareFiles.Source.Picture
        assertEquals("photo", picture.digest)
        assertEquals(1, picture.framing?.quarterTurns, "the photo goes as it is shown")
        assertEquals("Buletin-ab12.png", planned.single().fileName)
    }

    @Test
    fun `pages are numbered pictures with their own framing, and a PDF goes as a PDF`() {
        val scan = Attachment(fileName = "scan.jpg", fileData = "original")
        val pages = listOf(AttachmentPage(index = 0, imageData = "p1"), AttachmentPage(index = 1, imageData = "p2"))
        val framing = DocumentFraming(pages = listOf(PageFraming(), PageFraming(quarterTurns = 2)))
        val planned = DocumentShareFiles.plan(scan, pages, framing, "Act", "t")
        assertEquals(listOf("Act-1-t.png", "Act-2-t.png"), planned.map { it.fileName })
        assertEquals(2, (planned[1].source as DocumentShareFiles.Source.Picture).framing?.quarterTurns)

        val pdf = Attachment(fileName = "factura.pdf", contentType = "com.adobe.pdf", fileData = "pdf")
        val one = DocumentShareFiles.plan(pdf, pages, null, "Factură", "t").single()
        assertEquals(DocumentShareFiles.Source.Pdf("pdf"), one.source)
        assertEquals("Factură-t.pdf", one.fileName)
    }

    @Test
    fun `a JPEG carrying EXIF leaves as a PNG without it, sent as the type its bytes are`() {
        val stored = mapOf("photo" to jpegWithExif())
        assertTrue(SharedFileType.JPEG.carriesDetails(stored.getValue("photo")), "the fixture carries EXIF")
        val photo = Attachment(fileName = "poza.jpg", fileData = "photo")
        val planned = DocumentShareFiles.plan(photo, emptyList(), null, "Act", "t")

        val written = requireNotNull(DocumentShareFiles.write(planned, folder, ::drawOnTheJvm, stored::getValue))
        val bytes = written.files.single().readBytes()
        assertEquals(SharedFileType.PNG, SharedFileType.of(bytes))
        assertEquals("image/png", written.mime)
        assertFalse(SharedFileType.PNG.carriesDetails(bytes))
        assertFalse(String(bytes, Charsets.ISO_8859_1).contains(camera))
    }

    @Test
    fun `a picture that would leave with its details, or as another type, stops the share and leaves nothing`() {
        val stored = mapOf("p1" to pngOf(), "p2" to jpegWithExif())
        val scan = Attachment(fileName = "scan.jpg")
        val pages = listOf(AttachmentPage(index = 0, imageData = "p1"), AttachmentPage(index = 1, imageData = "p2"))
        val planned = DocumentShareFiles.plan(scan, pages, null, "Act", "t")

        // The way it went before: the stored bytes copied as they were.
        val copied = DocumentShareFiles.write(planned, folder, { stored.getValue(it.digest) }, stored::getValue)
        assertNull(copied)
        assertTrue(folder.listFiles().orEmpty().isEmpty(), "the first page written is taken back")

        val pngWithExif = pngOf().withChunkBeforeEnd("eXIf")
        assertTrue(SharedFileType.PNG.carriesDetails(pngWithExif))
        assertFalse(DocumentShareFiles.sendable(pngWithExif, SharedFileType.PNG))
    }

    @Test
    fun `a PDF leaves without its title, author, apps, dates or XMP metadata, its pages as they were`() {
        val original = pdfWithDetails()
        assertTrue(PdfDetails.found(original), "the fixture carries details")

        val cleaned = PdfDetails.removed(original)
        assertFalse(PdfDetails.found(cleaned))
        assertFalse(String(cleaned, Charsets.ISO_8859_1).contains(author))
        assertEquals(2, PDDocument.load(ByteArrayInputStream(cleaned)).use { it.numberOfPages })

        val pdf = Attachment(fileName = "factura.pdf", contentType = "com.adobe.pdf", fileData = "pdf")
        val planned = DocumentShareFiles.plan(pdf, emptyList(), null, "Factură", "t")
        val stored = mapOf("pdf" to original)
        val written = requireNotNull(DocumentShareFiles.write(planned, folder, { null }, stored::getValue))
        assertEquals("application/pdf", written.mime)
        assertFalse(PdfDetails.found(written.files.single().readBytes()))
    }

    @Test
    fun `a file's type comes from its first bytes, never its name`() {
        assertEquals(SharedFileType.PNG, SharedFileType.of(pngOf()))
        assertEquals(SharedFileType.JPEG, SharedFileType.of(jpegWithExif()))
        assertEquals(SharedFileType.PDF, SharedFileType.of(pdfWithDetails()))
        assertNull(SharedFileType.of("GIF89a".toByteArray()))
        assertNull(SharedFileType.of(ByteArray(0)))
    }

    /** The phone draws with Android's bitmaps; the JVM draws the same way with its own: decode, then PNG. */
    private fun drawOnTheJvm(picture: DocumentShareFiles.Source.Picture): ByteArray? =
        mapOf("photo" to jpegWithExif())[picture.digest]
            ?.let { ImageIO.read(ByteArrayInputStream(it)) }
            ?.let { image ->
                ByteArrayOutputStream().use { out ->
                    ImageIO.write(image, "png", out)
                    out.toByteArray()
                }
            }

    private fun picture(): BufferedImage = BufferedImage(8, 6, BufferedImage.TYPE_INT_RGB).apply {
        for (x in 0 until width) for (y in 0 until height) setRGB(x, y, (x * 30) shl 8 or y * 40)
    }

    private fun pngOf(): ByteArray = ByteArrayOutputStream().use { out ->
        ImageIO.write(picture(), "png", out)
        out.toByteArray()
    }

    /** A JPEG with an EXIF segment (APP1) right after its start, naming a placeholder camera. */
    private fun jpegWithExif(): ByteArray {
        val jpeg = ByteArrayOutputStream().use { out ->
            ImageIO.write(picture(), "jpg", out)
            out.toByteArray()
        }
        val payload = "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1) + camera.toByteArray(Charsets.US_ASCII)
        val length = payload.size + 2
        val segment = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (length shr 8).toByte(), length.toByte()) + payload
        return jpeg.copyOfRange(0, 2) + segment + jpeg.copyOfRange(2, jpeg.size)
    }

    /** [this] PNG with an empty chunk of [type] before its end (the CRC isn't read). */
    private fun ByteArray.withChunkBeforeEnd(type: String): ByteArray {
        val end = size - 12
        val chunk = byteArrayOf(0, 0, 0, 0) + type.toByteArray(Charsets.US_ASCII) + byteArrayOf(0, 0, 0, 0)
        return copyOfRange(0, end) + chunk + copyOfRange(end, size)
    }

    private fun pdfWithDetails(): ByteArray = PDDocument().use { document ->
        document.addPage(PDPage())
        document.addPage(PDPage())
        document.documentInformation.apply {
            title = "Factură"
            this.author = this@DocumentShareFilesTest.author
            creator = "Placeholder Scanner"
            producer = "Placeholder Producer"
            creationDate = Calendar.getInstance()
        }
        val xmp = "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"><dc>$author</dc></x:xmpmeta>"
        document.documentCatalog.metadata = PDMetadata(document).apply { importXMPMetadata(xmp.toByteArray()) }
        ByteArrayOutputStream().use { out ->
            document.save(out)
            out.toByteArray()
        }
    }
}
