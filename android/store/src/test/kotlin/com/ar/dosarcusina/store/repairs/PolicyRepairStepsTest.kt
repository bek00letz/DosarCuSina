package com.ar.dosarcusina.store.repairs

import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.BuiltInBlueprints
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.catalog.Catalog
import com.ar.dosarcusina.catalog.VehicleFields
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.TestBinderStore
import com.ar.dosarcusina.store.documents.AttachmentActions
import com.ar.dosarcusina.store.documents.DocumentDraft
import com.ar.dosarcusina.store.documents.DocumentKind
import com.ar.dosarcusina.store.noon
import com.ar.dosarcusina.store.obligations.ObligationActions
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Attachment
import com.ar.dosarcusina.store.schema.dueDay
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.schema.validUntil
import com.ar.dosarcusina.store.sections.AssetActions
import com.ar.dosarcusina.store.templates.byKey
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Policies an earlier version filed wrongly, as the iOS app's tests of `CascoInRCAFieldsStep` and
 * `HomePolicyWithoutDeadlineStep`: found only from the policies themselves, changed only with the owner's OK.
 * Placeholder data only.
 */
class PolicyRepairStepsTest {
    private val binder = TestBinderStore()

    private fun section(key: String, name: String, values: Map<String, FieldValue> = emptyMap()): Asset {
        binder.launch.installBuiltIns(binder.now)
        val template = binder.snapshot().all(Tables.templates).byKey().getValue(key)
        return AssetActions(binder.unit).create(name = name, template = template, values = FieldValues(values))
    }

    private fun policy(
        on: Asset,
        text: String?,
        title: String = "Poliță",
        validUntil: CalendarDay? = null,
    ): Attachment =
        AttachmentActions(binder.unit).file(
            DocumentDraft(
                title = title,
                fileName = "polita.pdf",
                kind = DocumentKind.POLICY,
                fileData = byteArrayOf(1, 2),
                extractedText = text,
                validUntil = validUntil,
            ),
            asset = on,
        )

    private fun blueprint(category: String, key: String) =
        Catalog.builtIn.definition(category)!!.blueprints.first { it.key == key }

    private fun found(step: DataRepairStepId) = repairs(binder).detect().filter { it.step == step }

    private fun text(asset: Asset, field: String): String? =
        (binder.stored(asset).keptValues.value[field] as? FieldValue.Text)?.value

    // CASCO facts in a car's RCA fields

    private fun golfWithRcaFacts(): Asset = section(
        BuiltInTemplates.Key.VEHICLE,
        "VW Golf 2018",
        mapOf(
            VehicleFields.INSURER to FieldValue.Text("Exemplu Asigurări S.A."),
            VehicleFields.POLICY_NUMBER to FieldValue.Text("CAS-000123"),
            VehicleFields.CLAIMS_PHONE to FieldValue.Text("0210000003"),
        ),
    )

    @Test
    fun `CASCO facts in RCA fields move to CASCO`() {
        val car = golfWithRcaFacts()
        policy(car, "POLIȚĂ CASCO nr. CAS-000123, asigurare facultativă auto")

        val found = applyTwice(binder, DataRepairStepId.CASCO_IN_RCA_FIELDS) {
            assertEquals("CAS-000123", text(car, VehicleFields.CASCO_POLICY_NUMBER))
            assertEquals("Exemplu Asigurări S.A.", text(car, VehicleFields.CASCO_INSURER))
            assertEquals("0210000003", text(car, VehicleFields.CASCO_CLAIMS_PHONE))
            assertNull(text(car, VehicleFields.POLICY_NUMBER))
            assertNull(text(car, VehicleFields.INSURER))
        }
        assertEquals(1, found.size)
        assertEquals("casco-in-rca-fields:${RepairReading.key(car.id)}:CAS-000123", found.single().id)
    }

    @Test
    fun `a fact CASCO already keeps stays, and RCA's goes`() {
        val car = golfWithRcaFacts()
        binder.unit.perform { step ->
            step.update(binder.stored(car).with(VehicleFields.CASCO_INSURER to FieldValue.Text("Asigurător Exemplu")))
        }
        policy(car, "POLIȚĂ CASCO nr. CAS-000123, asigurare facultativă auto")

        applyTwice(binder, DataRepairStepId.CASCO_IN_RCA_FIELDS) {
            assertEquals("Asigurător Exemplu", text(car, VehicleFields.CASCO_INSURER), "Only what CASCO lacks")
            assertNull(text(car, VehicleFields.INSURER))
        }
    }

    @Test
    fun `only a CASCO policy carrying the number says so`() {
        // A page that names RCA too could be either.
        val both = golfWithRcaFacts()
        policy(both, "POLIȚĂ CASCO nr. CAS-000123. Nu include asigurarea RCA.")
        // Another number is another policy.
        val other = golfWithRcaFacts()
        policy(other, "POLIȚĂ CASCO nr. CAS-999999, asigurare facultativă auto")
        // A CASCO deadline alone, with no paper, says nothing.
        val deadlineOnly = golfWithRcaFacts()
        val casco = blueprint(BuiltInTemplates.Key.VEHICLE, BuiltInBlueprints.VEHICLE_CASCO)
        ObligationActions(binder.unit).create(casco, deadlineOnly, firstDue = CalendarDay.valid(2027, 6, 1)!!)

        assertTrue(found(DataRepairStepId.CASCO_IN_RCA_FIELDS).isEmpty())
    }

    @Test
    fun `a number of a few digits says nothing`() {
        val car = section(
            BuiltInTemplates.Key.VEHICLE,
            "VW Golf 2018",
            mapOf(VehicleFields.POLICY_NUMBER to FieldValue.Text("123")),
        )
        policy(car, "POLIȚĂ CASCO nr. 123, asigurare facultativă auto")
        assertTrue(found(DataRepairStepId.CASCO_IN_RCA_FIELDS).isEmpty())
    }

    // Home policies without their deadline

    private val optionalPolicy = """
        POLIȚĂ DE ASIGURARE FACULTATIVĂ A LOCUINȚEI
        Asigurător: Exemplu Asigurări S.A.
        Valabilă de la 01.06.2026 până la 31.05.2027
    """.trimIndent()

    @Test
    fun `a home policy without its deadline gets one`() {
        val home = section(BuiltInTemplates.Key.HOME, "Apartament")
        val paper = policy(home, optionalPolicy, title = "Poliță locuință")
        val end = CalendarDay.valid(2027, 5, 31)!!

        val found = applyTwice(binder, DataRepairStepId.HOME_POLICY_WITHOUT_DEADLINE) {
            val filed = binder.stored(paper)
            val deadline = filed.obligation?.let { binder.stored(Tables.obligations, it) }
            assertEquals(BuiltInBlueprints.HOME_INSURANCE, deadline?.blueprintKey)
            assertEquals(end, deadline?.dueDay)
            assertEquals(end, filed.validUntil, "The policy keeps the day it ends")
        }
        assertEquals(1, found.size)
        assertEquals(
            "home-policy-without-deadline:${RepairReading.key(paper.id)}:${BuiltInBlueprints.HOME_INSURANCE}",
            found.single().id,
        )
        val subject = found.single().subject as DataRepairSubject.HomePolicyDeadline
        assertEquals("Poliță locuință", subject.paper)
        assertEquals(end, subject.day)
    }

    @Test
    fun `only the policy's text says when it ends`() {
        val home = section(BuiltInTemplates.Key.HOME, "Apartament")
        // No text: the day kept on the paper isn't read as its end.
        policy(home, null, validUntil = CalendarDay.valid(2027, 8, 15)!!)
        // A car's policy filed under the home isn't the home's.
        policy(home, "Poliță RCA, valabilă de la 01.06.2026 până la 31.05.2027")
        // One that has already ended isn't worth a deadline.
        policy(home, "Poliță de asigurare a locuinței\nValabilă de la 01.06.2025 până la 31.05.2026")

        assertTrue(found(DataRepairStepId.HOME_POLICY_WITHOUT_DEADLINE).isEmpty())
    }

    @Test
    fun `one per home and cover, never beside a running deadline`() {
        val home = section(BuiltInTemplates.Key.HOME, "Apartament")
        binder.now = noon("2026-11-20")
        policy(home, optionalPolicy, title = "Poliță veche")
        binder.now = noon("2026-11-26")
        val newest = policy(home, optionalPolicy, title = "Poliță nouă")
        val found = found(DataRepairStepId.HOME_POLICY_WITHOUT_DEADLINE)
        assertEquals(listOf(newest.id), found.map { (it.subject as DataRepairSubject.HomePolicyDeadline).attachmentId })

        val running = section(BuiltInTemplates.Key.HOME, "Casa de vacanță")
        val optional = blueprint(BuiltInTemplates.Key.HOME, BuiltInBlueprints.HOME_INSURANCE)
        val deadline = ObligationActions(binder.unit)
            .create(optional, running, firstDue = CalendarDay.valid(2027, 5, 31)!!)
        ObligationActions(binder.unit).pause(binder.stored(deadline))
        policy(running, optionalPolicy)
        assertTrue(
            found(DataRepairStepId.HOME_POLICY_WITHOUT_DEADLINE)
                .none { (it.subject as DataRepairSubject.HomePolicyDeadline).assetId == running.id },
            "A paused deadline still runs",
        )
    }
}
