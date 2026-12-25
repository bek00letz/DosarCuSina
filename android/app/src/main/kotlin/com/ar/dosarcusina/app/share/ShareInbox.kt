package com.ar.dosarcusina.app.share

import com.ar.dosarcusina.core.text.PaymentCardNumbers
import com.ar.dosarcusina.core.values.MachineText
import com.ar.dosarcusina.core.wording.ByteWording
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * Something another app sent with Android's share sheet, waiting in the inbox until the person
 * reviews it in Adaugă › De verificat, as the iPhone app's `InboxItem` (ios/Shared/ShareInbox.swift);
 * or a paper captured in the app and not saved ([capture]).
 *
 * On disk: `<inbox>/<uuid>/manifest.json` plus the files. [ShareReceiveActivity] writes it; the app
 * reads it and removes the folder once the item is filed or dismissed. [originalName] is the name the
 * file had in the app it came from, with any card number in it masked as it is written and again as
 * it is read ([PaymentCardNumbers.redact]): the inbox never keeps one.
 */
data class InboxItem(
    val id: UUID,
    val receivedAt: Instant,
    val payload: Payload,
    /** File names inside the item's folder, in page order. */
    val files: List<String>,
    private val sentName: String?,
    /** The share practice's sample invoice, not a real document (the iPhone app's; none on Android yet). */
    val isPractice: Boolean = false,
    /** Captured in the app and not saved, and what it goes on from; none for what another app sent. */
    val capture: Capture? = null,
    val version: Int = CURRENT_VERSION,
) {
    /** What the app keeps of a capture of its own, so it goes on from De verificat as it was started. */
    data class Capture(
        /** The section it was started from. */
        val sectionId: UUID? = null,
        /** It was started from a person's documents, and is filed as one of them. */
        val filesAsPersonalDocument: Boolean = false,
        /** The files whose page is already flattened (the camera's pages). */
        val flattened: List<String> = emptyList(),
        /** The categories it is headed for, in order; none when they can't be told, which counts as locked. */
        val headedFor: List<String>? = null,
    )

    /** What the item is made of. [stored] is the iPhone app's raw value. */
    enum class Payload(val stored: String) {
        /** One or more photos, read together as the pages of one document. */
        IMAGES("images"),

        /** One PDF. */
        PDF("pdf"),

        /** Text copied from a message or an email. */
        TEXT("text"),
        ;

        companion object {
            fun of(stored: String?): Payload? = entries.firstOrNull { it.stored == stored }
        }
    }

    /** The sender's name for the list row, masked. */
    val originalName: String? = sentName?.let { PaymentCardNumbers.redact(it) }

    companion object {
        /**
         * The manifest's format. The app reads every version up to this one; a newer one is set aside
         * as unreadable rather than guessed at.
         */
        const val CURRENT_VERSION: Int = 2

        /** De verificat's order: what was started in the app and not saved, then what was sent, each newest first. */
        val INBOX_ORDER: Comparator<InboxItem> =
            compareBy<InboxItem> { it.capture == null }.thenByDescending { it.receivedAt }
    }
}

/**
 * What the app learned about a waiting item by reading its first page on the phone, so the list can
 * tell items apart ([com.ar.dosarcusina.app.share.InboxPreviewer]), as the iPhone app's `InboxPreview`.
 * Kept beside the manifest (`preview.json`, and `thumbnail.jpg` when there is a picture): a cache,
 * made again when it is missing, damaged or from a newer version.
 */
data class InboxPreview(
    /** What the reading found (the capture kind's stored value); none when nothing the binder knows. */
    val kind: String?,
    /** What it is in a few words, already without anything that may not be shown. */
    val title: String?,
    /** The category it would be filed in, so an item of a locked one names nothing. */
    val categoryKey: String?,
    /** Pages in the document: a PDF's own, or the photos shared together. */
    val pageCount: Int,
    /** A first-page picture was kept beside it. */
    val hasThumbnail: Boolean = false,
    val version: Int = CURRENT_VERSION,
) {
    companion object {
        const val CURRENT_VERSION: Int = 1
    }
}

/**
 * Something in the inbox the app couldn't open (a damaged manifest, a missing file, a newer format):
 * moved aside, never retried forever, and shown calmly so the person can send it again or remove it.
 */
data class UnreadableInboxItem(val id: String, val setAsideAt: Instant)

/**
 * The folder where shared items wait, as the iPhone app's `ShareInbox`: a plain value over a
 * directory, so tests run it against a temporary folder. The share's activity writes it
 * ([ShareDelivery]); the app reads it ([com.ar.dosarcusina.ui.capture.IntakeInbox]).
 *
 * A share copies into a staging folder of its own (`.staging-<uuid>`), a piece at a time
 * ([copyStreaming]), and an item becomes visible in one rename ([commit]): a half-copied item is never
 * seen. The share log ([ShareFailureLog]) is kept beside the items and changed under one lock
 * ([changeFailureLog]), so the app and a share never write over each other's change.
 */
@Suppress("TooManyFunctions")
class ShareInbox(val directory: File) {
    /** A file, or the share, would pass the inbox's limits. */
    class TooLarge : IOException("too large")

    /** Text longer than text may be ([MAX_TEXT_BYTES]): text is read whole, wherever it is read. */
    class TextTooLong : IOException("text too long")

    /** A share committed no file. */
    class NothingToSave : IOException("nothing to save")

    /** What one shared item is. */
    enum class IncomingKind { PDF, IMAGE, TEXT }

    /** What to do with an item of a type, before copying it. */
    sealed interface Verdict {
        /** Take it as what it is. */
        data class Take(val kind: IncomingKind) : Verdict

        /** Its type says nothing: look at its first bytes once it is here. */
        data object Look : Verdict

        /** Nothing the inbox takes (a ZIP, a Word document): never copied only to be refused. */
        data object Leave : Verdict
    }

    /** One inbox item to make from a share: its payload and which received files go in it. */
    data class PlannedItem(val payload: InboxItem.Payload, val indices: List<Int>)

    /** What the inbox holds. */
    data class Contents(
        /** Items waiting for review, in De verificat's order ([InboxItem.INBOX_ORDER]). */
        val items: List<InboxItem> = emptyList(),
        /** Items that couldn't be opened, newest first. */
        val unreadable: List<UnreadableInboxItem> = emptyList(),
    )

    // Writing (the share)

    /** A private folder to copy incoming files into before they are committed. */
    fun makeStagingFolder(): File {
        val folder = File(directory, STAGING_PREFIX + UUID.randomUUID().toString().lowercase())
        if (!folder.mkdirs()) throw IOException("staging folder not made")
        return folder
    }

    /** Moves a file the share already received into a staging folder under a safe name. */
    fun stage(received: File, into: File, index: Int): String {
        val name = safeName(index, received.extension)
        move(received, File(into, name))
        return name
    }

    /**
     * Copies [source] (closed here) into a staging folder under a safe name, a piece at a time within the
     * room left after [sharedSoFar] bytes ([room]). With no [extension] it is named for what its first
     * bytes say it is, else as a picture.
     */
    fun stage(source: InputStream, into: File, index: Int, extension: String? = null, sharedSoFar: Long = 0): String {
        val received = File(into, safeName(index, extension ?: UNKNOWN_PICTURE))
        source.use { copyStreaming(it, received, room(sharedSoFar)) }
        val sniffed = if (extension == null) header(received)?.let { typeBySniffing(it) } else null
        val ext = sniffed?.let { EXTENSIONS[it] }
        if (ext == null) return received.name
        val name = safeName(index, ext)
        move(received, File(into, name))
        return name
    }

    /**
     * What a file the share received is, once it is in the inbox: what its sender declared
     * ([declared]), else its first bytes, else the type its name gave ([hint]). A file known by its
     * bytes takes that type's extension. None, and the file removed, when it is nothing the inbox takes.
     */
    fun settle(received: File, declared: IncomingKind?, hint: String?): Pair<File, IncomingKind>? {
        if (declared != null) return received to declared
        val sniffed = header(received)?.let { typeBySniffing(it) }
        val kind = (sniffed ?: hint)?.let { kind(it) }
        if (kind == null) {
            received.delete()
            return null
        }
        val ext = sniffed?.let { EXTENSIONS[it] } ?: return received to kind
        if (received.extension.equals(ext, ignoreCase = true)) return received to kind
        val renamed = File(received.parentFile, received.nameWithoutExtension + "." + ext)
        return if (received.renameTo(renamed)) renamed to kind else received to kind
    }

    /**
     * Makes a staged folder visible as an inbox item, in one rename, as [id], then marks each of the
     * share's files it holds ([marking]) as delivered into it ([deliveredInto]). A share run again after
     * Android closed the app between its commits and its kept outcome ([keptOutcome]) delivers only
     * the files never marked, so none lands twice. A [capture] of the app's own written again (more
     * pages) takes the place of the one before.
     */
    @Suppress("LongParameterList") // What an item is made of, and what a share marks.
    fun commit(
        staging: File,
        payload: InboxItem.Payload,
        files: List<String>,
        originalName: String?,
        receivedAt: Instant = Instant.now(),
        id: UUID = UUID.randomUUID(),
        marking: List<UUID> = emptyList(),
        capture: InboxItem.Capture? = null,
    ): InboxItem {
        if (files.isEmpty()) {
            staging.deleteRecursively()
            throw NothingToSave()
        }
        val item = InboxItem(
            id = id,
            receivedAt = receivedAt,
            payload = payload,
            files = files,
            sentName = originalName,
            capture = capture,
        )
        writeAtomically(File(staging, MANIFEST_NAME), MachineText.json(encode(item)))
        replace(folder(item.id), staging)
        for (file in marking) {
            // A mark that can't be written only leaves a rerun as it was: never an error.
            runCatching {
                deliveredFolder.mkdirs()
                writeAtomically(mark(file), item.id.toString().lowercase())
            }
        }
        return item
    }

    /** Puts [staging] where [target] is: what was there leaves first, whole, and comes back if the move fails. */
    private fun replace(target: File, staging: File) {
        if (!target.exists()) return move(staging, target)
        val before = File(directory, STAGING_PREFIX + UUID.randomUUID().toString().lowercase())
        move(target, before)
        try {
            move(staging, target)
        } catch (error: IOException) {
            move(before, target)
            throw error
        }
        before.deleteRecursively()
    }

    /** Keeps where a capture of the app's own is headed now, its files as they are. */
    fun keep(capture: InboxItem.Capture, item: InboxItem): InboxItem {
        val moved = item.copy(capture = capture)
        writeAtomically(File(folder(item.id), MANIFEST_NAME), MachineText.json(encode(moved)))
        return moved
    }

    /**
     * The item a share's file ([file], [ShareDelivery.fileId]) was delivered into, kept for
     * [DELIVERED_KEPT] even once the person filed or dismissed it; none when it never was.
     */
    fun deliveredInto(file: UUID): UUID? =
        runCatching { UUID.fromString(mark(file).readText().trim()) }.getOrNull()

    /** Forgets that [files] were delivered: a share stopped once they were took them back. */
    fun forgetDelivered(files: List<UUID>) {
        for (file in files) mark(file).delete()
    }

    /** What a share's confirmation said once its items were in ([keepOutcome]); none for any other. */
    fun keptOutcome(share: UUID): JsonObject? = readJson(outcomeFile(share)) as? JsonObject

    /**
     * Keeps what [share]'s confirmation said, so a share run again after Android closed the app under it
     * says it again and receives nothing. One that can't be kept leaves the rerun to the marks.
     */
    fun keepOutcome(share: UUID, outcome: JsonObject) {
        runCatching {
            deliveredFolder.mkdirs()
            writeAtomically(outcomeFile(share), MachineText.json(outcome))
        }
    }

    private val deliveredFolder: File get() = File(directory, DELIVERED_FOLDER_NAME)

    private fun mark(file: UUID): File = File(deliveredFolder, file.toString().lowercase())

    private fun outcomeFile(share: UUID): File =
        File(deliveredFolder, OUTCOME_PREFIX + share.toString().lowercase() + ".json")

    /** Removes a staging folder that was never committed. */
    fun discard(staging: File) {
        staging.deleteRecursively()
    }

    // Reading (the app)

    /**
     * Every committed item, in De verificat's order. A folder that can't be read (a damaged manifest, a missing
     * file, a newer format) is moved aside the first time it is seen and listed under
     * [Contents.unreadable], so it is never skipped silently. What a share ended mid-copy left behind
     * goes as the app reads ([removeAbandonedStaging]); a name an earlier build kept whole is written
     * again masked.
     */
    fun contents(now: Instant = Instant.now()): Contents {
        removeAbandonedStaging(now)
        val items = mutableListOf<InboxItem>()
        for (name in folderNames().orEmpty()) {
            when (val read = read(name)) {
                null -> setAside(name, now)
                else -> {
                    maskStoredName(read.first, read.second)
                    items += read.first
                }
            }
        }
        return Contents(items.sortedWith(InboxItem.INBOX_ORDER), unreadable())
    }

    /**
     * The items waiting now, in De verificat's order, read without changing anything: one that can't be opened
     * is left for the app to set aside. For the share's notice and the coordinator, which only look.
     * None when what waits can't be told just now: never read as nothing waiting.
     */
    fun waitingItems(): List<InboxItem>? {
        val names = folderNames() ?: return null
        return names.mapNotNull { read(it)?.first }.sortedWith(InboxItem.INBOX_ORDER)
    }

    /** The item's files in page order. */
    fun files(item: InboxItem): List<File> = item.files.map { File(folder(item.id), it) }

    /** Removes an item once it was filed or dismissed. Removing a missing item is fine. */
    fun remove(id: UUID) {
        val target = folder(id)
        if (target.exists() && !target.deleteRecursively()) throw IOException("item not removed")
        signalChange()
    }

    /** Items set aside because they couldn't be opened, newest first. */
    fun unreadable(): List<UnreadableInboxItem> =
        asideFolder.listFiles().orEmpty()
            .filter { !it.name.startsWith(".") }
            .map { UnreadableInboxItem(it.name, Instant.ofEpochMilli(it.lastModified())) }
            .sortedByDescending { it.setAsideAt }

    /** Removes an item that couldn't be opened. Removing a missing one is fine. */
    fun removeUnreadable(id: String) {
        if (id.isEmpty() || id.contains('/') || id.startsWith(".")) return
        val target = File(asideFolder, id)
        if (target.exists() && !target.deleteRecursively()) throw IOException("item not removed")
    }

    /**
     * Removes the staging folders no share owns any more: those a share ended mid-copy left behind
     * (the system stopped it, the phone restarted). Only a folder untouched for longer than a share
     * can take ([LONGEST_SHARE]), so a share running at the same moment keeps its own. Run by every
     * share as it starts, by the app at launch, and whenever the app reads the inbox.
     */
    fun removeAbandonedStaging(now: Instant = Instant.now()) {
        directory.listFiles().orEmpty()
            .filter { it.name.startsWith(STAGING_PREFIX) }
            .filter { folder -> touched(folder)?.let { Duration.between(it, now) > LONGEST_SHARE } == true }
            .forEach { it.deleteRecursively() }
        deliveredFolder.listFiles().orEmpty()
            .filter { mark -> touched(mark)?.let { Duration.between(it, now) > DELIVERED_KEPT } == true }
            .forEach { it.delete() }
    }

    // Previews (the app)

    /** What the app learned about an item, or none when it hasn't read it yet (or must read it again). */
    fun preview(item: InboxItem): InboxPreview? {
        val file = File(folder(item.id), PREVIEW_NAME)
        val obj = readJson(file) as? JsonObject ?: return null
        val pageCount = (obj["pageCount"] as? JsonPrimitive)?.intOrNull ?: return null
        val version = (obj["version"] as? JsonPrimitive)?.intOrNull ?: 1
        if (version > InboxPreview.CURRENT_VERSION) return null
        return InboxPreview(
            kind = obj.text("kind"),
            title = obj.text("title"),
            categoryKey = obj.text("categoryKey"),
            pageCount = pageCount,
            hasThumbnail = (obj["hasThumbnail"] as? JsonPrimitive)?.booleanOrNull == true,
            version = version,
        )
    }

    /** Keeps what the app learned about an item beside it. Does nothing for an item that has left. */
    fun savePreview(preview: InboxPreview, thumbnail: ByteArray?, item: InboxItem) {
        val folder = folder(item.id)
        if (!folder.isDirectory) return
        if (thumbnail != null) Files.write(File(folder, THUMBNAIL_NAME).toPath(), thumbnail)
        val kept = preview.copy(hasThumbnail = thumbnail != null)
        val obj = buildJsonObject {
            put("version", JsonPrimitive(kept.version))
            kept.kind?.let { put("kind", JsonPrimitive(it)) }
            kept.title?.let { put("title", JsonPrimitive(it)) }
            kept.categoryKey?.let { put("categoryKey", JsonPrimitive(it)) }
            put("pageCount", JsonPrimitive(kept.pageCount))
            put("hasThumbnail", JsonPrimitive(kept.hasThumbnail))
        }
        writeAtomically(File(folder, PREVIEW_NAME), MachineText.json(obj))
    }

    /** The item's first-page picture, when the app kept one. */
    fun thumbnail(item: InboxItem): File? = File(folder(item.id), THUMBNAIL_NAME).takeIf { it.isFile }

    // The share log

    /** The shares that didn't arrive, oldest first ([ShareFailureLog]); empty when there is none. */
    fun failureLog(): List<ShareFailureLog.Entry> = coordinated { ShareFailureLog.decode(readJson(failureLogFile)) }

    /**
     * Changes the log under the inbox's one lock, read and written under it, so the app and a share
     * never write over each other's change: the latest [ShareFailureLog.KEPT] only, and no file once
     * it is empty. Throws when it can't be written.
     */
    internal fun changeFailureLog(change: (MutableList<ShareFailureLog.Entry>) -> Unit) {
        coordinated {
            val entries = ShareFailureLog.decode(readJson(failureLogFile)).toMutableList()
            change(entries)
            val kept = entries.takeLast(ShareFailureLog.KEPT)
            if (kept.isEmpty()) {
                if (failureLogFile.exists() && !failureLogFile.delete()) throw IOException("log not emptied")
            } else {
                writeAtomically(failureLogFile, MachineText.json(ShareFailureLog.encode(kept)))
            }
        }
        failureLogChanges.value += 1
    }

    // Private

    internal fun folder(id: UUID): File = File(directory, id.toString().lowercase())

    private val asideFolder: File get() = File(directory, ASIDE_FOLDER_NAME)

    private val failureLogFile: File get() = File(directory, FAILURE_LOG_NAME)

    /** The committed folders' names; none when the inbox can't be read. An inbox not made yet holds nothing. */
    private fun folderNames(): List<String>? {
        if (!directory.exists()) return emptyList()
        val names = directory.list() ?: return null
        return names.filter { !it.startsWith(".") && File(directory, it).isDirectory }
    }

    /** One committed folder read: its item and the name its manifest keeps on disk, or none when damaged. */
    private fun read(name: String): Pair<InboxItem, String?>? {
        val folder = File(directory, name)
        val obj = readJson(File(folder, MANIFEST_NAME)) as? JsonObject ?: return null
        val item = decode(obj) ?: return null
        val valid = item.version <= InboxItem.CURRENT_VERSION &&
            folder.name == item.id.toString().lowercase() &&
            item.files.isNotEmpty() &&
            item.files.all { isSafe(it) && File(folder, it).isFile }
        return if (valid) item to obj.text("originalName") else null
    }

    /** A manifest an earlier build wrote with a name kept whole is written again masked, once. */
    private fun maskStoredName(item: InboxItem, stored: String?) {
        if (stored == item.originalName) return
        runCatching { writeAtomically(File(folder(item.id), MANIFEST_NAME), MachineText.json(encode(item))) }
    }

    private fun setAside(name: String, now: Instant) {
        val target = File(asideFolder, name)
        runCatching {
            asideFolder.mkdirs()
            if (target.exists()) target.deleteRecursively()
            move(File(directory, name), target)
            target.setLastModified(now.toEpochMilli())
        }
    }

    /** A lock shared by everything in this process that changes the log, and a file lock beside it. */
    private fun <T> coordinated(work: () -> T): T {
        val lock = LOCKS.computeIfAbsent(directory.absolutePath) { Any() }
        return synchronized(lock) { coordinatedAcrossProcesses(work) }
    }

    private fun <T> coordinatedAcrossProcesses(work: () -> T): T {
        directory.mkdirs()
        return RandomAccessFile(File(directory, LOCK_NAME), "rw").use { file ->
            file.channel.lock().use { work() }
        }
    }

    companion object {
        /** Most files accepted from one share, so a huge selection can't fill the phone. */
        const val MAX_FILES: Int = 20

        /** Largest single file accepted. A long scanned contract stays well under it. */
        const val MAX_FILE_BYTES: Long = 40L * 1024 * 1024

        /** Most bytes one share may add to the inbox, across all its files. */
        const val MAX_SHARE_BYTES: Long = 150L * 1024 * 1024

        /**
         * Longest text accepted, shared or picked, in UTF-8 bytes: text is read whole, to show and to
         * read, and a document's text is far shorter (a long contract is a few hundred kilobytes).
         */
        const val MAX_TEXT_BYTES: Long = 1L shl 20

        /** The text limit in words („1 MB”), for what is said when text is longer. */
        val textLimitWords: String get() = ByteWording.memory(MAX_TEXT_BYTES)

        /** How much of a file is read at a time while copying it. */
        const val CHUNK_LENGTH: Int = 1 shl 20

        /** How many first bytes [typeBySniffing] reads. */
        const val HEADER_LENGTH: Int = 1024

        /**
         * The longest a share runs: it copies at most [MAX_SHARE_BYTES]. A staging folder untouched for
         * longer belongs to no share.
         */
        val LONGEST_SHARE: Duration = Duration.ofHours(1)

        /**
         * How long a share's kept outcome and its files' marks stay: a share's screen Android closed can
         * come back from the recent apps for as long as its task lives, which a week covers with room to spare.
         */
        val DELIVERED_KEPT: Duration = Duration.ofDays(7)

        internal const val STAGING_PREFIX = ".staging-"
        internal const val MANIFEST_NAME = "manifest.json"
        internal const val ASIDE_FOLDER_NAME = ".unreadable"
        internal const val DELIVERED_FOLDER_NAME = ".delivered"
        private const val OUTCOME_PREFIX = "share-"
        internal const val FAILURE_LOG_NAME = ".share-failures.json"
        private const val LOCK_NAME = ".lock"
        private const val PREVIEW_NAME = "preview.json"
        private const val THUMBNAIL_NAME = "thumbnail.jpg"
        private const val MAX_EXTENSION = 5

        private val LOCKS = java.util.concurrent.ConcurrentHashMap<String, Any>()

        private val changes = MutableStateFlow(0L)
        private val failureLogChanges = MutableStateFlow(0L)

        /**
         * Moves whenever what waits in the inbox changes in this process (an item arrived, was filed
         * or dismissed), as the iPhone app's `ShareInbox.didChangeNotification`: De verificat reads it
         * again, and the coordinator follows the share's notice.
         */
        val changed: StateFlow<Long> = changes.asStateFlow()

        /** Moves whenever the share log changes, so „Probleme la primire” and Despre's row read it again. */
        val failureLogChanged: StateFlow<Long> = failureLogChanges.asStateFlow()

        /** Tells this process what waits changed. */
        fun signalChange() {
            changes.value += 1
        }

        /** The kind a MIME type declares, or none. */
        fun kind(mimeType: String): IncomingKind? {
            val type = mimeType.lowercase().substringBefore(';').trim()
            return when {
                type == "application/pdf" -> IncomingKind.PDF
                type.startsWith("image/") && type != "image/*" -> IncomingKind.IMAGE
                type == "text/plain" -> IncomingKind.TEXT
                else -> null
            }
        }

        /** Whether a type says nothing about what the file is: none, plain bytes, or a wildcard. */
        fun saysNothing(mimeType: String?): Boolean {
            val type = mimeType?.lowercase()?.substringBefore(';')?.trim()
            return type.isNullOrEmpty() || type == "application/octet-stream" || type.endsWith("/*")
        }

        /** The verdict for an item of [mimeType]: take, look at its bytes, or leave. */
        fun verdict(mimeType: String?): Verdict {
            if (saysNothing(mimeType)) return Verdict.Look
            return kind(requireNotNull(mimeType))?.let { Verdict.Take(it) } ?: Verdict.Leave
        }

        /** The type a file's name says ("Factura.PDF" is a PDF), or none. */
        fun typeOfName(name: String?): String? {
            val ext = name?.substringAfterLast('.', "")?.lowercase().orEmpty()
            return NAME_TYPES[ext]
        }

        /**
         * What a file is by its first bytes, for a file whose type says nothing: a PDF (its header may
         * follow a little leading junk), a JPEG, PNG, HEIC, GIF, TIFF or WebP picture. None for
         * anything else: text is never guessed from bytes.
         */
        @Suppress("CyclomaticComplexMethod", "MagicNumber")
        fun typeBySniffing(header: ByteArray): String? {
            val bytes = header.copyOf(minOf(header.size, HEADER_LENGTH))
            fun starts(signature: ByteArray, at: Int = 0): Boolean =
                bytes.size >= at + signature.size && signature.indices.all { bytes[at + it] == signature[it] }
            fun ints(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
            val ascii = { text: String -> text.toByteArray(Charsets.US_ASCII) }
            return when {
                starts(ints(0xFF, 0xD8, 0xFF)) -> "image/jpeg"
                starts(ints(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)) -> "image/png"
                starts(ascii("GIF87a")) || starts(ascii("GIF89a")) -> "image/gif"
                starts(ints(0x49, 0x49, 0x2A, 0x00)) || starts(ints(0x4D, 0x4D, 0x00, 0x2A)) -> "image/tiff"
                starts(ascii("RIFF")) && starts(ascii("WEBP"), at = 8) -> "image/webp"
                starts(ascii("ftyp"), at = 4) && bytes.size >= 12 -> {
                    when (String(bytes, 8, 4, Charsets.US_ASCII)) {
                        in HEIC_BRANDS -> "image/heic"
                        in HEIF_BRANDS -> "image/heif"
                        else -> null
                    }
                }
                String(bytes, Charsets.ISO_8859_1).contains("%PDF-") -> "application/pdf"
                else -> null
            }
        }

        /** How many bytes the next file may have: the per-file limit, or what is left of the share's. */
        fun room(sharedSoFar: Long): Long = maxOf(0L, minOf(MAX_FILE_BYTES, MAX_SHARE_BYTES - sharedSoFar))

        /**
         * Copies [source] to [target] a piece at a time ([chunk] bytes), so a large file never sits in
         * memory whole, and stops with [TooLarge] once it passes [limit] bytes. A size the sender
         * states ([statedSize]) is checked before anything is read. A share stopped with „Renunță”
         * ([stop]) stops it between two pieces, and a read the sender is still waiting on is ended by
         * closing it. Nothing is left at [target] when it fails. Returns the bytes copied.
         */
        @Suppress("LongParameterList")
        fun copyStreaming(
            source: InputStream,
            target: File,
            limit: Long,
            statedSize: Long? = null,
            stop: ShareCancellation? = null,
            chunk: Int = CHUNK_LENGTH,
        ): Long {
            stop?.check()
            if (statedSize != null && statedSize > limit) throw TooLarge()
            val closing = stop?.onStop { runCatching { source.close() } }
            try {
                val total = copyPieces(source, target, limit, stop, chunk)
                stop?.check()
                return total
            } catch (
                // Whatever stopped the copy, nothing half-written stays.
                @Suppress("TooGenericExceptionCaught") error: Exception,
            ) {
                target.delete()
                throw if (stop?.isStopped == true) ShareCancellation.Stopped() else error
            } finally {
                closing?.let { stop.forget(it) }
            }
        }

        /** The copy itself: one piece read, one written, checking the limit and „Renunță” between. */
        private fun copyPieces(
            source: InputStream,
            target: File,
            limit: Long,
            stop: ShareCancellation?,
            chunk: Int,
        ): Long {
            var total = 0L
            target.outputStream().use { output ->
                val buffer = ByteArray(chunk)
                var read = 0
                while (read >= 0) {
                    stop?.check()
                    read = source.read(buffer, 0, chunk)
                    if (read > 0) {
                        total += read
                        if (total > limit) throw TooLarge()
                        output.write(buffer, 0, read)
                    }
                }
                output.fd.sync()
            }
            return total
        }

        /** Names are ours, never the sender's, so nothing odd ends up in a path. */
        fun safeName(index: Int, extension: String): String {
            val cleaned = extension.lowercase().filter { it.isLetterOrDigit() }.take(MAX_EXTENSION)
            return "file-${index + 1}" + if (cleaned.isEmpty()) "" else ".$cleaned"
        }

        /**
         * How one share's files become inbox items: every PDF on its own; photos together, as the
         * pages of one document; text together. At most [MAX_FILES] files.
         */
        fun plan(kinds: List<IncomingKind>): List<PlannedItem> {
            val items = mutableListOf<PlannedItem>()
            var imageSlot: Int? = null
            var textSlot: Int? = null
            kinds.take(MAX_FILES).forEachIndexed { index, kind ->
                when (kind) {
                    IncomingKind.PDF -> items += PlannedItem(InboxItem.Payload.PDF, listOf(index))
                    IncomingKind.IMAGE -> imageSlot = joined(items, imageSlot, InboxItem.Payload.IMAGES, index)
                    IncomingKind.TEXT -> textSlot = joined(items, textSlot, InboxItem.Payload.TEXT, index)
                }
            }
            return items
        }

        private fun joined(items: MutableList<PlannedItem>, slot: Int?, payload: InboxItem.Payload, index: Int): Int {
            if (slot != null) {
                items[slot] = items[slot].copy(indices = items[slot].indices + index)
                return slot
            }
            items += PlannedItem(payload, listOf(index))
            return items.lastIndex
        }

        internal fun encode(item: InboxItem): JsonObject = buildJsonObject {
            put("version", JsonPrimitive(item.version))
            put("id", JsonPrimitive(item.id.toString().lowercase()))
            put("receivedAt", JsonPrimitive(MachineText.moment(item.receivedAt)))
            put("payload", JsonPrimitive(item.payload.stored))
            put("files", buildJsonArray { item.files.forEach { add(JsonPrimitive(it)) } })
            item.originalName?.let { put("originalName", JsonPrimitive(it)) }
            put("isPractice", JsonPrimitive(item.isPractice))
            item.capture?.let { put("capture", encode(it)) }
        }

        private fun encode(capture: InboxItem.Capture): JsonObject = buildJsonObject {
            capture.sectionId?.let { put("sectionID", JsonPrimitive(it.toString().lowercase())) }
            put("filesAsPersonalDocument", JsonPrimitive(capture.filesAsPersonalDocument))
            put("flattened", buildJsonArray { capture.flattened.forEach { add(JsonPrimitive(it)) } })
            capture.headedFor?.let { keys ->
                put("headedFor", buildJsonArray { keys.forEach { add(JsonPrimitive(it)) } })
            }
        }

        /** A capture as it was kept: a value that isn't there reads as its default. */
        private fun decodeCapture(obj: JsonObject): InboxItem.Capture = InboxItem.Capture(
            sectionId = obj.text("sectionID")?.let { runCatching { UUID.fromString(it) }.getOrNull() },
            filesAsPersonalDocument = (obj["filesAsPersonalDocument"] as? JsonPrimitive)?.booleanOrNull == true,
            flattened = (obj["flattened"] as? JsonArray).orEmpty().mapNotNull { it.textOrNull() },
            headedFor = (obj["headedFor"] as? JsonArray)?.mapNotNull { it.textOrNull() },
        )

        private fun decode(obj: JsonObject): InboxItem? {
            val id = obj.text("id")?.let { runCatching { UUID.fromString(it) }.getOrNull() } ?: return null
            val receivedAt = obj.text("receivedAt")?.let(MachineText::moment) ?: return null
            val payload = InboxItem.Payload.of(obj.text("payload")) ?: return null
            val files = (obj["files"] as? JsonArray)?.map { it.textOrNull() }
            if (files == null || files.any { it == null }) return null
            return InboxItem(
                id = id,
                receivedAt = receivedAt,
                payload = payload,
                files = files.filterNotNull(),
                sentName = obj.text("originalName"),
                isPractice = (obj["isPractice"] as? JsonPrimitive)?.booleanOrNull == true,
                capture = (obj["capture"] as? JsonObject)?.let { decodeCapture(it) },
                version = (obj["version"] as? JsonPrimitive)?.intOrNull ?: 1,
            )
        }

        private fun JsonObject.text(key: String): String? = this[key]?.textOrNull()

        private fun JsonElement.textOrNull(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

        private fun readJson(file: File) = if (file.isFile) {
            runCatching { MachineText.parseOrNull(file.readText()) }.getOrNull()
        } else {
            null
        }

        /** A file name of the item's own folder: no path, no dot name. */
        private fun isSafe(name: String) = name.isNotEmpty() && !name.contains('/') && !name.startsWith(".")

        private fun header(file: File): ByteArray? = runCatching {
            file.inputStream().use { input ->
                val buffer = ByteArray(HEADER_LENGTH)
                var filled = 0
                while (filled < buffer.size) {
                    val read = input.read(buffer, filled, buffer.size - filled)
                    if (read < 0) break
                    filled += read
                }
                buffer.copyOf(filled)
            }
        }.getOrNull()

        private fun touched(folder: File): Instant? = runCatching {
            val attributes = Files.readAttributes(folder.toPath(), BasicFileAttributes::class.java)
            maxOf(attributes.creationTime().toInstant(), attributes.lastModifiedTime().toInstant())
        }.getOrNull()

        private fun move(from: File, to: File) {
            try {
                Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(from.toPath(), to.toPath())
            }
        }

        private fun writeAtomically(file: File, text: String) {
            val partial = File(file.parentFile, ".${file.name}.part")
            partial.outputStream().use { output ->
                output.write(text.toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            try {
                val options = arrayOf(StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                Files.move(partial.toPath(), file.toPath(), *options)
            } catch (error: IOException) {
                partial.delete()
                throw error
            }
        }

        private val HEIC_BRANDS = setOf("heic", "heix", "hevc", "hevx", "heim", "heis")
        private val HEIF_BRANDS = setOf("mif1", "msf1")

        /** The extension of a picture whose first bytes say nothing. */
        private const val UNKNOWN_PICTURE = "img"

        private val EXTENSIONS = mapOf(
            "application/pdf" to "pdf",
            "image/jpeg" to "jpg",
            "image/png" to "png",
            "image/gif" to "gif",
            "image/tiff" to "tiff",
            "image/webp" to "webp",
            "image/heic" to "heic",
            "image/heif" to "heif",
        )

        private val NAME_TYPES = mapOf(
            "pdf" to "application/pdf",
            "jpg" to "image/jpeg",
            "jpeg" to "image/jpeg",
            "png" to "image/png",
            "gif" to "image/gif",
            "tif" to "image/tiff",
            "tiff" to "image/tiff",
            "webp" to "image/webp",
            "heic" to "image/heic",
            "heif" to "image/heif",
            "txt" to "text/plain",
        )

        /** The extension a received file takes for its type, when it has none of its own. */
        fun extension(mimeType: String?): String? = when (val kind = mimeType?.let(::kind)) {
            null -> null
            IncomingKind.TEXT -> "txt"
            else -> EXTENSIONS[mimeType.lowercase().substringBefore(';').trim()]
                ?: if (kind == IncomingKind.PDF) "pdf" else null
        }
    }
}
