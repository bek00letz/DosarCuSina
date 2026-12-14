package com.ar.dosarcusina.store.repairs

import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.ObligationBlueprint
import com.ar.dosarcusina.catalog.BlueprintFactRole
import com.ar.dosarcusina.catalog.factFields
import com.ar.dosarcusina.core.capture.CaptureText
import com.ar.dosarcusina.core.capture.CompositeValue
import com.ar.dosarcusina.core.capture.RomanianFieldExtractor
import com.ar.dosarcusina.store.BinderView
import com.ar.dosarcusina.store.Step
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.documents.DocumentKind
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Attachment
import com.ar.dosarcusina.store.schema.keptBlueprints
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.schema.withKeptValues

/**
 * A policy number kept with only its series („RO/00/X00/XX”), as earlier versions could keep when one reader read the
 * series and another the number into two fields, as the iOS app's `PolicyNumberPartsStep`. Any deadline whose facts
 * name a policy number is checked (a car's RCA and CASCO, a home's policies), by the one rule for values printed in
 * parts (`CompositeValue.policy`).
 *
 * When a policy filed on the section still has its read text, the rule reads the whole value from it again and the
 * repair offers it. Otherwise the finding only says to read the policy again ([DataRepairFinding.isFixable] false):
 * nothing is guessed.
 */
object PolicyNumberPartsStep : DataRepairStep {
    override val id = DataRepairStepId.POLICY_NUMBER_PARTS
    override val group = DataRepairGroup.POLICY_NUMBERS

    private data class Candidate(
        val asset: Asset,
        val field: String,
        val blueprintTitle: String,
        /** What is kept: the series alone. */
        val kept: String,
        /** The whole value a filed policy's text gives, when one gives it. */
        val whole: String?,
    )

    /** Whether [value] is a policy number missing its number: a series and nothing else. */
    fun isMissingItsNumber(value: String): Boolean {
        val parts = CompositeValue.policy.parts(value) ?: return false
        return parts.series != null && parts.number == null
    }

    /**
     * The whole value of [kept] in a policy's read [text]: read by the rule as a whole (never a number alone, never two
     * values that differ), with the same series.
     */
    fun whole(kept: String, text: String): String? {
        val found = RomanianFieldExtractor.policyNumber(CaptureText(text)) ?: return null
        val complete = found.quality >= CompositeValue.Quality.JOINED_FROM_TWO_PLACES &&
            found.parts.series != null && found.parts.number != null
        return found.value.takeIf { complete && CompositeValue.policy.agreement(kept, it) == it }
    }

    override fun findings(scan: DataRepairScan): List<DataRepairFinding> =
        candidates(scan.view, scan.context).map { c ->
            DataRepairFinding(
                DataRepairFinding.id(id, RepairReading.key(c.asset.id), c.field, c.kept, c.whole.orEmpty()),
                id,
                DataRepairSubject.PolicyNumberParts(
                    c.asset.id, c.field, c.whole, c.asset.name, c.blueprintTitle, c.kept,
                ),
                isFixable = c.whole != null,
            )
        }

    override fun apply(findings: List<DataRepairFinding>, step: Step, context: DataRepairContext) {
        val approved = findings.mapNotNull { finding ->
            val subject = finding.subject as? DataRepairSubject.PolicyNumberParts
            subject?.to?.let { Triple(subject.assetId, subject.field, it) }
        }.toSet()
        if (approved.isEmpty()) return
        for (candidate in candidates(step, context)) {
            val asked = candidate.whole?.let { Triple(candidate.asset.id, candidate.field, it) }
            val whole = candidate.whole?.takeIf { asked in approved } ?: continue
            val values = candidate.asset.keptValues.value.with(candidate.field, FieldValue.Text(whole))
            step.update(candidate.asset.withKeptValues(candidate.asset.keptValues.replacingValue(values)))
        }
    }

    private fun candidates(view: BinderView, context: DataRepairContext): List<Candidate> {
        val categories = RepairReading.categories(view)
        return view.all(Tables.assets).filter { !it.isExample }.sortedBy { it.createdAt }.flatMap { asset ->
            val blueprints = categories[asset.templateKey]?.keptBlueprints?.items
                ?: context.builtIns.definition(asset.templateKey)?.blueprints.orEmpty()
            candidates(view, asset, blueprints)
        }
    }

    private fun candidates(view: BinderView, asset: Asset, blueprints: List<ObligationBlueprint>): List<Candidate> {
        val found = mutableListOf<Candidate>()
        for (blueprint in blueprints) {
            val field = blueprint.factFields?.field(BlueprintFactRole.POLICY_NUMBER)
            val kept = field?.let { (asset.keptValues.value[it] as? FieldValue.Text)?.value }
                ?.takeIf { isMissingItsNumber(it) && found.none { other -> other.field == field } }
            if (field != null && kept != null) {
                val whole = policies(view, asset, blueprint).firstNotNullOfOrNull { paper ->
                    paper.extractedText?.let { whole(kept, it) }
                }
                found += Candidate(asset, field, blueprint.title, kept, whole)
            }
        }
        return found
    }

    /** The policies filed on the section with their read text, [blueprint]'s deadline's first, newest first. */
    private fun policies(view: BinderView, asset: Asset, blueprint: ObligationBlueprint): List<Attachment> {
        val ofThisDeadline = { paper: Attachment ->
            paper.obligation?.let { view.row(Tables.obligations, it) }?.blueprintKey == blueprint.key
        }
        return view.pointingAt(Tables.attachments, "asset", asset.pk)
            .mapNotNull { view.row(Tables.attachments, it) }
            .filter { it.kindRaw == DocumentKind.POLICY.raw && !it.isExample && !it.extractedText.isNullOrEmpty() }
            .sortedWith(compareByDescending<Attachment> { ofThisDeadline(it) }.thenByDescending { it.createdAt })
    }
}
