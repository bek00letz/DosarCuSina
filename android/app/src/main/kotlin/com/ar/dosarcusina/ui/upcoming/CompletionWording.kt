package com.ar.dosarcusina.ui.upcoming

import com.ar.dosarcusina.core.deadlines.CompletionKind
import com.ar.dosarcusina.core.deadlines.CompletionShape
import com.ar.dosarcusina.core.urgency.DuePrecision
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.core.wording.formattedCompact

/**
 * Plain Romanian wording for every [CompletionShape] field, paper, replacement notice and outcome toast,
 * matching iOS `CompletionWording`.
 */
object CompletionWording {
    /** Primary CTA title: „Gata” for one-tap chores, „Am rezolvat” when details may follow. */
    fun actionTitle(shape: CompletionShape): String =
        if (shape.isOneTap) Word.app("Gata").written() else Word.app("Am rezolvat").written()

    /** Menu item title when offered from a secondary menu. */
    fun menuTitle(shape: CompletionShape): String =
        if (shape.isOneTap) Word.app("Gata").written() else Word.app("Am rezolvat…").written()

    /** Field title for cost: „Cât ai plătit” for bills/taxes, „Cât a costat” for jobs/policies. */
    fun costTitle(cost: CompletionShape.Cost): String = when (cost) {
        CompletionShape.Cost.COST -> Word.app("Cât a costat").written()
        CompletionShape.Cost.PAID -> Word.app("Cât ai plătit").written()
    }

    /**
     * Field title for a renewed end date: „Expiră pe” or „Se termină pe”, or „Expiră în” and
     * „Se termină în” for one known only by its month (a first-aid kit's „mai 2028”).
     */
    fun newEndTitle(newEnd: CompletionShape.NewEnd, precision: DuePrecision = DuePrecision.DAY): String {
        val byMonth = precision == DuePrecision.MONTH
        return when (newEnd) {
            CompletionShape.NewEnd.EXPIRES ->
                if (byMonth) Word.app("Expiră în").written() else Word.app("Expiră pe").written()
            CompletionShape.NewEnd.ENDS ->
                if (byMonth) Word.app("Se termină în").written() else Word.app("Se termină pe").written()
        }
    }

    /** Paper noun for a [CompletionKind]'s [CompletionShape.Paper]. */
    fun paperTitle(kind: CompletionKind): String = when (kind) {
        CompletionKind.VEHICLE_SERVICE,
        CompletionKind.TYRE_CHANGE,
        CompletionKind.BIKE_SERVICE,
        CompletionKind.CHIMNEY_SWEEP,
        CompletionKind.OWN_SERVICE,
        CompletionKind.BILL,
        -> Word.app("Factura").written()

        CompletionKind.BUILDING_TAX,
        CompletionKind.RENTAL_DECLARATION,
        CompletionKind.OWN_TAX,
        -> Word.app("Chitanța").written()

        CompletionKind.NEW_DOCUMENT -> Word.app("Actul nou").written()
        CompletionKind.NEW_CONTRACT, CompletionKind.NEW_LEASE -> Word.app("Contractul nou").written()
        CompletionKind.POLICY -> Word.app("Polița nouă").written()
        CompletionKind.ITP -> Word.app("Raportul ITP").written()
        CompletionKind.VIGNETTE -> Word.app("Rovinieta").written()
        CompletionKind.BOILER_CHECK, CompletionKind.GAS_CHECK -> Word.app("Procesul-verbal").written()
        CompletionKind.OWN_LEGAL -> Word.app("Dovada").written()
        CompletionKind.PET_VACCINE -> Word.app("Carnetul de sănătate").written()
        CompletionKind.CHECKUP -> Word.app("Rezultatele").written()
        CompletionKind.VACCINE -> Word.app("Adeverința de vaccinare").written()
        CompletionKind.OWN_HEALTH -> Word.app("Rezultatul").written()
        else -> Word.app("Notă").written()
    }

    /** Hint showing the last recorded cost, e.g. „Ultima dată: 450 lei”. */
    fun lastCostNote(money: Money?): String? =
        money?.let { Word.app("Ultima dată: %@", Word.text(it.formattedCompact())).written() }

    /** Replacement note inside the completion sheet when closing replaces a document. */
    @Suppress("MaxLineLength")
    fun replacementSheetNote(replaces: CompletionShape.Replaces): String = when (replaces) {
        is CompletionShape.Replaces.ThisSection -> Word.app(
            "Închid termenul și trec actul acesta ca expirat. Actul nou are altă serie și alt număr, așa că îl adaugi separat, cu poza lui.",
        ).written()

        is CompletionShape.Replaces.HoldersDocument -> Word.app(
            "Închid termenul. Cardul nou are alt număr, așa că îl adaugi separat, la acte, cu poza lui. De acolo îți amintesc când expiră.",
        ).written()
    }

    /** Replacement note on the deadline page after the document was replaced. */
    fun replacementPageNote(): String = Word.app(
        "Cel nou are altă serie și alt număr: adaugă-l ca act nou, cu poza lui. Pe acesta îl poți păstra sau șterge.",
    ).written()

    /** Message shown when opening a completion sheet for a cycle that is already closed. */
    fun cycleClosedMessage(): String = Word.app("Termenul nu mai e activ. Poate l-ai bifat deja.").written()

    /**
     * Toast message after completing [title], mentioning [nextDue] when it repeats: „… e pe 7 noiembrie.”,
     * or „… e în mai 2028.” for a deadline known only by its month ([precision]).
     */
    fun doneToast(title: String, nextDue: CalendarDay?, precision: DuePrecision = DuePrecision.DAY): String = when {
        nextDue == null -> Word.app("%@: gata.", Word.text(title)).written()
        precision == DuePrecision.MONTH -> Word.app(
            "%@: gata. Următorul termen e în %@.",
            Word.text(title),
            Word.text(DosarFormat.day(nextDue, precision)),
        ).written()
        else -> Word.app("%@: gata. Următorul termen e pe %@.", Word.text(title), Word.text(DosarFormat.day(nextDue)))
            .written()
    }

    /**
     * Toast once a deadline's day was moved: „Termenul e acum pe 7 noiembrie 2027.”, or „… în mai 2028.”
     * for one known only by its month, written as it is stored ([DuePrecision.storedDay]).
     */
    fun rescheduledToast(day: CalendarDay, precision: DuePrecision): String {
        val written = DosarFormat.longDay(precision.storedDay(day), precision)
        return if (precision == DuePrecision.MONTH) {
            Word.app("Termenul e acum în %@.", Word.text(written)).written()
        } else {
            Word.app("Termenul e acum pe %@.", Word.text(written)).written()
        }
    }

    /** Footnote showing the calculated next cycle date when completing a repeating deadline. */
    fun nextCycleFootnote(nextDue: CalendarDay?, precision: DuePrecision = DuePrecision.DAY): String? =
        nextDue?.let {
            val written = DosarFormat.longDay(precision.storedDay(it), precision)
            Word.app("Următorul termen: %@.", Word.text(written)).written()
        }
}
