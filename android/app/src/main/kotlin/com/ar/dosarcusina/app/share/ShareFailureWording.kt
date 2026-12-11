package com.ar.dosarcusina.app.share

import com.ar.dosarcusina.core.wording.Word

/**
 * Plain-Romanian wording for [ShareFailure], matching iOS `ShareFailureWording.swift` with
 * Android-adapted overrides generated via `shared/strings/android-differs.json`.
 */
object ShareFailureWording {
    fun title(failure: ShareFailure, count: Int = 1): String = when (failure) {
        ShareFailure.STILL_IN_CLOUD, ShareFailure.OFFLINE ->
            Word.shared("Cele %lld fișiere sunt încă în iCloud", Word.count(count)).written()
        ShareFailure.NO_ROOM ->
            Word.shared("Nu mai e loc pe telefon").written()
        ShareFailure.NO_ACCESS ->
            Word.shared("Nu pot deschide cele %lld fișiere", Word.count(count)).written()
        ShareFailure.TOO_LARGE ->
            Word.shared("Cele %lld fișiere sunt prea mari", Word.count(count)).written()
        ShareFailure.NOT_HANDED_OVER, ShareFailure.COULD_NOT_COPY ->
            Word.shared("Cele %lld fișiere nu s-au trimis", Word.count(count)).written()
        ShareFailure.INBOX_UNAVAILABLE ->
            Word.shared("Nu am unde să pun cele %lld fișiere", Word.count(count)).written()
        ShareFailure.UNSUPPORTED_TYPE ->
            Word.shared("Nu pot primi cele %lld fișiere", Word.count(count)).written()
        ShareFailure.OVER_FILE_LIMIT ->
            Word.shared("%lld fișiere au rămas pe dinafară", Word.count(count)).written()
    }

    fun advice(failure: ShareFailure, count: Int = 1): String = when (failure) {
        ShareFailure.STILL_IN_CLOUD -> Word.shared(
            "Nu am putut descărca cele %lld fișiere acum. Deschide-le o dată în Fișiere, apoi trimite-le din nou.",
            Word.count(count),
        ).written()
        ShareFailure.OFFLINE -> Word.shared(
            "Ca să descarc cele %lld fișiere, telefonul are nevoie de internet. " +
                "Conectează-te, apoi trimite-le din nou.",
            Word.count(count),
        ).written()
        ShareFailure.NO_ROOM -> Word.shared(
            "Fă loc din Configurări › General › Spațiu iPhone, apoi trimite cele %lld fișiere din nou.",
            Word.count(count),
        ).written()
        ShareFailure.NO_ACCESS -> Word.shared(
            "Aplicația din care ai trimis cele %lld fișiere nu mi-a dat voie să le citesc. " +
                "Salvează-le întâi în Fișiere, apoi trimite-le de acolo.",
            Word.count(count),
        ).written()
        ShareFailure.TOO_LARGE ->
            Word.shared("Trimite actele câte unul, sau ca poze în loc de un PDF mare.").written()
        ShareFailure.NOT_HANDED_OVER -> Word.shared(
            "Telefonul nu mi-a dat cele %lld fișiere. Încearcă din nou din aplicația din care le-ai trimis.",
            Word.count(count),
        ).written()
        ShareFailure.INBOX_UNAVAILABLE -> Word.shared(
            "Deschide Dosar cu Șină o dată, apoi trimite cele %lld fișiere din nou.",
            Word.count(count),
        ).written()
        ShareFailure.COULD_NOT_COPY -> Word.shared(
            "Cele %lld fișiere nu s-au putut copia. Încearcă din nou din aplicația din care le-ai trimis.",
            Word.count(count),
        ).written()
        ShareFailure.UNSUPPORTED_TYPE ->
            Word.shared("Pot primi poze, PDF-uri și text. Trimite factura sau actul ca poză sau PDF.").written()
        ShareFailure.OVER_FILE_LIMIT -> Word.shared(
            "Trimite cel mult %lld fișiere odată, apoi restul separat.",
            Word.count(ShareInbox.MAX_FILES),
        ).written()
    }

    fun cause(failure: ShareFailure, count: Int): String = when (failure) {
        ShareFailure.STILL_IN_CLOUD, ShareFailure.OFFLINE ->
            Word.shared("%lld fișiere sunt încă în iCloud.", Word.count(count)).written()
        ShareFailure.NO_ROOM ->
            Word.shared("%lld fișiere nu au mai încăput pe telefon.", Word.count(count)).written()
        ShareFailure.NO_ACCESS ->
            Word.shared("Nu am putut deschide %lld fișiere.", Word.count(count)).written()
        ShareFailure.TOO_LARGE ->
            Word.shared("%lld fișiere sunt prea mari.", Word.count(count)).written()
        ShareFailure.NOT_HANDED_OVER, ShareFailure.COULD_NOT_COPY ->
            Word.shared("%lld fișiere nu au ajuns.", Word.count(count)).written()
        ShareFailure.INBOX_UNAVAILABLE ->
            Word.shared("Nu am avut unde să pun %lld fișiere.", Word.count(count)).written()
        ShareFailure.UNSUPPORTED_TYPE ->
            Word.shared("Nu pot primi %lld fișiere.", Word.count(count)).written()
        ShareFailure.OVER_FILE_LIMIT ->
            Word.shared("%lld fișiere au rămas pe dinafară.", Word.count(count)).written()
    }

    fun note(missed: MissedShare): String = missed.parts.joinToString("\n", transform = ::line)

    fun line(part: MissedSharePart): String = if (!part.isMixed) {
        "${cause(part.failure, part.files)} ${advice(part.failure, part.files)}"
    } else {
        "${cause(ShareFailure.COULD_NOT_COPY, part.files)} ${mixedReason(part)}"
    }

    fun mixedReason(part: MissedSharePart): String {
        val reason = part.ofReason ?: part.files
        return if (part.failure in namesNoCause) {
            advice(ShareFailure.COULD_NOT_COPY, part.files)
        } else {
            "${cause(part.failure, reason)} ${advice(part.failure, reason)}"
        }
    }

    private val namesNoCause = setOf(ShareFailure.NOT_HANDED_OVER, ShareFailure.COULD_NOT_COPY)
}
