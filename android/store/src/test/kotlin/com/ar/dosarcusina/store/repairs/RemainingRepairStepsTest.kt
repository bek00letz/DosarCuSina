package com.ar.dosarcusina.store.repairs

import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.catalog.DocumentFields
import com.ar.dosarcusina.catalog.HomeFields
import com.ar.dosarcusina.catalog.MemberFields
import com.ar.dosarcusina.catalog.VehicleFields
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.TestBinderStore
import com.ar.dosarcusina.store.documents.AttachmentActions
import com.ar.dosarcusina.store.documents.DocumentDraft
import com.ar.dosarcusina.store.documents.DocumentKind
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.sections.AssetActions
import com.ar.dosarcusina.store.templates.byKey
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RemainingRepairStepsTest {
    @Test
    fun `homePolicySets moves an optional policy's facts kept where PAD keeps them`() {
        val binder = TestBinderStore()
        binder.launch.installBuiltIns(binder.now)
        val templates = binder.snapshot().all(Tables.templates).byKey()
        val home = AssetActions(binder.unit).create(
            name = "Acasă",
            template = templates.getValue(BuiltInTemplates.Key.HOME),
            values = FieldValues(
                mapOf(
                    HomeFields.POLICY_NUMBER to FieldValue.Text("POL-12345"),
                    HomeFields.INSURER to FieldValue.Text("Allianz Țiriac"),
                ),
            ),
        )
        AttachmentActions(binder.unit).file(
            DocumentDraft(
                title = "Asigurarea locuinței",
                fileName = "locuinta.pdf",
                kind = DocumentKind.POLICY,
                fileData = byteArrayOf(1, 2),
                extractedText = "Poliță de asigurare facultativă a locuinței nr. POL-12345",
            ),
            asset = home,
        )

        applyTwice(binder, DataRepairStepId.HOME_POLICY_SETS) {
            val saved = binder.stored(home).keptValues.value
            assertEquals("POL-12345", (saved[HomeFields.OPTIONAL_POLICY_NUMBER] as? FieldValue.Text)?.value)
            assertEquals("Allianz Țiriac", (saved[HomeFields.OPTIONAL_INSURER] as? FieldValue.Text)?.value)
            assertNull(saved[HomeFields.POLICY_NUMBER])
        }
    }

    @Test
    fun `homePolicySets leaves PAD's own facts and two policies kept apart`() {
        val binder = TestBinderStore()
        binder.launch.installBuiltIns(binder.now)
        val templates = binder.snapshot().all(Tables.templates).byKey()
        val pad = AssetActions(binder.unit).create(
            name = "Acasă",
            template = templates.getValue(BuiltInTemplates.Key.HOME),
            values = FieldValues(mapOf(HomeFields.POLICY_NUMBER to FieldValue.Text("PAD-12345"))),
        )
        AttachmentActions(binder.unit).file(
            DocumentDraft(
                title = "PAD",
                fileName = "pad.pdf",
                kind = DocumentKind.POLICY,
                fileData = byteArrayOf(3, 4),
                extractedText = "Polița de asigurare obligatorie a locuinței PAD nr. PAD-12345",
            ),
            asset = pad,
        )
        AssetActions(binder.unit).create(
            name = "Casa de vacanță",
            template = templates.getValue(BuiltInTemplates.Key.HOME),
            values = FieldValues(
                mapOf(
                    HomeFields.POLICY_NUMBER to FieldValue.Text("PAD-67890"),
                    HomeFields.OPTIONAL_POLICY_NUMBER to FieldValue.Text("POL-67890"),
                ),
            ),
        )
        assertTrue(repairs(binder).detect().none { it.step == DataRepairStepId.HOME_POLICY_SETS })
    }

    @Test
    fun `only a series alone counts as a policy number missing its number`() {
        val missing = listOf("RO/00/X00/XX", "RO / 00 / X00 / XX")
        val whole = listOf("RO/00/X00/XX 123456789", "123456789", "CAS-000123", "RO/00/X/000000000")
        for (value in missing) assertTrue(PolicyNumberPartsStep.isMissingItsNumber(value), value)
        for (value in whole) assertFalse(PolicyNumberPartsStep.isMissingItsNumber(value), value)
    }

    @Test
    fun `policyNumberParts completes a series alone from the filed policy, asking first`() {
        val binder = TestBinderStore()
        binder.launch.installBuiltIns(binder.now)
        val templates = binder.snapshot().all(Tables.templates).byKey()
        val car = AssetActions(binder.unit).create(
            name = "VW Golf 2018",
            template = templates.getValue(BuiltInTemplates.Key.VEHICLE),
            values = FieldValues(mapOf(VehicleFields.POLICY_NUMBER to FieldValue.Text("RO/00/X00/XX"))),
        )
        AttachmentActions(binder.unit).file(
            DocumentDraft(
                title = "RCA",
                fileName = "rca.pdf",
                kind = DocumentKind.POLICY,
                fileData = byteArrayOf(5, 6),
                extractedText = "Polița seria RO/00/X00/XX nr. 123456789",
            ),
            asset = car,
        )
        val found = repairs(binder).detect().filter { it.step == DataRepairStepId.POLICY_NUMBER_PARTS }
        assertEquals(1, found.size)
        assertTrue(found.single().isFixable)
        assertEquals("RO/00/X00/XX 123456789", (found.single().subject as DataRepairSubject.PolicyNumberParts).to)

        applyTwice(binder, DataRepairStepId.POLICY_NUMBER_PARTS) {
            val stored = binder.stored(car).keptValues.value[VehicleFields.POLICY_NUMBER] as? FieldValue.Text
            assertEquals("RO/00/X00/XX 123456789", stored?.value)
        }
    }

    @Test
    fun `policyNumberParts without the policy's text only says to read it again`() {
        val binder = TestBinderStore()
        binder.launch.installBuiltIns(binder.now)
        val templates = binder.snapshot().all(Tables.templates).byKey()
        AssetActions(binder.unit).create(
            name = "VW Golf 2018",
            template = templates.getValue(BuiltInTemplates.Key.VEHICLE),
            values = FieldValues(mapOf(VehicleFields.CASCO_POLICY_NUMBER to FieldValue.Text("RO/00/X00/XX"))),
        )
        val found = repairs(binder).detect().filter { it.step == DataRepairStepId.POLICY_NUMBER_PARTS }
        assertEquals(1, found.size)
        assertFalse(found.single().isFixable)
        assertNull((found.single().subject as DataRepairSubject.PolicyNumberParts).to)
    }

    @Test
    fun `policyNumberParts leaves whole numbers and a number alone`() {
        val binder = TestBinderStore()
        binder.launch.installBuiltIns(binder.now)
        val templates = binder.snapshot().all(Tables.templates).byKey()
        AssetActions(binder.unit).create(
            name = "VW Golf 2018",
            template = templates.getValue(BuiltInTemplates.Key.VEHICLE),
            values = FieldValues(
                mapOf(
                    VehicleFields.POLICY_NUMBER to FieldValue.Text("RO/00/X00/XX 123456789"),
                    VehicleFields.CASCO_POLICY_NUMBER to FieldValue.Text("554433"),
                ),
            ),
        )
        assertTrue(repairs(binder).detect().none { it.step == DataRepairStepId.POLICY_NUMBER_PARTS })
    }

    @Test
    fun `citizenships adds a second citizenship the documents print, asking first`() {
        val binder = TestBinderStore()
        binder.launch.installBuiltIns(binder.now)
        val templates = binder.snapshot().all(Tables.templates).byKey()
        val actions = AssetActions(binder.unit)
        val person = actions.create(
            name = "Titular Exemplu",
            template = templates.getValue(BuiltInTemplates.Key.MEMBER),
            values = FieldValues(mapOf(MemberFields.CITIZENSHIP to FieldValue.Choices(listOf("country.MD")))),
        )
        actions.create(
            name = "Carte de identitate",
            template = templates.getValue(BuiltInTemplates.Key.DOCUMENTS),
            values = FieldValues(mapOf(DocumentFields.NATIONALITY to FieldValue.Text("country.RO"))),
            parent = person,
        )

        val found = applyTwice(binder, DataRepairStepId.CITIZENSHIPS) {
            val kept = binder.stored(person).keptValues.value[MemberFields.CITIZENSHIP]
            val choices = (kept as? FieldValue.Choices)?.value
            assertEquals(setOf("country.MD", "country.RO"), choices?.toSet())
        }
        assertEquals(listOf("country.RO"), (found.single().subject as DataRepairSubject.Citizenships).add)

        val list = repairs(binder)
        val other = actions.create(
            name = "Titular Doi",
            template = templates.getValue(BuiltInTemplates.Key.MEMBER),
            values = FieldValues(mapOf(MemberFields.CITIZENSHIP to FieldValue.Choices(listOf("country.MD")))),
        )
        actions.create(
            name = "Pașaport",
            template = templates.getValue(BuiltInTemplates.Key.DOCUMENTS),
            values = FieldValues(mapOf(DocumentFields.NATIONALITY to FieldValue.Text("country.RO"))),
            parent = other,
        )
        list.dismiss(list.detect().filter { it.step == DataRepairStepId.CITIZENSHIPS })
        assertTrue(list.detect().none { it.step == DataRepairStepId.CITIZENSHIPS }, "Never offered again once left")
    }

    @Test
    fun `citizenships leaves a person with none kept, whose documents already say it`() {
        val binder = TestBinderStore()
        binder.launch.installBuiltIns(binder.now)
        val templates = binder.snapshot().all(Tables.templates).byKey()
        val actions = AssetActions(binder.unit)
        val person = actions.create(
            name = "Titular Exemplu",
            template = templates.getValue(BuiltInTemplates.Key.MEMBER),
            values = FieldValues(),
        )
        actions.create(
            name = "Carte de identitate",
            template = templates.getValue(BuiltInTemplates.Key.DOCUMENTS),
            values = FieldValues(mapOf(DocumentFields.NATIONALITY to FieldValue.Text("country.RO"))),
            parent = person,
        )
        assertTrue(repairs(binder).detect().none { it.step == DataRepairStepId.CITIZENSHIPS })
    }
}
