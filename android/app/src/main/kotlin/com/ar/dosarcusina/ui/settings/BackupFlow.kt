package com.ar.dosarcusina.ui.settings

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.ar.dosarcusina.app.BuildConfig
import com.ar.dosarcusina.app.graph.AppPlaces
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.security.codes.BackupCodes
import com.ar.dosarcusina.app.security.codes.CodeVault
import com.ar.dosarcusina.app.share.ShareInbox
import com.ar.dosarcusina.app.wording.AppFieldFormatter
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.archive.ArchiveEncryption
import com.ar.dosarcusina.archive.ArchiveError
import com.ar.dosarcusina.archive.ArchiveFileSource
import com.ar.dosarcusina.archive.ArchiveImportMode
import com.ar.dosarcusina.archive.ArchiveImportResult
import com.ar.dosarcusina.archive.ArchiveSummary
import com.ar.dosarcusina.archive.CodeCarrying
import com.ar.dosarcusina.archive.DosarArchiveFormat
import com.ar.dosarcusina.archive.DosarZipEngine
import com.ar.dosarcusina.archive.DossierArchiveService
import com.ar.dosarcusina.archive.DossierArchiveWriter
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.ds.DSValidation
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID

/** Validation for an optional backup password when exporting a `.dosar` archive. */
data class BackupPasswordRule(val password: String, val repeated: String) {
    val isReady: Boolean
        get() = password.length >= ArchiveEncryption.MINIMUM_PASSWORD_LENGTH && password == repeated

    val passwordValidation: DSValidation
        get() = if (password.isNotEmpty() && password.length < ArchiveEncryption.MINIMUM_PASSWORD_LENGTH) {
            DSValidation.Invalid(
                Word.app(
                    "Parola are cel puțin %lld caractere.",
                    Word.count(ArchiveEncryption.MINIMUM_PASSWORD_LENGTH),
                ).written(),
            )
        } else {
            DSValidation.Valid
        }

    val repeatValidation: DSValidation
        get() = if (repeated.isNotEmpty() && repeated != password) {
            DSValidation.Invalid(Word.app("Parolele nu se potrivesc.").written())
        } else {
            DSValidation.Valid
        }
}

/** Plain-language summary and warnings for `.dosar` backups. */
object BackupWording {
    fun summary(summary: ArchiveSummary): String {
        val day = DosarFormat.day(DosarCalendar.day(summary.exportedAt))
        val counts = AppFieldFormatter.formatList(
            listOf(
                Word.app("%lld secțiuni", Word.count(summary.counts.assets)).written(),
                Word.app("%lld termene", Word.count(summary.counts.obligations)).written(),
                Word.app("%lld documente", Word.count(summary.counts.attachments)).written(),
            ),
        )
        return Word.app("Copia e din %@ și are %@.", Word.text(day), Word.text(counts)).written()
    }

    /**
     * Under the password sheet's first words, while the phone keeps codes closed ([count] of them):
     * a backup carries them closed, and they open on no other phone until the recovery code opens
     * them here. None when there are none.
     */
    @Suppress("MaxLineLength")
    fun closedHere(count: Int): String? = Word.app(
        "%lld coduri sunt închise pe acest telefon și nu se vor deschide pe altul. Deschide-le întâi cu codul de recuperare, din Setări › Protecție.",
        Word.count(count),
    ).written().takeIf { count > 0 }

    /**
     * What „Înlocuiește tot” does, said before it is chosen: that a copy of the binder is kept first, and
     * where; and how many codes go with the sections the backup doesn't have (the kept copy holds them).
     */
    @Suppress("MaxLineLength")
    fun replaceWarning(codesGoing: Int = 0): String {
        val warning = Word.app(
            "Dacă alegi „Înlocuiește”, ce ai acum pe telefon se șterge și rămâne doar ce e în copie. Înainte păstrez o copie a dosarului de acum, în Setări › iCloud și copii de siguranță.",
        ).written()
        if (codesGoing <= 0) return warning
        val codes = Word.app(
            "%lld coduri sunt în secțiuni pe care copia nu le are; rămân doar în copia păstrată acum.",
            Word.count(codesGoing),
        ).written()
        return "$warning $codes"
    }

    /**
     * After a backup is put back: what it brought, the sections whose place couldn't be used, and the
     * codes it carried that didn't come in (another phone's key, a section that isn't there), the
     * phone's own having stayed.
     */
    fun result(result: ArchiveImportResult): String {
        val base = Word.app(
            "Copia e pusă înapoi. Noi: %lld. Actualizate: %lld.",
            Word.count(result.inserted),
            Word.count(result.updated),
        ).written()
        val moved = Word.app(
            "%lld secțiuni nu și-au găsit locul din copie și sunt acum direct în dosar.",
            Word.count(result.movedToTop),
        ).written().takeIf { result.movedToTop > 0 }
        val codes = Word.app(
            "%lld coduri din copie nu au intrat în dosar; ce aveai pe telefon a rămas.",
            Word.count(result.codesNotBack),
        ).written().takeIf { result.codesNotBack > 0 }
        return listOfNotNull(base, moved, codes).joinToString(" ")
    }
}

/**
 * Safety copies kept locally before destructive replace or reset (`places.keptCopies`), keeping the
 * newest [MAX_KEPT] copies.
 */
object KeptCopies {
    const val MAX_KEPT: Int = 3
    private const val PREFIX = "dosar-siguranta-"
    private const val SUFFIX = ".dosar"
    private val TIMESTAMP_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC)

    fun list(folder: File): List<File> =
        folder.listFiles()
            ?.filter { it.isFile && it.name.endsWith(SUFFIX) }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()

    fun keptAt(file: File): Instant? =
        file.takeIf { it.isFile }?.lastModified()?.takeIf { it > 0L }?.let(Instant::ofEpochMilli)

    /** A copy of the binder as it is, its codes sealed as they are kept, never opened: it stays on the phone. */
    fun saveSafetyCopy(binder: OpenBinder, folder: File, now: Instant = Instant.now()): File {
        folder.mkdirs()
        val name = "$PREFIX${TIMESTAMP_FORMAT.format(now)}-${UUID.randomUUID().toString().take(SHORT_ID)}$SUFFIX"
        val target = File(folder, name)
        binder.archiveService.export(
            target,
            password = null,
            appVersion = BuildConfig.VERSION_NAME,
            codes = CodeCarrying.AsKept,
        )
        trim(folder)
        return target
    }

    fun trim(folder: File) {
        val sorted = list(folder)
        sorted.drop(MAX_KEPT).forEach { it.delete() }
    }

    private const val SHORT_ID = 6
}

/** Pure state and transitions for `.dosar` backup export and import. */
object BackupOperations {
    const val EXPORT_MIME_TYPE: String = "application/octet-stream"
    const val OPEN_MIME_TYPE: String = "*/*"
    const val BACKUPS_PROVIDER_BUCKET: String = "backups"

    enum class PasswordAsked { FIRST, WRONG, NOTHING_TYPED }

    data class LockedFile(val file: File, val asked: PasswordAsked = PasswordAsked.FIRST)

    /** A backup read and offered to put back; [codesGoing]: the codes in sections it doesn't have. */
    data class PendingImport(
        val file: File,
        val password: String?,
        val summary: ArchiveSummary,
        val codesGoing: Int = 0,
    )

    sealed interface InspectOutcome {
        data class Ready(val pending: PendingImport) : InspectOutcome
        data class NeedsPassword(val locked: LockedFile) : InspectOutcome
        data class Failed(val message: String) : InspectOutcome
    }

    fun exportFileName(now: Instant = Instant.now()): String {
        val day = DosarCalendar.day(now)
        return "DosarCuSina-$day.dosar"
    }

    /** Takes away a copy made for saving or sending, with the folder of its own it was written in. */
    fun discardExport(file: File) {
        val folder = file.parentFile
        if (folder != null && folder.name.startsWith(EXPORT_PREFIX)) folder.deleteRecursively() else file.delete()
    }

    /** How writing a made copy into the place the person chose ended. */
    sealed interface SavedCopy {
        data object Saved : SavedCopy

        /** The copy made was gone before the choice came back ([EXPORT_KEPT_FOR] had passed). */
        data object CopyGone : SavedCopy

        data class Failed(val error: Throwable) : SavedCopy
    }

    /**
     * Writes the copy [made] into [uri], the file the picker made where the person chose, then lets
     * the copy go. A copy that can't go into it (no longer here, or the write failed) takes the
     * picker's file away again: never an empty .dosar that looks like a backup.
     */
    suspend fun saveCopyInto(context: Context, uri: Uri, made: File?): SavedCopy = withContext(Dispatchers.IO) {
        val copy = made?.takeIf(File::exists)
        if (copy == null) {
            removeChosenFile(context, uri)
            return@withContext SavedCopy.CopyGone
        }
        val saved = runCatching {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                copy.inputStream().use { input -> input.copyTo(out) }
            } ?: error("The picker's file can't be written")
        }
        discardExport(copy)
        saved.fold(
            onSuccess = { SavedCopy.Saved },
            onFailure = { error ->
                removeChosenFile(context, uri)
                SavedCopy.Failed(error)
            },
        )
    }

    /** Takes away the file the picker made for a copy that didn't go into it. */
    private fun removeChosenFile(context: Context, uri: Uri) {
        runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
    }

    /** How long a copy made for saving or sending is kept for the person's choice of where it goes. */
    val EXPORT_KEPT_FOR: Duration = Duration.ofHours(1)
    internal const val EXPORT_PREFIX = "export-"
    internal const val IMPORT_PREFIX = "import-"
    internal const val EXPORT_SUFFIX = ".dosar"

    /**
     * How a backup carries the binder's codes, settled before anything of it is written: one with a
     * password carries them opened, the phone's unlock asked once for all of them ([open]), which stands
     * for the backup's own question ([confirm]); one without a password carries none and opens none, and
     * asks only the backup's question. None when the person didn't confirm: no backup is made. Codes a
     * passing refusal of the phone's keys left closed stop the backup ([CodesDidNotOpen]): never one made
     * with codes that should have opened and would open on no other phone.
     */
    suspend fun carrying(
        binder: OpenBinder,
        password: String?,
        open: suspend (List<String>) -> BackupCodes,
        confirm: suspend () -> Boolean,
    ): CodeCarrying? {
        val codes = if (password == null) {
            emptyList()
        } else {
            withContext(Dispatchers.IO) { binder.archiveService.codesKept() }
        }
        if (codes.isEmpty()) return CodeCarrying.LeftOut.takeIf { confirm() }
        return when (val opened = open(codes)) {
            BackupCodes.NotAuthenticated -> null
            BackupCodes.TryAgain -> throw CodesDidNotOpen()
            is BackupCodes.Opened -> CodeCarrying.Opened(opened.codes).takeIf { opened.asked || confirm() }
        }
    }

    /**
     * How many of the binder's codes are closed on this phone ([CodeVault.Backups.closedHere]). The
     * note it gives is only extra: a count that can't be read is none, and the sheet opens without it.
     */
    suspend fun codesClosedHere(binder: OpenBinder): Int = runCatching {
        withContext(Dispatchers.IO) {
            (binder.sealer as? CodeVault)?.backups?.closedHere(binder.archiveService.codesKept()) ?: 0
        }
    }.getOrElse { failure -> if (failure is CancellationException) throw failure else 0 }

    /** The codes didn't open just now, for something passing: no backup is made, trying again may open them. */
    class CodesDidNotOpen : Exception("The codes didn't open just now")

    /**
     * Writes the whole binder for „Trimite” or „Salvează pe telefon”, in a folder of its own in the
     * backups folder and under the name the person sees where it goes ([exportFileName]): the app it
     * is sent to reads the file's own name. A copy that isn't finished goes, folder and all. The codes go
     * as [codes] says ([carrying]).
     */
    suspend fun exportToBackupsCache(
        binder: OpenBinder,
        places: AppPlaces,
        password: String?,
        now: Instant = Instant.now(),
        codes: CodeCarrying = CodeCarrying.LeftOut,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val folder = File(places.backups, "$EXPORT_PREFIX${UUID.randomUUID()}")
            folder.mkdirs()
            val out = File(folder, exportFileName(now))
            var succeeded = false
            try {
                binder.archiveService.export(out, password, BuildConfig.VERSION_NAME, codes)
                succeeded = true
                out
            } finally {
                if (!succeeded) discardExport(out)
            }
        }
    }

    suspend fun inspectWithService(
        binder: OpenBinder,
        file: File,
        password: String?,
    ): InspectOutcome = withContext(Dispatchers.IO) {
        try {
            val summary = ArchiveFileSource(file).use { source ->
                binder.archiveService.inspect(source, password)
            }
            // The codes kept in sections the backup doesn't have; none when it isn't known which it has.
            val codesGoing = summary.sectionIds?.let { sections ->
                binder.archiveService.codesBySection().filterKeys { it !in sections }.values.sum()
            } ?: 0
            InspectOutcome.Ready(PendingImport(file, password, summary, codesGoing))
        } catch (error: ArchiveError) {
            when (error) {
                ArchiveError.NeedsPassword ->
                    InspectOutcome.NeedsPassword(LockedFile(file, PasswordAsked.FIRST))
                ArchiveError.WrongPassword ->
                    InspectOutcome.NeedsPassword(LockedFile(file, PasswordAsked.WRONG))
                ArchiveError.NoPasswordTyped ->
                    InspectOutcome.NeedsPassword(LockedFile(file, PasswordAsked.NOTHING_TYPED))
                else -> {
                    file.delete()
                    InspectOutcome.Failed(SaveFailureWording.message(error, formKept = false))
                }
            }
        } catch (@Suppress("TooGenericExceptionCaught") error: Exception) {
            file.delete()
            InspectOutcome.Failed(SaveFailureWording.message(error, formKept = false))
        }
    }

    suspend fun importPending(
        binder: OpenBinder,
        places: AppPlaces,
        pending: PendingImport,
        mode: ArchiveImportMode,
        keepSafetyCopy: Boolean = true,
    ): Result<ArchiveImportResult> = withContext(Dispatchers.IO) {
        runCatching {
            if (mode == ArchiveImportMode.REPLACE && keepSafetyCopy) {
                KeptCopies.saveSafetyCopy(binder, places.keptCopies)
            }
            places.backups.mkdirs()
            val result = ArchiveFileSource(pending.file).use { source ->
                binder.archiveService.importArchive(
                    source = source,
                    password = pending.password,
                    mode = mode,
                    staging = places.backups,
                )
            }
            binder.refreshSnapshot()
            result
        }.also {
            if (pending.file.parentFile == places.backups) {
                pending.file.delete()
            }
        }
    }

    /**
     * Copies a backup to be read from [open] (the file picked in Setări, or one another app opened)
     * into the backups folder, a piece at a time ([ShareInbox.copyStreaming]): never whole into
     * memory, and never more than a backup can be ([DosarArchiveFormat.largestFile]); a file larger
     * is too large to open on this phone, said as the reader says it of an archive past its limits
     * (the iOS app's `sizeLimitExceeded`). The copy goes when the flow ends:
     * read in vain, put back, or left with „Nu acum”.
     */
    suspend fun stageBackup(places: AppPlaces, open: () -> InputStream?): Result<File> =
        copyIntoStaging(places) { staged ->
            val input = open() ?: throw FileNotFoundException("The file wasn't handed over")
            try {
                input.use { ShareInbox.copyStreaming(it, staged, DosarArchiveFormat.largestFile) }
            } catch (
                // Larger than any backup: too large to open here, as the reader says of an archive past its limits.
                @Suppress("SwallowedException") tooLarge: ShareInbox.TooLarge,
            ) {
                throw DosarZipEngine.ZipError.SizeLimitExceeded
            }
        }

    suspend fun copyIntoStaging(places: AppPlaces, copyBlock: (File) -> Unit): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                places.backups.mkdirs()
                val staged = File(places.backups, "$IMPORT_PREFIX${UUID.randomUUID()}$EXPORT_SUFFIX")
                var succeeded = false
                try {
                    copyBlock(staged)
                    succeeded = true
                    staged
                } finally {
                    if (!succeeded) staged.delete()
                }
            }
        }
}

/**
 * What backups leave in the app's folders, removed at launch (the iOS app's `BackupFiles`): the
 * names [BackupOperations] gives what it writes, read back.
 */
object BackupLeftovers {
    /**
     * What a backup step of an earlier run left, at launch before any step of this run (the iOS
     * app's `BackupFiles.removeLeftovers`): the working copies of backups being brought in and the
     * folders their documents' files are read into ([BackupOperations.stageBackup],
     * [DossierArchiveService.isStagingFolder]), which only the run that made them reads; a backup
     * whose writing stopped part way ([DossierArchiveWriter.isUnfinished]), in the backups folder
     * or among the copies kept before replacing ([keptCopies]); and the copies made for saving or
     * sending once [BackupOperations.EXPORT_KEPT_FOR] has passed ([removeLeftoverExports]).
     */
    fun removeLeftovers(backups: File, keptCopies: File, now: Instant) {
        backups.listFiles().orEmpty()
            .filter { isLeftover(it.name) }
            .forEach { it.deleteRecursively() }
        keptCopies.listFiles().orEmpty()
            .filter { it.isFile && DossierArchiveWriter.isUnfinished(it.name) }
            .forEach { it.delete() }
        removeLeftoverExports(backups, now)
    }

    /**
     * Removes the copies made for „Trimite” or „Salvează pe telefon” that an earlier run left in the
     * backups folder (the whole binder, maybe without a password), once
     * [BackupOperations.EXPORT_KEPT_FOR] has passed since each was written: long enough for the
     * person to choose where a copy goes even when the phone lets the app go meanwhile, so the copy
     * is still there when their choice comes back. Each copy is a folder of its own
     * ([BackupOperations.exportToBackupsCache]); a copy an earlier version wrote is a file.
     */
    fun removeLeftoverExports(backups: File, now: Instant) {
        backups.listFiles().orEmpty()
            .filter { isExportCopy(it) }
            .filter { Duration.between(Instant.ofEpochMilli(it.lastModified()), now) > keptFor }
            .forEach { it.deleteRecursively() }
    }

    private val keptFor: Duration get() = BackupOperations.EXPORT_KEPT_FOR

    /** What an import or a backup being written leaves in the backups folder, never a finished copy. */
    private fun isLeftover(name: String): Boolean =
        isImportCopy(name) || DossierArchiveService.isStagingFolder(name) || DossierArchiveWriter.isUnfinished(name)

    /** A working copy of a backup being brought in ([BackupOperations.stageBackup]). */
    private fun isImportCopy(name: String): Boolean =
        name.startsWith(BackupOperations.IMPORT_PREFIX) && name.endsWith(BackupOperations.EXPORT_SUFFIX)

    /** A copy made for saving or sending: a folder of its own, or a file an earlier version wrote. */
    private fun isExportCopy(file: File): Boolean =
        file.name.startsWith(BackupOperations.EXPORT_PREFIX) &&
            (file.isDirectory || file.name.endsWith(BackupOperations.EXPORT_SUFFIX))
}
