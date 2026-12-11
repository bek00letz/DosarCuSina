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
 * PAD and facultative home insurance fields swapped between the two sets on a home.
 */
object HomePolicySetsStep : DataRepairStep {
    override val id = DataRepairStepId.HOME_POLICY_SETS
    override val group = DataRepairGroup.HOME_POLICIES

    enum class Cover {
        PAD_IN_OPTIONAL,
        HOME_IN_PAD,
    }

    private val padKeys = listOf(
        HomeFields.POLICY_NUMBER,
        HomeFields.INSURER,
        HomeFields.CLAIMS_PHONE,
        HomeFields.INSURED_SUM,
    )

    private val optionalKeys = listOf(
        HomeFields.OPTIONAL_POLICY_NUMBER,
        HomeFields.OPTIONAL_INSURER,
        HomeFields.OPTIONAL_CLAIMS_PHONE,
        HomeFields.OPTIONAL_INSURED_SUM,
    )

    override fun findings(scan: DataRepairScan): List<DataRepairFinding> =
        scan.view.all(Tables.assets)
            .filter { !it.isExample && it.templateKey == BuiltInTemplates.Key.HOME }
            .mapNotNull { home ->
                val detected = detect(scan.view, home) ?: return@mapNotNull null
                DataRepairFinding(
                    DataRepairFinding.id(id, RepairReading.key(home.id)),
                    id,
                    DataRepairSubject.HomePolicySet(home.id, detected.first, home.name, detected.second),
                )
            }

    override fun apply(findings: List<DataRepairFinding>, step: Step, context: DataRepairContext) {
        val approved = findings.mapNotNull { it.subject as? DataRepairSubject.HomePolicySet }
            .associateBy { it.assetId }
        if (approved.isEmpty()) return
        val assetsById = step.all(Tables.assets).associateBy { it.id }
        for ((assetId, subject) in approved) {
            applySwap(step, assetsById[assetId], subject)
        }
    }

    private fun applySwap(step: Step, home: Asset?, subject: DataRepairSubject.HomePolicySet) {
        home ?: return
        val detected = detect(step, home) ?: return
        if (detected.second != subject.cover) return
        val moves = when (subject.cover) {
            Cover.PAD_IN_OPTIONAL -> optionalKeys.zip(padKeys)
            Cover.HOME_IN_PAD -> padKeys.zip(optionalKeys)
        }
        var values = home.keptValues.value
        for ((from, to) in moves) {
            val value = values[from] ?: continue
            values = values.with(to, value).with(from, null)
        }
        step.update(home.withKeptValues(home.keptValues.replacingValue(values)))
    }

    private fun detect(view: BinderView, home: Asset): Pair<String, Cover>? {
        val values = home.keptValues.value
        val padNumber = (values[HomeFields.POLICY_NUMBER] as? FieldValue.Text)?.value
            ?.trim()?.takeIf { it.isNotEmpty() }
        val optNumber = (values[HomeFields.OPTIONAL_POLICY_NUMBER] as? FieldValue.Text)?.value
            ?.trim()?.takeIf { it.isNotEmpty() }
        val padInsurer = (values[HomeFields.INSURER] as? FieldValue.Text)?.value.orEmpty()
        val optInsurer = (values[HomeFields.OPTIONAL_INSURER] as? FieldValue.Text)?.value.orEmpty()

        val policies = view.pointingAt(Tables.attachments, "asset", home.pk)
            .mapNotNull { view.row(Tables.attachments, it) }
            .filter { !it.isArchived && it.kindRaw == DocumentKind.POLICY.raw }

        val padInOptional = optNumber != null && padNumber == null &&
            (isPaidText(optInsurer) || paperMatchesCover(policies, InsuranceCover.PAD, optNumber))
        val homeInPad = padNumber != null && optNumber == null &&
            !isPaidText(padInsurer) && paperMatchesCover(policies, InsuranceCover.HOME, padNumber)

        return when {
            padInOptional -> optNumber to Cover.PAD_IN_OPTIONAL
            homeInPad -> padNumber to Cover.HOME_IN_PAD
            else -> null
        }
    }

    private fun isPaidText(insurer: String): Boolean =
        RomanianText.fold(insurer) in setOf("paid", "pad")

    private fun paperMatchesCover(policies: List<Attachment>, coverKey: String, policyNumber: String): Boolean {
        val compactNumber = RomanianText.compact(policyNumber)
        return policies.any { paper ->
            val text = paper.extractedText ?: return@any false
            val cover = InsuranceCover.read(text, listOf(InsuranceCover.PAD, InsuranceCover.HOME))
            cover == coverKey && compactNumber in RomanianText.compact(text)
        }
    }
}
