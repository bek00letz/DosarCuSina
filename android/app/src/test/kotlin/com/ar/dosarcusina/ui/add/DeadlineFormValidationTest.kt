package com.ar.dosarcusina.ui.add

import com.ar.dosarcusina.archive.v3.FieldDefinition
import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.archive.v3.ObligationBlueprint
import com.ar.dosarcusina.archive.v3.RecurrenceRule
import com.ar.dosarcusina.core.urgency.UrgencyRule
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.KeptList
import com.ar.dosarcusina.core.values.ObligationStatus
import com.ar.dosarcusina.store.obligations.DeadlineChoice
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.store.schema.keptBlueprints
import com.ar.dosarcusina.store.schema.keptComponents
import com.ar.dosarcusina.store.schema.keptSections
import com.ar.dosarcusina.store.schema.withDefinition
import com.ar.dosarcusina.ui.ds.DSValidation
import com.ar.dosarcusina.ui.ds.RepeatChoice
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DeadlineFormValidationTest {
    private val today = CalendarDay(2026, 6, 1)

    @Test
    fun `own deadline requires trimmed title and due day`() {
        val empty = DeadlineDraft()
        assertFalse(empty.canSave(null, FieldValues(), today))

        val titleOnly = empty.copy(title = "  Verificare  ")
        assertFalse(titleOnly.canSave(null, FieldValues(), today))

        val ready = titleOnly.copy(dueDay = CalendarDay(2026, 8, 1))
        assertTrue(ready.canSave(null, FieldValues(), today))
    }

    @Test
    fun `changing importance updates default reminder leads while keeping custom leads`() {
        val legalDefault = DeadlineDraft(importance = DeadlineChoice.Importance.LEGAL)
        val switchedToHealth = legalDefault.changingImportance(DeadlineChoice.Importance.HEALTH)
        assertEquals(DeadlineChoice.Importance.HEALTH, switchedToHealth.importance)
        assertEquals(
            DeadlineChoice.reminders(DeadlineChoice.Importance.HEALTH).leadDays,
            switchedToHealth.reminders.leadDays,
        )

        val customized = legalDefault.togglingLeadDay(ReminderPreset.TWO_MONTHS.days)
        val afterMoney = customized.changingImportance(DeadlineChoice.Importance.MONEY)
        assertEquals(customized.reminders.leadDays, afterMoney.reminders.leadDays)
    }

    @Test
    fun `available blueprints exclude active and done but allow archived`() {
        val bp1 = ObligationBlueprint(key = "vehicle.itp", title = "ITP", kind = "legal")
        val bp2 = ObligationBlueprint(key = "vehicle.rca", title = "RCA", kind = "legal")
        val template = CategoryTemplate(key = "vehicle", name = "Mașină").withDefinition(
            sections = KeptList.made(emptyList(), com.ar.dosarcusina.archive.v3.FieldSection.codec) { it.key },
            blueprints = KeptList.made(listOf(bp1, bp2), ObligationBlueprint.codec, ObligationBlueprint::key),
            components = CategoryTemplate().keptComponents,
            behavior = null,
        )
        val active = Obligation(blueprintKey = "vehicle.itp", statusRaw = ObligationStatus.ACTIVE.raw)
        val archived = Obligation(blueprintKey = "vehicle.rca", statusRaw = ObligationStatus.ARCHIVED.raw)
        val available = DeadlineDraft.availableBlueprints(template, listOf(active, archived))
        assertEquals(listOf("vehicle.rca"), available.map { it.key })
    }

    @Test
    fun `field values check rejects invalid year and accepts valid plate`() {
        val plateField = FieldDefinition(key = "vehicle.plate", label = "Număr", type = "plate")
        val yearField = FieldDefinition(key = "vehicle.year", label = "An", type = "year")
        val valid = FieldValues(
            mapOf(
                "vehicle.plate" to FieldValue.Text("B-123-ABC"),
                "vehicle.year" to FieldValue.Number(2018.0),
            ),
        )
        assertTrue(FieldValuesCheck.canSave(valid, listOf(plateField, yearField)))
        assertTrue(FieldValuesCheck.yearValidation(2018.0) !is DSValidation.Invalid)

        val badYear = FieldValues(mapOf("vehicle.year" to FieldValue.Number(1800.0)))
        assertFalse(FieldValuesCheck.canSave(badYear, listOf(yearField)))
    }

    @Test
    fun `reminder presets and recurrence rule roundtrip cleanly`() {
        val draft = DeadlineDraft(
            title = "Revizie",
            dueDay = today,
            repeatChoice = RepeatChoice(RepeatChoice.Frequency.YEAR, every = 1),
        )
        assertTrue(draft.hasChanges())
        assertTrue(draft.repeatChoice.rule is RecurrenceRule.Interval)
        assertEquals(
            UrgencyRule.NO_REMINDERS,
            FieldValuesCheck.urgencyRuleForField("other", FieldValues(), emptyList()),
        )
    }
}
