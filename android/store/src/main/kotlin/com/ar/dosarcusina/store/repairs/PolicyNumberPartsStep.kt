package com.ar.dosarcusina.store.repairs

import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.ObligationBlueprint
import com.ar.dosarcusina.catalog.BuiltInBlueprints
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.catalog.HomeFields
import com.ar.dosarcusina.catalog.VehicleFields
import com.ar.dosarcusina.core.capture.CaptureAnalyzer
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.capture.CaptureText
import com.ar.dosarcusina.core.capture.RomanianFieldExtractor
import com.ar.dosarcusina.core.values.RomanianText
import com.ar.dosarcusina.store.BinderView
import com.ar.dosarcusina.store.Step
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.documents.DocumentKind
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Attachment
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.schema.keptBlueprints
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.schema.withKeptValues

/**
 * Policy numbers that kept only the trailing digits while the policy paper prints the full
 * series and number (`CompositeValue.policy`). Restores the complete policy number.
 */
object PolicyNumberPartsStep : DataRepairStep {
    override val id = DataRepairStepId.POLICY_NUMBER_PARTS
    override val group = DataRepairGroup.POLICY_NUMBERS

    private data class Candidate(
        val asset: Asset,
        val field: String,
        val kept: String,
        val to: String,
        val blueprintTitle: String,
    )

    private val policySlots = listOf(
        Triple(BuiltInTemplates.Key.VEHICLE, VehicleFields.POLICY_NUMBER, BuiltInBlueprints.VEHICLE_RCA),
        Triple(BuiltInTemplates.Key.VEHICLE, VehicleFields.CASCO_POLICY_NUMBER, BuiltInBlueprints.VEHICLE_CASCO),
        Triple(BuiltInTemplates.Key.HOME, HomeFields.POLICY_NUMBER, BuiltInBlueprints.HOME_PAD),
        Triple(BuiltInTemplates.Key.HOME, HomeFields.OPTIONAL_POLICY_NUMBER, BuiltInBlueprints.HOME_INSURANCE),
    )

    override fun findings(scan: DataRepairScan): List<DataRepairFinding> =
        findCandidates(scan.view, scan.context).map { c ->
            DataRepairFinding(
                DataRepairFinding.id(id, RepairReading.key(c.asset.id), c.field),
                id,
                DataRepairSubject.PolicyNumberParts(c.asset.id, c.field, c.to, c.asset.name, c.blueprintTitle, c.kept),
            )
        }

    override fun apply(findings: List<DataRepairFinding>, step: Step, context: DataRepairContext) {
        val approved = findings.mapNotNull { it.subject as? DataRepairSubject.PolicyNumberParts }
        if (approved.isEmpty()) return
        val candidates = findCandidates(step, context).associateBy { it.asset.id to it.field }
        for (subject in approved) {
            val candidate = candidates[subject.assetId to subject.field] ?: continue
            val values = candidate.asset.keptValues.value.with(candidate.field, FieldValue.Text(candidate.to))
            step.update(candidate.asset.withKeptValues(candidate.asset.keptValues.replacingValue(values)))
        }
    }

    private fun findCandidates(view: BinderView, context: DataRepairContext): List<Candidate> {
        val categories = RepairReading.categories(view)
        val analyzer = CaptureAnalyzer.standard()
        return view.all(Tables.assets)
            .filter { !it.isExample }
            .flatMap { asset -> candidatesForAsset(view, asset, categories, context, analyzer) }
    }

    private fun candidatesForAsset(
        view: BinderView,
        asset: Asset,
        categories: Map<String, CategoryTemplate>,
        context: DataRepairContext,
        analyzer: CaptureAnalyzer,
    ): List<Candidate> {
        val slots = policySlots.filter { it.first == asset.templateKey }
        if (slots.isEmpty()) return emptyList()
        val papers = view.pointingAt(Tables.attachments, "asset", asset.pk)
            .mapNotNull { view.row(Tables.attachments, it) }
            .filter { !it.isArchived && it.kindRaw == DocumentKind.POLICY.raw && !it.extractedText.isNullOrBlank() }
        val readNumbers = readPolicyNumbers(papers, analyzer)
        if (readNumbers.isEmpty()) return emptyList()

        val blueprints = (categories[asset.templateKey]?.keptBlueprints?.items
            ?: context.builtIns.definition(asset.templateKey)?.blueprints).orEmpty().associateBy { it.key }
        val values = asset.keptValues.value

        return slots.mapNotNull { (_, field, bpKey) ->
            candidateForSlot(asset, field, bpKey, values[field], readNumbers, blueprints)
        }
    }

    private fun readPolicyNumbers(papers: List<Attachment>, analyzer: CaptureAnalyzer): List<String> =
        papers.flatMap { paper ->
            val text = paper.extractedText ?: return@flatMap emptyList()
            val direct = RomanianFieldExtractor.policyNumber(CaptureText(text))?.value
            val analyzed = analyzer.analyze(
                text, emptyList(), paper.createdAt, asKind = CaptureDocumentKind.INSURANCE_POLICY,
            ).fields.firstOrNull { it.key == CaptureFieldKeys.POLICY_NUMBER }?.value?.text
            listOfNotNull(direct, analyzed)
        }

    private fun candidateForSlot(
        asset: Asset,
        field: String,
        bpKey: String,
        stored: FieldValue?,
        readNumbers: List<String>,
        blueprints: Map<String, ObligationBlueprint>,
    ): Candidate? {
        val kept = (stored as? FieldValue.Text)?.value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val keptCompact = RomanianText.compact(kept)
        val full = readNumbers.firstOrNull { candidate ->
            val candidateCompact = RomanianText.compact(candidate)
            candidateCompact != keptCompact &&
                candidateCompact.length > keptCompact.length &&
                candidateCompact.endsWith(keptCompact)
        } ?: return null
        val title = blueprints[bpKey]?.title ?: bpKey
        return Candidate(asset, field, kept, full, title)
    }
}
