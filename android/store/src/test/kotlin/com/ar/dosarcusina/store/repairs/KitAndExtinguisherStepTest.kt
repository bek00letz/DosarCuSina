package com.ar.dosarcusina.store.repairs

import com.ar.dosarcusina.catalog.BuiltInBlueprints
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.core.urgency.DuePrecision
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.TestBinderStore
import com.ar.dosarcusina.store.noon
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Obligation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * The suggestion that splits a car's one kit-and-extinguisher deadline into two, as the iOS app's
 * `KitAndExtinguisherTests`: one finding per car with the kit still open, nothing for a car that has
 * both or for an example, and an extinguisher whose id is the one iOS works out from the kit's. Every
 * value is a placeholder.
 */
class KitAndExtinguisherStepTest {
    private val today = noon("2026-12-20")
    private val binder = TestBinderStore(now = today).also { it.launch.installBuiltIns(today) }
    private val stepId = DataRepairStepId.KIT_AND_EXTINGUISHER

    private fun car(name: String, isExample: Boolean = false): Asset = binder.unit.perform { step ->
        step.insert(Asset(name = name, templateKey = BuiltInTemplates.Key.VEHICLE, isExample = isExample))
    }

    /** A car's deadline as an earlier version left it: the one deadline, its typed day. */
    private fun oldKit(car: Asset, due: String, id: UUID = UUID.randomUUID()): Obligation =
        binder.unit.perform { step ->
            step.insert(
                Obligation(
                    id = id,
                    title = "Trusă medicală și stingător",
                    kindRaw = "legal",
                    blueprintKey = BuiltInBlueprints.VEHICLE_KIT,
                    dueDayISO = due,
                    isExample = car.isExample,
                    asset = car.pk,
                ),
            )
        }

    private fun extinguisher(car: Asset, due: String): Obligation = binder.unit.perform { step ->
        step.insert(
            Obligation(
                title = "Stingător",
                kindRaw = "legal",
                blueprintKey = BuiltInBlueprints.VEHICLE_EXTINGUISHER,
                dueDayISO = due,
                asset = car.pk,
            ),
        )
    }

    private fun found(): List<DataRepairFinding> = repairs(binder).detect().filter { it.step == stepId }

    private fun cars(findings: List<DataRepairFinding>): List<String> =
        findings.map { (it.subject as DataRepairSubject.KitAndExtinguisher).car }

    @Test
    fun `a car with the one deadline is offered the extinguisher on the kit's date`() {
        val golf = car("VW Golf 2018")
        val kitId = UUID.fromString("00000000-0000-4000-8000-000000000001")
        val kit = oldKit(golf, "2028-05-12", kitId)
        val findings = applyTwice(binder, stepId) {
            val deadlines = binder.snapshot().all(Tables.obligations).filter { it.asset == golf.pk }
            assertEquals(2, deadlines.size, "The kit and the extinguisher, once")
            assertEquals("Trusă medicală", deadlines.single { it.id == kitId }.title)
            val added = deadlines.single { it.blueprintKey == BuiltInBlueprints.VEHICLE_EXTINGUISHER }
            assertEquals("Stingător", added.title)
            assertEquals(UUID.fromString("dd6df0e2-8ae6-53a3-b941-ac4df76dc567"), added.id, "The id iOS gives it")
            assertEquals("2028-05-12", added.dueDayISO, "The date the person typed for both, as it is stored")
            assertEquals(kit.dueDayISO, binder.stored(kit).dueDayISO, "The kit's date stays")
        }
        assertEquals(
            DataRepairSubject.KitAndExtinguisher(
                kitId, "VW Golf 2018", CalendarDay.valid(2028, 5, 12)!!, DuePrecision.MONTH,
            ),
            findings.single().subject,
        )
        assertEquals(KitAndExtinguisherStep.extinguisherId(kitId), binder.snapshot().all(Tables.obligations)
            .single { it.blueprintKey == BuiltInBlueprints.VEHICLE_EXTINGUISHER }.id)
    }

    @Test
    fun `a suggestion, one per car, never for a car that has both or an example`() {
        val logan = car("Dacia Logan 2020")
        oldKit(logan, "2028-05-12")
        val both = car("Skoda Octavia 2019")
        oldKit(both, "2028-05-12")
        extinguisher(both, "2029-01-31")
        val example = car("Exemplu", isExample = true)
        oldKit(example, "2028-05-12")
        val findings = found()
        assertEquals(listOf("Dacia Logan 2020"), cars(findings))
        assertTrue(findings.all { DataRepairs.isSuggestion(it) }, "A suggestion, never a correction")
    }

    @Test
    fun `only what was approved is added`() {
        val logan = car("Dacia Logan 2020")
        oldKit(logan, "2028-05-12")
        val golf = car("VW Golf 2018")
        oldKit(golf, "2027-09-30")
        val forGolf = found().single { (it.subject as DataRepairSubject.KitAndExtinguisher).car == "VW Golf 2018" }
        repairs(binder).apply(listOf(forGolf))
        val extinguishers = binder.snapshot().all(Tables.obligations)
            .filter { it.blueprintKey == BuiltInBlueprints.VEHICLE_EXTINGUISHER }
        assertEquals(listOf(golf.pk), extinguishers.map { it.asset })
        assertEquals(listOf("Dacia Logan 2020"), cars(found()))
    }
}
