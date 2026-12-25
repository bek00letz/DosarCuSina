package com.ar.dosarcusina.store.sections

import com.ar.dosarcusina.archive.v3.CustomFact
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.core.text.CodesInText
import com.ar.dosarcusina.core.text.SealedText
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.ObligationKind
import com.ar.dosarcusina.store.TestBinderStore
import com.ar.dosarcusina.store.bucharest
import com.ar.dosarcusina.store.capture.testHistoryWording
import com.ar.dosarcusina.store.examples.ExampleSectionQuestion
import com.ar.dosarcusina.store.history.HistoryActions
import com.ar.dosarcusina.store.noon
import com.ar.dosarcusina.store.obligations.ObligationActions
import com.ar.dosarcusina.store.providers.ProviderActions
import com.ar.dosarcusina.store.providers.ProviderTrade
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.HistoryEntry
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.store.schema.keptFacts
import com.ar.dosarcusina.store.templates.TemplateStore
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * A code typed into ordinary text, kept as a „Cod secret” row of its section ([AssetActions.keepCodes]): out
 * of the text, sealed, in one undoable step, and nowhere to go on what no section holds. The iOS app's
 * `CodesKeptAsSecretsTests`, its part below the screens. Every code here is made up.
 */
class CodesKeptAsSecretsTest {
    private val today = noon("2026-12-23")
    private val binder = TestBinderStore(now = today).also { it.launch.installBuiltIns(today) }
    private val actions = AssetActions(binder.unit, ReversibleSealer, zone = { bucharest })
    private val mark = "(cod secret)"

    private fun home(notes: String? = null, name: String = "Casa din exemplu"): Asset {
        val template = requireNotNull(TemplateStore(binder.unit, binder.locks).template(BuiltInTemplates.Key.OTHER))
        return actions.create(name, template, FieldValues(), notes)
    }

    private fun rows(asset: Asset): List<CustomFact> = binder.stored(asset).keptFacts.items

    private fun labels(asset: Asset): List<String> = rows(asset).map { it.label }

    private fun codes(asset: Asset): List<String> = rows(asset).map { ReversibleSealer.open(it.value) }

    private fun row(label: String, value: String) = CustomFact(UUID.randomUUID(), label, value)

    /** Keeps what [place] holds, as it reads now. */
    private fun keep(place: CodePlace) = actions.keepCodes(place, place.reading)

    @Test
    fun `a section's note gives its code to a sealed row, and undo puts it back`() {
        val written = "Parola Wi-Fi: Soare2024\nCheia e la vecini."
        val house = home(written)
        val place = CodePlace.SectionNote(house)
        assertEquals(CodePlace.Offer.InText(CodesInText.find(written)), place.offer)

        val receipt = keep(place)

        val stored = binder.stored(house)
        assertEquals("Parola Wi-Fi: $mark\nCheia e la vecini.", stored.notes, "Only the code leaves the note")
        val kept = rows(house).single()
        assertEquals("Parola Wi-Fi", kept.label)
        assertTrue(kept.isSecret && kept.isSensitive)
        assertTrue(SealedText.isSealed(kept.value), "The row holds only sealed text")
        assertEquals("Soare2024", ReversibleSealer.open(kept.value))
        assertNull(CodePlace.SectionNote(stored).offer, "Nothing more to offer")

        receipt.undo()
        assertEquals(written, binder.stored(house).notes, "Undo puts the note back")
        assertEquals(emptyList<CustomFact>(), rows(house), "and takes the row away")
    }

    @Test
    fun `a row named as a code's becomes secret, and a row's value gives its code to the row under it`() {
        val house = home()
        val named = row("Cod alarmă", "4321")
        val inside = row("Router", "Sus, parola admin: Exemplu#1")
        val after = row("Cheie", "La vecini")
        actions.setCustomFacts(house, listOf(named, inside, after))

        val alarm = CodePlace.Row(binder.stored(house), named.id)
        assertEquals(CodePlace.Offer.WholeRow("Cod alarmă"), alarm.offer)
        keep(alarm)
        val kept = rows(house).first()
        assertEquals(named.id, kept.id, "The same row")
        assertTrue(kept.isSecret && kept.isSensitive)
        assertEquals("4321", ReversibleSealer.open(kept.value))
        assertNull(CodePlace.Row(binder.stored(house), named.id).offer, "A secret row offers nothing")

        keep(CodePlace.Row(binder.stored(house), inside.id))
        assertEquals(
            listOf("Cod alarmă", "Router", "Parola admin", "Cheie"), labels(house),
            "The new row stands under the one it came from",
        )
        assertEquals("Sus, parola admin: $mark", rows(house)[1].value)
        assertEquals("Exemplu#1", ReversibleSealer.open(rows(house)[2].value))
        assertNull(CodePlace.Row(binder.stored(house), inside.id).offer, "Nothing more to offer")
    }

    @Test
    fun `a row named as a code's that holds a day, an amount or a phone number isn't offered`() {
        val house = home()
        for (value in listOf("12.05.2027", "1500 de lei", "0700 000 000")) {
            val named = row("Alarmă", value)
            actions.setCustomFacts(house, listOf(named))
            assertNull(CodePlace.Row(binder.stored(house), named.id).offer, value)
        }
        assertTrue(CustomFact.looksLikeCode("Alarmă"), "Whether a new row starts as a secret goes by its name alone")
    }

    @Test
    fun `a deadline's and a record's note keep their code in their section`() {
        val house = home()
        val deadline = ObligationActions(binder.unit, zone = { bucharest }).create(
            "Revizie centrală", ObligationKind.MAINTENANCE, CalendarDay.valid(2027, 3, 1)!!, house,
            notes = "PIN centrală 0000",
        )
        val note = HistoryActions(binder.unit, testHistoryWording)
            .addNote(house, "Interfon: 5555\nSună de două ori.").value

        keep(CodePlace.of(deadline, binder.snapshot()))
        keep(CodePlace.of(note, binder.snapshot()))

        assertEquals("PIN centrală $mark", binder.stored(deadline).notes)
        val stored = binder.stored(note)
        assertEquals("Interfon: $mark\nSună de două ori.", stored.note)
        assertEquals("Interfon: $mark", stored.title, "A note's title, its first line, loses the code too")
        assertEquals(listOf("PIN centrală", "Interfon"), labels(house))
        assertEquals(listOf("0000", "5555"), codes(house))
    }

    @Test
    fun `a place changed since it was shown changes nothing`() {
        val house = home("PIN: 0000")
        val shown = CodePlace.SectionNote(house)
        // Changed meanwhile: another code beside the first.
        actions.update(house, house.name, FieldValues(), "PIN: 0000\nPUK: 12345678")
        val before = binder.database()
        assertThrows(CodeKeepingError.ChangedSinceShown::class.java) { actions.keepCodes(shown, shown.reading) }
        assertEquals(before, binder.database())

        // A row turned secret since its notice was shown is left as it is.
        val alarm = row("Cod alarmă", "4321")
        actions.setCustomFacts(house, listOf(alarm))
        val rowShown = CodePlace.Row(binder.stored(house), alarm.id)
        actions.setCustomFacts(house, listOf(alarm.copy(isSecret = true)))
        assertThrows(CodeKeepingError.ChangedSinceShown::class.java) {
            actions.keepCodes(rowShown, rowShown.reading)
        }

        // Text with no code in it holds nothing to keep.
        val plain = CodePlace.SectionNote(home("Cheia e la vecini.", name = "Alta casă"))
        assertThrows(CodeKeepingError.NothingToKeep::class.java) { keep(plain) }
    }

    @Test
    fun `a row's name never holds any part of its code`() {
        val written = "Parola 1234 Wi-Fi: 5678\nPIN2: 0000"
        val house = home(written)
        val receipt = keep(CodePlace.SectionNote(house))
        assertEquals(listOf("Parola", "Wi-Fi", "PIN"), labels(house))
        assertTrue(labels(house).none { name -> name.any(Char::isDigit) }, "No digit of a code in a name that shows")
        assertEquals(listOf("1234", "5678", "0000"), codes(house))
        receipt.undo()
        assertEquals(written, binder.stored(house).notes)
    }

    @Test
    fun `what no section holds has nowhere to keep a code, and nothing changes`() {
        val household = ObligationActions(binder.unit, zone = { bucharest }).create(
            "Impozit locuință", ObligationKind.TAX, CalendarDay.valid(2027, 3, 31)!!, asset = null,
            notes = "Parola ghișeul online: Exemplu2024",
        )
        val firm = ProviderActions(binder.unit)
            .create("Service exemplu", listOf(ProviderTrade.MECHANIC), notes = "PIN portal 0000")
        val before = binder.database()
        for (place in listOf(CodePlace.of(household, binder.snapshot()), CodePlace.FirmNote(firm))) {
            assertNotNull(place.offer, "It is still found, for the notice to say so")
            assertNull(place.section)
            assertThrows(CodeKeepingError.Nowhere::class.java) { keep(place) }
        }
        assertEquals(before, binder.database())
    }

    @Test
    fun `what lost its section isn't the household's, and waits until it has one`() {
        val house = home()
        val deadline = binder.unit.perform { step ->
            step.insert(Obligation(title = "Revizie centrală", dueDayISO = "2027-03-01", notes = "PIN centrală 0000"))
        }
        val entry = binder.unit.perform { step ->
            step.insert(HistoryEntry(kindRaw = "note", title = "Notă", note = "Interfon: 5555"))
        }
        // As another phone's deletion leaves them: no section, its id still naming it.
        val gone = UUID.randomUUID()
        val lost = listOf(
            CodePlace.DeadlineNote(deadline.copy(assetID = gone), null),
            CodePlace.RecordNote(entry.copy(assetID = gone), null, null),
        )
        for (place in lost) {
            assertTrue(place.isLost)
            assertNull(place.offer, "The notice says nothing, by the same answer")
        }
        for (place in listOf(CodePlace.of(deadline, binder.snapshot()), CodePlace.of(entry, binder.snapshot()))) {
            assertFalse(place.isLost, "The household's own")
            assertNotNull(place.offer)
        }
        val kept = CodePlace.DeadlineNote(deadline.copy(asset = house.pk, assetID = house.id), house)
        assertNotNull(kept.offer, "In a section again, it is offered there")
        assertEquals(house, kept.section)
    }

    @Test
    fun `a record with no section of its own is read by its deadline`() {
        val house = home()
        fun record(title: String, asset: Asset?): CodePlace.RecordNote {
            val (deadline, entry) = binder.unit.perform { step ->
                val made = step.insert(Obligation(title = title, dueDayISO = "2027-03-31", asset = asset?.pk))
                val paid = HistoryEntry(kindRaw = "payment", note = "Parola: Exemplu2024", obligation = made.pk)
                made to step.insert(paid)
            }
            return CodePlace.of(entry, binder.snapshot()).also { assertEquals(deadline.pk, it.deadline?.pk) }
        }
        val household = record("Impozit locuință", asset = null)
        assertNull(household.section)
        assertEquals("Impozit locuință", household.nameOutside, "Named by its deadline, so it can be found")
        assertNull(record("Impozit, PIN 4321", asset = null).nameOutside, "Never by a name that holds a code")
        assertEquals(house.pk, record("Revizie", asset = house).section?.pk, "Its deadline's section keeps it")
    }

    @Test
    fun `a place on an example is left out, and nothing of it is kept without asking`() {
        val example = binder.unit.perform { step ->
            step.insert(Asset(name = "Casă exemplu", templateKey = "home", notes = "PIN: 0000", isExample = true))
        }
        assertEquals(emptyList<CodePlace>(), CodePlace.holdingCodes(binder.snapshot()))
        assertThrows(ExampleSectionQuestion::class.java) { keep(CodePlace.SectionNote(example)) }
    }

    @Test
    fun `nothing printed of a place's reading or offer says the code`() {
        val place = CodePlace.SectionNote(home("Parola Wi-Fi: Soare2024"))
        assertFalse("Soare2024" in place.reading.toString())
        assertFalse("Soare2024" in place.offer.toString())
    }
}
