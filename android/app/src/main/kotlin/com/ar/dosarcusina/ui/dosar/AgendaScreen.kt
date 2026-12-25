@file:Suppress("TooManyFunctions") // Agenda directory screen and shared ProviderPocketRow.

package com.ar.dosarcusina.ui.dosar

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.locks.BinderLocks
import com.ar.dosarcusina.store.schema.Provider
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSCard
import java.util.UUID
import com.ar.dosarcusina.ui.ds.DSCardNumbers
import com.ar.dosarcusina.ui.ds.DSChoiceField
import com.ar.dosarcusina.ui.ds.DSCompactButton
import com.ar.dosarcusina.ui.ds.DSEmptyState
import com.ar.dosarcusina.ui.ds.DSRowSeparator
import com.ar.dosarcusina.ui.ds.DSSecondaryButton
import com.ar.dosarcusina.ui.ds.DSSectionHeader
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSStarRating
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextField
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSTopBar
import com.ar.dosarcusina.ui.ds.LocalToastCenter
import com.ar.dosarcusina.ui.ds.OtherApps
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import com.ar.dosarcusina.ui.shell.AppRoute
import com.ar.dosarcusina.ui.shell.DSSheet
import com.ar.dosarcusina.ui.shell.LocalShellRouter
import com.ar.dosarcusina.ui.shell.rememberBinderView
import com.ar.dosarcusina.ui.shell.rememberTypedSearch

/** Agenda screen listing household service providers grouped by trade or section, with search and add. */
@Composable
fun AgendaScreen() {
    val router = LocalShellRouter.current
    val (snap, binderLocks) = rememberBinderView()
    val providers = remember(snap) { snap.all(Tables.providers).sortedBy { it.name } }
    var grouping by rememberSaveable { mutableStateOf(AgendaGrouping.TRADE) }
    // What was typed stays while the person switches tabs, in memory only.
    var query by rememberTypedSearch(AppRoute.Agenda)
    // Comes back with the page when Android closes the app in the background: a contact being picked arrives.
    var isAdding by rememberSaveable { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize().background(DS.colors.background)) {
        DSTopBar(
            title = Word.app("Agendă").written(),
            onBack = router::pop,
            trailing = {
                DSCompactButton(
                    title = Word.app("Adaugă").written(),
                    onClick = { isAdding = true },
                    symbol = DSSymbol.ADD,
                )
            },
        )
        AgendaBody(
            snap = snap,
            locks = binderLocks,
            providers = providers,
            grouping = grouping,
            query = query,
            onQueryChange = { query = it },
            onGroupingChange = { grouping = it },
            onAdd = { isAdding = true },
        )
    }

    DSSheet(visible = isAdding, onDismissRequest = { isAdding = false }) {
        ProviderEditSheet(provider = null, linkTo = null, onDismiss = { isAdding = false })
    }
}

@Suppress("LongParameterList", "MaxLineLength")
@Composable
private fun AgendaBody(
    snap: BinderSnapshot,
    locks: BinderLocks,
    providers: List<Provider>,
    grouping: AgendaGrouping,
    query: String,
    onQueryChange: (String) -> Unit,
    onGroupingChange: (AgendaGrouping) -> Unit,
    onAdd: () -> Unit,
) {
    val router = LocalShellRouter.current
    val filtered = remember(snap, providers, query) {
        if (query.isBlank()) {
            providers
        } else {
            providers.filter { p ->
                val sections = DosarSnapshotQueries.sectionsForProvider(snap, p)
                DosarSnapshotQueries.matchesQuery(
                    p,
                    sections,
                    query,
                    com.ar.dosarcusina.app.wording.AppSearchWording::trade,
                )
            }
        }
    }
    val byId = remember(filtered) { filtered.associateBy { it.id } }
    val groups = remember(snap, filtered, grouping) {
        AgendaGroups.make(filtered.map { ProviderSummary.toPerson(snap, it) }, grouping)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .dsReadableWidth()
            .padding(DSSpace.m),
        verticalArrangement = Arrangement.spacedBy(DSSpace.xl),
    ) {
        if (providers.isEmpty()) {
            DSEmptyState(
                title = Word.app("Nimeni în agendă").written(),
                message = Word.app(
                    "Adaugă mecanicul, instalatorul sau veterinarul. Îi găsești aici cu notele tale și ce au lucrat.",
                ).written(),
                symbol = DSSymbol.PEOPLE,
                actionTitle = Word.app("Adaugă o persoană").written(),
                onAction = onAdd,
            )
            return
        }
        DSTextField(
            title = Word.app("Caută").written(),
            value = query,
            onValueChange = onQueryChange,
            cardNumbers = DSCardNumbers.NOT_KEPT,
        )
        DSChoiceField(
            title = Word.app("Grupează").written(),
            options = AgendaGrouping.entries,
            optionTitle = AgendaGrouping::title,
            selection = grouping,
            onChoose = { if (it != null) onGroupingChange(it) },
        )
        AgendaGroupsList(snap, locks, groups, byId) { router.push(AppRoute.Provider(it.id)) }
        DSSecondaryButton(title = Word.app("Adaugă o persoană").written(), onClick = onAdd, symbol = DSSymbol.ADD)
    }
}

@Composable
private fun AgendaGroupsList(
    snap: BinderSnapshot,
    locks: BinderLocks,
    groups: List<AgendaGroup>,
    byId: Map<UUID, Provider>,
    onOpen: (Provider) -> Unit,
) {
    for (group in groups) {
        Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
            DSSectionHeader(group.title, count = group.providerIds.size)
            DSCard(padding = DSSpace.xs) {
                group.providerIds.forEachIndexed { idx, id ->
                    val provider = byId[id] ?: return@forEachIndexed
                    if (idx > 0) DSRowSeparator()
                    ProviderPocketRow(snap, provider, locks) { onOpen(provider) }
                }
            }
        }
    }
}

@Composable
fun ProviderPocketRow(
    snap: BinderSnapshot,
    provider: Provider,
    locks: BinderLocks,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val toasts = LocalToastCenter.current
    val tradeLine = remember(provider) { ProviderSummary.tradeLine(provider) }
    val rating = remember(snap, provider) { DosarSnapshotQueries.providerRating(snap, provider) }
    val lastJob = remember(snap, provider, locks) { ProviderSummary.lastJobLine(snap, provider, locks) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = DSSpace.m, vertical = DSSpace.s),
        verticalArrangement = Arrangement.spacedBy(DSSpace.xs),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(DSSpace.xxs)) {
                DSText(provider.name, DSTextStyle.HEADLINE)
                tradeLine?.let {
                    DSText(it, DSTextStyle.SUBHEADLINE, color = DS.colors.secondaryLabel)
                }
            }
            if (rating != null || provider.wouldCallAgain == true) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(DSSpace.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    rating?.let { DSStarRating(it) }
                }
            }
        }
        lastJob?.let {
            DSText(it, DSTextStyle.FOOTNOTE, color = DS.colors.secondaryLabel, numeric = true)
        }
        provider.phone?.takeIf { it.isNotBlank() }?.let { phone ->
            Row(horizontalArrangement = Arrangement.spacedBy(DSSpace.s)) {
                DSCompactButton(
                    title = Word.app("Sună").written(),
                    symbol = DSSymbol.PHONE,
                    onClick = { OtherApps.call(context, toasts, phone) },
                )
                DSCompactButton(
                    title = Word.app("Mesaj").written(),
                    onClick = { OtherApps.message(context, toasts, phone) },
                )
            }
        }
    }
}
