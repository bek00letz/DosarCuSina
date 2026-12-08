package com.ar.dosarcusina.store.repairs

import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.MemberFields
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.core.readiness.Citizenship
import com.ar.dosarcusina.core.readiness.ReadinessValue
import com.ar.dosarcusina.core.readiness.ReadinessValues
import com.ar.dosarcusina.core.readiness.TravelData
import com.ar.dosarcusina.store.BinderView
import com.ar.dosarcusina.store.Step
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.schema.withKeptValues
import com.ar.dosarcusina.store.templates.behavior

/**
 * People whose personal documents print a citizenship that isn't saved on their member record yet
 * (`MemberFields.CITIZENSHIP`). Reads nationalities via [Citizenship] and keeps missing ones.
 */
object CitizenshipsStep : DataRepairStep {
    override val id = DataRepairStepId.CITIZENSHIPS
    override val group = DataRepairGroup.CITIZENSHIPS

    private val citizenship: Citizenship get() = TravelData.builtIn.citizenship

    private data class Candidate(val person: Asset, val add: List<String>)

    override fun findings(scan: DataRepairScan): List<DataRepairFinding> =
        findCandidates(scan.view).map { candidate ->
            DataRepairFinding(
                DataRepairFinding.id(id, RepairReading.key(candidate.person.id)),
                id,
                DataRepairSubject.Citizenships(candidate.person.id, candidate.add, candidate.person.name),
            )
        }

    override fun apply(findings: List<DataRepairFinding>, step: Step, context: DataRepairContext) {
        val approved = findings.mapNotNull { it.subject as? DataRepairSubject.Citizenships }
        if (approved.isEmpty()) return
        val candidates = findCandidates(step).associateBy { it.person.id }
        for (subject in approved) {
            applyCandidate(step, candidates[subject.personId], subject.add)
        }
    }

    private fun applyCandidate(step: Step, candidate: Candidate?, add: List<String>) {
        candidate ?: return
        val personReadiness = readinessValues(candidate.person.keptValues.value)
        val kept = citizenship.kept(personReadiness)
        val updated = citizenship.keeping(kept + add, personReadiness) ?: return
        val choices = (updated[MemberFields.CITIZENSHIP] as? ReadinessValue.Choices)?.keys ?: return
        val newValues = candidate.person.keptValues.value.with(MemberFields.CITIZENSHIP, FieldValue.Choices(choices))
        step.update(candidate.person.withKeptValues(candidate.person.keptValues.replacingValue(newValues)))
    }

    private fun findCandidates(view: BinderView): List<Candidate> {
        val categories = RepairReading.categories(view)
        val assets = view.all(Tables.assets).filter { !it.isExample }
        val people = assets.filter { categories[it.templateKey]?.behavior?.role == Role.HOLDER }
        val documentsByParent = assets.filter { asset ->
            asset.parent != null && categories[asset.templateKey]?.behavior?.role == Role.PERSONAL_DOCUMENT
        }.groupBy { it.parent }

        return people.mapNotNull { person ->
            val docs = documentsByParent[person.pk].orEmpty()
            if (docs.isEmpty()) return@mapNotNull null
            val personValues = readinessValues(person.keptValues.value)
            val kept = citizenship.kept(personValues)
            val printed = citizenship.read(docs.map { readinessValues(it.keptValues.value) })
            val missing = citizenship.ordered(printed.filter { it !in kept })
            if (missing.isEmpty()) null else Candidate(person, missing)
        }
    }

    private fun readinessValues(values: FieldValues): ReadinessValues {
        val mapped = values.storage.mapValues { (_, value) ->
            when (value) {
                is FieldValue.Text -> ReadinessValue.Text(value.value)
                is FieldValue.Day -> ReadinessValue.Day(value.value)
                is FieldValue.Choices -> ReadinessValue.Choices(value.value)
                else -> ReadinessValue.Other
            }
        }
        return ReadinessValues(mapped)
    }
}
