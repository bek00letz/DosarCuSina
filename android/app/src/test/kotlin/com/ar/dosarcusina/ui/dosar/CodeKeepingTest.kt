package com.ar.dosarcusina.ui.dosar

import com.ar.dosarcusina.app.graph.AppGraph
import com.ar.dosarcusina.app.graph.AppPlaces
import com.ar.dosarcusina.app.graph.BinderState
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.graph.PhoneLog
import com.ar.dosarcusina.app.phone.PhoneCodeNotices
import com.ar.dosarcusina.app.security.KeystoreSecretSealer
import com.ar.dosarcusina.archive.v3.CustomFact
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.catalog.SectionPocket
import com.ar.dosarcusina.core.text.CodesInText
import com.ar.dosarcusina.core.text.SealedText
import com.ar.dosarcusina.store.DatabaseBuilders
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.repairs.DataRepairFinding
import com.ar.dosarcusina.store.repairs.DataRepairStepId
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.keptFacts
import com.ar.dosarcusina.store.sections.CodePlace
import com.ar.dosarcusina.store.view
import com.ar.dosarcusina.ui.settings.DataRepairWording
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Executor

/**
 * The notice under a note that holds a code, as the iOS app's `CodesKeptAsSecretsTests` check it: its words
 * name a code by its row, never its value; put away it stays away on this phone until the record changes,
 * in the suggestion too; and on a page that doesn't draw the note it keeps Date importante there. Every code
 * here is made up.
 */
class CodeKeepingTest {
    @TempDir
    lateinit var root: File

    private var now = Instant.parse("2026-12-23T10:00:00Z")

    private fun open(): Pair<AppGraph, OpenBinder> {
        val graph = AppGraph(
            places = AppPlaces.under(File(root, "files"), File(root, "cache")),
            databases = DatabaseBuilders.JVM,
            log = PhoneLog {},
            preferencesWriter = Executor { it.run() },
            sealer = KeystoreSecretSealer.ephemeral(),
            clock = { now },
        )
        return graph to assertInstanceOf(BinderState.Ready::class.java, graph.open()).binder
    }

    private fun OpenBinder.home(notes: String? = null): Asset {
        val template = requireNotNull(templates.template(BuiltInTemplates.Key.OTHER))
        return assets.create("Casa din exemplu", template, FieldValues(), notes)
    }

    private fun inText(text: String) = CodePlace.Offer.InText(CodesInText.find(text))

    @Test
    fun `the notice says what it found by its names, never its values`() {
        val one = CodeKeepingWording.notice(inText("Parola Wi-Fi: Soare2024"), inRow = false)
        assertEquals("Nota pare să aibă un cod: „Parola Wi-Fi”.", one.title)
        assertEquals("Păstrează-l ca cod secret", one.keep)
        assertEquals("Nu e un cod", one.notACode)
        assertEquals(
            "Aici nu-l pot păstra ca secret: codurile secrete stau în Date importante, într-o secțiune.", one.nowhere,
        )
        assertEquals("Am păstrat „Parola Wi-Fi” ca cod secret, în Date importante.", one.kept)

        val two = CodeKeepingWording.notice(inText("PUK: 12345678\nPIN: 0000"), inRow = false)
        assertEquals("Nota pare să aibă 2 coduri: „PUK” și „PIN”.", two.title)
        assertEquals("Păstrează-le ca coduri secrete", two.keep)
        assertEquals("Nu sunt coduri", two.notACode)
        assertEquals("Am păstrat „PUK” și „PIN” ca coduri secrete, în Date importante.", two.kept)

        val inRow = CodeKeepingWording.notice(inText("Sus, parola admin: Exemplu#1"), inRow = true)
        assertEquals("Rândul pare să aibă un cod: „Parola admin”.", inRow.title)
        val wholeRow = CodeKeepingWording.notice(CodePlace.Offer.WholeRow("Cod alarmă"), inRow = true)
        assertEquals("Rândul pare un cod.", wholeRow.title)
        assertEquals("Fă-l cod secret", wholeRow.keep)
        assertEquals("Am păstrat „Cod alarmă” ca cod secret, în Date importante.", wholeRow.kept)

        for (words in listOf(one, two, inRow, wholeRow)) {
            for (code in listOf("Soare2024", "12345678", "0000", "Exemplu#1")) {
                assertFalse(code in words.toString(), "A code's value is never said")
            }
        }
    }

    @Test
    fun `the suggestion counts codes wherever they stand, and never names a locked section`() {
        assertEquals(
            "„Casa din exemplu”: 2 coduri de păstrat ca secrete",
            CodeKeepingWording.suggestion("Casa din exemplu", 2),
        )
        assertEquals("Secțiune protejată: un cod de păstrat ca secret", CodeKeepingWording.suggestion(null, 1))
        assertEquals(
            "„Impozit locuință”: un cod într-o notă. Scoate-l din notă: aici nu poate fi păstrat ca secret.",
            CodeKeepingWording.nowhereSuggestion("Impozit locuință", 1),
        )
        assertEquals(
            "2 coduri într-o notă. Scoate-le din notă: aici nu pot fi păstrate ca secrete.",
            CodeKeepingWording.nowhereSuggestion(null, 2),
        )
        assertTrue(
            CodeKeepingWording.nowhereSuggestion(null, 1).startsWith("Un cod"),
            "On its own, it starts with a capital",
        )
    }

    @Test
    fun `a notice put away stays away on this phone until its record changes, in the suggestions too`() {
        val (graph, binder) = open()
        val house = binder.home("Parola: Exemplu2024")
        val place = CodePlace.SectionNote(house)
        fun suggested(): List<DataRepairFinding> {
            binder.repairs.refresh(announce = false)
            return binder.repairs.suggestions.filter { it.step == DataRepairStepId.CODES_IN_NOTES }
        }
        assertNotNull(graph.codeNotices.offer(place))
        assertEquals(
            listOf("„Casa din exemplu”: un cod de păstrat ca secret"),
            suggested().map { DataRepairWording.message(it.subject) },
        )

        graph.codeNotices.putAway(place)
        assertNull(graph.codeNotices.offer(place))
        assertEquals(emptyList<DataRepairFinding>(), suggested(), "Put away here, it isn't suggested either")
        val kept = graph.codeNotices.putAway.single()
        assertFalse("Exemplu2024" in kept || "Parola" in kept, "Only ids and a time are kept")

        now = now.plusSeconds(60)
        binder.assets.update(house, house.name, FieldValues(), "Parola: Exemplu2025")
        val changed = CodePlace.SectionNote(binder.unit.view().all(Tables.assets).single())
        assertNotNull(graph.codeNotices.offer(changed), "A change to the record brings it back")
        assertEquals(1, suggested().size)
    }

    @Test
    fun `only the newest notices put away are remembered, and an example's says nothing`() {
        val (graph, _) = open()
        val notices = graph.codeNotices
        val places = List(PhoneCodeNotices.MOST_KEPT + 1) {
            CodePlace.SectionNote(Asset(name = "Casă", templateKey = "home", notes = "PIN: 0000", updatedAt = now))
        }
        places.forEach(notices::putAway)
        assertFalse(notices.isPutAway(places.first()))
        assertTrue(notices.isPutAway(places.last()))
        assertEquals(PhoneCodeNotices.MOST_KEPT, notices.putAway.size)

        val example = places.first().asset.copy(isExample = true)
        assertNull(notices.offer(CodePlace.SectionNote(example)))
    }

    @Test
    fun `a code kept from the notice is sealed on this phone, and undo brings the note back`() {
        val (_, binder) = open()
        val house = binder.home("Parola Wi-Fi: Soare2024")
        val place = CodePlace.SectionNote(house)
        fun stored() = binder.unit.view().row(Tables.assets, house.pk)!!

        val receipt = binder.assets.keepCodes(place, place.reading)
        assertEquals("Parola Wi-Fi: (cod secret)", stored().notes)
        val row = stored().keptFacts.items.single()
        assertTrue(row.isSecret && SealedText.isSealed(row.value))
        assertNull(CodePlace.Row(stored(), row.id).offer)

        receipt.undo()
        assertEquals("Parola Wi-Fi: Soare2024", stored().notes)
        assertEquals(emptyList<CustomFact>(), stored().keptFacts.items)
    }

    @Test
    fun `the suggestion follows what was kept or taken back, and leaves the rest as it was`() {
        val (_, binder) = open()
        val house = binder.home("PIN: 0000")
        val place = CodePlace.SectionNote(house)
        fun steps() = binder.repairs.suggestions.map { it.step }
        binder.repairs.refresh(announce = false)
        assertEquals(listOf(DataRepairStepId.CODES_IN_NOTES), steps())
        val before = binder.repairs.state.value

        val receipt = binder.assets.keepCodes(place, place.reading)
        binder.repairs.refreshSuggestions(DataRepairStepId.CODES_IN_NOTES)
        assertEquals(emptyList<DataRepairStepId>(), steps(), "Urmează's note goes at once")
        assertEquals(before.copy(suggestions = emptyList()), binder.repairs.state.value)

        receipt.undo()
        binder.repairs.refreshSuggestions(DataRepairStepId.CODES_IN_NOTES)
        assertEquals(before, binder.repairs.state.value, "Taken back, it is offered again")
    }

    @Test
    fun `the notice alone keeps Date importante on a page, and it folds away without it`() {
        val (_, binder) = open()
        val house = binder.home("Parola Wi-Fi: Soare2024")
        binder.refreshSnapshot()
        val snap = binder.snapshot.value
        val templates = DosarSnapshotQueries.templatesByKey(snap)
        val template = requireNotNull(templates[house.templateKey])
        val keyFacts = PagePocket.Listed(SectionPocket.KEY_FACTS)
        fun layout(holdsNoteNotice: Boolean) =
            PocketContents(snap, house, template, templates, holdsNoteNotice).layout(template.orderedPockets())

        assertTrue(keyFacts in layout(holdsNoteNotice = true).shown, "Where the code would land")
        assertFalse(keyFacts in layout(holdsNoteNotice = false).shown, "Nothing in it, folded into „Adaugă…”")
        assertTrue(PocketAddition.KeyFact in layout(holdsNoteNotice = false).additions)
    }

    @Test
    fun `a row's notice goes by the row, so another row of the section still says its own`() {
        val (graph, binder) = open()
        val house = binder.home()
        val rows = listOf("PIN: 0000", "PUK: 12345678").map { CustomFact(UUID.randomUUID(), "Notă", it) }
        binder.assets.setCustomFacts(house, rows)
        val stored = binder.unit.view().row(Tables.assets, house.pk)!!
        val (first, second) = rows.map { CodePlace.Row(stored, it.id) }
        graph.codeNotices.putAway(first)
        assertNull(graph.codeNotices.offer(first))
        assertNotNull(graph.codeNotices.offer(second))
    }
}
