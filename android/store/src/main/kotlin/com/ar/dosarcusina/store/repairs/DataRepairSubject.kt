package com.ar.dosarcusina.store.repairs

import com.ar.dosarcusina.archive.v3.FieldDefinition
import com.ar.dosarcusina.archive.v3.ReminderProfile
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.core.urgency.DuePrecision
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.MeasurementUnit
import com.ar.dosarcusina.store.BinderView
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.obligations.LikelyDoubleCompletions
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.schema.keptSections
import java.util.Locale
import java.util.UUID

/**
 * What a finding is about, as the iOS app's `DataRepairFinding.Subject`: what applying it needs, and
 * the data the app words its sentence from (the names it shows, never with a card number in them).
 * The sentences are the iOS app's, which the app's strings carry; each subject says which.
 */
sealed interface DataRepairSubject {
    /**
     * A deadline from a first-version backup gets its blueprint and that blueprint's rule: „[deadline]”
     * la [section] a venit dintr-o copie de siguranță veche, fără regula lui. Îi pun regula obișnuită?
     */
    data class Blueprint(
        val obligationId: UUID,
        val blueprintKey: String,
        val deadline: String,
        val section: String,
    ) : DataRepairSubject

    /**
     * A record whose words hold a whole card number is kept with its last four digits: „[name]”
     * păstrează un număr de card întreg…, after „La [section],” when it belongs to a section.
     */
    data class CardNumbers(val record: RecordKey, val name: String, val section: String?) : DataRepairSubject

    /**
     * A day kept that can't be ([verdict]), set to [to] when that is known: worded by its verdict, with
     * where it is kept ([name], under [section] when there is one).
     */
    data class DayYear(
        val place: DayYearsStep.Place,
        val from: CalendarDay,
        val to: CalendarDay?,
        val verdict: DayYearsStep.Verdict,
        val name: String,
        val section: String?,
    ) : DataRepairSubject

    /**
     * A lesson capture learned whose label holds a value of the household's is forgotten: with its
     * issuer and label when [named], else without naming either (a locked category's paper, or no
     * issuer's name).
     */
    /**
     * A service deadline of a category of one's own whose note is only its rule, copied there by an
     * earlier version, has it taken away: La „[section]”, notița de la „[deadline]” spune doar cât de
     * des se face: „[note]”. O scot? Asta se vede oricum la Se repetă, mereu la zi. With no section, the
     * deadline's own name stands for it.
     */
    data class ServiceNote(val obligationId: UUID, val deadline: String, val section: String?, val note: String) :
        DataRepairSubject

    data class LessonLabel(val lessonId: UUID, val named: Named?) : DataRepairSubject {
        data class Named(val issuerName: String, val label: String)
    }

    /**
     * A counter reading that looks wrong, as the iOS app's `.reading`: worded by [unit] („Kilometrajul la
     * [section]” for kilometres, „Contorul la [section]” for another counter). With [to], it lost its last
     * digits: „… pare greșit: [value]. Corectez la [to]?”; without, it is ten times off its neighbours:
     * „… pare greșit: [value], pe [day]. Îl scot din citiri?”.
     */
    data class Reading(
        val logId: UUID,
        val value: Double,
        val to: Double?,
        val unit: MeasurementUnit?,
        val section: String,
        val day: CalendarDay,
    ) : DataRepairSubject

    /**
     * A visit's reading that was the visit form's estimate, as the iOS app's `.estimatedVisitReading`:
     * „[Kilometrajul|Contorul] la [section] la vizita din [day], [value], pare o estimare: e mai mare decât
     * citirea de după. O scot din citiri?”.
     */
    data class EstimatedVisitReading(
        val entryId: UUID,
        val value: Double,
        val unit: MeasurementUnit?,
        val section: String,
        val day: CalendarDay,
    ) : DataRepairSubject

    /**
     * A section's hero value that isn't what its readings say, as the iOS app's `.hero`: „… pare greșit:
     * [from]. Corectez la [to]?”, or with no [from], „… lipsește, deși are citiri. Pun [to]?”.
     */
    data class Hero(
        val assetId: UUID,
        val from: Double?,
        val to: Double,
        val unit: MeasurementUnit?,
        val section: String,
    ) : DataRepairSubject

    /**
     * A deadline an old reminder may have closed twice, as the iOS app's `.doubleCompletion`: „[deadline]”
     * la [section] pare închis de două ori, la câteva zile distanță. Anulez a doua oară?
     */
    data class DoubleCompletion(
        val candidate: LikelyDoubleCompletions.Candidate,
        val deadline: String,
        val section: String,
    ) : DataRepairSubject

    /**
     * A deadline gets the travel margin its document gives, as the iOS app's `.travelCutoff`, worded by
     * [reminders] (the sentence of when it reminds): with a margin, „[section]” e bun de călătorit doar până
     * pe [cutoff], cu [marginDays] înainte să expire. Schimb când te anunț?; without one, La „[section]”
     * contează doar data de expirare. Schimb când te anunț?
     */
    data class TravelCutoff(
        val obligationId: UUID,
        val marginDays: Int,
        val section: String,
        val reminders: ReminderProfile,
        val cutoff: CalendarDay?,
    ) : DataRepairSubject

    /**
     * A deadline that closes when its document is replaced stops repeating, as the iOS app's
     * `.stopsRepeating`: La „[section]”, „[deadline]” spune că se repetă, dar se închide când îl bifezi:
     * documentul nou are termenul lui. Opresc repetarea?
     */
    data class StopsRepeating(val obligationId: UUID, val deadline: String, val section: String) : DataRepairSubject

    /**
     * A section standing on its own is offered to move under the household's only section of the part
     * its category may belong to ([role], worded by `BelongingWording.moveSuggestion`): Trec
     * „[section]” la „[parent]”? Apare pe pagina locuinței și rămâne în „[category]”. With several of
     * that part, [assetId] and [parentId] are none and it only says how (`BelongingWording.severalNote`).
     */
    data class IntoHome(
        val assetId: UUID?,
        val parentId: UUID?,
        val role: Role,
        val section: String?,
        val parent: String?,
        val category: String,
    ) : DataRepairSubject

    /**
     * A car's kit deadline is offered its extinguisher on the same date ([due], known with [precision]):
     * La „[car]”, trusa medicală și stingătorul au acum termene separate. Adaug „Stingător”, tot în [due]?
     * Poți schimba apoi data fiecăruia.
     */
    data class KitAndExtinguisher(
        val kitId: UUID,
        val car: String,
        val due: CalendarDay,
        val precision: DuePrecision,
    ) : DataRepairSubject

    /**
     * A section whose notes or ordinary rows hold [count] codes, offered to keep them as secret rows: „[section]”:
     * 2 coduri de păstrat ca secrete. With no [section] it isn't named (it is locked, or its name holds a
     * code): Secțiune protejată: 2 coduri de păstrat ca secrete. [read] is what its places read when offered,
     * in memory only.
     */
    data class CodesInNotes(val sectionId: UUID, val read: Int, val section: String?, val count: Int) :
        DataRepairSubject

    /**
     * A note on something no section holds (a household deadline, a firm) holds [count] codes, which only the
     * person can take out: „[name]”: un cod într-o notă. Scoate-l din notă…, or without a name on its own.
     */
    data class CodeWithoutSection(val recordId: UUID, val name: String?, val count: Int) : DataRepairSubject

    /**
     * A record whose section was deleted on another device is kept in „Recuperate”, worded by its kind
     * alone (the section's lock isn't known, so nothing of it is named): Un termen a rămas fără
     * secțiune…, Un document…, O înregistrare din Istoric…, O citire de contor….
     */
    data class LostRecord(val kind: LostRecordsStep.Kind, val id: UUID) : DataRepairSubject

    /**
     * Firms kept twice (the same name or CUI) are joined into the one kept first: „[name]” apare de mai
     * multe ori în Agendă (același nume sau același CUI). Le unesc într-una?
     */
    data class DuplicateProviders(val keptId: UUID, val duplicateIds: List<UUID>, val name: String) :
        DataRepairSubject

    /**
     * A document moved here that still points at another section's deadline or visit, as the iOS app's
     * `.staleLinks`: „[document]” din [place] e încă legat de locul de unde l-ai mutat. Îl dezleg de acolo?
     */
    data class StaleLinks(
        val attachmentId: UUID,
        val obligationId: UUID?,
        val historyEntryId: UUID?,
        val document: String,
        val place: String,
    ) : DataRepairSubject

    /**
     * A visit saved without its invoice while the one invoice that fits sits loose beside it, as the iOS app's
     * `.visitInvoice`: Vizita din [day] la [section] s-a salvat fără factura ei, care e alături. O leg de vizită?
     */
    data class VisitInvoice(val visitId: UUID, val invoiceId: UUID, val day: CalendarDay, val section: String) :
        DataRepairSubject

    /**
     * The same visit's invoice logged more than once in a section's history, as the iOS app's `.sameVisit`:
     * Factura din [day] e trecută de mai multe ori în istoricul „[section]”. O las o singură dată?
     */
    data class SameVisit(val keep: UUID, val merge: List<UUID>, val day: CalendarDay, val section: String) :
        DataRepairSubject

    /**
     * A visit's labour line an earlier version kept as a part, as the iOS app's `.labourPart`: La „[place]”,
     * rândul „[line]” din vizita din [day] e trecut ca piesă. Îl păstrez ca manoperă a vizitei? Costul
     * vizitei rămâne același. [place] is the section's name, else the visit's title, else the line's.
     */
    data class LabourPart(val itemId: UUID, val place: String, val line: String, val day: CalendarDay?) :
        DataRepairSubject

    /** A CASCO policy saved into a vehicle's RCA fields. */
    data class CascoInRca(val assetId: UUID, val policyNumber: String, val section: String) : DataRepairSubject

    /** A home insurance policy paper sitting in a home without a matching deadline. */
    data class HomePolicyDeadline(
        val assetId: UUID,
        val attachmentId: UUID,
        val blueprintKey: String,
        val day: CalendarDay,
        val paper: String,
        val section: String,
        val blueprintTitle: String,
    ) : DataRepairSubject

    /** A home policy (PAD vs facultative) written in the other policy set's fields. */
    data class HomePolicySet(
        val assetId: UUID,
        val policyNumber: String,
        val section: String,
        val cover: HomePolicySetsStep.Cover,
    ) : DataRepairSubject

    /** A policy number split across fields or kept partially when the paper has its complete series+number. */
    data class PolicyNumberParts(
        val assetId: UUID,
        val field: String,
        val to: String?,
        val section: String,
        val blueprintTitle: String,
        val kept: String,
    ) : DataRepairSubject

    /** The same utility bill logged more than once in a subscription's history. */
    data class SameBill(val keep: UUID, val merge: List<UUID>, val section: String, val day: CalendarDay) :
        DataRepairSubject

    /** A meter reading from an estimated bill that wasn't marked as estimated yet. */
    data class ReadingEstimate(
        val logId: UUID,
        val value: Double,
        val unit: MeasurementUnit?,
        val section: String,
        val day: CalendarDay,
    ) : DataRepairSubject

    /** A subscription code stored in the wrong code field for its service/format. */
    data class SubscriptionCodeMove(
        val assetId: UUID,
        val from: String,
        val to: String,
        val subscription: String,
        val value: String,
    ) : DataRepairSubject

    /** Citizenships read from a person's identity documents that aren't stored on the person yet. */
    data class Citizenships(val personId: UUID, val add: List<String>, val person: String) : DataRepairSubject
}

/** A record by its kind and its key (`Table.keyOf`: its id, a category's key), as the iOS app's `RecordRef`. */
data class RecordKey(val type: String, val key: String)

/** What the steps read alike. */
internal object RepairReading {
    /** The categories by key, the first by row when a key repeats (`TemplateStore.templatesByKey`). */
    fun categories(view: BinderView): Map<String, CategoryTemplate> {
        val byKey = LinkedHashMap<String, CategoryTemplate>()
        for (template in view.all(Tables.templates)) byKey.putIfAbsent(template.key, template)
        return byKey
    }

    /** Every field of [template], in its sections' order (`TemplateDefinition.allFields`). */
    fun fields(template: CategoryTemplate): List<FieldDefinition> = template.keptSections.items.flatMap { it.fields }

    /** An id as a finding names it: the iOS app's `uuidString`, in capitals. */
    fun key(id: UUID): String = id.toString().uppercase(Locale.ROOT)
}
