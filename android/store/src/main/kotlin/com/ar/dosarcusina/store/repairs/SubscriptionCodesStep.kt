package com.ar.dosarcusina.store.repairs

import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.catalog.SubscriptionFields
import com.ar.dosarcusina.core.capture.CaptureText
import com.ar.dosarcusina.core.capture.ContractReader
import com.ar.dosarcusina.core.subscriptions.ServiceKind
import com.ar.dosarcusina.core.subscriptions.SubscriptionCode
import com.ar.dosarcusina.store.BinderView
import com.ar.dosarcusina.store.Step
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.schema.withKeptValues
import com.ar.dosarcusina.store.templates.behavior

/**
 * Subscription codes kept in a field that doesn't belong to the subscription's service or that an
 * attached contract/bill reads as another code (for example a POD saved in `clientCode`).
 */
object SubscriptionCodesStep : DataRepairStep {
    override val id = DataRepairStepId.SUBSCRIPTION_CODES
    override val group = DataRepairGroup.SUBSCRIPTION_CODES

    private data class Move(val asset: Asset, val from: String, val to: String, val value: String)

    override fun findings(scan: DataRepairScan): List<DataRepairFinding> =
        findMoves(scan.view).map { move ->
            DataRepairFinding(
                DataRepairFinding.id(id, RepairReading.key(move.asset.id), move.from, move.to),
                id,
                DataRepairSubject.SubscriptionCodeMove(
                    assetId = move.asset.id,
                    from = move.from,
                    to = move.to,
                    subscription = move.asset.name,
                    value = move.value,
                ),
            )
        }

    override fun apply(findings: List<DataRepairFinding>, step: Step, context: DataRepairContext) {
        val approved = findings.mapNotNull { it.subject as? DataRepairSubject.SubscriptionCodeMove }
        if (approved.isEmpty()) return
        val moves = findMoves(step).associateBy { Triple(it.asset.id, it.from, it.to) }
        for (subject in approved) {
            val move = moves[Triple(subject.assetId, subject.from, subject.to)] ?: continue
            val values = move.asset.keptValues.value
                .with(move.to, FieldValue.Text(move.value))
                .with(move.from, null)
            step.update(move.asset.withKeptValues(move.asset.keptValues.replacingValue(values)))
        }
    }

    private fun findMoves(view: BinderView): List<Move> {
        val categories = RepairReading.categories(view)
        return view.all(Tables.assets)
            .filter { !it.isExample && categories[it.templateKey]?.behavior?.role == Role.SUBSCRIPTION }
            .mapNotNull { moveForSubscription(view, it) }
    }

    private fun moveForSubscription(view: BinderView, sub: Asset): Move? {
        val values = sub.keptValues.value
        val serviceKey = (values[SubscriptionFields.SERVICE] as? FieldValue.Text)?.value
        val serviceCodes = ServiceKind.codes(serviceKey)
        val carriedKeys = serviceCodes.map { it.fieldKey }.toSet()

        val misplaced = SubscriptionCode.all.firstNotNullOfOrNull { code ->
            if (code.fieldKey in carriedKeys) return@firstNotNullOfOrNull null
            val raw = (values[code.fieldKey] as? FieldValue.Text)?.value?.trim()?.takeIf { it.isNotEmpty() }
                ?: return@firstNotNullOfOrNull null
            code to raw
        } ?: return null

        val (wrongCode, value) = misplaced
        val targetCode = inferTargetCode(view, sub, wrongCode, value, serviceCodes) ?: return null
        val existingTarget = (values[targetCode.fieldKey] as? FieldValue.Text)?.value?.trim()
        return if (existingTarget.isNullOrEmpty()) Move(sub, wrongCode.fieldKey, targetCode.fieldKey, value) else null
    }

    private fun inferTargetCode(
        view: BinderView,
        sub: Asset,
        wrongCode: SubscriptionCode,
        value: String,
        serviceCodes: List<SubscriptionCode>,
    ): SubscriptionCode? {
        val normalized = wrongCode.normalized(value)
        val papers = view.pointingAt(Tables.attachments, "asset", sub.pk)
            .mapNotNull { view.row(Tables.attachments, it) }
            .filter { !it.isArchived && !it.extractedText.isNullOrBlank() }

        for (paper in papers) {
            val text = CaptureText(paper.extractedText.orEmpty())
            for (field in ContractReader.identifierFields(text)) {
                val matched = SubscriptionCode.ofCaptureKey(field.key) ?: continue
                if (matched in serviceCodes && matched.normalized(field.value.text.orEmpty()) == normalized) {
                    return matched
                }
            }
        }
        return serviceCodes.filter { it.family == wrongCode.family }.singleOrNull()
    }
}
