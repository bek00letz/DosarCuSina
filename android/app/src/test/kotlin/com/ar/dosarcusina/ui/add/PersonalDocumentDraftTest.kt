package com.ar.dosarcusina.ui.add

import com.ar.dosarcusina.archive.v3.FieldDefinition
import com.ar.dosarcusina.archive.v3.FieldSection
import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.archive.v3.ObligationBlueprint
import com.ar.dosarcusina.core.documents.DocumentTypeCatalog
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.KeptList
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.schema.withDefinition
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PersonalDocumentDraftTest {
    private val catalog = DocumentTypeCatalog.builtIn

    private fun personalDocTemplate(): CategoryTemplate =
        CategoryTemplate(key = "documents", name = "Acte").withDefinition(
        sections = KeptList.made(
            listOf(
                FieldSection(
                    key = "document.main",
                    title = "Document",
                    fields = listOf(
                        FieldDefinition(key = catalog.typeField, label = "Tip", type = "choice"),
                        FieldDefinition(key = catalog.variantField, label = "Varianta", type = "choice"),
                        FieldDefinition(key = "document.number", label = "Serie și număr", type = "text"),
                        FieldDefinition(key = "document.issueDate", label = "Data emiterii", type = "date"),
                        FieldDefinition(
                            key = "document.expiry",
                            label = "Valabil până la",
                            type = "expiryDate",
                            role = "expiryDate",
                        ),
                    ),
                ),
            ),
            FieldSection.codec,
            FieldSection::key,
        ),
        blueprints = KeptList.made(
            listOf(ObligationBlueprint(key = "document.renew", title = "Reînnoire", kind = "legal")),
            ObligationBlueprint.codec,
            ObligationBlueprint::key,
        ),
        components = KeptList.made(
            emptyList(),
            com.ar.dosarcusina.archive.v3.ComponentDefinition.codec,
            com.ar.dosarcusina.archive.v3.ComponentDefinition::key,
        ),
        behavior = null,
    )

    @Test
    fun `requires document type and validates holder name when creating new holder`() {
        val tpl = personalDocTemplate()
        val blank = PersonalDocumentDraft()
        assertFalse(blank.canSave(tpl))

        val withType = blank.updatingValues(
            FieldValues(mapOf(catalog.typeField to FieldValue.Text(catalog.types.first().key))),
            tpl,
        )
        assertTrue(withType.canSave(tpl))

        val newHolderMissingName = withType.copy(creatingNewHolder = true, newHolderName = " ")
        assertFalse(newHolderMissingName.canSave(tpl))
        assertTrue(newHolderMissingName.copy(newHolderName = "Manole Corina").canSave(tpl))
    }

    @Test
    fun `switching document type clears previous variant selection`() {
        val tpl = personalDocTemplate()
        val firstType = catalog.types.first().key
        val secondType = catalog.types.last().key
        val withVariant = PersonalDocumentDraft(
            values = FieldValues(
                mapOf(
                    catalog.typeField to FieldValue.Text(firstType),
                    catalog.variantField to FieldValue.Text("someVariant"),
                ),
            ),
        )
        val switched = withVariant.updatingValues(
            withVariant.values.with(catalog.typeField, FieldValue.Text(secondType)),
            tpl,
        )
        assertNull(switched.selectedVariantKey)
    }

    @Test
    fun `expiry summary formats line when expiry day is set`() {
        val tpl = personalDocTemplate()
        val values = FieldValues(
            mapOf(
                catalog.typeField to FieldValue.Text(catalog.types.first().key),
                "document.expiry" to FieldValue.Day(CalendarDay(2030, 5, 1)),
            ),
        )
        val line = PersonalDocumentDraft.expirySummary(values, tpl, CalendarDay(2026, 6, 1))
        assertNotNull(line)
        assertEquals(CalendarDay(2030, 5, 1), PersonalDocumentDraft.expiryDay(values, tpl))
    }
}
