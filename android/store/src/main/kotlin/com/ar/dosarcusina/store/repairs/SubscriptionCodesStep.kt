package com.ar.dosarcusina.store.repairs

import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.catalog.SubscriptionFields
import com.ar.dosarcusina.core.capture.CaptureText
import com.ar.dosarcusina.core.capture.ContractReader
import com.ar.dosarcusina.core.subscriptions.Service
import com.ar.dosarcusina.core.subscriptions.ServiceKind
import com.ar.dosarcusina.core.subscriptions.SubscriptionCode
import com.ar.dosarcusina.core.values.RomanianText
import com.ar.dosarcusina.store.BinderView
import com.ar.dosarcusina.store.Step
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.history.HistoryRecords
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Attachment
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.schema.withKeptValues
import com.ar.dosarcusina.store.templates.behavior
import java.util.UUID

/**
 * A subscription's code kept under another code's name, as the iOS app's `SubscriptionCodesStep`. Before
 * subscriptions kept the codes their service has ([Service.codes]), a bill's billing account was read and kept as its
 * client code, and a water or heating bill's place code as a gas CLC or an electricity POD.
 *
 * Nothing is guessed from the value alone: a client code and a billing account look alike. A code moves only where
 * the subscription's own papers say what it is: its documents' and its records' papers' kept text, read again by
 * today's reader ([ContractReader.identifierFields]) and kept as capture keeps it for the subscription's service
 * ([SubscriptionCode.keeping]), names the same value, compared as values are, as exactly one other code the service
 * has, and never under the field it is kept in; and that code's own field is empty or holds the same value. Two kept
 * codes said to be the same one are neither certain. Everything else stays as it is.
 */
object SubscriptionCodesStep : DataRepairStep {
    override val id = DataRepairStepId.SUBSCRIPTION_CODES
    override val group = DataRepairGroup.SUBSCRIPTION_CODES

    private class Candidate(val asset: Asset, val from: SubscriptionCode, val to: SubscriptionCode, val value: String) {
        val approval: Triple<UUID, String, String> get() = Triple(asset.id, from.fieldKey, to.fieldKey)
    }

    override fun findings(scan: DataRepairScan): List<DataRepairFinding> =
        candidates(scan.view).map { candidate ->
            DataRepairFinding(
                DataRepairFinding.id(
                    id,
                    RepairReading.key(candidate.asset.id),
                    candidate.from.name,
                    candidate.to.name,
                    RomanianText.compact(candidate.value),
                ),
                id,
                DataRepairSubject.SubscriptionCodeMove(
                    assetId = candidate.asset.id,
                    from = candidate.from.fieldKey,
                    to = candidate.to.fieldKey,
                    subscription = candidate.asset.name,
                    value = candidate.value,
                ),
            )
        }

    override fun apply(findings: List<DataRepairFinding>, step: Step, context: DataRepairContext) {
        val approved = findings.mapNotNull { finding ->
            (finding.subject as? DataRepairSubject.SubscriptionCodeMove)?.let { Triple(it.assetId, it.from, it.to) }
        }.toSet()
        if (approved.isEmpty()) return
        // Checked again: a code changed since the list was made stays.
        for (candidate in candidates(step).filter { it.approval in approved }) {
            // Each move reads the section as it is now: an earlier move may have changed it.
            val asset = step.row(Tables.assets, candidate.asset.pk) ?: continue
            val values = asset.keptValues.value
            val moved = values
                .with(candidate.to.fieldKey, values[candidate.to.fieldKey] ?: FieldValue.Text(candidate.value))
                .with(candidate.from.fieldKey, null)
            step.update(asset.withKeptValues(asset.keptValues.replacingValue(moved)))
        }
    }

    private fun candidates(view: BinderView): List<Candidate> {
        val categories = RepairReading.categories(view)
        return view.all(Tables.assets).sortedBy { it.createdAt }.flatMap { asset ->
            val service = ServiceKind.service(text(asset, SubscriptionFields.SERVICE))
            val plays = categories[asset.templateKey]?.behavior?.role == Role.SUBSCRIPTION
            if (asset.isExample || !plays || service == null) emptyList() else moves(view, asset, service)
        }
    }

    private fun moves(view: BinderView, asset: Asset, service: Service): List<Candidate> {
        val read = codesRead(view, asset, service.key)
        val moves = if (read.isEmpty()) {
            emptyList()
        } else {
            SubscriptionCode.all.mapNotNull { move(asset, it, service, read) }
        }
        // Two kept codes said to be the same one: neither is certain.
        return moves.filter { move -> moves.count { it.to == move.to } == 1 }
    }

    private fun move(
        asset: Asset,
        code: SubscriptionCode,
        service: Service,
        read: List<Pair<SubscriptionCode, String>>,
    ): Candidate? {
        val kept = text(asset, code.fieldKey) ?: return null
        val wanted = RomanianText.compact(kept)
        val readAs = read.filter { it.second == wanted }.map { it.first }.toSet()
        val target = readAs.singleOrNull()?.takeIf { code !in readAs && it in service.codes } ?: return null
        val there = (asset.keptValues.value[target.fieldKey] as? FieldValue.Text)?.value
        val free = there == null || RomanianText.compact(there) == wanted
        return if (free) Candidate(asset, code, target, kept) else null
    }

    /**
     * The codes the subscription's papers name (its own documents and its records' papers in Istoric), read again
     * from their kept text as capture reads and keeps them for [service], each value compared as values are.
     */
    private fun codesRead(view: BinderView, asset: Asset, service: String): List<Pair<SubscriptionCode, String>> {
        val papers = LinkedHashMap<UUID, Attachment>()
        val own = view.pointingAt(Tables.attachments, "asset", asset.pk).mapNotNull { view.row(Tables.attachments, it) }
        val filed = view.pointingAt(Tables.history, "asset", asset.pk)
            .mapNotNull { view.row(Tables.history, it) }
            .flatMap { HistoryRecords.papers(view, it) }
        for (paper in own + filed) papers[paper.id] = paper
        return papers.values.flatMap { paper ->
            val text = paper.extractedText?.takeIf { it.isNotEmpty() }
            val fields = text?.let { ContractReader.identifierFields(CaptureText(it)) }.orEmpty()
            SubscriptionCode.keeping(fields, service, { it.key }, { field, key -> field.copy(key = key) })
                .mapNotNull { field ->
                    val code = SubscriptionCode.ofCaptureKey(field.key)
                    val value = field.value.text
                    if (code != null && value != null) code to RomanianText.compact(value) else null
                }
        }
    }

    /** The text [asset] keeps under [field]; none for another kind of value, or an empty one. */
    private fun text(asset: Asset, field: String): String? =
        (asset.keptValues.value[field] as? FieldValue.Text)?.value?.takeIf { RomanianText.compact(it).isNotEmpty() }
}
