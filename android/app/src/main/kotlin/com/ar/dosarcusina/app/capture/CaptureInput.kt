package com.ar.dosarcusina.app.capture

import com.ar.dosarcusina.app.share.ShareInbox
import com.ar.dosarcusina.archive.DosarZipEngine
import com.ar.dosarcusina.core.wording.ByteWording
import com.ar.dosarcusina.core.wording.Word
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * What capture reads from outside the binder, held to its limits, as the iPhone app's
 * `CaptureInput`: a picked file no larger than a document may be ([LARGEST_FILE]), refused before
 * it is read whole, and text no longer than text may be ([ShareInbox.MAX_TEXT_BYTES]), read only as
 * UTF-8. The one way capture reads a picked file's bytes and a text's words.
 */
object CaptureInput {
    /** Why something picked or shared can't be read, in the words the person is shown. */
    sealed class InputError(message: String) : IOException(message) {
        /** Larger than a document may be ([LARGEST_FILE]). */
        class TooLarge : InputError(
            Word.app(
                "Fișierul e prea mare. Un document poate avea cel mult %@, " +
                    "cât încape într-o copie de siguranță. " +
                    "Alege o variantă mai mică a lui, de exemplu scanată la o rezoluție mai mică.",
                Word.text(ByteWording.memory(LARGEST_FILE)),
            ).written(),
        )

        /** Longer than text may be ([ShareInbox.MAX_TEXT_BYTES]). */
        class TextTooLong : InputError(
            Word.app(
                "Textul e prea lung: pot citi cel mult %@ de text. " +
                    "Păstrează doar partea cu documentul și încearcă din nou.",
                Word.text(ShareInbox.textLimitWords),
            ).written(),
        )

        /** A picked photo that isn't a picture the phone can open. */
        class PhotoDidNotOpen : InputError(
            Word.app("Poza nu s-a putut deschide. Încearcă din nou.").written(),
        )

        /** Not there, cut short, empty, or text that isn't UTF-8. */
        class Unreadable : InputError(
            Word.app(
                "Fișierul nu se poate deschide. Poate s-a trimis doar pe jumătate; trimite-l din nou.",
            ).written(),
        )
    }

    /**
     * The largest file a document may keep: one file of a backup, both ways
     * ([DosarZipEngine.Limits.standard]), so every document picked fits in every backup and every
     * copy kept before a change.
     */
    val LARGEST_FILE: Long get() = DosarZipEngine.Limits.standard.maxEntryBytes

    private const val PIECE = 64 * 1024
    private val BYTE_ORDER_MARK = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
    private const val ZERO: Byte = 0

    /**
     * Copies [input] to [output] a piece at a time, refused with [InputError.TooLarge] when the size
     * its sender states ([statedSize]) is past [largest], or once more than [largest] bytes have come;
     * [onPiece] sees each piece. Returns the bytes copied. The one bounded read of a picked file.
     */
    fun copyBounded(
        input: InputStream,
        output: OutputStream,
        statedSize: Long?,
        largest: Long = LARGEST_FILE,
        onPiece: (ByteArray, Int) -> Unit = { _, _ -> },
    ): Long {
        if (statedSize != null && statedSize > largest) throw InputError.TooLarge()
        val buffer = ByteArray(PIECE)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > largest) throw InputError.TooLarge()
            onPiece(buffer, read)
            output.write(buffer, 0, read)
        }
        return total
    }

    /** A picked file's bytes, held to [largest] as [copyBounded] does, for what is read in memory (a page's photo). */
    fun bytes(input: InputStream, statedSize: Long?, largest: Long = LARGEST_FILE): ByteArray {
        val out = ByteArrayOutputStream()
        input.use { copyBounded(it, out, statedSize, largest) }
        return out.toByteArray()
    }

    /**
     * The text of [files], joined by a line, read only up to [longest] bytes in all (the joins
     * counted): text is read whole, so longer text is refused before it is in memory. Each file must
     * be UTF-8 on its own ([utf8Text]), and one that isn't refuses the whole: never garbled letters,
     * never the rest without it. Text that is only space reads as nothing there.
     */
    fun text(files: List<File>, longest: Long = ShareInbox.MAX_TEXT_BYTES): String {
        val parts = mutableListOf<String>()
        var read = 0L
        for (file in files) {
            if (parts.isNotEmpty()) read += 1
            val left = longest - read
            ensure(file.isFile) { InputError.Unreadable() }
            ensure(file.length() <= left) { InputError.TextTooLong() }
            val bytes = upTo(file, left + 1)
            ensure(bytes.size <= left) { InputError.TextTooLong() }
            parts += utf8Text(bytes) ?: throw InputError.Unreadable()
            read += bytes.size
        }
        val text = parts.joinToString("\n")
        ensure(text.isNotBlank()) { InputError.Unreadable() }
        return text
    }

    /**
     * [bytes] as text, only when they are UTF-8 (a byte order mark left out): text in another
     * encoding (Windows-1250, UTF-16) is none, never decoded with its letters replaced. A zero byte
     * is never in plain text, so UTF-16 without its mark is none too.
     */
    fun utf8Text(bytes: ByteArray): String? {
        val start = if (startsWithMark(bytes)) BYTE_ORDER_MARK.size else 0
        if ((start until bytes.size).any { bytes[it] == ZERO }) return null
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(bytes, start, bytes.size - start)).toString()
        } catch (_: CharacterCodingException) {
            null
        }
    }

    private fun startsWithMark(bytes: ByteArray): Boolean =
        bytes.size >= BYTE_ORDER_MARK.size && BYTE_ORDER_MARK.indices.all { bytes[it] == BYTE_ORDER_MARK[it] }

    /** At most [most] of [file]'s first bytes, a piece at a time; one that can't be read is [InputError.Unreadable]. */
    private fun upTo(file: File, most: Long): ByteArray = try {
        val out = ByteArrayOutputStream()
        file.inputStream().use { input ->
            val buffer = ByteArray(PIECE)
            var total = 0L
            while (total < most) {
                val read = input.read(buffer, 0, minOf(PIECE.toLong(), most - total).toInt())
                if (read < 0) break
                out.write(buffer, 0, read)
                total += read
            }
        }
        out.toByteArray()
    } catch (_: IOException) {
        throw InputError.Unreadable()
    }

    private inline fun ensure(condition: Boolean, error: () -> InputError) {
        if (!condition) throw error()
    }
}
