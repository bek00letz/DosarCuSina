package com.ar.dosarcusina.ui.search

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import com.ar.dosarcusina.app.graph.PhoneLog
import com.ar.dosarcusina.app.phone.PhonePreferences
import com.ar.dosarcusina.app.phone.PhoneRecentSearches
import com.ar.dosarcusina.core.search.SearchDocument
import com.ar.dosarcusina.core.search.SearchField
import com.ar.dosarcusina.core.search.SearchResult
import com.ar.dosarcusina.core.search.SearchResultKind
import com.ar.dosarcusina.core.search.SearchRoute
import com.ar.dosarcusina.ui.shell.AppRoute
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.UUID
import java.util.concurrent.Executor

class SearchUiTest {
    @TempDir
    lateinit var tempDir: File

    @Test
    fun `highlighter matches prefixes ignoring case and diacritics`() {
        val text = "Poliță RCA pentru VW Golf"
        val ranges = SearchHighlighter.ranges(text, "polita vw")
        assertEquals(listOf(0 until 6, 18 until 20), ranges)
        assertEquals("Poliță", text.substring(ranges[0].first, ranges[0].last + 1))
        assertEquals("VW", text.substring(ranges[1].first, ranges[1].last + 1))

        val styled = SearchHighlighter.attributed(text, "polita", Color.Blue)
        assertTrue(styled.spanStyles.any { it.start == 0 && it.end == 6 && it.item.fontWeight == FontWeight.Bold })
    }

    @Test
    fun `highlighter handles cedillas and punctuation boundaries`() {
        val text = "B-123-ABC · Şcoala"
        val ranges = SearchHighlighter.ranges(text, "123 scoala")
        assertEquals(listOf(2 until 5, 12 until 18), ranges)
        assertEquals(emptyList<IntRange>(), SearchHighlighter.ranges(text, "   "))
    }

    @Test
    fun `search groups follow canonical display order and routes map cleanly`() {
        val id1 = UUID.randomUUID()
        val id2 = UUID.randomUUID()
        val id3 = UUID.randomUUID()
        val results = listOf(
            SearchResult(doc(id1, SearchResultKind.PROVIDER, SearchRoute.Provider(id1)), score = 10, snippet = null),
            SearchResult(doc(id2, SearchResultKind.ASSET, SearchRoute.Section(id2)), score = 8, snippet = null),
            SearchResult(doc(id3, SearchResultKind.OBLIGATION, SearchRoute.Deadline(id3)), score = 6, snippet = null),
        )
        val groups = SearchGroups.make(results)
        assertEquals(
            listOf(SearchResultKind.ASSET, SearchResultKind.OBLIGATION, SearchResultKind.PROVIDER),
            groups.map { it.kind },
        )
        assertEquals(AppRoute.Asset(id2), SearchRoute.Section(id2).toAppRoute())
        assertEquals(AppRoute.Obligation(id3), SearchRoute.Deadline(id3).toAppRoute())
        assertEquals(AppRoute.Provider(id1), SearchRoute.Provider(id1).toAppRoute())
        val docId = UUID.randomUUID()
        assertEquals(AppRoute.Document(docId), SearchRoute.Document(docId).toAppRoute())
        val histId = UUID.randomUUID()
        assertEquals(AppRoute.HistoryEntry(histId), SearchRoute.HistoryEntry(histId).toAppRoute())
    }

    @Test
    fun `recent searches exclude sensitive queries and private numbers`() {
        val prefs = PhonePreferences(File(tempDir, "prefs.json"), Executor { it.run() }, PhoneLog {})
        val recent = PhoneRecentSearches(prefs)
        val openDoc = doc(UUID.randomUUID(), SearchResultKind.ASSET, SearchRoute.Section(UUID.randomUUID()))
        val lockedDoc = openDoc.copy(isSensitive = true)

        recent.add("VW Golf", listOf(SearchResult(openDoc, 10, snippet = null)))
        recent.add("1800101990006", listOf(SearchResult(openDoc, 10, snippet = null)))
        recent.add("4111 1111 1111 1111", listOf(SearchResult(openDoc, 10, snippet = null)))
        recent.add("Pasaport", listOf(SearchResult(lockedDoc, 10, snippet = null)))

        assertEquals(listOf("VW Golf"), recent.items)
        assertFalse("Pasaport" in recent.items)

        recent.add("RCA", listOf(SearchResult(openDoc, 10, snippet = null)))
        assertEquals(listOf("RCA", "VW Golf"), recent.items)

        recent.remove("VW Golf")
        assertEquals(listOf("RCA"), recent.items)

        recent.clear()
        assertTrue(recent.items.isEmpty())
    }

    private fun doc(id: UUID, kind: SearchResultKind, route: SearchRoute) = SearchDocument(
        id = id.toString(),
        kind = kind,
        title = "VW Golf 2018",
        subtitle = emptyList(),
        route = route,
        isSensitive = false,
        fields = listOf(SearchField("VW Golf 2018", SearchField.Weight.TITLE)),
    )
}
