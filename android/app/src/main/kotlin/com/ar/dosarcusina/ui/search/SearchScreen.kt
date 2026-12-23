package com.ar.dosarcusina.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.ar.dosarcusina.app.wording.AppSearchWording
import com.ar.dosarcusina.core.search.SearchResult
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSButtonRole
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSControl
import com.ar.dosarcusina.ui.ds.DSEmptyState
import com.ar.dosarcusina.ui.ds.DSIcon
import com.ar.dosarcusina.ui.ds.DSIconSize
import com.ar.dosarcusina.ui.ds.DSLinkButton
import com.ar.dosarcusina.ui.ds.DSRowSeparator
import com.ar.dosarcusina.ui.ds.DSSectionHeader
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextField
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSTopBar
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import com.ar.dosarcusina.ui.locks.LocalUnlockSession
import com.ar.dosarcusina.ui.shell.AppTab
import com.ar.dosarcusina.ui.shell.LocalAppGraph
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.LocalShellRouter
import com.ar.dosarcusina.ui.shell.rememberBinderView
import com.ar.dosarcusina.ui.shell.rememberTypedSearch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val TYPING_DEBOUNCE_MS = 120L

/**
 * Caută: one field over the whole binder (sections, deadlines, history, people and the text of
 * scanned documents), ignoring diacritics. Results are grouped, matching words are highlighted,
 * and locked sections show only titles. Mirrors iOS `SearchScreen.swift`.
 */
@Composable
fun SearchScreen() {
    val binder = LocalOpenBinder.current
    val graph = LocalAppGraph.current
    val router = LocalShellRouter.current
    val unlockSession = LocalUnlockSession.current

    val (snapshot, _) = rememberBinderView()
    val recent by graph.recentSearches.changes.collectAsState(initial = graph.recentSearches.items)
    val lockGeneration by binder.locks.choices.generation.collectAsState()

    // What was typed stays while the person switches tabs, in memory only.
    var query by rememberTypedSearch(AppTab.SEARCH)
    var results by remember { mutableStateOf<List<SearchResult>>(emptyList()) }
    var hasSearched by remember { mutableStateOf(false) }

    val trimmedQuery = query.trim()

    LaunchedEffect(trimmedQuery, snapshot, lockGeneration) {
        if (trimmedQuery.isEmpty()) {
            results = emptyList()
            hasSearched = false
            return@LaunchedEffect
        }
        delay(TYPING_DEBOUNCE_MS)
        val found = withContext(Dispatchers.Default) {
            binder.search.current().search(trimmedQuery)
        }
        results = found
        hasSearched = true
    }

    Column(modifier = Modifier.fillMaxSize().background(DS.colors.background)) {
        DSTopBar(title = Word.app("Caută").written())
        SearchLazyContent(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            query = query,
            onQueryChange = { query = it },
            trimmedQuery = trimmedQuery,
            recent = recent,
            hasSearched = hasSearched,
            results = results,
            isUnlocked = unlockSession.isUnlocked,
            onSelectRecent = { selected -> query = selected },
            onRemoveRecent = { item -> graph.recentSearches.remove(item) },
            onClearRecent = { graph.recentSearches.clear() },
            onSelectResult = { result ->
                graph.recentSearches.add(trimmedQuery, results)
                router.push(result.document.route.toAppRoute())
            },
        )
    }
}

@Suppress("LongParameterList")
@Composable
private fun SearchLazyContent(
    modifier: Modifier,
    query: String,
    onQueryChange: (String) -> Unit,
    trimmedQuery: String,
    recent: List<String>,
    hasSearched: Boolean,
    results: List<SearchResult>,
    isUnlocked: Boolean,
    onSelectRecent: (String) -> Unit,
    onRemoveRecent: (String) -> Unit,
    onClearRecent: () -> Unit,
    onSelectResult: (SearchResult) -> Unit,
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = DSSpace.m, vertical = DSSpace.m),
        verticalArrangement = Arrangement.spacedBy(DSSpace.m),
    ) {
        item(key = "search-bar") {
            SearchBarBox(
                query = query,
                onQueryChange = onQueryChange,
                modifier = Modifier.dsReadableWidth(),
            )
        }

        if (trimmedQuery.isEmpty()) {
            item(key = "recent-or-empty") {
                RecentSearchesContent(
                    recent = recent,
                    onSelect = onSelectRecent,
                    onRemove = onRemoveRecent,
                    onClear = onClearRecent,
                    modifier = Modifier.dsReadableWidth(),
                )
            }
        } else if (hasSearched && results.isEmpty()) {
            item(key = "no-results") {
                NoSearchResults(query = trimmedQuery, modifier = Modifier.dsReadableWidth())
            }
        } else {
            val groups = SearchGroups.make(results)
            groups.forEach { group ->
                item(key = "group-${group.kind.raw}") {
                    SearchGroupSection(
                        group = group,
                        query = trimmedQuery,
                        isUnlocked = isUnlocked,
                        onSelect = onSelectResult,
                        modifier = Modifier.dsReadableWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchBarBox(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(DSSpace.xs),
    ) {
        DSTextField(
            title = Word.app("Caută").written(),
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.weight(1f),
            placeholder = Word.app("Nume, număr, piesă, meseriaș…").written(),
            keyboard = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                imeAction = ImeAction.Search,
            ),
        )
        if (query.isNotEmpty()) {
            val clearLabel = Word.app("Șterge").written()
            IconButton(
                onClick = { onQueryChange("") },
                modifier = Modifier.semantics { contentDescription = clearLabel },
            ) {
                DSIcon(DSSymbol.CLEAR, DS.colors.secondaryLabel)
            }
        }
    }
}

@Composable
private fun RecentSearchesContent(
    recent: List<String>,
    onSelect: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (recent.isEmpty()) {
        DSEmptyState(
            title = Word.app("Caută orice din dosar").written(),
            message = Word.app(
                "De exemplu „RCA”, „B 123”, „plăcuțe”, „instalator” sau un cuvânt de pe o factură scanată.",
            ).written(),
            symbol = DSSymbol.SEARCH,
            modifier = modifier,
        )
        return
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
        DSSectionHeader(Word.app("Căutări recente").written())
        DSCard(padding = DSSpace.m) {
            recent.forEachIndexed { index, item ->
                if (index > 0) DSRowSeparator()
                RecentSearchRow(
                    query = item,
                    onClick = { onSelect(item) },
                    onRemove = { onRemove(item) },
                )
            }
        }
        DSText(
            Word.app("Rămân doar pe acest telefon.").written(),
            DSTextStyle.FOOTNOTE,
            Modifier.padding(horizontal = DSSpace.xxs),
        )
        DSLinkButton(
            title = Word.app("Șterge căutările recente").written(),
            onClick = onClear,
            role = DSButtonRole.DESTRUCTIVE,
        )
    }
}

@Composable
private fun RecentSearchRow(
    query: String,
    onClick: () -> Unit,
    onRemove: () -> Unit,
) {
    val deleteLabel = Word.app("Șterge").written()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = DSControl.minimumHitTarget)
            .clickable(onClick = onClick)
            .padding(vertical = DSSpace.xs),
        horizontalArrangement = Arrangement.spacedBy(DSSpace.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DSIcon(DSSymbol.REFRESH, DS.colors.accent)
        DSText(query, DSTextStyle.BODY, Modifier.weight(1f), maxLines = 1)
        IconButton(
            onClick = onRemove,
            modifier = Modifier.semantics { contentDescription = deleteLabel },
        ) {
            DSIcon(DSSymbol.CLOSE, DS.colors.tertiaryLabel, size = DSIconSize.small)
        }
    }
}

@Composable
private fun NoSearchResults(query: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = DSSpace.xxl, horizontal = DSSpace.l),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(DSSpace.xs),
    ) {
        DSIcon(DSSymbol.SEARCH, DS.colors.secondaryLabel, size = DSIconSize.hero)
        DSText(
            Word.app("Nimic pentru „%@”", Word.text(query)).written(),
            DSTextStyle.HEADLINE,
            Modifier.semantics { heading() },
            textAlign = TextAlign.Center,
        )
        DSText(
            Word.app("Încearcă un cuvânt mai scurt sau doar începutul lui.").written(),
            DSTextStyle.SUBHEADLINE,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun SearchGroupSection(
    group: SearchGroup,
    query: String,
    isUnlocked: Boolean,
    onSelect: (SearchResult) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(DSSpace.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DSIcon(SearchGroups.symbol(group.kind), DS.colors.secondaryLabel, size = DSIconSize.small)
            DSSectionHeader(SearchGroups.groupTitle(group.kind))
        }
        DSCard(padding = DSSpace.m) {
            group.results.forEachIndexed { index, result ->
                if (index > 0) DSRowSeparator()
                SearchResultRow(
                    result = result,
                    query = query,
                    isLocked = result.document.isSensitive && !isUnlocked,
                    onClick = { onSelect(result) },
                )
            }
        }
    }
}

@Composable
private fun SearchResultRow(
    result: SearchResult,
    query: String,
    isLocked: Boolean,
    onClick: () -> Unit,
) {
    val colors = DS.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = DSControl.minimumHitTarget)
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) {}
            .padding(vertical = DSSpace.xs),
        horizontalArrangement = Arrangement.spacedBy(DSSpace.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(DSSpace.xxs / 2)) {
            Text(
                text = SearchHighlighter.attributed(result.document.title, query, colors.accent),
                style = DSTextStyle.HEADLINE.style(MaterialTheme.typography),
                color = colors.label,
            )
            if (isLocked) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(DSSpace.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DSIcon(DSSymbol.LOCK, colors.secondaryLabel, size = DSIconSize.small)
                    DSText(
                        Word.app("Deblochează secțiunea ca să vezi mai mult.").written(),
                        DSTextStyle.FOOTNOTE,
                    )
                }
            } else {
                val subtitle = AppSearchWording.line(result.document.subtitle)
                if (subtitle.isNotEmpty()) {
                    DSText(subtitle, DSTextStyle.SUBHEADLINE)
                }
                val snippet = result.snippet
                if (!snippet.isNullOrEmpty()) {
                    Text(
                        text = SearchHighlighter.attributed(snippet, query, colors.accent),
                        style = DSTextStyle.FOOTNOTE.style(MaterialTheme.typography),
                        color = colors.secondaryLabel,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        DSIcon(DSSymbol.CHEVRON, colors.tertiaryLabel, size = DSIconSize.small)
    }
}
