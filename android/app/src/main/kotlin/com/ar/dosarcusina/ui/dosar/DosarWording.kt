@file:Suppress("TooManyFunctions") // Word lookup objects grouped cleanly for the Dosar tab.

package com.ar.dosarcusina.ui.dosar

import com.ar.dosarcusina.catalog.BoxGrouping
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.catalog.SectionPocket
import com.ar.dosarcusina.catalog.VisitKind
import com.ar.dosarcusina.core.attention.BoxLine
import com.ar.dosarcusina.core.attention.CountedBoxLine
import com.ar.dosarcusina.core.attention.SectionNoun
import com.ar.dosarcusina.core.deadlines.CompletionShape
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.MeasurementUnit
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.core.wording.CalendarCount
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.DurationWording
import com.ar.dosarcusina.core.wording.UnitWording
import com.ar.dosarcusina.core.wording.WhenWording
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.core.wording.formattedCompact
import com.ar.dosarcusina.store.history.HistoryDeletion
import com.ar.dosarcusina.store.history.HistoryEntryShape
import com.ar.dosarcusina.ui.ds.DSSymbol
import java.time.Instant
import java.time.Period

private const val BULLET_SEPARATOR = " · "
private const val LIST_SEPARATOR = ", "

/** Plain Romanian wording for box status lines on the Dosar grid. */
object BoxLineWording {
    /** Text under a box on the Dosar grid (`BoxLine`), using the shared attention & duration words. */
    fun statusText(line: BoxLine, today: CalendarDay = DosarCalendar.today()): String = when (line) {
        BoxLine.AllGood -> Word.app("Totul e în regulă").written()
        is BoxLine.Pending -> {
            val subject = if (line.showsTitle) line.entry.deadline.title else Word.app("Un termen").written()
            val deadline = line.entry.deadline
            val whenText = WhenWording.phrase(
                line.entry.urgency, line.entry.daysRemaining, today, deadline.dueDay, deadline.duePrecision,
            )
            Word.app("%@ · %@", Word.text(subject), Word.text(whenText)).written()
        }
    }

    /** Line for a grouped category box (`CountedBoxLine`): `"3 mașini · ITP · în 5 zile"`. */
    fun countedText(counted: CountedBoxLine, today: CalendarDay = DosarCalendar.today()): String {
        val countText = sectionCountText(counted.count, counted.noun)
        return when (val line = counted.line) {
            BoxLine.AllGood -> countText
            is BoxLine.Pending -> {
                val inner = statusText(line, today)
                Word.app("%@ · %@", Word.text(countText), Word.text(inner)).written()
            }
        }
    }

    /** Pluralized count of sections inside a grouped box (`SectionNoun`). */
    fun sectionCountText(count: Int, noun: SectionNoun?): String = when (noun) {
        SectionNoun.CAR -> Word.app("%lld mașini", Word.count(count)).written()
        SectionNoun.HOME -> Word.app("%lld locuințe", Word.count(count)).written()
        SectionNoun.PET -> Word.app("%lld animale", Word.count(count)).written()
        SectionNoun.BIKE -> Word.app("%lld biciclete", Word.count(count)).written()
        SectionNoun.PLANT -> Word.app("%lld plante", Word.count(count)).written()
        SectionNoun.ESPRESSO_MACHINE -> Word.app("%lld espressoare", Word.count(count)).written()
        null -> Word.app("%lld secțiuni", Word.count(count)).written()
    }

    /** Menu title for toggling category grouping (`BoxGrouping`). */
    fun groupingActionTitle(offer: BoxGrouping): String = when (offer) {
        BoxGrouping.GROUPED -> Word.app("Grupează într-o singură cutie").written()
        BoxGrouping.SEPARATE -> Word.app("Arată fiecare separat").written()
    }
}

/** Wording for section hero age and component history lines. */
@Suppress("MaxLineLength")
object SectionWording {
    /** Age in plain words: `"3 ani"`, `"un an și 4 luni"`, `"sub o lună"`. */
    fun ageText(born: CalendarDay, today: CalendarDay): String? {
        if (born > today) return null
        val period = Period.between(
            java.time.LocalDate.of(born.year, born.month, born.day),
            java.time.LocalDate.of(today.year, today.month, today.day),
        )
        return when {
            period.years == 0 && period.months == 0 -> Word.app("sub o lună").written()
            period.years == 0 -> CalendarCount.months(period.months)
            else -> DurationWording.yearsAndMonths(period.years, period.months)
        }
    }

    /** Last occurrence summary for a vehicle/equipment component. */
    fun componentDetail(
        metricSince: Double?,
        unit: MeasurementUnit?,
        date: Instant,
        cost: Money?,
    ): String = buildList {
        if (metricSince != null && unit != null) {
            val distance = UnitWording.written(metricSince, unit, fewestFractionDigits = 0, mostFractionDigits = 0)
            add(Word.app("acum %@", Word.text(distance)).written())
        }
        add(DosarFormat.write(date, com.ar.dosarcusina.core.wording.DateStyle.DAY))
        cost?.let { add(it.formattedCompact()) }
    }.joinToString(BULLET_SEPARATOR)

    /** Deletion confirmation detail for a section with children or standalone. */
    fun deleteMessage(assetName: String, hasChildren: Boolean): String = if (hasChildren) {
        Word.app(
            "Are lucruri trecute sub el, de exemplu chiriași, produse sau acte. Dacă le păstrezi, rămân în dosar fără să fie sub „%@”. Termenele, istoricul și documentele lui se șterg de pe acest telefon.",
            Word.text(assetName),
        ).written()
    } else {
        Word.app("Termenele, istoricul și documentele lui se șterg de pe acest telefon.").written()
    }
}

/** Wording for pockets, empty pockets, document kinds, and validity phrases. */
@Suppress("MaxLineLength")
object PocketWording {
    fun title(pocket: SectionPocket): String = when (pocket) {
        SectionPocket.UPCOMING -> Word.app("Urmează").written()
        SectionPocket.TENANTS -> Word.app("Chiriași").written()
        SectionPocket.PRODUCTS -> Word.app("Produse").written()
        SectionPocket.SUBSCRIPTIONS -> Word.app("Abonamente").written()
        SectionPocket.PLANTS -> Word.app("Plante").written()
        SectionPocket.DOCUMENTS -> Word.app("Acte").written()
        SectionPocket.HISTORY -> Word.app("Istoric").written()
        SectionPocket.PEOPLE -> Word.app("Oameni").written()
        SectionPocket.MONEY -> Word.app("Bani").written()
        SectionPocket.KEY_FACTS -> Word.app("Date importante").written()
    }

    fun emptyLine(pocket: SectionPocket, visit: VisitKind, paperNouns: List<PaperNoun>): String = when (pocket) {
        SectionPocket.UPCOMING -> Word.app("Niciun termen. Adaugă unul și îți amintesc la timp.").written()
        SectionPocket.TENANTS -> Word.app("Niciun chiriaș. Adaugă contractul și îți spun când se termină.").written()
        SectionPocket.PRODUCTS ->
            Word.app("Niciun produs. Adaugă aragazul sau centrala și țin minte garanția.").written()
        SectionPocket.SUBSCRIPTIONS -> Word.app("Niciun abonament trecut aici.").written()
        SectionPocket.PLANTS -> Word.app("Nicio plantă trecută aici. Adaug-o și îți amintesc de udat.").written()
        SectionPocket.DOCUMENTS -> documentsEmpty(paperNouns)
        SectionPocket.HISTORY -> visitPocketEmptyHistory(visit)
        SectionPocket.PEOPLE -> visitPocketEmptyPeople(visit)
        SectionPocket.MONEY -> Word.app("Nicio sumă notată încă. Când notezi ceva cu preț, apare aici.").written()
        SectionPocket.KEY_FACTS -> Word.app(
            "Pune aici ce cauți des, un număr sau un cod. Un cod sau o parolă rămân ascunse, ca un PIN.",
        ).written()
    }

    fun documentsEmpty(papers: List<PaperNoun>): String {
        val first = papers.firstOrNull()
            ?: return Word.app("Niciun document. Scanează un act și îl găsești aici.").written()
        if (papers.drop(1).isEmpty()) {
            return when (first.gender) {
                CompletionShape.Paper.Gender.MASCULINE ->
                    Word.app("Niciun document. Scanează %@ și îl găsești aici.", Word.text(first.definite)).written()
                CompletionShape.Paper.Gender.FEMININE ->
                    Word.app("Niciun document. Scanează %@ și o găsești aici.", Word.text(first.definite)).written()
                CompletionShape.Paper.Gender.PLURAL ->
                    Word.app("Niciun document. Scanează %@ și le găsești aici.", Word.text(first.definite)).written()
            }
        }
        val names = papers.take(DOCUMENT_EMPTY_LIST_LIMIT).joinToString(LIST_SEPARATOR) { it.definite }
        return Word.app("Niciun document. Scanează %@ și le găsești aici.", Word.text(names)).written()
    }

    private fun visitPocketEmptyHistory(kind: VisitKind): String = when (kind) {
        VisitKind.SERVICE -> Word.app(
            "Nimic notat încă. După fiecare service, notează aici ce s-a făcut, cât a costat și cine a lucrat.",
        ).written()
        VisitKind.JOB -> Word.app(
            "Nimic notat încă. Când vine un meseriaș, notează aici ce a lucrat, cât a costat și cine a fost.",
        ).written()
        VisitKind.REPAIR ->
            Word.app("Nicio reparație notată încă. După una, notează aici ce s-a reparat, unde și cât a costat.").written()
        VisitKind.UPKEEP ->
            Word.app("Nicio revizie notată încă. După una, notează aici ce s-a făcut și cât a costat, dacă a costat.").written()
        VisitKind.DOCTOR -> Word.app(
            "Nicio vizită notată încă. După o vizită la medic, notează aici la cine, pentru ce și rețeta sau analizele.",
        ).written()
        VisitKind.VET -> Word.app(
            "Nicio vizită notată încă. După o vizită la veterinar, notează aici ce i s-a făcut, la cine și fișa sau rețeta.",
        ).written()
        VisitKind.NOTE -> Word.app(
            "Nimic notat încă. Notează aici ce observi, cu data: un boboc nou, o mutare la lumină.",
        ).written()
        VisitKind.NONE ->
            Word.app("Nimic în istoric încă. Aici apare ce rezolvi la termen, cu data și cât a costat.").written()
    }

    private fun visitPocketEmptyPeople(kind: VisitKind): String = when (kind) {
        VisitKind.SERVICE -> Word.app("Nimeni încă. Adaugă service-ul sau mecanicul și ai numărul la îndemână.").written()
        VisitKind.JOB -> Word.app("Nimeni încă. Adaugă meseriașii la care apelezi și ai numărul la îndemână.").written()
        VisitKind.REPAIR -> Word.app("Nimeni încă. Adaugă atelierul sau magazinul și ai numărul la îndemână.").written()
        VisitKind.UPKEEP -> Word.app("Nimeni încă. Adaugă cine îl repară când e nevoie și ai numărul la îndemână.").written()
        VisitKind.DOCTOR -> Word.app("Nimeni încă. Adaugă medicul de familie sau clinica și ai numărul la îndemână.").written()
        VisitKind.VET -> Word.app("Nimeni încă. Adaugă veterinarul și ai numărul la îndemână.").written()
        VisitKind.NOTE -> Word.app("Nimeni încă. Adaugă florăria sau grădinarul și ai numărul la îndemână.").written()
        VisitKind.NONE -> Word.app("Nimeni încă. Adaugă pe cine suni când e nevoie și ai numărul la îndemână.").written()
    }

    fun validity(day: CalendarDay, today: CalendarDay): String {
        val date = DosarFormat.day(day)
        return if (day < today) {
            Word.app("A expirat pe %@", Word.text(date)).written()
        } else {
            Word.app("Expiră pe %@", Word.text(date)).written()
        }
    }

    fun validityLabel(day: CalendarDay, today: CalendarDay): String =
        if (day < today) Word.app("A expirat pe").written() else Word.app("Expiră pe").written()

    fun until(day: CalendarDay): String = Word.app("până la %@", Word.text(DosarFormat.day(day))).written()

    fun warrantyUntil(day: CalendarDay): String =
        Word.app("garanție până la %@", Word.text(DosarFormat.day(day))).written()

    fun dated(day: CalendarDay): String = Word.app("Din %@", Word.text(DosarFormat.day(day))).written()

    fun addsSectionTitle(pocket: SectionPocket): String? = when (pocket) {
        SectionPocket.TENANTS -> Word.app("Adaugă un chiriaș").written()
        SectionPocket.PRODUCTS -> Word.app("Adaugă un produs").written()
        SectionPocket.SUBSCRIPTIONS -> Word.app("Adaugă un abonament").written()
        SectionPocket.PLANTS -> Word.app("Adaugă o plantă").written()
        else -> null
    }

    fun categoryEmpty(name: String): String = Word.app("Nimic din „%@” trecut aici.", Word.text(name)).written()

    fun addInto(name: String): String = Word.app("Adaugă în „%@”", Word.text(name)).written()

    fun visitActionTitle(kind: VisitKind): String = when (kind) {
        VisitKind.SERVICE -> Word.app("Vizită la service").written()
        VisitKind.JOB -> Word.app("Lucrare").written()
        VisitKind.REPAIR -> Word.app("Reparație").written()
        VisitKind.UPKEEP -> Word.app("Revizie").written()
        VisitKind.DOCTOR -> Word.app("Vizită la medic").written()
        VisitKind.VET -> Word.app("Vizită la veterinar").written()
        VisitKind.NOTE -> Word.app("Adaugă o notă").written()
        VisitKind.NONE -> ""
    }

    fun visitSymbol(kind: VisitKind): DSSymbol = when (kind) {
        VisitKind.SERVICE, VisitKind.REPAIR, VisitKind.UPKEEP, VisitKind.JOB -> DSSymbol.WRENCH
        VisitKind.DOCTOR, VisitKind.VET -> DSSymbol.MEDICAL
        VisitKind.NOTE -> DSSymbol.EDIT
        VisitKind.NONE -> DSSymbol.DOCUMENT
    }

    fun documentKindTitle(kind: DocumentKind): String = when (kind) {
        DocumentKind.INVOICE -> Word.app("Factură").written()
        DocumentKind.RECEIPT -> Word.app("Bon").written()
        DocumentKind.POLICY -> Word.app("Poliță").written()
        DocumentKind.CONTRACT -> Word.app("Contract").written()
        DocumentKind.CERTIFICATE -> Word.app("Certificat").written()
        DocumentKind.REPORT -> Word.app("Raport").written()
        DocumentKind.IDENTITY -> Word.app("Act de identitate").written()
        DocumentKind.WARRANTY -> Word.app("Certificat de garanție").written()
        DocumentKind.MANUAL -> Word.app("Manual").written()
        DocumentKind.PRESCRIPTION -> Word.app("Rețetă").written()
        DocumentKind.PHOTO -> Word.app("Poză").written()
        DocumentKind.OTHER -> Word.app("Document").written()
    }

    fun documentKindSymbol(kind: DocumentKind): DSSymbol = when (kind) {
        DocumentKind.INVOICE, DocumentKind.RECEIPT, DocumentKind.POLICY, DocumentKind.CONTRACT,
        DocumentKind.REPORT, -> DSSymbol.DOCUMENT
        DocumentKind.CERTIFICATE, DocumentKind.WARRANTY -> DSSymbol.SHIELD
        DocumentKind.IDENTITY -> DSSymbol.IDENTITY
        DocumentKind.MANUAL -> DSSymbol.DOCUMENT
        DocumentKind.PRESCRIPTION -> DSSymbol.MEDICAL
        DocumentKind.PHOTO -> DSSymbol.CAMERA
        DocumentKind.OTHER -> DSSymbol.DOCUMENT
    }

    private const val DOCUMENT_EMPTY_LIST_LIMIT = 3
}

/** Stored kinds of attached documents (`Attachment.kindRaw`), matching the `.dosar` contract. */
enum class DocumentKind(val raw: String) {
    INVOICE("invoice"),
    RECEIPT("receipt"),
    POLICY("policy"),
    CONTRACT("contract"),
    CERTIFICATE("certificate"),
    REPORT("report"),
    IDENTITY("identity"),
    WARRANTY("warranty"),
    MANUAL("manual"),
    PRESCRIPTION("prescription"),
    PHOTO("photo"),
    OTHER("other"),
    ;

    companion object {
        fun stored(raw: String?): DocumentKind = entries.firstOrNull { it.raw == raw } ?: OTHER
    }
}

/** Definite Romanian noun for a category's empty documents pocket. */
data class PaperNoun(val definite: String, val gender: CompletionShape.Paper.Gender)

/** Wording for [HistoryEntryShape] on `HistoryEntryScreen`. */
@Suppress("MaxLineLength")
object HistoryEntryWording {
    fun itemsHeader(shape: HistoryEntryShape): String = when (shape.items) {
        HistoryEntryShape.Items.VISIT_WORK -> visitItemsHeader(shape.visit)
        HistoryEntryShape.Items.WHAT_WAS_DONE -> Word.app("Ce s-a făcut").written()
        HistoryEntryShape.Items.WHAT_WAS_REPAIRED -> Word.app("Ce s-a reparat").written()
        HistoryEntryShape.Items.WHAT_WAS_CHECKED -> Word.app("Ce s-a verificat").written()
        HistoryEntryShape.Items.WHAT_WAS_BOUGHT -> Word.app("Ce ai cumpărat").written()
        HistoryEntryShape.Items.WHAT_THE_BILL_HOLDS -> Word.app("Ce cuprinde").written()
        HistoryEntryShape.Items.WHAT_WAS_PAID -> Word.app("Ce ai plătit").written()
        HistoryEntryShape.Items.WHAT_IT_COVERS -> Word.app("Ce acoperă").written()
        HistoryEntryShape.Items.WHAT_WAS_NOTED -> Word.app("Ce ai notat").written()
    }

    fun providerHeader(shape: HistoryEntryShape): String? = when (val who = shape.provider) {
        null -> null
        HistoryEntryShape.Who.VisitProvider -> visitProviderHeader(shape.visit)
        HistoryEntryShape.Who.WhoWorked -> Word.app("Cine a lucrat").written()
        HistoryEntryShape.Who.WhoChecked -> Word.app("Cine a verificat").written()
        HistoryEntryShape.Who.WhoGaveIt -> Word.app("Cine s-a ocupat").written()
        HistoryEntryShape.Who.BoughtFrom -> Word.app("De unde").written()
        HistoryEntryShape.Who.PaidTo -> Word.app("Cui ai plătit").written()
        HistoryEntryShape.Who.Insurer -> Word.app("Asigurătorul").written()
        is HistoryEntryShape.Who.From -> fromPaper(who.paper)
    }

    fun referenceWords(shape: HistoryEntryShape, reference: String): String = when (shape.reference) {
        HistoryEntryShape.Reference.NUMBER -> Word.app("Nr. %@", Word.text(reference)).written()
        HistoryEntryShape.Reference.INVOICE -> Word.app("Factura nr. %@", Word.text(reference)).written()
        HistoryEntryShape.Reference.POLICY -> Word.app("Polița nr. %@", Word.text(reference)).written()
    }

    fun ratingHeader(shape: HistoryEntryShape): String = when (shape.ratingHeader) {
        HistoryEntryShape.RatingHeader.VISIT -> visitRatingHeader(shape.visit)
        HistoryEntryShape.RatingHeader.HOW_IT_WENT -> Word.app("Cum a fost?").written()
    }

    fun deletionMessage(
        effect: HistoryDeletion,
        shape: HistoryEntryShape,
        unit: MeasurementUnit?,
    ): String = buildList {
        val reopened = effect.reopensCycle
        when {
            reopened != null -> add(
                Word.app(
                    "Termenul revine la %@, ca și cum nu l-ai fi rezolvat.",
                    Word.text(DosarFormat.longDay(reopened, effect.reopensPrecision)),
                ).written(),
            )
            effect.keepsDeadline -> add(Word.app("Termenul rămâne cum e acum.").written())
            shape.rowsAreParts -> add(Word.app("Piesele și prețurile notate aici se șterg de pe acest telefon.").written())
            else -> add(Word.app("Ce ai notat aici se șterge de pe acest telefon.").written())
        }
        effect.removedReading?.let { reading ->
            val text = UnitWording.written(reading, unit, fewestFractionDigits = 0, mostFractionDigits = 0)
            add(Word.app("Se șterge și citirea de %@ notată aici.", Word.text(text)).written())
        }
        if (effect.keptDocuments > 0) add(Word.app("Ce ai atașat rămâne în dosar.").written())
    }.joinToString(" ")

    private fun fromPaper(paper: CompletionShape.Paper?): String {
        val origin = paper?.origin ?: CompletionShape.Paper.Origin.ISSUED
        val gender = paper?.gender ?: CompletionShape.Paper.Gender.MASCULINE
        return when (origin) {
            CompletionShape.Paper.Origin.ISSUED -> when (gender) {
                CompletionShape.Paper.Gender.MASCULINE -> Word.app("Cine l-a emis").written()
                CompletionShape.Paper.Gender.FEMININE -> Word.app("Cine a emis-o").written()
                CompletionShape.Paper.Gender.PLURAL -> Word.app("Cine le-a emis").written()
            }
            CompletionShape.Paper.Origin.SIGNED -> when (gender) {
                CompletionShape.Paper.Gender.MASCULINE -> Word.app("Cu cine l-ai semnat").written()
                CompletionShape.Paper.Gender.FEMININE -> Word.app("Cu cine ai semnat-o").written()
                CompletionShape.Paper.Gender.PLURAL -> Word.app("Cu cine le-ai semnat").written()
            }
        }
    }

    private fun visitItemsHeader(kind: VisitKind?): String = when (kind) {
        VisitKind.SERVICE -> Word.app("Ce s-a făcut").written()
        VisitKind.JOB -> Word.app("Ce s-a făcut").written()
        VisitKind.REPAIR -> Word.app("Ce s-a reparat").written()
        VisitKind.UPKEEP -> Word.app("Ce s-a făcut").written()
        VisitKind.DOCTOR -> Word.app("Ce s-a făcut").written()
        VisitKind.VET -> Word.app("Ce i s-a făcut").written()
        VisitKind.NOTE -> Word.app("Ce ai notat").written()
        VisitKind.NONE, null -> Word.app("Ce s-a făcut").written()
    }

    private fun visitProviderHeader(kind: VisitKind?): String = when (kind) {
        VisitKind.SERVICE -> Word.app("Service-ul").written()
        VisitKind.JOB -> Word.app("Cine a lucrat").written()
        VisitKind.REPAIR -> Word.app("Cine a reparat").written()
        VisitKind.UPKEEP -> Word.app("Cine s-a ocupat").written()
        VisitKind.DOCTOR -> Word.app("Medicul").written()
        VisitKind.VET -> Word.app("Veterinarul").written()
        VisitKind.NOTE, VisitKind.NONE, null -> Word.app("Cine a lucrat").written()
    }

    private fun visitRatingHeader(kind: VisitKind?): String = when (kind) {
        VisitKind.SERVICE, VisitKind.JOB, VisitKind.REPAIR, VisitKind.UPKEEP -> Word.app("Cum a lucrat?").written()
        VisitKind.DOCTOR, VisitKind.VET, VisitKind.NOTE, VisitKind.NONE, null -> Word.app("Cum a fost?").written()
    }
}

/** Category nouns shown inside an empty Acte pocket, derived from category roles and keys. */
object CategoryPaperNouns {
    private val VEHICLE_PAPERS = listOf(
        PaperNoun("talonul", CompletionShape.Paper.Gender.MASCULINE),
        PaperNoun("polița", CompletionShape.Paper.Gender.FEMININE),
        PaperNoun("raportul ITP", CompletionShape.Paper.Gender.MASCULINE),
    )

    private val HOME_PAPERS = listOf(
        PaperNoun("actul de proprietate", CompletionShape.Paper.Gender.MASCULINE),
        PaperNoun("polița PAD", CompletionShape.Paper.Gender.FEMININE),
    )

    private val SUBSCRIPTION_PAPERS = listOf(
        PaperNoun("contractul", CompletionShape.Paper.Gender.MASCULINE),
        PaperNoun("factura", CompletionShape.Paper.Gender.FEMININE),
    )

    fun forCategory(role: Role?): List<PaperNoun> = when (role) {
        Role.VEHICLE -> VEHICLE_PAPERS
        Role.HOME -> HOME_PAPERS
        Role.SUBSCRIPTION -> SUBSCRIPTION_PAPERS
        else -> emptyList()
    }
}
