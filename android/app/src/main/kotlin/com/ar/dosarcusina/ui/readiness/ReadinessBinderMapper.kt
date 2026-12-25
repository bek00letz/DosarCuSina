package com.ar.dosarcusina.ui.readiness

import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.ObligationBlueprint
import com.ar.dosarcusina.catalog.factFields
import com.ar.dosarcusina.core.deadlines.CompletionShape
import com.ar.dosarcusina.core.readiness.PolicyholderClasses
import com.ar.dosarcusina.core.readiness.ReadinessAsset
import com.ar.dosarcusina.core.readiness.ReadinessEngine
import com.ar.dosarcusina.core.readiness.ReadinessFacts
import com.ar.dosarcusina.core.readiness.ReadinessKeys
import com.ar.dosarcusina.core.readiness.ReadinessObligation
import com.ar.dosarcusina.core.readiness.ReadinessRole
import com.ar.dosarcusina.core.readiness.ReadinessSituation
import com.ar.dosarcusina.core.readiness.ReadinessValue
import com.ar.dosarcusina.core.readiness.ReadinessValues
import com.ar.dosarcusina.core.readiness.TravelData
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.core.values.ObligationStatus
import com.ar.dosarcusina.core.values.RomanianText
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.locks.BinderLocks
import com.ar.dosarcusina.store.obligations.completion
import com.ar.dosarcusina.store.obligations.dueDay
import com.ar.dosarcusina.store.obligations.status
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.schema.HistoryEntry
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.store.schema.keptBlueprints
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.templates.behavior
import com.ar.dosarcusina.store.templates.byKey
import java.time.ZoneId
import java.util.Locale

/**
 * Converts the Room [BinderSnapshot] + [BinderLocks] into [ReadinessAsset] entries and resolves
 * policyholder bonus-malus classes, matching iOS `ReadinessAsset.make` and `Policyholders`.
 */
object ReadinessBinderMapper {
    fun engine(data: TravelData = TravelData.builtIn): ReadinessEngine =
        ReadinessEngine(data, ReadinessPolicyholderClasses(data.keys.bonusMalus))

    fun map(
        snapshot: BinderSnapshot,
        binderLocks: BinderLocks,
        zone: ZoneId = DosarCalendar.zone(),
    ): List<ReadinessAsset> {
        val templates = snapshot.all(Tables.templates).byKey()
        val assets = snapshot.all(Tables.assets)
        val assetsByPk = assets.associateBy { it.pk }
        val obligationsByAsset = snapshot.all(Tables.obligations).groupBy { it.asset }
        val historyByAsset = snapshot.all(Tables.history).groupBy { it.asset }
        val historyByObligation = snapshot.all(Tables.history)
            .filter { it.obligation != null }
            .groupBy { it.obligation }
        val docsByAsset = snapshot.all(Tables.attachments).groupBy { it.asset }

        return assets.map { asset ->
            val template = templates[asset.templateKey]
            val blueprints = template?.keptBlueprints?.items.orEmpty()
            val assetObligations = obligationsByAsset[asset.pk].orEmpty()
            val active = LinkedHashMap<String, ReadinessObligation>()
            val others = ArrayList<ReadinessObligation>()

            for (obligation in assetObligations.filter { it.status == ObligationStatus.ACTIVE }) {
                val last = historyByObligation[obligation.pk].orEmpty().maxByOrNull { it.occurredAt }
                val mapped = mapObligation(obligation, last, zone)
                val bpKey = obligation.blueprintKey
                if (bpKey != null) active[bpKey] = mapped else others.add(mapped)
            }

            ReadinessAsset(
                id = asset.id,
                name = asset.name,
                templateKey = asset.templateKey,
                role = template?.behavior?.role?.raw?.let(ReadinessRole::of),
                parentId = asset.parent?.let { assetsByPk[it]?.id },
                isSensitive = binderLocks.isLocked(asset.templateKey),
                wasReplaced = isReplacedDocument(assetObligations, blueprints),
                values = values(asset),
                obligations = active,
                otherObligations = others,
                historyCount = historyByAsset[asset.pk].orEmpty().size,
                documentKinds = docsByAsset[asset.pk].orEmpty().filter { !it.isArchived }.map { it.kindRaw },
                facts = mapFacts(blueprints),
            )
        }
    }

    /** Which situations a section of [template] offers, matching iOS `ReadinessSituation.offered`. */
    fun offeredSituations(
        template: CategoryTemplate?,
        keys: ReadinessKeys = TravelData.builtIn.keys,
    ): List<ReadinessSituation> {
        template ?: return emptyList()
        val role = template.behavior.role?.raw?.let(ReadinessRole::of)
        val blueprints = template.keptBlueprints.items
        val blueprintKeys = blueprints.map { it.key }
        val hasPolicyFacts = blueprints.any { bp -> bp.factFields != null }
        return ReadinessSituation.entries.filter { situation ->
            situation.isOffered(role, blueprintKeys, hasPolicyFacts, keys)
        }
    }

    private fun mapObligation(
        obligation: Obligation,
        last: HistoryEntry?,
        zone: ZoneId,
    ): ReadinessObligation {
        val lastDone = last?.occurredAt?.let { CalendarDay.of(it, zone) }
        val amount = obligation.estimatedCostAmount?.let {
            Money(it, obligation.estimatedCostCurrency ?: Money.DEFAULT_CURRENCY)
        }
        return ReadinessObligation(
            id = obligation.id,
            due = obligation.dueDay(zone),
            lastDone = lastDone,
            lastCycleDue = last?.cycleDueDayISO?.let(CalendarDay::parse),
            reference = obligation.reference,
            title = obligation.title,
            kind = obligation.kindRaw,
            amount = amount,
        )
    }

    private fun isReplacedDocument(
        obligations: List<Obligation>,
        blueprints: List<ObligationBlueprint>,
    ): Boolean {
        val done = obligations.filter { it.status == ObligationStatus.DONE }
        if (done.isEmpty()) return false
        return done.any { closed ->
            val replacement = closed.completion(blueprints).replacement
            val replacesSelf = replacement?.replaces == CompletionShape.Replaces.ThisSection
            replacesSelf && obligations.none {
                it.blueprintKey == closed.blueprintKey &&
                    (it.status == ObligationStatus.ACTIVE || it.status == ObligationStatus.PAUSED)
            }
        }
    }

    /** [asset]'s values as the readiness checks read them. */
    fun values(asset: Asset): ReadinessValues = mapValues(asset.keptValues.value.storage)

    private fun mapValues(values: Map<String, FieldValue>): ReadinessValues = ReadinessValues(
        values.mapValues { (_, v) ->
            when (v) {
                is FieldValue.Text -> ReadinessValue.Text(v.value)
                is FieldValue.Day -> ReadinessValue.Day(v.value)
                is FieldValue.Choices -> ReadinessValue.Choices(v.value)
                else -> ReadinessValue.Other
            }
        },
    )

    private fun mapFacts(blueprints: List<ObligationBlueprint>): List<ReadinessFacts> =
        blueprints.mapNotNull { bp ->
            val fields = bp.factFields?.fields ?: return@mapNotNull null
            ReadinessFacts(
                blueprintKey = bp.key,
                title = bp.title,
                fields = fields.entries.associate { (role, fieldKey) -> role.raw to fieldKey },
            )
        }
}

/** Resolves the bonus-malus class ("B6") of the insured household member, matching iOS `Policyholders`. */
class ReadinessPolicyholderClasses(private val bonusMalusFieldKey: String) : PolicyholderClasses {
    override fun of(policyholder: String?, among: List<ReadinessAsset>): String? {
        val target = policyholder?.trim().orEmpty()
        if (target.isEmpty()) return null
        val targetWords = RomanianText.words(target)
        if (targetWords.isEmpty()) return null

        val people = among.filter { it.role == ReadinessRole.HOLDER }
        val exact = people.firstOrNull { RomanianText.words(it.name).sorted() == targetWords.sorted() }
        val matched = exact ?: partialMatch(targetWords.toSet(), people)
        val raw = matched?.values?.text(bonusMalusFieldKey) ?: return null
        val code = raw.substringAfter('.', raw).uppercase(Locale.ROOT)
        return code.takeIf { it.isNotEmpty() }
    }

    private fun partialMatch(targetSet: Set<String>, people: List<ReadinessAsset>): ReadinessAsset? {
        val candidates = people.filter { member ->
            val words = RomanianText.words(member.name).toSet()
            words.size >= 2 && targetSet.containsAll(words)
        }
        return candidates.singleOrNull()
    }
}
