@file:Suppress("TooManyFunctions") // Section pocket order, fill evaluation, children, and money summary.

package com.ar.dosarcusina.ui.dosar

import com.ar.dosarcusina.archive.v3.FieldDefinition
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.catalog.SectionPocket
import com.ar.dosarcusina.catalog.SubscriptionFields
import com.ar.dosarcusina.catalog.VisitKind
import com.ar.dosarcusina.core.subscriptions.SubscriptionMath
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.core.values.MoneyTotals
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.core.wording.formatted
import com.ar.dosarcusina.core.wording.formattedCompact
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.history.VisitShape
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.templates.behavior
import com.ar.dosarcusina.ui.ds.DSSymbol
import java.time.Instant
import java.time.temporal.ChronoUnit

private const val ONE_YEAR_DAYS = 365L

enum class PocketFill { FILLED, EMPTY, NOT_OFFERED }

sealed interface PagePocket {
    data class Listed(val pocket: SectionPocket) : PagePocket
    data class Category(val key: String, val name: String) : PagePocket

    fun title(): String = when (this) {
        is Listed -> PocketWording.title(pocket)
        is Category -> name
    }

    companion object {
        fun ordered(listed: List<SectionPocket>, categories: List<PagePocket>): List<PagePocket> {
            val ordered = SectionPocket.ordered(listed)
            val split = ordered.indexOfFirst { it > SectionPocket.PLANTS }.takeIf { it >= 0 } ?: ordered.size
            return ordered.subList(0, split).map(::Listed) +
                categories +
                ordered.subList(split, ordered.size).map(::Listed)
        }
    }
}

sealed interface PocketAddition {
    data object Deadline : PocketAddition
    data class Child(val pocket: PagePocket, val templateKey: String) : PocketAddition
    data object Document : PocketAddition
    data class Visit(val kind: VisitKind) : PocketAddition
    data object Note : PocketAddition
    data object Person : PocketAddition
    data object KeyFact : PocketAddition

    fun pocket(): PagePocket = when (this) {
        Deadline -> PagePocket.Listed(SectionPocket.UPCOMING)
        is Child -> pocket
        Document -> PagePocket.Listed(SectionPocket.DOCUMENTS)
        is Visit, Note -> PagePocket.Listed(SectionPocket.HISTORY)
        Person -> PagePocket.Listed(SectionPocket.PEOPLE)
        KeyFact -> PagePocket.Listed(SectionPocket.KEY_FACTS)
    }

    fun title(): String = when (this) {
        Deadline -> Word.app("Adaugă un termen").written()
        is Child -> when (val p = pocket) {
            is PagePocket.Listed -> PocketWording.addsSectionTitle(p.pocket) ?: PocketWording.addInto(p.title())
            is PagePocket.Category -> PocketWording.addInto(p.name)
        }
        Document -> Word.app("Adaugă un document").written()
        is Visit -> PocketWording.visitActionTitle(kind)
        Note -> Word.app("Adaugă o notă").written()
        Person -> Word.app("Adaugă o persoană").written()
        KeyFact -> Word.app("Adaugă un rând").written()
    }

    fun symbol(): DSSymbol = when (this) {
        Deadline -> DSSymbol.CALENDAR_ADD
        is Child -> DSSymbol.ADD
        Document -> DSSymbol.DOCUMENT
        is Visit -> PocketWording.visitSymbol(kind)
        Note -> DSSymbol.EDIT
        Person -> DSSymbol.PEOPLE
        KeyFact -> DSSymbol.ADD_CIRCLE
    }
}

data class SectionPageLayout(
    val shown: List<PagePocket>,
    val additions: List<PocketAddition>,
) {
    companion object {
        fun make(
            pockets: List<PagePocket>,
            revealed: Set<PagePocket> = emptySet(),
            folds: Boolean = true,
            fill: (PagePocket) -> PocketFill,
            addition: (PagePocket) -> PocketAddition?,
        ): SectionPageLayout {
            val shown = mutableListOf<PagePocket>()
            val additions = mutableListOf<PocketAddition>()
            for (pocket in pockets) {
                when (fill(pocket)) {
                    PocketFill.FILLED -> shown.add(pocket)
                    PocketFill.EMPTY -> {
                        if (!folds || pocket in revealed) {
                            shown.add(pocket)
                        } else {
                            addition(pocket)?.let(additions::add)
                        }
                    }
                    PocketFill.NOT_OFFERED -> Unit
                }
            }
            return SectionPageLayout(shown, additions)
        }
    }
}

data class ChildrenPocketContents(
    val childTemplate: CategoryTemplate?,
    val children: List<Asset>,
    val isOffered: Boolean,
)

object ChildrenPocket {
    fun contents(
        snap: BinderSnapshot,
        parent: Asset,
        pocket: PagePocket,
        templates: Map<String, CategoryTemplate>,
    ): ChildrenPocketContents {
        val target = when (pocket) {
            is PagePocket.Category -> templates[pocket.key]
            is PagePocket.Listed -> when (pocket.pocket) {
                SectionPocket.TENANTS -> templates.values.firstOrNull { it.key == "tenancy" }
                    ?: templates.values.firstOrNull {
                        it.behavior.mayBelongTo == Role.HOME && it.behavior.box.raw == "insideOther"
                    }
                SectionPocket.PRODUCTS -> templates.values.firstOrNull { it.key == "purchase" }
                SectionPocket.SUBSCRIPTIONS -> templates.values.firstOrNull { it.behavior.role == Role.SUBSCRIPTION }
                SectionPocket.PLANTS -> templates.values.firstOrNull { it.key == "plants" }
                else -> null
            }
        }
        val key = target?.key ?: return ChildrenPocketContents(null, emptyList(), false)
        val children = snap.all(Tables.assets)
            .filter { it.parent == parent.pk && it.templateKey == key }
            .sortedBy { it.createdAt }
        val offered = when (pocket) {
            is PagePocket.Category -> true
            is PagePocket.Listed -> when (pocket.pocket) {
                SectionPocket.PLANTS -> snap.all(Tables.assets).any { it.templateKey == key }
                else -> true
            }
        }
        return ChildrenPocketContents(target, children, offered)
    }
}

data class MoneyFactRow(val label: String, val valueText: String)

data class MoneySummary(
    val allTime: MoneyTotals,
    val lastTwelveMonths: MoneyTotals,
    val jobCount: Int,
) {
    companion object {
        fun make(entries: List<Pair<Instant, MoneyTotals>>, now: Instant): MoneySummary {
            val yearAgo = now.minus(ONE_YEAR_DAYS, ChronoUnit.DAYS)
            var all = MoneyTotals.EMPTY
            var recent = MoneyTotals.EMPTY
            var count = 0
            for ((date, cost) in entries) {
                if (cost.isEmpty) continue
                count += 1
                for (amount in cost.amounts) {
                    all += amount
                    if (!date.isBefore(yearAgo)) recent += amount
                }
            }
            return MoneySummary(all, recent, count)
        }
    }
}

object MoneyPocket {
    fun facts(snap: BinderSnapshot, asset: Asset, fields: List<FieldDefinition>, now: Instant): List<MoneyFactRow> {
        val values = asset.keptValues.value
        val rows = mutableListOf<MoneyFactRow>()
        val purchase = AssetFacts.purchase(values, fields)
        purchase.price?.let {
            rows.add(MoneyFactRow(Word.app("Preț de cumpărare").written(), it.formattedOrDefault()))
        }
        val price = values[SubscriptionFields.PRICE]?.moneyValue
        val lastBill = values[SubscriptionFields.LAST_BILL]?.moneyValue
        val cycle = values[SubscriptionFields.CYCLE]?.textValue
        SubscriptionMath.monthlyEquivalent(price, lastBill, cycle)?.let {
            rows.add(MoneyFactRow(Word.app("Pe lună").written(), it.formattedOrDefault()))
        }
        lastBill?.let { rows.add(MoneyFactRow(Word.app("Ultima factură").written(), it.formattedOrDefault())) }
        val historyEntries = DosarSnapshotQueries.historyOf(snap, asset)
        val totals = historyEntries.mapNotNull { entry ->
            DosarSnapshotQueries.effectiveEntryCost(snap, entry)?.let { entry.occurredAt to MoneyTotals.of(listOf(it)) }
        }
        val summary = MoneySummary.make(totals, now)
        if (!summary.lastTwelveMonths.isEmpty) {
            rows.add(MoneyFactRow(Word.app("În ultimul an").written(), summary.lastTwelveMonths.formatted()))
        }
        if (!summary.allTime.isEmpty && summary.allTime != summary.lastTwelveMonths) {
            rows.add(MoneyFactRow(Word.app("În total").written(), summary.allTime.formatted()))
        }
        return rows
    }

    private fun Money.formattedOrDefault(): String = formattedCompact()
}

class PocketContents(
    val snap: BinderSnapshot,
    val asset: Asset,
    val template: CategoryTemplate?,
    val templates: Map<String, CategoryTemplate>,
    /**
     * Whether the notice about a code in the section's own note shows in Date importante ([CodeNotice]):
     * the card is there for it alone, and folds away once it is put away.
     */
    val holdsNoteNotice: Boolean = false,
) {
    private val role: Role? = template?.behavior?.role
    private val isHolder: Boolean = role == Role.HOLDER
    private val fields: List<FieldDefinition> = DosarSnapshotQueries.categoryFields(snap, asset)

    fun categoryPockets(): List<PagePocket> {
        val pageRole = role ?: return emptyList()
        return templates.values
            .filter { it.behavior.hasPocketOfItsOwn && it.behavior.mayBelongTo == pageRole }
            .sortedWith(compareBy<CategoryTemplate> { it.homeOrder }.thenBy { it.key })
            .map { PagePocket.Category(it.key, it.name) }
    }

    fun pockets(listed: List<SectionPocket>): List<PagePocket> =
        PagePocket.ordered(listed, categoryPockets())

    fun fill(pocket: PagePocket, now: Instant = Instant.now()): PocketFill = when (pocket) {
        is PagePocket.Listed -> when (pocket.pocket) {
            SectionPocket.UPCOMING ->
                if (DosarSnapshotQueries.obligationsOf(snap, asset).isEmpty()) PocketFill.EMPTY else PocketFill.FILLED
            SectionPocket.TENANTS, SectionPocket.PRODUCTS, SectionPocket.SUBSCRIPTIONS, SectionPocket.PLANTS -> {
                val c = ChildrenPocket.contents(snap, asset, pocket, templates)
                when {
                    c.children.isNotEmpty() -> PocketFill.FILLED
                    c.isOffered -> PocketFill.EMPTY
                    else -> PocketFill.NOT_OFFERED
                }
            }
            SectionPocket.DOCUMENTS ->
                if (SectionPapers.isEmpty(snap, asset, templates)) PocketFill.EMPTY else PocketFill.FILLED
            SectionPocket.HISTORY ->
                if (DosarSnapshotQueries.historyOf(snap, asset).isEmpty()) PocketFill.EMPTY else PocketFill.FILLED
            SectionPocket.PEOPLE ->
                if (DosarSnapshotQueries.providersForSection(snap, asset).isEmpty()) {
                    PocketFill.EMPTY
                } else {
                    PocketFill.FILLED
                }
            SectionPocket.MONEY ->
                if (MoneyPocket.facts(snap, asset, fields, now).isEmpty()) PocketFill.EMPTY else PocketFill.FILLED
            SectionPocket.KEY_FACTS ->
                if (!holdsNoteNotice && DocumentPageFacts.keyFactRows(snap, asset, template).isEmpty()) {
                    PocketFill.EMPTY
                } else {
                    PocketFill.FILLED
                }
        }
        is PagePocket.Category -> {
            val c = ChildrenPocket.contents(snap, asset, pocket, templates)
            if (c.children.isNotEmpty()) PocketFill.FILLED else PocketFill.EMPTY
        }
    }

    fun addition(pocket: PagePocket): PocketAddition? = when (pocket) {
        is PagePocket.Category, is PagePocket.Listed -> when (pocket) {
            is PagePocket.Listed -> when (pocket.pocket) {
                SectionPocket.UPCOMING -> PocketAddition.Deadline
                SectionPocket.TENANTS, SectionPocket.PRODUCTS, SectionPocket.SUBSCRIPTIONS, SectionPocket.PLANTS ->
                    ChildrenPocket.contents(snap, asset, pocket, templates).childTemplate?.key
                        ?.let { PocketAddition.Child(pocket, it) }
                SectionPocket.DOCUMENTS -> PocketAddition.Document
                SectionPocket.HISTORY -> historyAddition()
                SectionPocket.PEOPLE -> PocketAddition.Person
                SectionPocket.MONEY -> null
                SectionPocket.KEY_FACTS -> PocketAddition.KeyFact
            }
            is PagePocket.Category -> PocketAddition.Child(pocket, pocket.key)
        }
    }

    fun layout(
        listed: List<SectionPocket>,
        revealed: Set<PagePocket> = emptySet(),
        now: Instant = Instant.now(),
    ): SectionPageLayout = SectionPageLayout.make(
        pockets = pockets(listed),
        revealed = revealed,
        fill = { fill(it, now) },
        addition = ::addition,
    )

    private fun historyAddition(): PocketAddition? {
        val visit = template?.behavior?.visit ?: VisitKind.NONE
        return when {
            VisitShape.offersVisit(visit) -> PocketAddition.Visit(visit)
            VisitShape.addsNote(visit) -> PocketAddition.Note
            else -> null
        }
    }
}
