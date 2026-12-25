package com.ar.dosarcusina.ui.settings

import com.ar.dosarcusina.app.wording.AppFieldFormatter
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.core.readiness.TravelData
import com.ar.dosarcusina.core.subscriptions.SubscriptionCode
import com.ar.dosarcusina.core.values.MeasurementUnit
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.DurationWording
import com.ar.dosarcusina.core.wording.UnitWording
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.repairs.ApplyVerb
import com.ar.dosarcusina.store.repairs.DataRepairFinding
import com.ar.dosarcusina.store.repairs.DataRepairGroup
import com.ar.dosarcusina.store.repairs.DataRepairSubject
import com.ar.dosarcusina.store.repairs.DataRepairs
import com.ar.dosarcusina.store.repairs.DayYearsStep
import com.ar.dosarcusina.store.repairs.HomePolicySetsStep
import com.ar.dosarcusina.store.repairs.LostRecordsStep
import com.ar.dosarcusina.ui.dosar.CodeKeepingWording
import com.ar.dosarcusina.ui.locks.LockedWording

/** Romanian wording for every [DataRepairGroup], [ApplyVerb], and [DataRepairSubject], matching iOS `DataRepairs`. */
@Suppress("TooManyFunctions")
object DataRepairWording {
    fun groupTitle(group: DataRepairGroup): String =
        groupKey(group)?.let { Word.app(it).written() } ?: LockedWording.lostSection

    /**
     * The catalog's key for a group's title; none for the records that lost their section, named as
     * Urmează names them.
     */
    private fun groupKey(group: DataRepairGroup): String? = when (group) {
        DataRepairGroup.CHOICE_KEYS -> "Alegeri salvate ca text"
        DataRepairGroup.OLD_BACKUP_DEADLINES -> "Termene din copii de siguranță vechi"
        DataRepairGroup.MOVED_DOCUMENTS -> "Acte mutate"
        DataRepairGroup.VISITS_WITHOUT_INVOICE -> "Vizite fără factură"
        DataRepairGroup.FIRMS_KEPT_TWICE -> "Firme salvate de mai multe ori"
        DataRepairGroup.DEADLINES_CLOSED_TWICE -> "Termene închise de două ori"
        DataRepairGroup.COUNTERS -> "Kilometraj și contoare"
        DataRepairGroup.ESTIMATES_KEPT_AS_READINGS -> "Estimări salvate ca citiri"
        DataRepairGroup.CASCO_IN_RCA -> "Polițe CASCO trecute la RCA"
        DataRepairGroup.POLICIES_WITHOUT_DEADLINE -> "Polițe fără termen"
        DataRepairGroup.PASSPORTS_AND_TRAVEL -> "Pașapoarte și călătorii"
        DataRepairGroup.HOME_POLICIES -> "Asigurările locuinței"
        DataRepairGroup.UNITS -> "Unități de măsură"
        DataRepairGroup.POLICY_NUMBERS -> "Numere de poliță fără număr"
        DataRepairGroup.BILL_NUMBERS -> "Numerele facturilor"
        DataRepairGroup.BILLS_LOGGED_TWICE -> "Facturi trecute de mai multe ori"
        DataRepairGroup.CARD_NUMBERS -> "Numere de card întregi"
        DataRepairGroup.VISITS_LOGGED_TWICE -> "Vizite trecute de mai multe ori"
        DataRepairGroup.IMPOSSIBLE_DAYS -> "Date care nu pot fi"
        DataRepairGroup.ESTIMATED_INDEXES -> "Indexuri estimate"
        DataRepairGroup.BELONGS_TO_ANOTHER_SECTION -> "Ce ține de altă secțiune"
        DataRepairGroup.OWN_CATEGORY_BOXES -> "Cutiile categoriilor tale"
        DataRepairGroup.OWN_CATEGORY_VISITS -> "Vizitele categoriilor tale"
        DataRepairGroup.SERVICES -> "Revizii"
        DataRepairGroup.RENEWED_DOCUMENTS -> "Documente reînnoite"
        DataRepairGroup.SUBSCRIPTION_CODES -> "Coduri de abonament"
        DataRepairGroup.CITIZENSHIPS -> "Cetățenii"
        DataRepairGroup.LEARNED_LABELS -> "Ce am învățat de pe documente"
        DataRepairGroup.LABOUR -> "Manoperă"
        DataRepairGroup.LOST_RECORDS -> null
        DataRepairGroup.DECIMAL_DOUBLES -> "Numere cu zecimale"
        DataRepairGroup.KIT_AND_EXTINGUISHER -> "Trusa medicală și stingătorul"
        DataRepairGroup.CODES_IN_NOTES -> "Coduri în note"
    }

    /** What a group's changes leave as it was, said under it; none for most. */
    fun footnote(group: DataRepairGroup): String? =
        if (group == DataRepairGroup.CODES_IN_NOTES) CodeKeepingWording.suggestionFootnote else null

    fun applyTitle(finding: DataRepairFinding): String {
        val key = when (DataRepairs.step(finding.step).applyVerb) {
            ApplyVerb.CORRECT -> "Corectează"
            ApplyVerb.MOVE -> "Mută"
            ApplyVerb.FORGET_LABEL -> "Uită eticheta"
            ApplyVerb.KEEP -> "Păstrează"
            ApplyVerb.ADD -> "Adaugă"
            ApplyVerb.KEEP_SECRET -> "Păstrează ca secrete"
        }
        return Word.app(key).written()
    }

    @Suppress("MaxLineLength")
    fun message(subject: DataRepairSubject): String = when (subject) {
        is DataRepairSubject.Blueprint -> Word.app(
            "„%@” la %@ a venit dintr-o copie de siguranță veche, fără regula lui. Îi pun regula obișnuită?",
            Word.text(subject.deadline),
            Word.text(subject.section),
        ).written()
        is DataRepairSubject.CardNumbers -> cardNumbersMessage(subject)
        is DataRepairSubject.DayYear -> dayYearMessage(subject)
        is DataRepairSubject.ServiceNote -> Word.app(
            "La %@, notița de la „%@” spune doar cât de des se face: „%@”. O scot? Asta se vede oricum la Se repetă, mereu la zi.",
            Word.text(subject.section ?: subject.deadline),
            Word.text(subject.deadline),
            Word.text(subject.note),
        ).written()
        is DataRepairSubject.LessonLabel -> lessonLabelMessage(subject)
        is DataRepairSubject.Reading -> readingMessage(subject)
        is DataRepairSubject.EstimatedVisitReading -> Word.app(
            "%@ la vizita din %@, %@, pare o estimare: e mai mare decât citirea de după. O scot din citiri?",
            Word.text(counterSubject(subject.unit, subject.section)),
            Word.text(DosarFormat.longDay(subject.day)),
            Word.text(UnitWording.written(subject.value, subject.unit, 0, 2)),
        ).written()
        is DataRepairSubject.Hero -> heroMessage(subject)
        is DataRepairSubject.DoubleCompletion -> Word.app(
            "„%@” la %@ pare închis de două ori, la câteva zile distanță. Anulez a doua oară?",
            Word.text(subject.deadline),
            Word.text(subject.section),
        ).written()
        is DataRepairSubject.TravelCutoff -> travelCutoffMessage(subject)
        is DataRepairSubject.StopsRepeating -> Word.app(
            "La „%@”, „%@” spune că se repetă, dar se închide când îl bifezi: documentul nou are termenul lui. Opresc repetarea?",
            Word.text(subject.section),
            Word.text(subject.deadline),
        ).written()
        is DataRepairSubject.IntoHome -> intoHomeMessage(subject)
        is DataRepairSubject.LostRecord -> lostRecordMessage(subject.kind)
        is DataRepairSubject.DuplicateProviders, is DataRepairSubject.StaleLinks, is DataRepairSubject.VisitInvoice,
        is DataRepairSubject.SameBill, is DataRepairSubject.SameVisit, is DataRepairSubject.LabourPart,
        -> visitAndAgendaMessage(subject)
        is DataRepairSubject.CascoInRca, is DataRepairSubject.HomePolicyDeadline, is DataRepairSubject.HomePolicySet,
        is DataRepairSubject.PolicyNumberParts,
        -> policyMessage(subject)
        is DataRepairSubject.ReadingEstimate -> readingEstimateMessage(subject)
        is DataRepairSubject.SubscriptionCodeMove -> Word.app(
            "La „%@”, „%@” e păstrat la „%@”, dar documentele lui din dosar îl numesc „%@”. Îl mut acolo?",
            Word.text(subject.subscription),
            Word.text(subject.value),
            Word.text(codeLabel(subject.from)),
            Word.text(codeLabel(subject.to)),
        ).written()
        is DataRepairSubject.Citizenships -> citizenshipsMessage(subject)
        is DataRepairSubject.KitAndExtinguisher -> kitAndExtinguisherMessage(subject)
        is DataRepairSubject.CodesInNotes -> CodeKeepingWording.suggestion(subject.section, subject.count)
        is DataRepairSubject.CodeWithoutSection -> CodeKeepingWording.nowhereSuggestion(subject.name, subject.count)
    }

    private fun readingEstimateMessage(subject: DataRepairSubject.ReadingEstimate): String = Word.app(
        "La „%@”, factura din %@ spune că indexul %@ e estimat. Îl marchez ca estimare?",
        Word.text(subject.section),
        Word.text(DosarFormat.day(subject.day)),
        Word.text(UnitWording.written(subject.value, subject.unit, 0, 2)),
    ).written()

    @Suppress("MaxLineLength") // One sentence, as the catalog keeps it.
    private fun kitAndExtinguisherMessage(subject: DataRepairSubject.KitAndExtinguisher): String = Word.app(
        "La „%@”, trusa medicală și stingătorul au acum termene separate. Adaug „Stingător”, tot în %@? Poți schimba apoi data fiecăruia.",
        Word.text(subject.car),
        Word.text(DosarFormat.day(subject.due, subject.precision)),
    ).written()

    private fun citizenshipsMessage(subject: DataRepairSubject.Citizenships): String = Word.app(
        "Actele din „%@” arată și cetățenia: %@. O păstrez lângă celelalte?",
        Word.text(subject.person),
        Word.text(AppFieldFormatter.formatList(subject.add.map(::countryName))),
    ).written()

    @Suppress("MaxLineLength")
    private fun policyMessage(subject: DataRepairSubject): String = when (subject) {
        is DataRepairSubject.CascoInRca -> Word.app(
            "La %@, numărul %@ e de pe polița CASCO, dar stă la RCA. Îl mut la CASCO, cu asigurătorul și telefonul de daune?",
            Word.text(subject.section),
            Word.text(subject.policyNumber),
        ).written()
        is DataRepairSubject.HomePolicyDeadline -> Word.app(
            "Polița „%@” de la %@ nu are termen. Adaug termenul „%@” pe %@?",
            Word.text(subject.paper),
            Word.text(subject.section),
            Word.text(subject.blueprintTitle),
            Word.text(DosarFormat.longDay(subject.day)),
        ).written()
        is DataRepairSubject.HomePolicySet -> if (subject.cover == HomePolicySetsStep.Cover.OPTIONAL) {
            Word.app(
                "La %@, „%@” e de la asigurarea facultativă, dar stă la PAD. O mut la asigurarea facultativă, cu asigurătorul și telefonul de daune?",
                Word.text(subject.section),
                Word.text(subject.policyNumber),
            ).written()
        } else {
            Word.app(
                "Verifică asigurarea de la %@: „%@” stă la PAD și nu-mi dau seama dacă e PAD sau asigurarea facultativă. E cea facultativă? O mut acolo, cu asigurătorul și telefonul de daune.",
                Word.text(subject.section),
                Word.text(subject.policyNumber),
            ).written()
        }
        is DataRepairSubject.PolicyNumberParts -> subject.to?.let { whole ->
            Word.app(
                "La %@, numărul poliței %@ e doar seria „%@”. Îl completez cu „%@”, de pe polița din dosar?",
                Word.text(subject.section),
                Word.text(subject.blueprintTitle),
                Word.text(subject.kept),
                Word.text(whole),
            ).written()
        } ?: Word.app(
            "La %@, numărul poliței %@ e doar seria „%@”, fără număr. Citește polița din nou sau scrie numărul în Editează.",
            Word.text(subject.section),
            Word.text(subject.blueprintTitle),
            Word.text(subject.kept),
        ).written()
        else -> ""
    }

    /** A country's name by its stored key („country.RO”), as the trip check names it. */
    private fun countryName(key: String): String = TravelData.builtIn.citizenship.country(key)?.label ?: key

    /** A subscription code's name by the field that keeps it, as its edit form names it. */
    private fun codeLabel(field: String): String =
        SubscriptionCode.all.firstOrNull { it.fieldKey == field }?.label ?: field

    @Suppress("MaxLineLength")
    private fun visitAndAgendaMessage(subject: DataRepairSubject): String = when (subject) {
        is DataRepairSubject.DuplicateProviders -> Word.app(
            "„%@” apare de mai multe ori în Agendă (același nume sau același CUI). Le unesc într-una?",
            Word.text(subject.name),
        ).written()
        is DataRepairSubject.StaleLinks -> Word.app(
            "„%@” din %@ e încă legat de locul de unde l-ai mutat. Îl dezleg de acolo?",
            Word.text(subject.document),
            Word.text(subject.place),
        ).written()
        is DataRepairSubject.VisitInvoice -> Word.app(
            "Vizita din %@ la %@ s-a salvat fără factura ei, care e alături. O leg de vizită?",
            Word.text(DosarFormat.longDay(subject.day)),
            Word.text(subject.section),
        ).written()
        is DataRepairSubject.SameBill -> if (subject.merge.isEmpty()) {
            Word.app(
                "Factura din %@ de la „%@” are indexul sau termenul de plată de mai multe ori. Le las o singură dată?",
                Word.text(DosarFormat.longDay(subject.day)),
                Word.text(subject.section),
            ).written()
        } else {
            Word.app(
                "„%@” are factura din %@ de mai multe ori în Istoric. O las o singură dată?",
                Word.text(subject.section),
                Word.text(DosarFormat.longDay(subject.day)),
            ).written()
        }
        is DataRepairSubject.SameVisit -> Word.app(
            "Factura din %@ e trecută de mai multe ori în istoricul „%@”. O las o singură dată?",
            Word.text(DosarFormat.longDay(subject.day)),
            Word.text(subject.section),
        ).written()
        is DataRepairSubject.LabourPart -> Word.app(
            "La %@, rândul „%@” din vizita din %@ e trecut ca piesă. Îl păstrez ca manoperă a vizitei? Costul vizitei rămâne același.",
            Word.text(subject.place),
            Word.text(subject.line),
            Word.text(subject.day?.let(DosarFormat::longDay).orEmpty()),
        ).written()
        else -> ""
    }

    private fun cardNumbersMessage(subject: DataRepairSubject.CardNumbers): String = if (subject.section != null) {
        Word.app(
            "La %@, „%@” păstrează un număr de card întreg. Păstrez doar ultimele patru cifre?",
            Word.text(subject.section.orEmpty()),
            Word.text(subject.name),
        ).written()
    } else {
        Word.app(
            "„%@” păstrează un număr de card întreg. Păstrez doar ultimele patru cifre?",
            Word.text(subject.name),
        ).written()
    }

    @Suppress("MaxLineLength")
    private fun dayYearMessage(subject: DataRepairSubject.DayYear): String {
        val place = if (subject.section != null) {
            Word.app("La %@, „%@”", Word.text(subject.section.orEmpty()), Word.text(subject.name)).written()
        } else {
            Word.app("„%@”", Word.text(subject.name)).written()
        }
        val shown = DosarFormat.longDay(subject.from)
        return when (val verdict = subject.verdict) {
            is DayYearsStep.Verdict.Means -> Word.app(
                "%@ e pe %@, un an care nu poate fi. Pare scris în calendarul budist, cu 543 de ani înainte. Îl corectez la %@?",
                Word.text(place),
                Word.text(shown),
                Word.text(DosarFormat.longDay(verdict.day)),
            ).written()
            is DayYearsStep.Verdict.Missing -> Word.app(
                "%@ e pe %@, o zi care nu e în calendar. O mut pe %@, ultima zi a lunii?",
                Word.text(place),
                Word.text(shown),
                Word.text(DosarFormat.longDay(verdict.lastOfMonth)),
            ).written()
            DayYearsStep.Verdict.Unknown, DayYearsStep.Verdict.Possible -> Word.app(
                "%@ e pe %@, un an care nu poate fi. Verifică data pe act și scrie-o din nou.",
                Word.text(place),
                Word.text(shown),
            ).written()
        }
    }

    @Suppress("MaxLineLength")
    private fun lessonLabelMessage(subject: DataRepairSubject.LessonLabel): String {
        val named = subject.named
        return if (named != null) {
            Word.app(
                "De pe documentele „%@” am ținut minte eticheta „%@”, care conține un nume, o adresă sau un număr de mașină din dosarul tău. O uit?",
                Word.text(named.issuerName),
                Word.text(named.label),
            ).written()
        } else {
            Word.app(
                "De pe documentul unei firme am ținut minte o etichetă care conține un nume, o adresă sau un număr de mașină din dosarul tău. O uit?",
            ).written()
        }
    }

    private fun readingMessage(subject: DataRepairSubject.Reading): String {
        val target = counterSubject(subject.unit, subject.section)
        val shown = UnitWording.written(subject.value, subject.unit, 0, 2)
        return if (subject.to != null) {
            Word.app(
                "%@ pare greșit: %@. Corectez la %@?",
                Word.text(target),
                Word.text(shown),
                Word.text(UnitWording.written(subject.to ?: subject.value, subject.unit, 0, 2)),
            ).written()
        } else {
            Word.app(
                "%@ pare greșit: %@, pe %@. Îl scot din citiri?",
                Word.text(target),
                Word.text(shown),
                Word.text(DosarFormat.longDay(subject.day)),
            ).written()
        }
    }

    private fun heroMessage(subject: DataRepairSubject.Hero): String {
        val target = counterSubject(subject.unit, subject.section)
        val corrected = UnitWording.written(subject.to, subject.unit, 0, 2)
        return if (subject.from != null) {
            Word.app(
                "%@ pare greșit: %@. Corectez la %@?",
                Word.text(target),
                Word.text(UnitWording.written(subject.from ?: subject.to, subject.unit, 0, 2)),
                Word.text(corrected),
            ).written()
        } else {
            Word.app(
                "%@ lipsește, deși are citiri. Pun %@?",
                Word.text(target),
                Word.text(corrected),
            ).written()
        }
    }

    private fun travelCutoffMessage(subject: DataRepairSubject.TravelCutoff): String {
        val cutoff = subject.cutoff
        return if (cutoff != null && subject.marginDays > 0) {
            Word.app(
                "„%@” e bun de călătorit doar până pe %@, cu %@ înainte să expire. Schimb când te anunț? %@",
                Word.text(subject.section),
                Word.text(DosarFormat.longDay(cutoff)),
                Word.text(DurationWording.lead(subject.marginDays)),
                Word.text(""),
            ).written().trim()
        } else {
            Word.app(
                "La „%@” contează doar data de expirare. Schimb când te anunț? %@",
                Word.text(subject.section),
                Word.text(""),
            ).written().trim()
        }
    }

    private fun intoHomeMessage(subject: DataRepairSubject.IntoHome): String {
        if (subject.assetId != null && subject.section != null && subject.parent != null) {
            val key = when (subject.role) {
                Role.HOME -> "Trec „%@” la „%@”? Apare pe pagina locuinței și rămâne în „%@”."
                Role.VEHICLE -> "Trec „%@” la „%@”? Apare pe pagina mașinii și rămâne în „%@”."
                Role.HOLDER -> "Trec „%@” la „%@”? Apare pe pagina persoanei și rămâne în „%@”."
                else -> "Trec „%@” la „%@”? Apare pe pagina ei și rămâne în „%@”."
            }
            return Word.app(
                key,
                Word.text(subject.section.orEmpty()),
                Word.text(subject.parent.orEmpty()),
                Word.text(subject.category),
            ).written()
        }
        val noteKey = when (subject.role) {
            Role.HOME ->
                "Secțiunile din „%@” pot sta acum și într-o locuință. Pentru că ai mai multe locuințe, le muți tu, din pagina fiecărei secțiuni, cu „Mută la…”."
            Role.VEHICLE ->
                "Secțiunile din „%@” pot sta acum și la o mașină. Pentru că ai mai multe mașini, le muți tu, din pagina fiecărei secțiuni, cu „Mută la…”."
            Role.HOLDER ->
                "Secțiunile din „%@” pot sta acum și la o persoană. Pentru că ai mai multe persoane, le muți tu, din pagina fiecărei secțiuni, cu „Mută la…”."
            else ->
                "Secțiunile din „%@” pot sta acum și în altă secțiune. Le muți tu, din pagina fiecăreia, cu „Mută la…”."
        }
        return Word.app(noteKey, Word.text(subject.category)).written()
    }

    private fun lostRecordMessage(kind: LostRecordsStep.Kind): String {
        val key = when (kind) {
            LostRecordsStep.Kind.DEADLINE ->
                "Un termen a rămas fără secțiune: secțiunea lui a fost ștearsă pe alt dispozitiv. Îl păstrez într-o secțiune nouă, „Recuperate”?"
            LostRecordsStep.Kind.DOCUMENT ->
                "Un document a rămas fără secțiune: secțiunea lui a fost ștearsă pe alt dispozitiv. Îl păstrez într-o secțiune nouă, „Recuperate”?"
            LostRecordsStep.Kind.HISTORY ->
                "O înregistrare din Istoric a rămas fără secțiune: secțiunea ei a fost ștearsă pe alt dispozitiv. O păstrez într-o secțiune nouă, „Recuperate”?"
            LostRecordsStep.Kind.READING ->
                "O citire de contor a rămas fără secțiune: secțiunea ei a fost ștearsă pe alt dispozitiv. O păstrez într-o secțiune nouă, „Recuperate”?"
        }
        return Word.app(key).written()
    }

    private fun counterSubject(unit: MeasurementUnit?, asset: String): String {
        val key = if (unit == MeasurementUnit.KILOMETRES) "Kilometrajul la %@" else "Contorul la %@"
        return Word.app(key, Word.text(asset)).written()
    }
}
