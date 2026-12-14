package com.ar.dosarcusina.store.repairs

import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.ObligationBlueprint
import com.ar.dosarcusina.catalog.BlueprintFactRole
import com.ar.dosarcusina.catalog.BlueprintFacts
import com.ar.dosarcusina.catalog.BuiltInBlueprints
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.catalog.VehicleFields
import com.ar.dosarcusina.catalog.factFields
import com.ar.dosarcusina.core.capture.CaptureAnalyzer
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.capture.InsuranceCover
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.ObligationStatus
import com.ar.dosarcusina.core.values.RomanianText
import com.ar.dosarcusina.store.BinderView
import com.ar.dosarcusina.store.Step
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.documents.DocumentKind
import com.ar.dosarcusina.store.obligations.DeadlineMutations
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Attachment
import com.ar.dosarcusina.store.schema.keptBlueprints
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.schema.validUntil
import com.ar.dosarcusina.store.schema.withKeptValues
import com.ar.dosarcusina.store.templates.behavior
import java.time.Instant

/**
 * CASCO policy values saved into a vehicle's RCA fields by mistake.
 * Moves RCA fields (`policyNumber`, `insurer`, `claimsPhone`) to CASCO fields when a CASCO policy
 * paper or CASCO deadline says the stored policy number belongs to CASCO and CASCO fields are empty.
 */
object CascoInRcaFieldsStep : DataRepairStep {
    override val id = DataRepairStepId.CASCO_IN_RCA_FIELDS
    override val group = DataRepairGroup.CASCO_IN_RCA

    private val fieldMoves = listOf(
        VehicleFields.POLICY_NUMBER to VehicleFields.CASCO_POLICY_NUMBER,
        VehicleFields.INSURER to VehicleFields.CASCO_INSURER,
        VehicleFields.CLAIMS_PHONE to VehicleFields.CASCO_CLAIMS_PHONE,
    )

    override fun findings(scan: DataRepairScan): List<DataRepairFinding> =
        scan.view.all(Tables.assets)
            .filter { !it.isExample && it.templateKey == BuiltInTemplates.Key.VEHICLE }
            .mapNotNull { asset ->
                val number = misplacedPolicyNumber(scan.view, asset) ?: return@mapNotNull null
                DataRepairFinding(
                    DataRepairFinding.id(id, RepairReading.key(asset.id)),
                    id,
                    DataRepairSubject.CascoInRca(asset.id, number, asset.name),
                )
            }

    override fun apply(findings: List<DataRepairFinding>, step: Step, context: DataRepairContext) {
        val approved = findings.mapNotNull { (it.subject as? DataRepairSubject.CascoInRca)?.assetId }.toSet()
        if (approved.isEmpty()) return
        val byId = step.all(Tables.assets).associateBy { it.id }
        for (assetId in approved) {
            moveAssetFields(step, byId[assetId])
        }
    }

    private fun moveAssetFields(step: Step, asset: Asset?) {
        asset ?: return
        misplacedPolicyNumber(step, asset) ?: return
        var values = asset.keptValues.value
        for ((fromKey, toKey) in fieldMoves) {
            val value = values[fromKey] ?: continue
            values = values.with(toKey, value).with(fromKey, null)
        }
        step.update(asset.withKeptValues(asset.keptValues.replacingValue(values)))
    }

    private fun misplacedPolicyNumber(view: BinderView, vehicle: Asset): String? {
        val values = vehicle.keptValues.value
        val rcaNumber = (values[VehicleFields.POLICY_NUMBER] as? FieldValue.Text)?.value
            ?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val cascoNumber = (values[VehicleFields.CASCO_POLICY_NUMBER] as? FieldValue.Text)?.value
            ?.trim()?.takeIf { it.isNotEmpty() }
        if (cascoNumber != null) return null

        val obligations = view.pointingAt(Tables.obligations, "asset", vehicle.pk)
            .mapNotNull { view.row(Tables.obligations, it) }
            .filter { ObligationStatus.stored(it.statusRaw) == ObligationStatus.ACTIVE }
        val hasRcaDeadline = obligations.any { it.blueprintKey == BuiltInBlueprints.VEHICLE_RCA }
        val hasCascoDeadline = obligations.any { it.blueprintKey == BuiltInBlueprints.VEHICLE_CASCO }
        if (hasRcaDeadline && !hasCascoDeadline) return null

        val policies = view.pointingAt(Tables.attachments, "asset", vehicle.pk)
            .mapNotNull { view.row(Tables.attachments, it) }
            .filter { !it.isArchived && it.kindRaw == DocumentKind.POLICY.raw }

        val targetCompact = RomanianText.compact(rcaNumber)
        val hasCascoPaper = policies.any { paper ->
            val text = paper.extractedText ?: return@any false
            val cover = InsuranceCover.read(text, listOf(InsuranceCover.RCA, InsuranceCover.CASCO))
            cover == InsuranceCover.CASCO &&
                (targetCompact.isEmpty() || targetCompact in RomanianText.compact(text) || hasCascoDeadline)
        }
        return if (hasCascoPaper || (hasCascoDeadline && !hasRcaDeadline)) rcaNumber else null
    }
}

/**
 * A home insurance policy paper kept in a home without an active deadline for its cover (PAD or
 * facultative home insurance). Creates the missing deadline and links the policy attachment.
 */
object HomePolicyWithoutDeadlineStep : DataRepairStep {
    override val id = DataRepairStepId.HOME_POLICY_WITHOUT_DEADLINE
    override val group = DataRepairGroup.POLICIES_WITHOUT_DEADLINE

    private data class Candidate(
        val asset: Asset,
        val attachment: Attachment,
        val blueprint: ObligationBlueprint,
        val day: CalendarDay,
        val paperTitle: String,
    )

    override fun findings(scan: DataRepairScan): List<DataRepairFinding> =
        findCandidates(scan.view, scan.context).map { candidate ->
            val assetKey = RepairReading.key(candidate.asset.id)
            val attachmentKey = RepairReading.key(candidate.attachment.id)
            DataRepairFinding(
                DataRepairFinding.id(id, assetKey, attachmentKey),
                id,
                DataRepairSubject.HomePolicyDeadline(
                    assetId = candidate.asset.id,
                    attachmentId = candidate.attachment.id,
                    blueprintKey = candidate.blueprint.key,
                    day = candidate.day,
                    paper = candidate.paperTitle,
                    section = candidate.asset.name,
                    blueprintTitle = candidate.blueprint.title,
                ),
            )
        }

    override fun apply(findings: List<DataRepairFinding>, step: Step, context: DataRepairContext) {
        val approved = findings.mapNotNull { it.subject as? DataRepairSubject.HomePolicyDeadline }
        if (approved.isEmpty()) return
        val current = findCandidates(step, context).associateBy { it.asset.id to it.attachment.id }
        val today = CalendarDay.of(context.now, context.zone)
        for (subject in approved) {
            applyCandidate(step, current[subject.assetId to subject.attachmentId], today, context)
        }
    }

    private fun applyCandidate(step: Step, candidate: Candidate?, today: CalendarDay, context: DataRepairContext) {
        candidate ?: return
        val created = DeadlineMutations.makeObligation(
            step = step,
            blueprint = candidate.blueprint,
            asset = candidate.asset,
            firstDue = candidate.day,
            today = today,
            now = context.now,
            builtIns = context.builtIns,
        )
        val freshAttachment = step.row(Tables.attachments, candidate.attachment.pk) ?: return
        step.update(freshAttachment.copy(obligation = created.pk))
    }

    private fun findCandidates(view: BinderView, context: DataRepairContext): List<Candidate> {
        val categories = RepairReading.categories(view)
        val builtInHome = context.builtIns.definition(BuiltInTemplates.Key.HOME)
        val homes = view.all(Tables.assets).filter { !it.isExample && it.templateKey == BuiltInTemplates.Key.HOME }
        val analyzer = CaptureAnalyzer.standard()
        return homes.mapNotNull { home ->
            val blueprints = (categories[home.templateKey]?.keptBlueprints?.items
                ?: builtInHome?.blueprints).orEmpty().associateBy { it.key }
            candidateForHome(view, home, blueprints, analyzer)
        }
    }

    private fun candidateForHome(
        view: BinderView,
        home: Asset,
        blueprints: Map<String, ObligationBlueprint>,
        analyzer: CaptureAnalyzer,
    ): Candidate? {
        val activeKeys = view.pointingAt(Tables.obligations, "asset", home.pk)
            .mapNotNull { view.row(Tables.obligations, it) }
            .filter { ObligationStatus.stored(it.statusRaw) == ObligationStatus.ACTIVE }
            .mapNotNull { it.blueprintKey }
            .toSet()

        val policies = view.pointingAt(Tables.attachments, "asset", home.pk)
            .mapNotNull { view.row(Tables.attachments, it) }
            .filter { !it.isArchived && it.obligation == null && it.kindRaw == DocumentKind.POLICY.raw }
            .sortedByDescending { it.createdAt }

        return policies.firstNotNullOfOrNull { paper ->
            val text = paper.extractedText
            val cover = text?.let { InsuranceCover.read(it, listOf(InsuranceCover.PAD, InsuranceCover.HOME)) }
                ?: InsuranceCover.HOME
            val blueprintKey = if (cover == InsuranceCover.PAD) {
                BuiltInBlueprints.HOME_PAD
            } else {
                BuiltInBlueprints.HOME_INSURANCE
            }
            val blueprint = blueprints[blueprintKey]?.takeUnless { blueprintKey in activeKeys }
            val day = paper.validUntil ?: readExpiry(analyzer, text, paper.createdAt)
            if (blueprint != null && day != null) {
                val paperTitle = paper.title?.takeIf { it.isNotBlank() } ?: paper.fileName
                Candidate(home, paper, blueprint, day, paperTitle)
            } else {
                null
            }
        }
    }

    private fun readExpiry(analyzer: CaptureAnalyzer, text: String?, referenceAt: Instant): CalendarDay? {
        if (text.isNullOrBlank()) return null
        val analysis = analyzer.analyze(
            text, emptyList(), referenceAt, asKind = CaptureDocumentKind.INSURANCE_POLICY,
        )
        return analysis.fields.firstOrNull { it.key == CaptureFieldKeys.EXPIRY_DATE }?.value?.day
    }
}

/**
 * A home's policy facts an earlier version kept where PAD keeps them while they belong to the optional policy, as the
 * iOS app's `HomePolicySetsStep`. A policy filed on the home that carries the number says which (its deadline, else its
 * text: PAD by name, any other home policy is the optional one); with no such paper, the home's running deadlines say
 * it when only one of the two runs. When it is the optional policy the repair moves the facts there, filling only what
 * the optional policy lacks; when it can't be told, the finding asks the owner to check. A home whose facts are PAD's,
 * or that already keeps the two apart, isn't listed.
 */
object HomePolicySetsStep : DataRepairStep {
    override val id = DataRepairStepId.HOME_POLICY_SETS
    override val group = DataRepairGroup.HOME_POLICIES

    /** Which policy a home's kept facts are. */
    enum class Cover { PAD, OPTIONAL, UNKNOWN }

    private class Candidate(
        val asset: Asset,
        /** What names the facts in the list: the policy number, else the insurer, else the phone. */
        val label: String,
        val cover: Cover,
        val pad: BlueprintFacts,
        val optional: BlueprintFacts,
    )

    override fun findings(scan: DataRepairScan): List<DataRepairFinding> =
        candidates(scan.view).map { candidate ->
            DataRepairFinding(
                DataRepairFinding.id(id, RepairReading.key(candidate.asset.id), candidate.label),
                id,
                DataRepairSubject.HomePolicySet(
                    candidate.asset.id, candidate.label, candidate.asset.name, candidate.cover,
                ),
            )
        }

    override fun apply(findings: List<DataRepairFinding>, step: Step, context: DataRepairContext) {
        val approved = findings.mapNotNull { finding ->
            (finding.subject as? DataRepairSubject.HomePolicySet)?.let { it.assetId to it.policyNumber }
        }.toSet()
        if (approved.isEmpty()) return
        for (candidate in candidates(step).filter { it.asset.id to it.label in approved }) {
            var values = candidate.asset.keptValues.value
            for (role in BlueprintFactRole.entries) {
                val from = candidate.pad.field(role)
                val value = from?.let { values[it] }
                if (from != null && value != null) {
                    val to = candidate.optional.field(role)
                    if (to != null && values[to] == null) values = values.with(to, value)
                    values = values.with(from, null)
                }
            }
            step.update(candidate.asset.withKeptValues(candidate.asset.keptValues.replacingValue(values)))
        }
    }

    private fun candidates(view: BinderView): List<Candidate> {
        val categories = RepairReading.categories(view)
        return view.all(Tables.assets).sortedBy { it.createdAt }.mapNotNull { asset ->
            val template = categories[asset.templateKey]
            if (asset.isExample || template?.behavior?.role != Role.HOME) return@mapNotNull null
            val blueprints = template.keptBlueprints.items
            val pad = blueprints.firstOrNull { it.key == BuiltInBlueprints.HOME_PAD }?.factFields
            val optional = blueprints.firstOrNull { it.key == BuiltInBlueprints.HOME_INSURANCE }?.factFields
            if (pad == null || optional == null || pad == optional) return@mapNotNull null
            candidate(view, asset, pad, optional)
        }
    }

    private fun candidate(
        view: BinderView,
        asset: Asset,
        pad: BlueprintFacts,
        optional: BlueprintFacts,
    ): Candidate? {
        val values = asset.keptValues.value
        fun text(facts: BlueprintFacts, role: BlueprintFactRole): String? =
            facts.field(role)?.let { (values[it] as? FieldValue.Text)?.value }?.takeIf { it.isNotEmpty() }
        val first = BlueprintFactRole.entries.firstNotNullOfOrNull { text(pad, it) }
        // Nothing kept, or the two already apart: nothing to tell.
        if (first == null || BlueprintFactRole.entries.any { text(optional, it) != null }) return null
        val number = text(pad, BlueprintFactRole.POLICY_NUMBER)
        val cover = cover(view, asset, number)
        return if (cover == Cover.PAD) null else Candidate(asset, number ?: first, cover, pad, optional)
    }

    /** Which policy the home's kept facts are: from the papers carrying its number, else from the running deadlines. */
    private fun cover(view: BinderView, asset: Asset, number: String?): Cover {
        val wanted = number?.let(RomanianText::compact).orEmpty()
        val papers = view.pointingAt(Tables.attachments, "asset", asset.pk)
            .mapNotNull { view.row(Tables.attachments, it) }
            .filter { paper ->
                paper.kindRaw == DocumentKind.POLICY.raw && !paper.isArchived && wanted.length >= MIN_NUMBER_LENGTH &&
                    paper.extractedText?.let { wanted in RomanianText.compact(it) } == true
            }
        val fromPapers = papers.mapNotNull { paperCover(view, it) }.toSet()
        return when {
            fromPapers.size == 1 -> fromPapers.single()
            fromPapers.size > 1 -> Cover.UNKNOWN
            else -> runningCover(view, asset)
        }
    }

    private fun paperCover(view: BinderView, paper: Attachment): Cover? =
        when (paper.obligation?.let { view.row(Tables.obligations, it) }?.blueprintKey) {
            BuiltInBlueprints.HOME_PAD -> Cover.PAD
            BuiltInBlueprints.HOME_INSURANCE -> Cover.OPTIONAL
            else -> paper.extractedText?.let(::textCover)
        }

    private fun textCover(text: String): Cover? = when {
        // A car's policy filed under the home says nothing about the home's.
        InsuranceCover.read(text, listOf(InsuranceCover.RCA, InsuranceCover.CASCO)) != null -> null
        InsuranceCover.read(text, listOf(InsuranceCover.PAD)) != null -> Cover.PAD
        else -> Cover.OPTIONAL
    }

    private fun runningCover(view: BinderView, asset: Asset): Cover {
        val running = view.pointingAt(Tables.obligations, "asset", asset.pk)
            .mapNotNull { view.row(Tables.obligations, it) }
            .filter { ObligationStatus.stored(it.statusRaw) in setOf(ObligationStatus.ACTIVE, ObligationStatus.PAUSED) }
            .mapNotNull { it.blueprintKey }.toSet()
        val pad = BuiltInBlueprints.HOME_PAD in running
        val optional = BuiltInBlueprints.HOME_INSURANCE in running
        return when {
            pad && !optional -> Cover.PAD
            optional && !pad -> Cover.OPTIONAL
            else -> Cover.UNKNOWN
        }
    }

    /** The shortest number a paper is searched for, so a stray few digits say nothing. */
    private const val MIN_NUMBER_LENGTH = 4
}
