package com.ar.dosarcusina.ui.upcoming

import com.ar.dosarcusina.catalog.BuiltInBlueprints
import com.ar.dosarcusina.catalog.DeadlineFacts
import com.ar.dosarcusina.catalog.MemberFields
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.core.deadlines.CompletionShape
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.core.values.ObligationKind
import com.ar.dosarcusina.core.values.ObligationStatus
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.UnitWording
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.core.wording.formattedCompact
import com.ar.dosarcusina.store.BinderView
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.history.HistoryActions
import com.ar.dosarcusina.store.obligations.DeadlineCategory
import com.ar.dosarcusina.store.obligations.completionKind
import com.ar.dosarcusina.store.obligations.kind
import com.ar.dosarcusina.store.obligations.metricUnit
import com.ar.dosarcusina.store.obligations.status
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Attachment
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.schema.HistoryEntry
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.store.schema.documentDay
import com.ar.dosarcusina.store.schema.keptBlueprints
import com.ar.dosarcusina.store.schema.keptSections
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.schema.validUntil
import com.ar.dosarcusina.store.templates.keys
import com.ar.dosarcusina.store.templates.plays
import java.time.ZoneId
import java.util.UUID

/**
 * Facts shown on a deadline's page (`ObligationScreen`): policy rows, last completion, and
 * documents filed under the deadline or its section.
 */
data class DeadlinePageFacts(
    val lastCompletion: LastCompletion?,
    val policyRows: List<PolicyRow>,
    val documents: List<FiledDocument>,
    val isInsurance: Boolean,
) {
    /** Summary of the most recent recorded completion or history payment. */
    data class LastCompletion(
        val dateText: String,
        val detailText: String?,
        val noteText: String?,
    )

    /** One row in the „Polița” / „Acte în dosar” section. */
    data class PolicyRow(
        val label: String,
        val value: String,
        val phoneNumber: String? = null,
    )

    /** One non-archived document attached to the deadline or its asset. */
    data class FiledDocument(
        val id: UUID,
        val title: String,
        val subtitle: String?,
    )

    /** Section heading for policy facts or attached papers. */
    val cardTitle: String
        get() = if (isInsurance) Word.app("Polița").written() else Word.app("Acte în dosar").written()

    companion object {
        private const val KIND_POLICY = "policy"

        /** Reads all facts for [obligation] from [view] in [zone]. */
        fun of(view: BinderView, obligation: Obligation, zone: ZoneId = DosarCalendar.zone()): DeadlinePageFacts {
            val asset = obligation.asset?.let { view.row(Tables.assets, it) }
            val templates = view.all(Tables.templates)
            val blueprints = DeadlineCategory.blueprints(view, obligation)
            val values = asset?.keptValues?.value
            val facts = if (values != null) {
                DeadlineFacts.of(obligation.blueprintKey, blueprints, values, obligation.reference)
            } else {
                DeadlineFacts(policyNumber = obligation.reference?.takeIf { it.isNotBlank() })
            }
            val bonusMalus = facts.policyholder?.let { holderName ->
                PolicyholderLookup.bonusMalus(view, templates, holderName)
            }
            val policyRows = buildPolicyRows(facts, bonusMalus)
            val attachments = collectDocuments(view, obligation, asset)
            val lastCompletion = buildLastCompletion(view, obligation, zone)
            return DeadlinePageFacts(
                lastCompletion = lastCompletion,
                policyRows = policyRows,
                documents = attachments,
                isInsurance = obligation.kind == ObligationKind.INSURANCE || policyRows.isNotEmpty(),
            )
        }

        private fun buildPolicyRows(facts: DeadlineFacts, bonusMalus: String?): List<PolicyRow> = listOfNotNull(
            facts.insurer?.let { PolicyRow(Word.app("Asigurător").written(), it) },
            facts.policyNumber?.let { PolicyRow(Word.app("Număr poliță").written(), it) },
            facts.claimsPhone?.let { PolicyRow(Word.app("Telefon pentru daune").written(), it, phoneNumber = it) },
            facts.policyholder?.let { PolicyRow(Word.app("Asigurat").written(), it) },
            bonusMalus?.let { PolicyRow(Word.app("Clasă bonus-malus").written(), it) },
            facts.insuredSum?.let { PolicyRow(Word.app("Sumă asigurată").written(), it.formattedCompact()) },
        )

        private fun buildLastCompletion(
            view: BinderView,
            obligation: Obligation,
            zone: ZoneId,
        ): LastCompletion? {
            val history = HistoryActions.history(view, obligation)
            val last: HistoryEntry = history.maxByOrNull { it.occurredAt } ?: return null
            val dayText = DosarFormat.longDay(CalendarDay.of(last.occurredAt, zone))
            val cost = last.totalCostAmount?.let { amount ->
                Money(amount, last.totalCostCurrency ?: Money.DEFAULT_CURRENCY).formattedCompact()
            }
            val metric = last.metricReading?.let { reading ->
                obligation.metricUnit?.let { unit -> UnitWording.written(reading, unit) }
            }
            val detail = listOfNotNull(cost, metric).joinToString(" · ").ifEmpty { null }
            val note = last.note?.takeIf { it.isNotBlank() }
            return LastCompletion(dateText = dayText, detailText = detail, noteText = note)
        }

        private fun collectDocuments(
            view: BinderView,
            obligation: Obligation,
            asset: Asset?,
        ): List<FiledDocument> {
            val historyPks = HistoryActions.history(view, obligation).map { it.pk }.toSet()
            val matching = view.all(Tables.attachments).filter { att ->
                !att.isArchived && (
                    att.obligation == obligation.pk ||
                        att.historyEntry in historyPks ||
                        (asset != null && att.asset == asset.pk && isMatchingKind(obligation, att))
                    )
            }.distinctBy { it.id }
            return matching.map { att ->
                val title = att.title?.takeIf { it.isNotBlank() } ?: att.fileName
                val day = att.validUntil ?: att.documentDay
                val subtitle = day?.let { Word.app("Până pe %@", Word.text(DosarFormat.day(it))).written() }
                FiledDocument(att.id, title, subtitle)
            }
        }

        private fun isMatchingKind(obligation: Obligation, attachment: Attachment): Boolean =
            obligation.kind == ObligationKind.INSURANCE && attachment.kindRaw == KIND_POLICY
    }
}

/**
 * Looks up a policyholder's bonus-malus class from the household's member sections.
 */
object PolicyholderLookup {
    /** Returns the formatted bonus-malus label for [holderName], or null if unavailable. */
    fun bonusMalus(
        view: BinderView,
        templates: List<CategoryTemplate>,
        holderName: String,
    ): String? {
        val target = holderName.trim()
        if (target.isEmpty()) return null
        val templatesByKey = templates.associateBy { it.key }
        val holder = view.all(Tables.assets).firstOrNull { asset ->
            !asset.isExample &&
                templatesByKey.plays(Role.HOLDER, asset.templateKey) &&
                asset.name.trim().equals(target, ignoreCase = true)
        } ?: return null
        val storedKey = holder.keptValues.value[MemberFields.BONUS_MALUS]?.textValue ?: return null
        val template = templates.firstOrNull { it.key == holder.templateKey } ?: return storedKey
        val field = template.keptSections.items
            .flatMap { it.fields }
            .firstOrNull { it.key == MemberFields.BONUS_MALUS }
        return field?.options?.firstOrNull { it.key == storedKey }?.label ?: storedKey
    }
}

/**
 * Checklist of documents needed for a deadline (`Ce-ți trebuie`), with live presence in the binder.
 */
data class RequirementStatus(val title: String, val inBinder: Boolean)

object ObligationRequirements {
    private const val KIND_REGISTRATION = "registration"
    private const val KIND_POLICY = "policy"
    private const val KIND_IDENTITY = "identity"
    private const val DOCUMENT_TYPE_FIELD = "documents.type"

    /** Lists the required documents for [obligation], or empty if none apply. */
    fun list(view: BinderView, obligation: Obligation): List<RequirementStatus> {
        val blueprintKey = obligation.blueprintKey ?: return emptyList()
        val asset = obligation.asset?.let { view.row(Tables.assets, it) }
        val allAssets = view.all(Tables.assets)
        val allAttachments = view.all(Tables.attachments).filter { !it.isArchived }
        val templates = view.all(Tables.templates)
        return when (blueprintKey) {
            BuiltInBlueprints.VEHICLE_ITP -> listOf(
                RequirementStatus(
                    Word.app("Certificatul de înmatriculare (talonul)").written(),
                    hasAttachmentKind(asset, allAttachments, KIND_REGISTRATION),
                ),
                RequirementStatus(
                    Word.app("Poliță RCA").written(),
                    hasAttachmentKind(asset, allAttachments, KIND_POLICY),
                ),
                RequirementStatus(
                    Word.app("Carte de identitate").written(),
                    hasPersonalDoc(allAssets, templates, allAttachments, KIND_IDENTITY),
                ),
            )
            BuiltInBlueprints.VEHICLE_RCA -> listOf(
                RequirementStatus(
                    Word.app("Certificatul de înmatriculare (talonul)").written(),
                    hasAttachmentKind(asset, allAttachments, KIND_REGISTRATION),
                ),
                RequirementStatus(
                    Word.app("Carte de identitate").written(),
                    hasPersonalDoc(allAssets, templates, allAttachments, KIND_IDENTITY),
                ),
            )
            BuiltInBlueprints.DOCUMENT_RENEW -> listOf(
                RequirementStatus(
                    Word.app("Carte de identitate").written(),
                    hasPersonalDoc(allAssets, templates, allAttachments, KIND_IDENTITY),
                ),
            )
            else -> emptyList()
        }
    }

    private fun hasAttachmentKind(
        asset: Asset?,
        attachments: List<Attachment>,
        kind: String,
    ): Boolean = asset != null && attachments.any { it.asset == asset.pk && it.kindRaw == kind }

    private fun hasPersonalDoc(
        assets: List<Asset>,
        templates: List<CategoryTemplate>,
        attachments: List<Attachment>,
        kind: String,
    ): Boolean {
        val templatesByKey = templates.associateBy { it.key }
        val docAssetPks = assets.filter {
            templatesByKey.plays(Role.PERSONAL_DOCUMENT, it.templateKey)
        }.map { it.pk }.toSet()
        return attachments.any { it.kindRaw == kind || it.asset in docAssetPks }
    }

    /**
     * Checks whether a document replaced by [obligation] already has a newer non-replaced successor
     * in the binder, matching `DocumentPageFacts.hasSuccessor`.
     */
    fun hasSuccessor(view: BinderView, obligation: Obligation, replacement: CompletionShape.Replacement): Boolean {
        val asset = obligation.asset?.let { view.row(Tables.assets, it) } ?: return false
        val templates = view.all(Tables.templates)
        val templatesByKey = templates.associateBy { it.key }
        val replacedAssets = replacedSectionPks(view, templatesByKey)
        val allAssets = view.all(Tables.assets).filter { !it.isExample && it.pk !in replacedAssets }
        return when (val target = replacement.replaces) {
            is CompletionShape.Replaces.ThisSection ->
                hasThisSectionSuccessor(asset, allAssets, templatesByKey)
            is CompletionShape.Replaces.HoldersDocument ->
                hasHoldersDocumentSuccessor(asset, target.documentType, allAssets, templates)
        }
    }

    private fun replacedSectionPks(
        view: BinderView,
        templatesByKey: Map<String, CategoryTemplate>,
    ): Set<Long> = view.all(Tables.obligations)
        .filter { ob ->
            val obAsset = ob.asset?.let { pk -> view.row(Tables.assets, pk) }
            val blueprints = obAsset?.let { a -> templatesByKey[a.templateKey]?.keptBlueprints?.items }.orEmpty()
            ob.status == ObligationStatus.DONE && ob.completionKind(blueprints).shape.replacesSection
        }
        .mapNotNull { it.asset }
        .toSet()

    private fun hasThisSectionSuccessor(
        asset: Asset,
        candidates: List<Asset>,
        templatesByKey: Map<String, CategoryTemplate>,
    ): Boolean {
        val docType = asset.keptValues.value[DOCUMENT_TYPE_FIELD]?.textValue
        return candidates.any { candidate ->
            candidate.pk != asset.pk &&
                candidate.parent == asset.parent &&
                templatesByKey.plays(Role.PERSONAL_DOCUMENT, candidate.templateKey) &&
                (docType == null || candidate.keptValues.value[DOCUMENT_TYPE_FIELD]?.textValue == docType)
        }
    }

    private fun hasHoldersDocumentSuccessor(
        asset: Asset,
        documentType: String,
        candidates: List<Asset>,
        templates: List<CategoryTemplate>,
    ): Boolean {
        val holderKeys = templates.keys(Role.HOLDER)
        val holderPk = if (asset.templateKey in holderKeys) asset.pk else asset.parent
        return candidates.any { candidate ->
            candidate.pk != asset.pk &&
                (holderPk == null || candidate.parent == holderPk) &&
                candidate.keptValues.value[DOCUMENT_TYPE_FIELD]?.textValue == documentType
        }
    }
}
