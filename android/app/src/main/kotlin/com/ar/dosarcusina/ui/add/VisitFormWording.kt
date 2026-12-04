package com.ar.dosarcusina.ui.add

import com.ar.dosarcusina.catalog.VisitKind
import com.ar.dosarcusina.core.history.HistoryItemSnapshot
import com.ar.dosarcusina.core.history.MaintenanceLog
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.MeasurementUnit
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.core.wording.formatted
import com.ar.dosarcusina.store.history.VisitForm
import com.ar.dosarcusina.store.schema.Provider
import java.math.BigDecimal

/** Selected provider option in [com.ar.dosarcusina.ui.dosar.AddVisitFlow]. */
sealed interface VisitProviderChoice {
    data object None : VisitProviderChoice
    data class Existing(val provider: Provider) : VisitProviderChoice
    data object NewNamed : VisitProviderChoice
}

/** Plain Romanian wording helpers for the shaped visit form. */
object VisitFormWording {
    fun screenTitle(kind: VisitKind): String = when (kind) {
        VisitKind.SERVICE -> Word.app("Vizită la service").written()
        VisitKind.JOB -> Word.app("Am chemat un meseriaș").written()
        VisitKind.REPAIR, VisitKind.UPKEEP -> Word.app("Am făcut o lucrare").written()
        VisitKind.DOCTOR -> Word.app("Vizită la medic").written()
        VisitKind.VET -> Word.app("Vizită la veterinar").written()
        VisitKind.NOTE, VisitKind.NONE -> Word.app("Vizită").written()
    }

    fun workHeader(kind: VisitKind): String = when (kind) {
        VisitKind.SERVICE, VisitKind.JOB -> Word.app("Ce s-a lucrat").written()
        VisitKind.VET, VisitKind.DOCTOR, VisitKind.REPAIR, VisitKind.UPKEEP, VisitKind.NOTE, VisitKind.NONE ->
            Word.app("Ce s-a făcut").written()
    }

    fun workInstruction(kind: VisitKind, hasChecklist: Boolean): String = when {
        hasChecklist && kind == VisitKind.SERVICE -> Word.app("Atinge ce s-a lucrat. Prețul e opțional.").written()
        hasChecklist && kind == VisitKind.VET -> Word.app("Atinge ce i s-a făcut. Prețul e opțional.").written()
        hasChecklist -> Word.app("Atinge ce s-a făcut. Prețul e opțional.").written()
        kind == VisitKind.JOB -> Word.app("Câte un rând pentru fiecare lucrare. Prețul e opțional.").written()
        kind == VisitKind.VET -> Word.app("Câte un rând pentru fiecare tratament. Prețul e opțional.").written()
        else -> Word.app("Câte un rând pentru fiecare lucru făcut. Prețul e opțional.").written()
    }

    fun costLabel(kind: VisitKind): String = when (kind) {
        VisitKind.DOCTOR, VisitKind.VET -> Word.app("Cât a costat").written()
        else -> Word.app("Total").written()
    }

    fun saveButtonTitle(kind: VisitKind): String = when (kind) {
        VisitKind.JOB, VisitKind.REPAIR, VisitKind.UPKEEP -> Word.app("Salvează lucrarea").written()
        else -> Word.app("Salvează vizita").written()
    }

    fun savedToast(kind: VisitKind): String = when (kind) {
        VisitKind.JOB, VisitKind.REPAIR, VisitKind.UPKEEP -> Word.app("Lucrarea e în istoric.").written()
        else -> Word.app("Vizita e în istoric.").written()
    }

    fun requirementHint(form: VisitForm): String = when (form.kind) {
        VisitKind.REPAIR -> Word.app("Scrie ce s-a făcut ca să poți salva.").written()
        else -> Word.app("Bifează ce s-a lucrat sau scrie cât a costat ca să poți salva.").written()
    }

    fun sumFootnote(form: VisitForm, partsSum: BigDecimal?, currency: String): String? {
        if (partsSum != null) {
            val formatted = Money(partsSum, currency).formatted()
            return if (form.rowsAreParts) {
                Word.app("Piesele adună %@. Dacă e totalul, lasă câmpul gol.", Word.text(formatted)).written()
            } else {
                Word.app("Rândurile adună %@. Dacă e totalul, lasă câmpul gol.", Word.text(formatted)).written()
            }
        }
        return if (form.shape.costIsOptional) Word.app("Dacă a costat ceva.").written() else null
    }

    fun warrantyFootnote(warrantyUntil: CalendarDay?, visitDay: CalendarDay): String? {
        if (warrantyUntil == null) return null
        val dayText = DosarFormat.day(warrantyUntil)
        return if (visitDay <= warrantyUntil) {
            Word.app("Era în garanție, până pe %@.", Word.text(dayText)).written()
        } else {
            Word.app("Garanția s-a terminat pe %@.", Word.text(dayText)).written()
        }
    }

    fun counterFootnote(unit: MeasurementUnit?, hasEstimate: Boolean): String? {
        if (!hasEstimate) return null
        return if (unit == MeasurementUnit.ENGINE_HOURS) {
            Word.app("Cifra gri e doar o estimare. Scrie orele de pe contor, dacă le știi.").written()
        } else {
            Word.app("Cifra gri e doar o estimare. Scrie kilometrajul, dacă îl știi.").written()
        }
    }

    fun lastDoneSubtitle(componentKey: String, snapshots: List<HistoryItemSnapshot>): String? {
        val last = MaintenanceLog.lastItem(componentKey, snapshots) ?: return null
        val day = DosarFormat.day(DosarCalendar.day(last.occurredAt))
        return Word.app("Ultima dată: %@", Word.text(day)).written()
    }
}
