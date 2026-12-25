package com.ar.dosarcusina.app.drafts

import com.ar.dosarcusina.app.phone.JsonFileStore
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.JsonCodec
import com.ar.dosarcusina.core.values.MachineText
import com.ar.dosarcusina.store.PersistenceLog
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * What a form keeps of what the person typed and hasn't saved, so closing the app, the lock coming back
 * or a stop never loses it: one draft per form and record, on this phone only, as the iOS app's
 * `FormDrafts` (ios/DosarCuSina/Services/Drafts/FormDrafts.swift).
 *
 * - **Where:** [directory] in the app's own files, one small JSON file each, never in a `.dosar` backup
 *   and left out of a move to a new phone (`res/xml/data_extraction_rules.xml`).
 * - **What is kept:** only what the form says it keeps ([DraftKept]): never a code typed into a secret
 *   field, card numbers masked as on any save.
 * - **How long:** seven days from its last change ([sweep]), or until it is saved, given up, or its record
 *   goes ([forgetMissing]); „Pornește cu un dosar gol” takes them all ([removeAll]).
 * - **A paper** the form holds (a visit's invoice, „Am rezolvat”'s new document) waits beside its draft in
 *   a folder of its own ([keepPaper]) and goes with it.
 * - **After an update:** a value a form gains later is read with a default ([DraftReader]), so a draft kept
 *   before it still opens; [VERSION] is raised only when an older draft can't be read at all.
 * - **A draft this build can't read** (a newer version's, a file cut short) is dropped without a word.
 */
@Suppress("TooManyFunctions") // One draft, its paper, and all of them: the one place drafts are kept.
class FormDrafts(
    private val directory: File,
    private val log: PersistenceLog,
    private val clock: () -> Instant = Instant::now,
) {
    /** What the record a draft is for is. */
    enum class RecordKind { SECTION, DEADLINE, INBOX_ITEM }

    /** The form a draft belongs to; with [Key.id], the record it was opened for. */
    enum class Form(val raw: String, val record: RecordKind) {
        SECTION_EDIT("sectionEdit", RecordKind.SECTION),
        DOCUMENT_EDIT("documentEdit", RecordKind.SECTION),
        NEW_DEADLINE("newDeadline", RecordKind.SECTION),
        VISIT("visit", RecordKind.SECTION),
        DEADLINE_EDIT("deadlineEdit", RecordKind.DEADLINE),
        COMPLETION("completion", RecordKind.DEADLINE),
        CAPTURE_REVIEW("captureReview", RecordKind.INBOX_ITEM),
    }

    /** Which draft: its form and what it was opened for (a record's id, a deadline's with its cycle). */
    data class Key(val form: Form, val id: String) {
        constructor(form: Form, record: UUID) : this(form, record.toString())

        /** A deadline's „Am rezolvat”, for the cycle the person saw. */
        constructor(form: Form, record: UUID, cycle: CalendarDay) : this(form, "${record}_${cycle.isoString}")

        internal val name: String get() = "${form.raw}-$id"
    }

    /** A draft as it was kept. */
    data class Saved<T>(val startedAt: Instant, val leftOutCode: Boolean, val value: T)

    /** What is there for a form as it opens. */
    sealed interface Found<out T> {
        data object None : Found<Nothing>

        /** A draft is there and can't be read now: it stays, and nothing is kept over it. */
        data object NotNow : Found<Nothing>

        data class Draft<T>(val saved: Saved<T>) : Found<T>
    }

    /** A paper waiting beside its draft: its file, and what the form knew of it. */
    data class Paper(val file: File, val name: String, val contentType: String, val sha256: String)

    // One draft

    /** The draft kept for [key], read with [codec]; one no build of this version can read is removed. */
    fun <T> read(key: Key, codec: JsonCodec<T>): Found<T> {
        val file = file(key)
        if (!file.exists()) return Found.None
        val text = try {
            file.readText()
        } catch (unread: IOException) {
            log.failed("Reading a draft (${key.form.raw})", unread)
            return Found.NotNow
        }
        val saved = MachineText.parseOrNull(text)?.let { saved(DraftReader(it), codec) }
        if (saved == null) remove(key)
        return if (saved == null) Found.None else Found.Draft(saved)
    }

    private fun <T> saved(read: DraftReader, codec: JsonCodec<T>): Saved<T>? {
        if (read.int(VERSION_KEY) != VERSION) return null
        val startedAt = read.moment(STARTED_AT)
        val value = read.value(VALUE, codec)
        return if (startedAt == null || value == null) null else Saved(startedAt, read.flag(LEFT_OUT_CODE), value)
    }

    /**
     * Keeps [value] as [key]'s draft, in place of the one before: all of it or nothing. A form that puts a
     * draft back keeps when it was started ([startedAt]); a new one starts now. Returns when it was started.
     */
    fun <T> write(key: Key, codec: JsonCodec<T>, value: DraftKept<T>, startedAt: Instant? = null): Instant {
        val now = clock()
        val started = startedAt ?: now
        val json = buildJsonObject {
            put(VERSION_KEY, VERSION)
            put(STARTED_AT, MachineText.moment(started))
            put(CHANGED_AT, MachineText.moment(now))
            put(LEFT_OUT_CODE, value.leftOutCode)
            put(VALUE, codec.encode(value.value))
        }
        // One that can't be kept leaves the form as it is: it is only a safety net, and the log says so.
        JsonFileStore.writeJson(file(key), json, log, "Keeping a draft (${key.form.raw})")
        return started
    }

    /** Takes away [key]'s draft and its paper. */
    fun remove(key: Key) {
        file(key).delete()
        removePaper(key)
    }

    /** Takes away every draft of one record of [kind], whichever form it was typed in. */
    fun forget(kind: RecordKind, record: UUID) =
        Form.entries.filter { it.record == kind }.forEach { remove(Key(it, record)) }

    // Its paper

    /**
     * Keeps [input] as the paper of [key]'s draft, in place of the one before: written whole in a folder of
     * its own, then moved into place. Returns whether it is there.
     */
    fun keepPaper(key: Key, input: InputStream, paper: Paper): Boolean {
        val staging = File(directory, "${key.name}-${UUID.randomUUID()}$STAGING")
        val isKept = log.attempt("Keeping a draft's paper (${key.form.raw})") {
            Files.createDirectories(staging.toPath())
            input.use { from -> File(staging, PAPER_FILE).outputStream().use { from.copyTo(it) } }
            val manifest = buildJsonObject {
                put(PAPER_NAME, paper.name)
                put(PAPER_TYPE, paper.contentType)
                put(PAPER_SHA, paper.sha256)
            }
            File(staging, PAPER_MANIFEST).writeText(MachineText.json(manifest))
            removePaper(key)
            Files.move(staging.toPath(), folder(key).toPath(), StandardCopyOption.ATOMIC_MOVE)
        }
        staging.deleteRecursively()
        return isKept
    }

    /** The paper beside [key]'s draft; none when there is none, or it isn't whole. */
    fun paper(key: Key): Paper? {
        val file = File(folder(key), PAPER_FILE)
        val manifest = try {
            File(folder(key), PAPER_MANIFEST).readText().let(MachineText::parseOrNull)?.let(::DraftReader)
        } catch (_: IOException) {
            null
        }
        val sha256 = manifest?.text(PAPER_SHA)
        val type = manifest?.text(PAPER_TYPE)
        if (sha256 == null || type == null || !file.isFile) return null
        return Paper(file, manifest.text(PAPER_NAME).orEmpty(), type, sha256)
    }

    /** Takes away the paper beside [key]'s draft; the draft stays. */
    fun removePaper(key: Key) {
        folder(key).deleteRecursively()
    }

    // All of them

    /**
     * What goes as the app starts: drafts past their seven days, those whose record isn't in the binder any
     * more, papers whose draft has gone and what a write cut short left. [existing] gives the ids there are
     * of a kind of record, or null when it can't be told now, which leaves its drafts.
     */
    fun tidy(existing: (RecordKind) -> Set<UUID>?) {
        sweep()
        forgetMissing(existing)
        sweepPapers()
    }

    /** Removes the drafts not changed for [KEPT_FOR]. */
    fun sweep() {
        val now = clock()
        for (file in drafts()) {
            // What can't be read now is judged by when its file was written.
            val changedAt = runCatching { MachineText.parseOrNull(file.readText()) }.getOrNull()
                ?.let { DraftReader(it).moment(CHANGED_AT) } ?: Instant.ofEpochMilli(file.lastModified())
            if (Duration.between(changedAt, now) >= KEPT_FOR) removeNamed(file.name.removeSuffix(JSON))
        }
    }

    /** Removes the drafts whose record is gone, and those that name none ([existing] as in [tidy]). */
    fun forgetMissing(existing: (RecordKind) -> Set<UUID>?) {
        val known = RecordKind.entries.associateWith(existing)
        for (file in drafts()) {
            val name = file.name.removeSuffix(JSON)
            val form = Form.entries.firstOrNull { name.startsWith("${it.raw}-") }
            val record = form?.let { recordOf(name.removePrefix("${it.raw}-")) }
            val isThere = when {
                form == null || record == null -> false
                else -> known[form.record]?.contains(record) ?: true
            }
            if (!isThere) removeNamed(name)
        }
    }

    private fun sweepPapers() {
        val now = clock()
        for (folder in directory.listFiles().orEmpty().filter { it.isDirectory }) {
            val draft = File(directory, folder.name.removeSuffix(PAPER) + JSON)
            val hasDraft = folder.name.endsWith(PAPER) && draft.exists()
            val untouchedFor = Duration.between(Instant.ofEpochMilli(folder.lastModified()), now)
            // A paper is written before its draft may be: only one left alone for a while has none.
            if (!hasDraft && untouchedFor >= PAPER_ALONE_FOR) folder.deleteRecursively()
        }
    }

    /** Takes every draft and its paper away („Pornește cu un dosar gol”). */
    fun removeAll() {
        directory.deleteRecursively()
    }

    private fun drafts(): List<File> =
        directory.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(JSON) }

    private fun removeNamed(name: String) {
        File(directory, name + JSON).delete()
        File(directory, name + PAPER).deleteRecursively()
    }

    private fun file(key: Key) = File(directory, key.name + JSON)

    private fun folder(key: Key) = File(directory, key.name + PAPER)

    companion object {
        /** How long a draft waits after its last change. */
        val KEPT_FOR: Duration = Duration.ofDays(7)

        /** How long a paper may be there before its draft: longer than any write takes. */
        private val PAPER_ALONE_FOR: Duration = Duration.ofHours(1)

        const val VERSION = 1
        private const val UUID_LENGTH = 36
        private const val JSON = ".json"
        private const val PAPER = ".paper"
        private const val STAGING = ".staging"
        private const val PAPER_FILE = "paper"
        private const val PAPER_MANIFEST = "paper.json"
        private const val PAPER_NAME = "name"
        private const val PAPER_TYPE = "contentType"
        private const val PAPER_SHA = "sha256"
        private const val VERSION_KEY = "version"
        private const val STARTED_AT = "startedAt"
        private const val CHANGED_AT = "changedAt"
        private const val LEFT_OUT_CODE = "leftOutCode"
        private const val VALUE = "value"

        /** The record a key's [id] starts with; none when it names none. */
        private fun recordOf(id: String): UUID? =
            id.take(UUID_LENGTH).takeIf { it.length == UUID_LENGTH }
                ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
    }
}

/** What a form keeps of its value: codes left out ([leftOutCode] when one was typed), card numbers masked. */
data class DraftKept<T>(val value: T, val leftOutCode: Boolean = false)
