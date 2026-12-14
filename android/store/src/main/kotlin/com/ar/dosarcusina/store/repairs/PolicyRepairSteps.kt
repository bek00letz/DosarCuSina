package com.ar.dosarcusina.store.repairs

import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.archive.v3.ObligationBlueprint
import com.ar.dosarcusina.catalog.BlueprintFactRole
import com.ar.dosarcusina.catalog.BlueprintFacts
import com.ar.dosarcusina.catalog.BuiltInBlueprints
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.catalog.factFields
import com.ar.dosarcusina.catalog.isWorthScheduling
import com.ar.dosarcusina.core.capture.CaptureAnalyzer
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.capture.InsuranceCover
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.ObligationStatus
import com.ar.dosarcusina.core.values.RomanianText
import com.ar.dosarcusina.core.values.StoredDay
import com.ar.dosarcusina.store.BinderView
import com.ar.dosarcusina.store.Step
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.documents.DocumentKind
import com.ar.dosarcusina.store.obligations.DeadlineMutations
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Attachment
import com.ar.dosarcusina.store.schema.keptBlueprints
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.schema.withKeptValues
import com.ar.dosarcusina.store.templates.behavior
import java.time.Instant

/**
 * A car whose RCA fields hold a CASCO policy's facts, as the iOS app's `CascoInRCAFieldsStep`: a CASCO policy filed
 * on the car (its text names CASCO and not RCA: a page that also names RCA could be either) carries the number its
 * RCA field shows. Earlier versions could file a CASCO read as an RCA into RCA's fields. The repair moves every fact
 * the RCA deadline keeps (`BlueprintFacts`: the insurer, the number, the claims phone) to the field CASCO keeps for
 * it, filling only what CASCO lacks; one CASCO doesn't keep (who RCA insures) stays. Any category whose deadlines name
 * those facts is read; nothing is guessed from its deadlines alone.
 */
object CascoInRcaFieldsStep : DataRepairStep {
    override val id = DataRepairStepId.CASCO_IN_RCA_FIELDS
    override val group = DataRepairGroup.CASCO_IN_RCA

    private class Candidate(val asset: Asset, val number: String, val rca: BlueprintFacts, val casco: BlueprintFacts) {
        val key: String get() = "${RepairReading.key(asset.id)}:$number"
    }

    override fun findings(scan: DataRepairScan): List<DataRepairFinding> =
        candidates(scan.view).map { candidate ->
            DataRepairFinding(
                DataRepairFinding.id(id, RepairReading.key(candidate.asset.id), candidate.number),
                id,
                DataRepairSubject.CascoInRca(candidate.asset.id, candidate.number, candidate.asset.name),
            )
        }

    override fun apply(findings: List<DataRepairFinding>, step: Step, context: DataRepairContext) {
        val approved = findings.mapNotNull { finding ->
            (finding.subject as? DataRepairSubject.CascoInRca)
                ?.let { "${RepairReading.key(it.assetId)}:${it.policyNumber}" }
        }.toSet()
        if (approved.isEmpty()) return
        for (candidate in candidates(step).filter { it.key in approved }) {
            val values = movingFacts(candidate.asset.keptValues.value, candidate.rca, candidate.casco)
            step.update(candidate.asset.withKeptValues(candidate.asset.keptValues.replacingValue(values)))
        }
    }

    private fun candidates(view: BinderView): List<Candidate> {
        val categories = RepairReading.categories(view)
        return view.all(Tables.assets).sortedBy { it.createdAt }.mapNotNull { asset ->
            val blueprints = categories[asset.templateKey]?.keptBlueprints?.items.orEmpty()
            val rca = blueprints.firstOrNull { it.key == BuiltInBlueprints.VEHICLE_RCA }?.factFields
            val casco = blueprints.firstOrNull { it.key == BuiltInBlueprints.VEHICLE_CASCO }?.factFields
            if (asset.isExample || rca == null || casco == null) null else candidate(view, asset, rca, casco)
        }
    }

    private fun candidate(view: BinderView, asset: Asset, rca: BlueprintFacts, casco: BlueprintFacts): Candidate? {
        val field = rca.field(BlueprintFactRole.POLICY_NUMBER) ?: return null
        val number = (asset.keptValues.value[field] as? FieldValue.Text)?.value ?: return null
        val wanted = RomanianText.compact(number)
        val filedAsCasco = wanted.length >= MIN_NUMBER_LENGTH &&
            view.pointingAt(Tables.attachments, "asset", asset.pk)
                .mapNotNull { view.row(Tables.attachments, it) }
                .any { paper -> paper.kindRaw == DocumentKind.POLICY.raw && isCascoOnly(paper.extractedText, wanted) }
        return if (filedAsCasco) Candidate(asset, number, rca, casco) else null
    }

    /** Whether [text] is a CASCO policy's, and only CASCO's, that carries [wanted]. */
    private fun isCascoOnly(text: String?, wanted: String): Boolean =
        text != null && InsuranceCover.read(text, listOf(InsuranceCover.CASCO)) != null &&
            InsuranceCover.read(text, listOf(InsuranceCover.RCA)) == null &&
            wanted in RomanianText.compact(text)

    /** Moves each fact [from] keeps that [to] keeps too: filling only what [to] lacks, and clearing [from]'s. */
    private fun movingFacts(values: FieldValues, from: BlueprintFacts, to: BlueprintFacts): FieldValues {
        var moved = values
        for (role in BlueprintFactRole.entries) {
            val source = from.field(role)
            val value = source?.let { moved[it] }
            val target = to.field(role)
            if (source != null && value != null && target != null) {
                if (moved[target] == null) moved = moved.with(target, value)
                moved = moved.with(source, null)
            }
        }
        return moved
    }

    /** The shortest number a paper is searched for, so a stray few digits say nothing. */
    private const val MIN_NUMBER_LENGTH = 4
}

/**
 * A home policy filed without a deadline, as the iOS app's `HomePolicyWithoutDeadlineStep`: earlier versions made one
 * only for a PAD, so a home's optional policy was kept with no reminder. The policy's own text says when it ends (a
 * paper without text, or a car's policy filed under the home, says nothing); the repair adds its deadline on that day,
 * while it is still worth scheduling ([isWorthScheduling]), files the policy with it and keeps that day as the
 * policy's end. One per home and cover, from its newest paper; none for a cover whose deadline runs (active or
 * paused).
 */
object HomePolicyWithoutDeadlineStep : DataRepairStep {
    override val id = DataRepairStepId.HOME_POLICY_WITHOUT_DEADLINE
    override val group = DataRepairGroup.POLICIES_WITHOUT_DEADLINE

    private class Candidate(
        val asset: Asset,
        val attachment: Attachment,
        val blueprint: ObligationBlueprint,
        val day: CalendarDay,
    ) {
        val key: String get() = "${RepairReading.key(attachment.id)}:${blueprint.key}"
    }

    /** What reading a home's papers needs once. */
    private class Reading(val view: BinderView, val now: Instant, val today: CalendarDay) {
        val analyzer: CaptureAnalyzer = CaptureAnalyzer.standard()

        /** The day the policy's [text] says it ends. */
        fun end(text: String): CalendarDay? =
            analyzer.analyze(text, emptyList(), now, asKind = CaptureDocumentKind.INSURANCE_POLICY)
                .fields.firstOrNull { it.key == CaptureFieldKeys.EXPIRY_DATE }?.value?.day
    }

    override fun findings(scan: DataRepairScan): List<DataRepairFinding> =
        candidates(scan.view, scan.context).map { candidate ->
            DataRepairFinding(
                DataRepairFinding.id(id, RepairReading.key(candidate.attachment.id), candidate.blueprint.key),
                id,
                DataRepairSubject.HomePolicyDeadline(
                    assetId = candidate.asset.id,
                    attachmentId = candidate.attachment.id,
                    blueprintKey = candidate.blueprint.key,
                    day = candidate.day,
                    paper = displayTitle(candidate.attachment),
                    section = candidate.asset.name,
                    blueprintTitle = candidate.blueprint.title,
                ),
            )
        }

    override fun apply(findings: List<DataRepairFinding>, step: Step, context: DataRepairContext) {
        val approved = findings.mapNotNull { finding ->
            (finding.subject as? DataRepairSubject.HomePolicyDeadline)
                ?.let { "${RepairReading.key(it.attachmentId)}:${it.blueprintKey}" }
        }.toSet()
        if (approved.isEmpty()) return
        val today = CalendarDay.of(context.now, context.zone)
        for (candidate in candidates(step, context).filter { it.key in approved }) {
            val created = DeadlineMutations.makeObligation(
                step = step,
                blueprint = candidate.blueprint,
                asset = candidate.asset,
                firstDue = candidate.day,
                today = today,
                now = context.now,
                builtIns = context.builtIns,
            )
            step.row(Tables.attachments, candidate.attachment.pk)?.let { paper ->
                step.update(paper.copy(obligation = created.pk, validUntilISO = StoredDay.text(candidate.day)))
            }
        }
    }

    private fun candidates(view: BinderView, context: DataRepairContext): List<Candidate> {
        val categories = RepairReading.categories(view)
        val reading = Reading(view, context.now, CalendarDay.of(context.now, context.zone))
        return view.all(Tables.assets).sortedBy { it.createdAt }.flatMap { asset ->
            val template = categories[asset.templateKey]
            if (asset.isExample || template?.behavior?.role != Role.HOME) {
                emptyList()
            } else {
                homeCandidates(reading, asset, template.keptBlueprints.items)
            }
        }
    }

    private fun homeCandidates(reading: Reading, asset: Asset, blueprints: List<ObligationBlueprint>): List<Candidate> {
        val view = reading.view
        val running = view.pointingAt(Tables.obligations, "asset", asset.pk)
            .mapNotNull { view.row(Tables.obligations, it) }
            .filter { ObligationStatus.stored(it.statusRaw) in setOf(ObligationStatus.ACTIVE, ObligationStatus.PAUSED) }
            .mapNotNull { it.blueprintKey }
            .toMutableSet()
        val found = ArrayList<Candidate>()
        val papers = view.pointingAt(Tables.attachments, "asset", asset.pk)
            .mapNotNull { view.row(Tables.attachments, it) }
            .sortedByDescending { it.createdAt }
        for (paper in papers) {
            candidate(reading, asset, paper, blueprints, running)?.let { candidate ->
                found += candidate
                // One per home and cover.
                running += candidate.blueprint.key
            }
        }
        return found
    }

    private fun candidate(
        reading: Reading,
        asset: Asset,
        paper: Attachment,
        blueprints: List<ObligationBlueprint>,
        taken: Set<String>,
    ): Candidate? {
        val text = homePolicyText(paper) ?: return null
        val key = if (InsuranceCover.read(text, listOf(InsuranceCover.PAD)) != null) {
            BuiltInBlueprints.HOME_PAD
        } else {
            BuiltInBlueprints.HOME_INSURANCE
        }
        val blueprint = blueprints.firstOrNull { it.key == key }?.takeIf { key !in taken } ?: return null
        val values = asset.keptValues.value
        return reading.end(text)
            ?.takeIf { blueprint.isWorthScheduling(it, reading.today, values) }
            ?.let { Candidate(asset, paper, blueprint, it) }
    }

    /** The text of a home's policy filed on its own: none for a car's policy filed under the home. */
    private fun homePolicyText(paper: Attachment): String? {
        val text = paper.extractedText
        val isLoose = paper.kindRaw == DocumentKind.POLICY.raw && paper.obligation == null &&
            !paper.isArchived && !paper.isExample
        return text?.takeIf {
            isLoose && InsuranceCover.read(it, listOf(InsuranceCover.RCA, InsuranceCover.CASCO)) == null
        }
    }

    /** The title the person gave the paper, else its file name (the iOS app's `displayTitle`). */
    private fun displayTitle(paper: Attachment): String =
        paper.title?.takeIf { it.isNotBlank() } ?: paper.fileName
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
