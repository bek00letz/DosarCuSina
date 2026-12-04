package com.ar.dosarcusina.ui.search

import com.ar.dosarcusina.core.search.SearchResult
import com.ar.dosarcusina.core.search.SearchResultKind
import com.ar.dosarcusina.core.search.SearchRoute
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.shell.AppRoute

/** Search results grouped by kind in iOS display order (`SearchGroups`). */
data class SearchGroup(val kind: SearchResultKind, val results: List<SearchResult>)

/** Grouping and display metadata matching `SearchSupport.swift`. */
object SearchGroups {
    /** Display order matching iOS `SearchResultKind.displayOrder`. */
    val displayOrder: List<SearchResultKind> = listOf(
        SearchResultKind.ASSET,
        SearchResultKind.OBLIGATION,
        SearchResultKind.DOCUMENT,
        SearchResultKind.HISTORY_ENTRY,
        SearchResultKind.COMPONENT,
        SearchResultKind.PROVIDER,
    )

    fun make(results: List<SearchResult>): List<SearchGroup> = displayOrder.mapNotNull { kind ->
        val matching = results.filter { it.document.kind == kind }
        if (matching.isEmpty()) null else SearchGroup(kind, matching)
    }

    fun groupTitle(kind: SearchResultKind): String = when (kind) {
        SearchResultKind.ASSET -> Word.app("Secțiuni").written()
        SearchResultKind.OBLIGATION -> Word.app("Termene").written()
        SearchResultKind.DOCUMENT -> Word.app("Documente").written()
        SearchResultKind.HISTORY_ENTRY -> Word.app("Istoric").written()
        SearchResultKind.COMPONENT -> Word.app("Piese și lucrări").written()
        SearchResultKind.PROVIDER -> Word.app("Oameni").written()
    }

    fun symbol(kind: SearchResultKind): DSSymbol = when (kind) {
        SearchResultKind.ASSET -> DSSymbol.BINDER
        SearchResultKind.OBLIGATION -> DSSymbol.SOON
        SearchResultKind.DOCUMENT -> DSSymbol.DOCUMENT
        SearchResultKind.HISTORY_ENTRY -> DSSymbol.WRENCH
        SearchResultKind.COMPONENT -> DSSymbol.SETTINGS
        SearchResultKind.PROVIDER -> DSSymbol.PERSON
    }
}

/** Maps a core [SearchRoute] to the app's navigation route. */
fun SearchRoute.toAppRoute(): AppRoute = when (this) {
    is SearchRoute.Section -> AppRoute.Asset(id)
    is SearchRoute.Deadline -> AppRoute.Obligation(id)
    is SearchRoute.HistoryEntry -> AppRoute.HistoryEntry(id)
    is SearchRoute.Provider -> AppRoute.Provider(id)
    is SearchRoute.Document -> AppRoute.Document(id)
}
