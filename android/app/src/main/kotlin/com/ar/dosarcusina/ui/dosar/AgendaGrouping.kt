package com.ar.dosarcusina.ui.dosar

import com.ar.dosarcusina.app.wording.AppFieldFormatter
import com.ar.dosarcusina.app.wording.AppSearchWording
import com.ar.dosarcusina.core.text.StandardOrder
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.core.wording.formatted
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.locks.BinderLocks
import com.ar.dosarcusina.store.providers.ProviderTrade
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Provider
import com.ar.dosarcusina.ui.locks.LockedWording

private const val BULLET = " · "

/** How the Agenda groups people: by what they do, or by what they look after. */
enum class AgendaGrouping {
    TRADE,
    SECTION,
    ;

    fun title(): String = when (this) {
        TRADE -> Word.app("După meserie").written()
        SECTION -> Word.app("După secțiune").written()
    }
}

/** A group of providers under one heading. */
data class AgendaGroup(
    val id: String,
    val title: String,
    val providerIds: List<java.util.UUID>,
)

/** Pure grouping & sorting for Agenda, matching iOS `AgendaGroups`. */
object AgendaGroups {
    data class Person(
        val id: java.util.UUID,
        val name: String,
        val trades: List<String>,
        val sections: List<String>,
        val wouldCallAgain: Boolean?,
        val rating: Double?,
    )

    private const val OTHER_ID = "other"

    fun make(people: List<Person>, grouping: AgendaGrouping): List<AgendaGroup> = when (grouping) {
        AgendaGrouping.TRADE -> byTrade(people)
        AgendaGrouping.SECTION -> bySection(people)
    }

    fun byTrade(people: List<Person>): List<AgendaGroup> {
        val buckets = LinkedHashMap<String, MutableList<Person>>()
        for (person in people) {
            val trades = person.trades.filter { it.isNotBlank() && it != ProviderTrade.OTHER.raw }
            if (trades.isEmpty()) {
                buckets.getOrPut(OTHER_ID) { mutableListOf() }.add(person)
            } else {
                for (trade in trades.distinct()) buckets.getOrPut(trade) { mutableListOf() }.add(person)
            }
        }
        val known = ProviderTrade.entries.map { it.raw }
        val keys = buckets.keys.sortedWith { lhs, rhs ->
            when {
                lhs == OTHER_ID && rhs != OTHER_ID -> 1
                rhs == OTHER_ID && lhs != OTHER_ID -> -1
                else -> {
                    val l = known.indexOf(lhs)
                    val r = known.indexOf(rhs)
                    when {
                        l >= 0 && r >= 0 -> l.compareTo(r)
                        l >= 0 -> -1
                        r >= 0 -> 1
                        else -> StandardOrder.compare(lhs, rhs)
                    }
                }
            }
        }
        return keys.map { key ->
            val title = if (key == OTHER_ID) {
                AppSearchWording.tradeTitle(ProviderTrade.OTHER).written()
            } else {
                AppSearchWording.trade(key)
            }
            AgendaGroup(
                id = "trade.$key",
                title = title,
                providerIds = sorted(buckets[key].orEmpty()).map { it.id },
            )
        }
    }

    fun bySection(people: List<Person>): List<AgendaGroup> {
        val buckets = LinkedHashMap<String, MutableList<Person>>()
        val loose = mutableListOf<Person>()
        for (person in people) {
            val sections = person.sections.filter { it.isNotBlank() }.distinct()
            if (sections.isEmpty()) {
                loose.add(person)
            } else {
                for (section in sections) buckets.getOrPut(section) { mutableListOf() }.add(person)
            }
        }
        val groups = buckets.keys.sortedWith(StandardOrder::compare).map { section ->
            AgendaGroup(
                id = "section.$section",
                title = section,
                providerIds = sorted(buckets[section].orEmpty()).map { it.id },
            )
        }.toMutableList()
        if (loose.isNotEmpty()) {
            groups.add(
                AgendaGroup(
                    id = "section.$OTHER_ID",
                    title = Word.app("Fără secțiune").written(),
                    providerIds = sorted(loose).map { it.id },
                ),
            )
        }
        return groups
    }

    /** Best first: would call again, then rating descending, then name. */
    fun sorted(people: List<Person>): List<Person> = people.sortedWith(
        compareByDescending<Person> { it.wouldCallAgain == true }
            .thenByDescending { it.rating ?: 0.0 }
            .then { a, b -> StandardOrder.compare(a.name, b.name) },
    )
}

/** Snapshot-backed summary lines for a [Provider]. */
object ProviderSummary {
    fun toPerson(snap: BinderSnapshot, provider: Provider): AgendaGroups.Person {
        val direct = DosarSnapshotQueries.sectionsForProvider(snap, provider).map { it.name }
        val assetsByPk = snap.all(Tables.assets).associateBy { it.pk }
        val fromJobs = DosarSnapshotQueries.jobsForProvider(snap, provider)
            .mapNotNull { it.asset?.let(assetsByPk::get)?.name }
        return AgendaGroups.Person(
            id = provider.id,
            name = provider.name,
            trades = provider.trades,
            sections = (direct + fromJobs).distinct(),
            wouldCallAgain = provider.wouldCallAgain,
            rating = DosarSnapshotQueries.providerRating(snap, provider),
        )
    }

    fun tradeLine(provider: Provider): String? {
        val titles = provider.trades.map(AppSearchWording::trade).filter { it.isNotBlank() }.distinct()
        return titles.takeIf { it.isNotEmpty() }?.let(AppFieldFormatter::formatList)
    }

    fun lastJobLine(snap: BinderSnapshot, provider: Provider, locks: BinderLocks): String? {
        val last = DosarSnapshotQueries.jobsForProvider(snap, provider).firstOrNull() ?: return null
        val assetsByPk = snap.all(Tables.assets).associateBy { it.pk }
        val section: Asset? = last.asset?.let(assetsByPk::get)
        val day = DosarFormat.write(last.occurredAt, com.ar.dosarcusina.core.wording.DateStyle.DAY)
        if (section != null && DosarSnapshotQueries.assetIsSensitive(snap, section, locks)) {
            return listOf(LockedWording.job, day).joinToString(BULLET)
        }
        val parts = mutableListOf(last.title, day)
        DosarSnapshotQueries.effectiveEntryCost(snap, last)?.let { parts.add(it.formatted()) }
        return parts.joinToString(BULLET)
    }
}
