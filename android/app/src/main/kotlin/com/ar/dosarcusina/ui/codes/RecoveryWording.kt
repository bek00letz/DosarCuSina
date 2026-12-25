package com.ar.dosarcusina.ui.codes

import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.security.SecretFieldError

/**
 * Which of the recovery code's screens is up: keeping the code after the first one is saved, typing it
 * once the phone's key is gone, typing the old one for codes written before a new one, or the page that
 * says where the code stands („Cod de recuperare”).
 */
enum class RecoveryScreen { KEEP, TYPE, TYPE_OLD, PAGE }

/** The words of the codes' recovery code, every screen's, in one place. */
@Suppress("MaxLineLength") // Long Romanian sentences stay single literals for the words check.
object RecoveryWording {
    val keepTitle: String get() = Word.app("Păstrează codul de recuperare").written()
    val pageTitle: String get() = Word.app("Cod de recuperare").written()
    val newTitle: String get() = Word.app("Codul de recuperare nou").written()
    val typeTitle: String get() = Word.app("Introdu codul de recuperare").written()
    val typeOldTitle: String get() = Word.app("Introdu codul de recuperare vechi").written()
    val withoutTitle: String get() = Word.app("Continui fără codul de recuperare?").written()

    val keepText: String
        get() = Word.app(
            "Codurile secrete se deschid doar pe acest telefon, după deblocarea lui. Dacă schimbi telefonul sau scoți blocarea ecranului, le deschizi din nou cu acest cod.",
        ).written()
    val keepNote: String
        get() = Word.app("Notează-l pe hârtie sau într-un manager de parole. Îl găsești oricând în Setări › Protecție.").written()
    val noScreenLock: String
        get() = Word.app(
            "Telefonul nu are blocarea ecranului, așa că oricine îl ține în mână poate deschide codurile. O pornești din setările telefonului.",
        ).written()
    val newText: String
        get() = Word.app(
            "Codurile secrete pe care le scrii de acum se deschid cu acest cod. Dacă îl găsești pe cel vechi, păstrează-l: deschide codurile de dinainte.",
        ).written()
    val typeText: String
        get() = Word.app(
            "Blocarea ecranului a fost scoasă sau ai trecut pe alt telefon. Codul de recuperare deschide din nou codurile secrete.",
        ).written()
    val typeOldText: String get() = Word.app("Deschide codurile secrete scrise înainte de codul nou.").written()
    val withoutText: String
        get() = Word.app(
            "Codurile secrete de până acum rămân închise. Le poți scrie din nou sau aduce dintr-o copie de siguranță cu parolă.",
        ).written()

    val noted: String get() = Word.app("L-am notat").written()
    val open: String get() = Word.app("Deschide").written()
    val openCodes: String get() = Word.app("Deschide codurile").written()
    val noCode: String get() = Word.app("Nu mai am codul").written()
    val makeNew: String get() = Word.app("Fă un cod nou").written()
    val cancel: String get() = Word.app("Renunță").written()
    val close: String get() = Word.app("Închide").written()
    val showReason: String get() = Word.app("Arată codul de recuperare").written()

    val wrongCode: String
        get() = Word.app("Codul nu se potrivește. Verifică literele și cifrele, apoi încearcă din nou.").written()
    val opened: String get() = Word.app("Codurile secrete se deschid din nou.").written()
    val tryAgain: String get() = Word.app("Codul nu s-a deschis. Încearcă din nou.").written()

    /** A new code, or that it was noted, couldn't be kept: the words a code's save says for it. */
    val notKept: String get() = SaveFailureWording.secretMessage(SecretFieldError.KeyUnavailable())

    /** The codes' keys written by a newer version of the app: what to do is update it. */
    val newer: String get() = SaveFailureWording.secretMessage(SecretFieldError.Newer())

    /** Protecție's row, and a code's own row while its key is gone. */
    val opensWithCode: String get() = Word.app("Se deschide cu codul de recuperare").written()
    val opensWithOldCode: String get() = Word.app("Se deschide doar cu codul de recuperare vechi").written()
    val closedHere: String get() = Word.app("Codurile secrete sunt închise pe acest telefon").written()
    val opensElsewhere: String get() = Word.app("Deschide codurile secrete pe alt telefon").written()

    /** Urmează's quiet note while the code isn't noted. */
    val upcomingNote: String get() = Word.app("Codurile secrete au acum un cod de recuperare").written()
}
