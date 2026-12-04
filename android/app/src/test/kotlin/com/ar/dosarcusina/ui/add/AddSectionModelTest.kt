package com.ar.dosarcusina.ui.add

import com.ar.dosarcusina.archive.v3.CategoryBehavior
import com.ar.dosarcusina.archive.v3.FieldDefinition
import com.ar.dosarcusina.archive.v3.FieldSection
import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.archive.v3.ObligationBlueprint
import com.ar.dosarcusina.catalog.PlannedObligation
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.KeptList
import com.ar.dosarcusina.core.values.KeptObject
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.schema.withDefinition
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AddSectionModelTest {
    private val bp = ObligationBlueprint(key = "vehicle.itp", title = "ITP", kind = "legal")

    private fun vehicleTemplate(): CategoryTemplate = CategoryTemplate(key = "vehicle", name = "Mașină").withDefinition(
        sections = KeptList.made(
            listOf(
                FieldSection(
                    key = "main",
                    title = "Mașina",
                    fields = listOf(FieldDefinition(key = "vehicle.plate", label = "Număr", type = "plate")),
                ),
            ),
            FieldSection.codec,
            FieldSection::key,
        ),
        blueprints = KeptList.made(listOf(bp), ObligationBlueprint.codec, ObligationBlueprint::key),
        components = CategoryTemplate().keptComponents(),
        behavior = KeptObject.made(
            CategoryBehavior(shortlistOrder = 1, offerTitle = "O mașină"),
            CategoryBehavior.codec,
        ),
    )

    @Test
    fun `requires name and firstDue for ticked planned obligations`() {
        val template = vehicleTemplate()
        val planned = listOf(PlannedObligation(blueprint = bp, firstDue = null, isSelected = true))
        val draft = AddSectionDraft(templateKey = "vehicle", name = "VW Golf 2018")

        val unresolved = draft.resolvedObligations(planned)
        assertFalse(draft.canSave(template, unresolved, null, requiresNewHolderName = false))

        val withDate = draft.copy(obligationFirstDates = mapOf(bp.key to CalendarDay(2027, 5, 1)))
        val resolved = withDate.resolvedObligations(planned)
        assertTrue(withDate.canSave(template, resolved, null, requiresNewHolderName = false))
    }

    @Test
    fun `requires new holder name when creating new holder inline`() {
        val template = vehicleTemplate()
        val draft = AddSectionDraft(templateKey = "vehicle", name = "VW Golf 2018", creatingNewHolder = true)
        assertFalse(draft.canSave(template, emptyList(), null, requiresNewHolderName = true))

        val named = draft.copy(newHolderName = "Manole Corina")
        assertTrue(named.canSave(template, emptyList(), null, requiresNewHolderName = true))
    }

    @Test
    fun `offers shortlist separates shortlisted categories from others`() {
        val v = vehicleTemplate()
        val other = CategoryTemplate(key = "custom.hobby", name = "Hobby").withDefinition(
            sections = KeptList.made(emptyList(), FieldSection.codec, FieldSection::key),
            blueprints = KeptList.made(emptyList(), ObligationBlueprint.codec, ObligationBlueprint::key),
            components = CategoryTemplate().keptComponents(),
            behavior = KeptObject.made(CategoryBehavior(), CategoryBehavior.codec),
        )
        val offers = AddSectionDraft.offers(listOf(other, v))
        assertEquals(listOf("vehicle"), offers.shortlist.map { it.key })
        assertEquals(listOf("custom.hobby"), offers.others.map { it.key })
    }

    @Test
    fun `personal document effective name falls back to computed document name`() {
        val docTemplate = CategoryTemplate(key = "documents", name = "Acte").withDefinition(
            sections = KeptList.made(emptyList(), FieldSection.codec, FieldSection::key),
            blueprints = KeptList.made(emptyList(), ObligationBlueprint.codec, ObligationBlueprint::key),
            components = CategoryTemplate().keptComponents(),
            behavior = KeptObject.made(CategoryBehavior(role = "personalDocument"), CategoryBehavior.codec),
        )
        val draft = AddSectionDraft(templateKey = "documents", values = FieldValues())
        assertEquals("Carte de identitate", draft.effectiveName(docTemplate, "Carte de identitate"))
    }
}

private fun CategoryTemplate.keptComponents() = KeptList.made(
    emptyList(),
    com.ar.dosarcusina.archive.v3.ComponentDefinition.codec,
    com.ar.dosarcusina.archive.v3.ComponentDefinition::key,
)
