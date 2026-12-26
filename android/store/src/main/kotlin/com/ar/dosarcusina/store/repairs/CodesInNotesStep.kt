package com.ar.dosarcusina.store.repairs

import com.ar.dosarcusina.core.text.CodesInText
import com.ar.dosarcusina.store.Step
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.sections.CodeKeeping
import com.ar.dosarcusina.store.sections.CodePlace
import com.ar.dosarcusina.store.security.SecretSealer

/** What the suggestion of codes in notes needs of this phone ([DataRepairContext.notedCodes]). */
class NotedCodes(
    /** Seals what it keeps: the phone's own, as every secret row's. */
    val sealer: SecretSealer = SecretSealer.NOT_YET,
    /** Whether the person put away the notice about a place on this phone („Nu e un cod”): left out here too. */
    val isPutAway: (CodePlace) -> Boolean = { false },
)

/**
 * Codes typed into notes before the app offered to keep them, as the iOS app's `CodesInNotesStep`
 * (ios/DosarCuSina/Services/Repairs/CodesInNotesStep.swift).
 *
 * Wherever a note or an ordinary row under Date importante holds a code now ([CodePlace.holdingCodes], the
 * rule the notice under a note reads), its section is offered to keep them, each as a sealed row, by the
 * notice's own change ([CodeKeeping.keep]). Nothing was saved wrongly, so its findings are suggestions
 * ([isSuggestion]): one calm note in Urmează's „Din timp”. A finding names the section (a locked one only
 * as locked), never the code, and its id holds only the record's id and how many codes it holds. A note on
 * something no section holds (a deadline of the whole household or its record in Istoric, a firm) can't be
 * kept anywhere: its finding only says so. One that lost its section is left out until it has one again
 * ([CodePlace.isLost]).
 */
object CodesInNotesStep : DataRepairStep {
    override val id = DataRepairStepId.CODES_IN_NOTES
    override val group = DataRepairGroup.CODES_IN_NOTES
    override val isSuggestion = true
    override val applyVerb = ApplyVerb.KEEP_SECRET

    /** Marks the finding of a note no section holds. */
    private const val NOWHERE = "nowhere"

    override fun findings(scan: DataRepairScan): List<DataRepairFinding> {
        val places = CodePlace.holdingCodes(scan.view).filterNot(scan.context.notedCodes.isPutAway)
        val (held, outside) = places.partition { it.section != null }
        val bySection = held.groupBy { requireNotNull(it.section) }
        val locks = scan.context.locks.binder(scan.view.all(Tables.templates), bySection.keys.map { it.templateKey })
        val kept = bySection.entries
            .sortedWith(compareBy({ it.key.name }, { RepairReading.key(it.key.id) }))
            .map { (section, holding) ->
                val count = holding.sumOf { it.codeCount }
                val isUnnamed = locks.isLocked(section.templateKey) || CodesInText.find(section.name).isNotEmpty()
                DataRepairFinding(
                    DataRepairFinding.id(id, RepairReading.key(section.id), count.toString()),
                    id,
                    DataRepairSubject.CodesInNotes(
                        section.id, fingerprint(holding), section.name.takeUnless { isUnnamed }, count,
                    ),
                )
            }
        return kept + outside.map { place ->
            DataRepairFinding(
                DataRepairFinding.id(id, RepairReading.key(place.recordId), place.codeCount.toString(), NOWHERE),
                id,
                DataRepairSubject.CodeWithoutSection(place.recordId, place.nameOutside, place.codeCount),
                isFixable = false,
            )
        }
    }

    override fun apply(findings: List<DataRepairFinding>, step: Step, context: DataRepairContext) {
        val approved = findings.mapNotNull { it.subject as? DataRepairSubject.CodesInNotes }
            .associate { it.sectionId to it.read }
        // Read again: a section whose places read otherwise than when it was offered changes nothing, and
        // is worked out again by the next detection.
        val holding = CodePlace.holdingCodes(step).filterNot(context.notedCodes.isPutAway)
            .groupBy { it.section?.id }
        for ((section, read) in approved) {
            val places = holding[section]?.takeIf { fingerprint(it) == read } ?: continue
            for (place in places) CodeKeeping.keep(place, step, context.notedCodes.sealer)
        }
    }

    /**
     * What a section's places read when they were offered, as a number kept only in memory with the finding:
     * never the text, never stored.
     */
    private fun fingerprint(places: List<CodePlace>): Int = places.map { it.recordId to it.reading }.hashCode()
}
