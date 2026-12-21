package com.ar.dosarcusina.app.share

import com.ar.dosarcusina.archive.DosarArchiveFormat
import com.ar.dosarcusina.core.wording.Word
import java.io.InputStream

/**
 * A file another app hands over, opened (a tap in Files, an attachment, a download) or shared, and
 * where it goes, by its first bytes: a backup (a `.dosar`, which Android knows by no type of its own)
 * into Setări's „Pune înapoi o copie”, as the iPhone app opens one from „Deschide în”; a photo, a PDF
 * or text into De verificat, as the share always took them; anything else is said plainly, with what
 * the app can open.
 *
 * [MainActivity][com.ar.dosarcusina.app.MainActivity] decides for a file opened,
 * [ShareReceiveActivity] for a file shared alone; neither reads more than [headerLength] bytes to
 * decide. A backup's bytes are then copied by the restore itself, a piece at a time.
 */
object OpenedFile {
    /** Where a file goes. */
    enum class Destination {
        /** A backup: Setări's „Pune înapoi o copie”, which reads it whole and says what it holds. */
        RESTORE,

        /** A photo, a PDF or text: De verificat, through the share. */
        INBOX,

        /** Nothing the app opens: said plainly, with what it can open. */
        CANNOT_OPEN,

        /** Its first bytes couldn't be read: the way it came in says why when it reads it whole. */
        UNREAD,
    }

    /** How many first bytes are read to decide: enough for a backup's start and for a PDF's or a photo's. */
    val headerLength: Int get() = maxOf(DosarArchiveFormat.headerLength, ShareInbox.HEADER_LENGTH)

    /**
     * Where a file whose first bytes are [header] goes, with the type ([mimeType]) and the name
     * ([name]) its sender gives. Its bytes come first: a backup is one whatever its type and name say
     * (a `.dosar` is a zip, or sealed with a password); then what the share's inbox takes, as the
     * share always decided ([ShareInbox.verdict], its first bytes, its name). None ([header] null):
     * it couldn't be read.
     */
    fun destination(header: ByteArray?, mimeType: String?, name: String?): Destination {
        if (header == null) return Destination.UNREAD
        if (DosarArchiveFormat.start(header) != null) return Destination.RESTORE
        val kind = when (val verdict = ShareInbox.verdict(mimeType)) {
            is ShareInbox.Verdict.Take -> verdict.kind
            ShareInbox.Verdict.Leave -> null
            ShareInbox.Verdict.Look ->
                (ShareInbox.typeBySniffing(header) ?: ShareInbox.typeOfName(name))?.let { ShareInbox.kind(it) }
        }
        return if (kind == null) Destination.CANNOT_OPEN else Destination.INBOX
    }

    /**
     * The first bytes of what [open] gives, at most [headerLength], the stream closed after; none
     * when it gives nothing or can't be read.
     */
    fun header(open: () -> InputStream?): ByteArray? = runCatching {
        open()?.use { input ->
            val buffer = ByteArray(headerLength)
            var filled = 0
            while (filled < buffer.size) {
                val read = input.read(buffer, filled, buffer.size - filled)
                if (read < 0) break
                filled += read
            }
            buffer.copyOf(filled)
        }
    }.getOrNull()

    /** What the app says of a file it can't open, as the title of its message. */
    val title: String get() = Word.shared("Nu pot deschide cele %lld fișiere", Word.count(1)).written()

    /**
     * What the app says of one file it can't open, opened or shared: that it isn't a backup, and
     * what it can take instead (photos, PDFs and text, sent to De verificat).
     */
    @Suppress("MaxLineLength") // Long Romanian String Catalog keys must remain single literals for UiWordsTest.
    val message: String
        get() = listOf(
            Word.app("Fișierul nu e o copie de siguranță Dosar cu Șină. Alege fișierul .dosar făcut din Setări.").written(),
            Word.shared("Pot primi poze, PDF-uri și text. Trimite factura sau actul ca poză sau PDF.").written(),
        ).joinToString(" ")
}
