package com.ar.dosarcusina.ui.dosar

import com.ar.dosarcusina.archive.v3.DocumentFraming
import com.ar.dosarcusina.archive.v3.PageFraming
import com.ar.dosarcusina.store.schema.Attachment
import com.ar.dosarcusina.store.schema.AttachmentPage
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * The files a „Trimite” sends, as the iOS app's `DocumentShareFiles`: the pages as they are shown,
 * under a neutral name, and nothing else of the phone's. The one way a document's files are written
 * to leave the phone ([DocumentSharer]):
 *
 * - every picture, a page or a document kept as one picture, is drawn afresh and written as PNG
 *   ([Source.Picture]): no location, camera, date or other detail of the photo goes with it;
 * - a PDF is written afresh without its own details ([PdfDetails.removed]): no title, author, subject,
 *   keywords, the apps that made it, its dates or its XMP metadata; its pages stay as they are;
 * - each file is sent with the type its own bytes are ([SharedFileType.of]), and one that isn't what was
 *   planned, or still carries details ([SharedFileType.carriesDetails]), stops the share: nothing goes.
 */
object DocumentShareFiles {
    /** What one shared file is made from. */
    sealed interface Source {
        /** The type the file is written as. */
        val type: SharedFileType

        /** A picture (a page, or a document kept as one picture), drawn with its framing. */
        data class Picture(val digest: String, val framing: PageFraming?) : Source {
            override val type: SharedFileType get() = SharedFileType.PNG
        }

        /** A PDF kept as it came, written again without its details. */
        data class Pdf(val digest: String) : Source {
            override val type: SharedFileType get() = SharedFileType.PDF
        }
    }

    /** One file to write: what it is made of and its name. */
    data class Planned(val source: Source, val fileName: String)

    /** The files written, in order, and the one type they are. */
    data class Written(val files: List<File>, val mime: String)

    /**
     * What sharing [attachment] sends: its PDF; else each of its [pages] as a picture; else the one
     * picture it keeps, as its first page. Named [baseName], numbered when there are pages, with [tag].
     */
    fun plan(
        attachment: Attachment,
        pages: List<AttachmentPage>,
        framing: DocumentFraming?,
        baseName: String,
        tag: String,
    ): List<Planned> {
        val file = attachment.fileData
        return when {
            DocumentPageFacts.isPdf(attachment) && file != null ->
                listOf(Planned(Source.Pdf(file), "$baseName-$tag.${SharedFileType.PDF.extension}"))
            pages.isNotEmpty() -> pages.mapIndexedNotNull { idx, page ->
                val digest = page.imageData ?: return@mapIndexedNotNull null
                val picture = Source.Picture(digest, framing?.pages?.getOrNull(idx))
                Planned(picture, "$baseName-${idx + 1}-$tag.${picture.type.extension}")
            }
            file != null -> {
                val picture = Source.Picture(file, framing?.pages?.getOrNull(0))
                listOf(Planned(picture, "$baseName-$tag.${picture.type.extension}"))
            }
            else -> emptyList()
        }
    }

    /**
     * Writes [planned] into [folder]: pictures through [draw] (the phone's one way to draw a page as
     * PNG), PDFs read through [read] and written without their details. Null, with nothing left
     * behind, when any file can't be written, isn't the type planned, or still carries details.
     */
    fun write(
        planned: List<Planned>,
        folder: File,
        draw: (Source.Picture) -> ByteArray?,
        read: (String) -> ByteArray,
    ): Written? {
        if (planned.isEmpty()) return null
        folder.mkdirs()
        val files = mutableListOf<File>()
        for (item in planned) {
            val bytes = bytes(item.source, draw, read)
            if (bytes == null || !sendable(bytes, item.source.type)) {
                files.forEach(File::delete)
                return null
            }
            files += File(folder, item.fileName).apply { writeBytes(bytes) }
        }
        return Written(files, planned.first().source.type.mime)
    }

    private fun bytes(source: Source, draw: (Source.Picture) -> ByteArray?, read: (String) -> ByteArray): ByteArray? =
        runCatching {
            when (source) {
                is Source.Picture -> draw(source)
                is Source.Pdf -> PdfDetails.removed(read(source.digest))
            }
        }.getOrNull()

    /** Whether [bytes] may leave as [planned]: its own type, and nothing of the phone's in it. */
    fun sendable(bytes: ByteArray, planned: SharedFileType): Boolean =
        SharedFileType.of(bytes) == planned && !planned.carriesDetails(bytes)
}

/** A shared file's type, told by its own first bytes, never by its name. */
enum class SharedFileType(val mime: String, val extension: String) {
    PNG("image/png", "png"),
    JPEG("image/jpeg", "jpg"),
    PDF("application/pdf", "pdf"),
    ;

    /**
     * Whether [bytes] of this type carry details beyond the page: a picture's EXIF, XMP, IPTC, text or
     * time (PNG's `eXIf`, `tEXt`, `zTXt`, `iTXt`, `tIME`; JPEG's APP1 and APP13), a PDF's document
     * information or XMP metadata.
     */
    fun carriesDetails(bytes: ByteArray): Boolean = when (this) {
        PNG -> PictureDetails.pngChunks(bytes).any { it in PictureDetails.PNG_DETAILS }
        JPEG -> PictureDetails.jpegMarkers(bytes).any { it in PictureDetails.JPEG_DETAILS }
        PDF -> PdfDetails.found(bytes)
    }

    companion object {
        private val PNG_SIGNATURE = byteArrayOf(0x89.toByte()) + "PNG".toByteArray(Charsets.US_ASCII)
        private val JPEG_SIGNATURE = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
        private val PDF_SIGNATURE = "%PDF-".toByteArray(Charsets.US_ASCII)

        /** The type [bytes] begin as, or null for one a share never sends. */
        fun of(bytes: ByteArray): SharedFileType? = when {
            bytes.startsWith(PNG_SIGNATURE) -> PNG
            bytes.startsWith(JPEG_SIGNATURE) -> JPEG
            bytes.startsWith(PDF_SIGNATURE) -> PDF
            else -> null
        }

        private fun ByteArray.startsWith(prefix: ByteArray): Boolean =
            size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }
    }
}

/** Reads the parts of a picture file that can hold details. */
internal object PictureDetails {
    val PNG_DETAILS = setOf("eXIf", "tEXt", "zTXt", "iTXt", "tIME")

    /** JPEG's APP1 (EXIF, XMP) and APP13 (IPTC). */
    val JPEG_DETAILS = setOf(0xE1, 0xED)

    private const val PNG_HEADER = 8
    private const val CHUNK_OVERHEAD = 12
    private const val FIELD = 4
    private const val JPEG_START = 2
    private const val MARKER = 0xFF
    private const val START_OF_SCAN = 0xDA
    private const val BYTE_MASK = 0xFF
    private const val BYTE_BITS = 8

    /** The type of every chunk of a PNG, in order. */
    fun pngChunks(bytes: ByteArray): List<String> {
        val types = mutableListOf<String>()
        var at = PNG_HEADER.toLong()
        while (at + CHUNK_OVERHEAD <= bytes.size) {
            val start = at.toInt()
            types += String(bytes, start + FIELD, FIELD, Charsets.US_ASCII)
            at += CHUNK_OVERHEAD + number(bytes, start, FIELD)
        }
        return types
    }

    /** The marker of every JPEG segment before the picture's data starts. */
    fun jpegMarkers(bytes: ByteArray): List<Int> {
        val markers = mutableListOf<Int>()
        var at = JPEG_START
        while (at + FIELD <= bytes.size && byte(bytes, at) == MARKER) {
            val marker = byte(bytes, at + 1)
            markers += marker
            if (marker == START_OF_SCAN) break
            at += 2 + number(bytes, at + 2, 2).toInt()
        }
        return markers
    }

    /** The big-endian number [count] bytes long at [at]. */
    private fun number(bytes: ByteArray, at: Int, count: Int): Long =
        (0 until count).fold(0L) { acc, i -> (acc shl BYTE_BITS) or byte(bytes, at + i).toLong() }

    private fun byte(bytes: ByteArray, at: Int): Int = bytes[at].toInt() and BYTE_MASK
}

/**
 * A PDF's own details (its document information: title, author, subject, keywords, creator, producer,
 * dates; and its XMP metadata), as the iOS app writes a shared PDF without them
 * (`DocumentShareFiles.pdfPages`, `documentAttributes = [:]`).
 */
object PdfDetails {
    /** [pdf] written again without its details; a PDF that opens only with a password throws. */
    fun removed(pdf: ByteArray): ByteArray = PDDocument.load(ByteArrayInputStream(pdf)).use { document ->
        if (document.isEncrypted) document.isAllSecurityToBeRemoved = true
        document.document.trailer.removeItem(COSName.INFO)
        document.documentCatalog.metadata = null
        ByteArrayOutputStream().use { out ->
            document.save(out)
            out.toByteArray()
        }
    }

    /** Whether [pdf] has document information or XMP metadata; one that can't be read counts as having them. */
    fun found(pdf: ByteArray): Boolean = runCatching {
        PDDocument.load(ByteArrayInputStream(pdf)).use { document ->
            val info = document.document.trailer.getDictionaryObject(COSName.INFO) as? COSDictionary
            (info != null && info.size() > 0) || document.documentCatalog.metadata != null
        }
    }.getOrDefault(true)
}
