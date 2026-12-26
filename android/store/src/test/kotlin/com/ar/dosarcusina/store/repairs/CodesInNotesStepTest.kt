package com.ar.dosarcusina.store.repairs

import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.TestBinderStore
import com.ar.dosarcusina.store.bucharest
import com.ar.dosarcusina.store.noon
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.HistoryEntry
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.store.schema.Provider
import com.ar.dosarcusina.store.schema.keptFacts
import com.ar.dosarcusina.store.sections.CodePlace
import com.ar.dosarcusina.store.sections.ReversibleSealer
import com.ar.dosarcusina.store.templates.TemplateStore
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The suggestion for codes typed into notes before the app offered to keep them, as the iOS app's
 * `CodesKeptAsSecretsTests` check `CodesInNotesStep`: one finding per section, by its name and how many
 * codes, never the code; what no section holds only said. Every code here is made up.
 */
class CodesInNotesStepTest {
    private val today = noon("2026-12-23")
    private val binder = TestBinderStore(now = today).also { it.launch.installBuiltIns(today) }
    private val stepId = DataRepairStepId.CODES_IN_NOTES

    private fun list(isPutAway: (CodePlace) -> Boolean = { false }) = DataRepairs(
        binder.unit, DataRepairLedger(file = null), zone = { bucharest },
        notedCodes = NotedCodes(ReversibleSealer, isPutAway),
    )

    private fun found(list: DataRepairs = list()) = list.detect().filter { it.step == stepId }

    private fun <R : Any> insert(record: R): R = binder.unit.perform { step -> step.insert(record) }

    private fun home(notes: String?, name: String = "Casa din exemplu"): Asset =
        insert(Asset(name = name, templateKey = BuiltInTemplates.Key.OTHER, notes = notes))

    @Test
    fun `notes saved before are a suggestion that names the section, never the code`() {
        val house = home("PUK: 12345678\nPIN: 0000")
        val deadline = insert(
            Obligation(title = "Impozit locuință", dueDayISO = "2027-03-31", notes = "Parola: Exemplu2024"),
        )
        val list = list()
        val findings = found(list)
        assertEquals(2, findings.size)
        assertTrue(findings.all { DataRepairs.isSuggestion(it) }, "A suggestion, never a correction")
        for (code in listOf("12345678", "Exemplu2024")) {
            assertFalse(findings.any { code in it.toString() }, "A finding never says the code")
        }
        val fixable = findings.single { it.isFixable }
        assertEquals("codes-in-notes:${RepairReading.key(house.id)}:2", fixable.id)
        val subject = fixable.subject as DataRepairSubject.CodesInNotes
        assertEquals("Casa din exemplu" to 2, subject.section to subject.count)
        val nowhere = findings.single { !it.isFixable }
        assertEquals("codes-in-notes:${RepairReading.key(deadline.id)}:1:nowhere", nowhere.id)
        assertEquals(DataRepairSubject.CodeWithoutSection(deadline.id, "Impozit locuință", 1), nowhere.subject)

        list.apply(findings)
        val rows = binder.stored(house).keptFacts.items
        assertEquals(listOf("PUK", "PIN"), rows.map { it.label })
        assertEquals(listOf("12345678", "0000"), rows.map { ReversibleSealer.open(it.value) })
        assertEquals("PUK: (cod secret)\nPIN: (cod secret)", binder.stored(house).notes)
        assertEquals("Parola: Exemplu2024", binder.stored(deadline).notes, "What has nowhere to go stays as it is")
        assertTrue(found(list).none { it.isFixable }, "Only what has nowhere to go is left")
    }

    @Test
    fun `a section's notes, its deadlines' and its records' are one finding, kept together`() {
        val house = home("PIN: 0000")
        insert(Obligation(title = "Revizie", dueDayISO = "2027-03-01", asset = house.pk, notes = "PIN centrală 1111"))
        val note = HistoryEntry(kindRaw = "note", title = "Interfon: 5555", note = "Interfon: 5555", asset = house.pk)
        val entry = insert(note)
        val list = list()
        val finding = found(list).single()
        assertEquals(3, (finding.subject as DataRepairSubject.CodesInNotes).count)
        list.apply(listOf(finding))
        val rows = binder.stored(house).keptFacts.items
        assertEquals(listOf("0000", "1111", "5555"), rows.map { ReversibleSealer.open(it.value) })
        assertEquals("Interfon: (cod secret)", binder.stored(entry).title)
        assertEquals(emptyList<DataRepairFinding>(), found(list))
    }

    @Test
    fun `a locked section, or one whose name holds a code, isn't named`() {
        home("PIN: 0000", name = "Seif, PIN 4321")
        assertEquals(null, (found().single().subject as DataRepairSubject.CodesInNotes).section)

        val templates = TemplateStore(binder.unit, binder.locks)
        templates.setSensitive(requireNotNull(templates.template(BuiltInTemplates.Key.OTHER)), true)
        home("PIN: 0000")
        assertEquals(listOf(null, null), found().map { (it.subject as DataRepairSubject.CodesInNotes).section })
    }

    @Test
    fun `what changed since it was offered, was put away or is an example stays as it is`() {
        val house = home("PIN: 0000")
        val list = list()
        val offered = found(list)
        binder.unit.perform { step -> step.update(binder.stored(house).copy(notes = "PIN: 1111")) }
        list.apply(offered)
        assertEquals("PIN: 1111", binder.stored(house).notes, "It reads otherwise now")
        assertEquals(1, found(list).size, "and is offered again as it reads")

        assertEquals(emptyList<DataRepairFinding>(), found(list { true }), "Put away on this phone, not suggested")

        insert(Provider(name = "Service exemplu", notes = "PIN portal 0000", isExample = true))
        assertEquals(1, found(list).size, "Examples are left out")
        assertEquals(1, binder.snapshot().all(Tables.providers).size)
    }
}
