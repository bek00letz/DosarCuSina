package com.ar.dosarcusina.app.wording

import com.ar.dosarcusina.app.capture.CaptureInput
import com.ar.dosarcusina.archive.ArchiveError
import com.ar.dosarcusina.archive.DosarZipEngine
import com.ar.dosarcusina.core.urgency.DuePrecision
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.capture.CaptureFilingError
import com.ar.dosarcusina.store.locks.LockLowering
import com.ar.dosarcusina.store.obligations.ObligationActionError
import com.ar.dosarcusina.store.sections.AssetActionError
import com.ar.dosarcusina.store.security.SecretFieldError

/**
 * Plain Romanian messages when saving or importing fails, matching the iOS app's `SaveFailure`
 * (`ios/DosarCuSina/Views/Shell/ShellSupport.swift`) and domain error descriptions.
 */
object SaveFailureWording {
    fun message(error: Throwable, formKept: Boolean = true): String {
        val domain = domainMessage(error)
        val result = if (domain != null) {
            domain
        } else {
            val base = if (isOutOfSpace(error)) {
                Word.app("Telefonul nu mai are spațiu liber. Eliberează puțin spațiu, apoi încearcă din nou.").written()
            } else {
                Word.app("Nu am putut salva. Încearcă din nou; dacă tot nu merge, repornește aplicația.").written()
            }
            if (formKept) "$base ${Word.app("Ce ai completat e încă aici.").written()}" else base
        }
        return result
    }

    fun domainMessage(error: Throwable): String? = when (error) {
        is ObligationActionError -> obligationMessage(error)
        is AssetActionError -> assetMessage(error)
        is SecretFieldError -> secretMessage(error)
        is ArchiveError -> archiveMessage(error)
        is DosarZipEngine.ZipError -> zipMessage(error)
        // A picked file too large, or text too long or not UTF-8, already says why in its words.
        is CaptureInput.InputError -> error.message
        is CaptureFilingError.Locked ->
            Word.app("Secțiunea e protejată. Deschide-o cu Face ID sau cu codul, apoi salvează.").written()
        // A lock goes off only once the person confirms it is them; nothing changed.
        is LockLowering.Needed ->
            Word.app("Protecția a rămas pornită. Ca s-o oprești, confirmă că ești tu.").written()
        else -> null
    }

    fun obligationMessage(error: ObligationActionError): String = when (error) {
        is ObligationActionError.NotActive ->
            Word.app("Termenul e pus pe pauză sau încheiat. Pornește-l din nou mai întâi.").written()
        is ObligationActionError.MissingFirstDueDate ->
            Word.app("Alege data primului termen.").written()
        is ObligationActionError.NotPersonsOwn ->
            Word.app("Numele și cât de important e vin din categoria lui, așa că rămân cum sunt.").written()
        is ObligationActionError.MissingTitle ->
            Word.app("Scrie ce trebuie făcut, apoi salvează.").written()
        is ObligationActionError.CycleClosed -> Word.app(
            "Termenul a fost bifat între timp, dintr-o notificare, din widget sau de pe alt dispozitiv. " +
                "N-am salvat nimic, iar următorul termen a rămas cum era.",
        ).written()
        is ObligationActionError.NewDayHasPassed -> newDayHasPassed(error.precision)
    }

    /** Under a new end that has passed: pick a later day, or this month or a later one. */
    fun newDayHasPassed(precision: DuePrecision): String = when (precision) {
        DuePrecision.DAY -> Word.app("Alege o zi de după azi. Data aceasta a trecut deja.").written()
        DuePrecision.MONTH -> Word.app("Alege luna aceasta sau una de după ea. Luna aleasă a trecut deja.").written()
    }

    fun assetMessage(error: AssetActionError): String = when (error) {
        is AssetActionError.WouldCreateLoop ->
            Word.app("Nu poți pune un element sub unul care e deja sub el.").written()
        is AssetActionError.MissingDestination ->
            Word.app("Locul ales nu mai există. Alege altul.").written()
        is AssetActionError.MissingName ->
            Word.app("Scrie numele persoanei.").written()
    }

    @Suppress("MaxLineLength") // Long Romanian String Catalog keys must remain single literals for UiWordsTest.
    fun secretMessage(error: SecretFieldError): String = when (error) {
        is SecretFieldError.KeyUnavailable ->
            Word.app("Codul nu s-a putut păstra în siguranță pe acest telefon. Încearcă din nou peste puțin timp.")
                .written()
        is SecretFieldError.ClosedHere -> Word.app(
            "Codurile secrete sunt închise pe acest telefon. Deschide-le din Setări › Protecție, apoi salvează.",
        ).written()
        is SecretFieldError.Newer -> Word.app(
            "Codurile secrete au fost salvate de o versiune mai nouă a aplicației. Actualizează aplicația ca să le deschizi.",
        ).written()
        is SecretFieldError.Unreadable -> Word.app(
            "Codul a fost scris pe alt dispozitiv. Deschide aplicația pe el, apoi încearcă din nou aici peste câteva minute. Dacă tot nu se deschide, pornește Parole în iCloud pe ambele, din Configurări.",
        ).written()
        is SecretFieldError.NotSealed ->
            Word.app("Nu am putut salva. Încearcă din nou; dacă tot nu merge, repornește aplicația.").written()
    }

    fun archiveMessage(error: ArchiveError): String = when (error) {
        ArchiveError.NotADossier ->
            Word.app("Fișierul nu e o copie de siguranță Dosar cu Șină. Alege fișierul .dosar făcut din Setări.")
                .written()
        is ArchiveError.UnsupportedVersion -> Word.app(
            "Copia de siguranță a fost făcută de o versiune mai nouă a aplicației. " +
                "Actualizează aplicația și încearcă din nou.",
        ).written()
        is ArchiveError.MissingFile ->
            Word.app("Copia de siguranță e incompletă: îi lipsește o parte. Fă copia din nou și încearcă iar.")
                .written()
        is ArchiveError.ChecksumMismatch, is ArchiveError.UnreadableFile ->
            Word.app("O parte din copia de siguranță e deteriorată. Fă copia din nou și încearcă iar.").written()
        is ArchiveError.UnlistedFile -> Word.app(
            "Copia de siguranță conține un fișier pe care aplicația nu l-a pus acolo. " +
                "Fă copia din nou din aplicație.",
        ).written()
        is ArchiveError.BrokenReference ->
            Word.app("Datele din copia de siguranță nu se potrivesc între ele. Fă copia din nou și încearcă iar.")
                .written()
        ArchiveError.NeedsPassword ->
            Word.app("Copia e protejată cu o parolă. Scrie parola cu care a fost făcută.").written()
        ArchiveError.WrongPassword ->
            Word.app("Parola nu deschide copia. Verifică literele mari și mici și încearcă din nou.").written()
        ArchiveError.Incomplete -> Word.app(
            "Copia nu a ajuns întreagă: fișierul se oprește înainte de capăt. " +
                "Ia-l din nou de unde l-ai păstrat și încearcă iar.",
        ).written()
        ArchiveError.NoPasswordTyped ->
            Word.app("Nu ai scris nicio parolă. Scrie parola cu care a fost făcută copia.").written()
        is ArchiveError.DocumentTooLarge -> Word.app(
            "„%@” e prea mare pentru o copie de siguranță. " +
                "Scoate-l din dosar și păstrează-l în altă parte, apoi fă copia din nou.",
            Word.text(error.title),
        ).written()
        is ArchiveError.PhotoTooLarge -> Word.app(
            "Poza secțiunii „%@” e prea mare pentru o copie de siguranță. Pune o poză mai mică, apoi fă copia din nou.",
            Word.text(error.name),
        ).written()
    }

    /**
     * What went wrong reading or writing a backup's zip, each with what to do: the iOS app's
     * `DosarZipEngine.ZipError.errorDescription`, case for case, never a path inside the archive.
     */
    @Suppress("MaxLineLength", "CyclomaticComplexMethod") // One catalog sentence per case, as iOS words them.
    fun zipMessage(error: DosarZipEngine.ZipError): String = when (error) {
        DosarZipEngine.ZipError.InvalidZipArchive, DosarZipEngine.ZipError.EndOfCentralDirectoryNotFound ->
            Word.app("Fișierul nu e o copie de siguranță întreagă. Fă copia din nou și încearcă iar.").written()
        is DosarZipEngine.ZipError.UnsupportedCompressionMethod -> Word.app(
            "Copia de siguranță e scrisă într-un fel pe care aplicația nu îl citește. Actualizează aplicația și încearcă din nou.",
        ).written()
        is DosarZipEngine.ZipError.CrcMismatch, is DosarZipEngine.ZipError.FileCorrupted ->
            Word.app("O parte din copia de siguranță e deteriorată. Fă copia din nou și încearcă iar.").written()
        is DosarZipEngine.ZipError.UnsafeEntryPath ->
            Word.app("Copia de siguranță conține un fișier cu un nume nepermis. Fă copia din nou din aplicație.").written()
        is DosarZipEngine.ZipError.DuplicateEntry ->
            Word.app("Copia de siguranță conține de două ori același fișier. Fă copia din nou din aplicație.").written()
        DosarZipEngine.ZipError.SizeLimitExceeded ->
            Word.app("Copia de siguranță e prea mare pentru a fi deschisă pe acest telefon.").written()
        DosarZipEngine.ZipError.UnpacksTooLarge -> Word.app(
            "Copia de siguranță ar ocupa prea mult loc pe telefon odată deschisă. Fă copia din nou din aplicație și încearcă iar.",
        ).written()
        DosarZipEngine.ZipError.OverlappingEntries -> Word.app(
            "Copia de siguranță nu e scrisă cum o scrie aplicația: fișierele din ea se suprapun. Fă copia din nou din aplicație și încearcă iar.",
        ).written()
        DosarZipEngine.ZipError.TooManyFilesToWrite -> Word.app(
            "Dosarul are prea multe fișiere pentru o singură copie. Șterge documentele de care nu mai ai nevoie, apoi încearcă din nou.",
        ).written()
        DosarZipEngine.ZipError.TooLargeToWrite -> Word.app(
            "Dosarul e prea mare pentru o singură copie. Șterge documentele mari de care nu mai ai nevoie, apoi încearcă din nou.",
        ).written()
        is DosarZipEngine.ZipError.FileTooLargeToWrite -> Word.app(
            "Un document e prea mare pentru o copie. Scoate-l din dosar și păstrează-l în altă parte, apoi încearcă din nou.",
        ).written()
        DosarZipEngine.ZipError.ZlibError -> Word.app(
            "Copia de siguranță nu s-a putut deschide. Fișierul pare deteriorat; fă copia din nou și încearcă iar.",
        ).written()
    }

    private val SPACE_ERROR_TOKENS = listOf("enospc", "no space left", "sqlite_full", "disk full")

    private fun isOutOfSpace(error: Throwable): Boolean {
        var current: Throwable? = error
        while (current != null) {
            val msg = current.message?.lowercase().orEmpty()
            if (SPACE_ERROR_TOKENS.any { it in msg }) return true
            current = current.cause
        }
        return false
    }
}
