package com.ar.dosarcusina.ui.add

import com.ar.dosarcusina.app.share.InboxItem
import com.ar.dosarcusina.app.share.InboxPreview
import com.ar.dosarcusina.core.search.SearchPrivacy
import com.ar.dosarcusina.core.text.UnicodePattern
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.RomanianText
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.locks.LockedWording
import java.time.Instant
import java.time.ZoneId

/**
 * What a row in De verificat says, so items shared from other apps can be told apart at a glance,
 * as the iPhone app's `InboxWording`: what the phone read on the first page when it could
 * ([InboxPreview]), else the file's name made readable, else what it is made of, and when it came.
 *
 * Follows the same rules as anything shown outside the binder: nothing a lock hides (an item of a
 * locked category shows only „Document protejat” and no picture), nothing that looks like a CNP or a
 * card number ([SearchPrivacy.outsideText]).
 *
 * A document captured in the app and not saved ([InboxItem.capture]) starts with „Nesalvat”, says when
 * it was started instead of when it came, and is given up with „Renunță”, where a shared one has „Șterge”.
 */
@Suppress("TooManyFunctions") // The iPhone's InboxWording, one function per part of a row.
object InboxWording {
    /** What one row shows. */
    data class Row(
        /** What it is, as the toast names it once it is taken out („Am scos „…” din De verificat.”). */
        val name: String,
        val detail: String,
        val symbol: DSSymbol,
        /** The first page's picture may be drawn. */
        val showsThumbnail: Boolean,
        /** It belongs to a locked category: opening it asks to unlock first. */
        val isProtected: Boolean,
        /** Captured in the app and not saved, and not hidden by a lock: the title says so. */
        val saysUnsaved: Boolean = false,
    ) {
        /** „Factură ENGIE Romania S.A.”, or „Nesalvat · Factură ENGIE Romania S.A.”. */
        val title: String get() = if (saysUnsaved) Word.app("Nesalvat · %@", Word.text(name)).written() else name
    }

    /**
     * The row for an item. [lockedCategories] are the keys of the categories behind the lock;
     * [isSessionUnlocked] the unlock session is open, so locked categories show.
     */
    @Suppress("LongParameterList")
    fun row(
        item: InboxItem,
        preview: InboxPreview?,
        lockedCategories: Set<String>,
        isSessionUnlocked: Boolean,
        now: Instant = Instant.now(),
        zone: ZoneId = DosarCalendar.zone(),
    ): Row {
        val isUnsaved = item.capture != null
        val since = if (isUnsaved) started(item.receivedAt, now, zone) else received(item.receivedAt, now, zone)
        val facts = joined(pages(item, preview), since)
        val isClosed = !isSessionUnlocked && lockedCategories.isNotEmpty()
        val showsThumbnail = preview?.hasThumbnail == true
        val reading = preview?.title
        return closedRow(item, preview, lockedCategories, isClosed, facts) ?: when {
            item.isPractice -> Row(Word.app("Factură de probă").written(), facts, symbol(item), showsThumbnail, false)
            reading != null -> {
                val name = cleanedName(item.originalName)
                val origin = name ?: sender(item.originalName)?.let { Word.app("Din %@", Word.text(it)).written() }
                val shownOrigin = origin?.takeUnless { RomanianText.fold(it) == RomanianText.fold(reading) }
                Row(reading, joined(shownOrigin, facts), symbol(item), showsThumbnail, false, isUnsaved)
            }
            else -> {
                val name = cleanedName(item.originalName) ?: madeOf(item, sender(item.originalName))
                Row(name, facts, symbol(item), showsThumbnail, false, isUnsaved)
            }
        }
    }

    /**
     * What a closed lock lets the row say: a locked category's item only that it is locked, and one
     * not read yet (it might be a locked category's) only what it is made of.
     */
    private fun closedRow(
        item: InboxItem,
        preview: InboxPreview?,
        lockedCategories: Set<String>,
        isClosed: Boolean,
        facts: String,
    ): Row? = when {
        !isClosed -> null
        belongsToLocked(item, preview, lockedCategories) ->
            Row(LockedWording.document, facts, DSSymbol.LOCK, showsThumbnail = false, isProtected = true)
        preview == null && !item.isPractice -> Row(
            name = madeOf(item, sender = null),
            detail = facts,
            symbol = symbol(item),
            showsThumbnail = false,
            isProtected = false,
            saysUnsaved = item.capture != null,
        )
        else -> null
    }

    /**
     * Whether an item is of a locked category: the one it reads as, or for a capture of the app's own any
     * it is headed for (a place that isn't known counts as locked).
     */
    private fun belongsToLocked(item: InboxItem, preview: InboxPreview?, lockedCategories: Set<String>): Boolean {
        val key = preview?.categoryKey
        if (key != null && key in lockedCategories) return true
        val capture = item.capture ?: return false
        return capture.headedFor?.any { it in lockedCategories } ?: true
    }

    /** The line under „De verificat”: what waits there. */
    fun subtitle(items: List<InboxItem>): String = if (items.any { it.capture != null }) {
        Word.app("Ce ai trimis din alte aplicații și ce ai început aici, dar n-ai salvat.").written()
    } else {
        Word.app("Ce ai trimis din alte aplicații.").written()
    }

    /** What the phone's lock says before opening an item of a locked category. */
    fun unlockReason(item: InboxItem): String =
        if (item.capture == null) {
            Word.app("Deschide ce ai trimis").written()
        } else {
            Word.app("Deschide ce ai început").written()
        }

    /**
     * What takes an item out of De verificat, in its menu and TalkBack's actions: „Renunță” gives up what
     * was started here, „Șterge” removes what another app sent.
     */
    fun removal(item: InboxItem): String =
        if (item.capture == null) Word.app("Șterge").written() else Word.app("Renunță").written()

    /** „3 pagini” for more than one page; nothing for one. */
    private fun pages(item: InboxItem, preview: InboxPreview?): String? {
        val pageCount = preview?.pageCount ?: if (item.payload == InboxItem.Payload.IMAGES) item.files.size else 1
        return if (pageCount > 1) Word.app("%lld pagini", Word.count(pageCount)).written() else null
    }

    /** What the toast names after a dismissal („Am scos „…” din De verificat.”): the row's name. */
    fun title(
        item: InboxItem,
        preview: InboxPreview?,
        lockedCategories: Set<String>,
        isSessionUnlocked: Boolean,
    ): String = row(item, preview, lockedCategories, isSessionUnlocked).name

    // Names

    /**
     * A file's name as a person would say it: no extension, no copy marks, no runs of underscores,
     * nothing that may not be shown. None when what is left is only what a camera or an app made up
     * („IMG_2041”, „WhatsApp Image 2026-11-02 at 10.15.32”, „document (1)”, „Scan 2 nov. 2026”).
     */
    fun cleanedName(name: String?): String? {
        var text = name?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val dot = text.lastIndexOf('.')
        if (dot > 0) {
            val ext = text.substring(dot + 1)
            val isExtension = ext.isNotEmpty() && ext.length <= MAX_EXTENSION && ext.all { it.isLetterOrDigit() }
            if (isExtension) text = text.substring(0, dot)
        }
        // „factura_engie__oct” reads „factura engie oct”; a copy's „(1)” or „ copy” goes.
        text = text.replace(UnicodePattern.regex("_+"), " ")
        text = text.replace(UnicodePattern.regex("\\s*\\(\\d+\\)$"), "")
        text = text.replace(UnicodePattern.regex("(?i)[ -](copy|copie)( \\d+)?$"), "")
        text = text.split(UnicodePattern.regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        val shown = SearchPrivacy.outsideText(text) ?: return null
        return shown.takeUnless(::isNoise)
    }

    /**
     * The app a file came from, when its name says so. Only WhatsApp names its files in a way that
     * can't be mistaken („WhatsApp Image …”, „IMG-20261102-WA0001”).
     */
    fun sender(name: String?): String? {
        name ?: return null
        val folded = RomanianText.fold(name)
        return if (folded.startsWith("whatsapp ") || WHATSAPP_COUNTER.containsMatchIn(name)) WHATSAPP else null
    }

    /** Words cameras, scanners and apps name files with, which say nothing about the paper. */
    val noiseWords: Set<String> = setOf(
        "img", "image", "imagine", "photo", "poza", "foto", "pic", "picture", "pxl", "dsc", "dscn", "dcim",
        "mvimg", "pano", "screenshot", "screen", "shot", "captura", "ecran", "scan", "scanned", "scanat",
        "scanare", "document", "documente", "doc", "file", "fisier", "attachment", "atasament", "untitled",
        "fara", "titlu", "whatsapp", "wa", "at", "la", "de", "pdf", "jpg", "jpeg", "heic", "png", "new", "nou",
        "copy", "copie",
    )

    /** Only made-up words, numbers, dates and times: nothing a person chose. */
    fun isNoise(text: String): Boolean {
        val words = RomanianText.fold(text)
            .splitWhere { !it.isLetterOrDigit() }
            .filter { it.isNotEmpty() }
            // Dates, times, counters and the camera's own „IMG-20261102-WA0001” pieces.
            .filter { word -> !word.all(Char::isDigit) && !CAMERA_COUNTER.matches(word) }
        return words.none { it !in noiseWords && !looksGenerated(it) }
    }

    private fun String.splitWhere(isSeparator: (Char) -> Boolean): List<String> {
        val parts = mutableListOf<String>()
        val current = StringBuilder()
        for (char in this) {
            if (isSeparator(char)) {
                parts += current.toString()
                current.clear()
            } else {
                current.append(char)
            }
        }
        parts += current.toString()
        return parts
    }

    private fun looksGenerated(word: String): Boolean {
        if (word in monthWords) return true
        // Mostly digits mixed with letters, long: „3f2a9c1e”, „a1b2c3d4e5”.
        val digits = word.count(Char::isDigit)
        return word.length >= GENERATED_LENGTH && digits * GENERATED_DIGIT_SHARE >= word.length
    }

    // Parts

    /**
     * What it is made of, when nothing better is known: „Un PDF”, „O poză”, „Poze”, „Un text”, or with
     * the app it came from: „Un PDF din WhatsApp”.
     */
    fun madeOf(item: InboxItem, sender: String?): String {
        // Not a count: no number is shown (the line under it says „3 pagini”). The iPhone's
        // `case .images where item.files.count > 1`.
        val photos = item.payload == InboxItem.Payload.IMAGES
        val what = when {
            photos && item.files.size > 1 -> Word.app("Poze").written()
            photos -> Word.app("O poză").written()
            item.payload == InboxItem.Payload.PDF -> Word.app("Un PDF").written()
            else -> Word.app("Un text").written()
        }
        sender ?: return what
        return Word.app("%@ din %@", Word.text(what), Word.text(sender)).written()
    }

    fun symbol(item: InboxItem): DSSymbol = when (item.payload) {
        InboxItem.Payload.IMAGES -> DSSymbol.PHOTO
        InboxItem.Payload.PDF -> DSSymbol.PDF
        InboxItem.Payload.TEXT -> DSSymbol.TEXT
    }

    /** „Primit azi la 10:15”, „Primit ieri la 18:40”, „Primit pe 2 noiembrie”. */
    fun received(moment: Instant, now: Instant = Instant.now(), zone: ZoneId = DosarCalendar.zone()): String {
        val time = DosarFormat.time(moment, zone)
        val day = CalendarDay.of(moment, zone)
        val today = CalendarDay.of(now, zone)
        return when (day) {
            today -> Word.app("Primit azi la %@", Word.text(time)).written()
            today.addingDays(-1) -> Word.app("Primit ieri la %@", Word.text(time)).written()
            else -> Word.app("Primit pe %@", Word.text(DosarFormat.dayMonth(day))).written()
        }
    }

    /** When a document captured in the app and not saved was started: „Început azi la 10:15”, as [received]. */
    fun started(moment: Instant, now: Instant = Instant.now(), zone: ZoneId = DosarCalendar.zone()): String {
        val time = DosarFormat.time(moment, zone)
        val day = CalendarDay.of(moment, zone)
        val today = CalendarDay.of(now, zone)
        return when (day) {
            today -> Word.app("Început azi la %@", Word.text(time)).written()
            today.addingDays(-1) -> Word.app("Început ieri la %@", Word.text(time)).written()
            else -> Word.app("Început pe %@", Word.text(DosarFormat.dayMonth(day))).written()
        }
    }

    private fun joined(vararg parts: String?): String = parts.filterNotNull().joinToString(" · ")

    private val monthWords = setOf(
        "ian", "feb", "mar", "apr", "mai", "iun", "iul", "aug", "sep", "sept", "oct", "noi", "nov", "dec",
        "jan", "jun", "jul",
    )

    private val WHATSAPP_COUNTER = UnicodePattern.regex("-WA[0-9]{4}")
    private val CAMERA_COUNTER = UnicodePattern.regex("^(wa|img|pxl|dsc|vid)?[0-9]+$")

    /** The one sending app whose files say where they came from: a name, not words to translate. */
    private const val WHATSAPP = "WhatsApp"
    private const val MAX_EXTENSION = 5
    private const val GENERATED_LENGTH = 8
    private const val GENERATED_DIGIT_SHARE = 3
}
