package com.ar.dosarcusina.ui.add

import com.ar.dosarcusina.catalog.BoxGrouping
import com.ar.dosarcusina.catalog.Catalog
import com.ar.dosarcusina.catalog.CategorySwitches
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.store.locks.BinderLocks
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.templates.OwnFields
import com.ar.dosarcusina.store.templates.choosingGrouping
import com.ar.dosarcusina.store.templates.withOwnFields
import com.ar.dosarcusina.store.templates.withParts
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CustomCategoryFormTest {
    @Test
    fun `offers 24 symbols and 13 tints`() {
        assertEquals(24, CustomCategoryDraft.SYMBOLS.distinct().size)
        assertEquals(13, CustomCategoryDraft.TINTS.distinct().size)
    }

    @Test
    fun `requires non-blank trimmed name to save`() {
        assertFalse(CustomCategoryDraft(name = "   ").canSave)
        assertTrue(CustomCategoryDraft(name = "Biciclete").canSave)
    }

    @Test
    fun `switching counter resets interval to counter default`() {
        val draft = CustomCategoryDraft(name = "Barcă")
            .withCounter(CategorySwitches.Counter.KILOMETRES)
        assertEquals(CategorySwitches.Counter.KILOMETRES, draft.serviceCounter)
        assertEquals(CategorySwitches.Counter.KILOMETRES.defaultEvery, draft.serviceEvery)

        val hours = draft.withCounter(CategorySwitches.Counter.ENGINE_HOURS)
        assertEquals(CategorySwitches.Counter.ENGINE_HOURS.defaultEvery, hours.serviceEvery)
    }

    @Test
    fun `custom fields build extra section and skip blank labels`() {
        val draft = CustomCategoryDraft(name = "Scule")
            .addCustomField()
            .let { d ->
                val id = d.customFields.first().id
                d.updateCustomField(id) { it.copy(label = "Serie", kind = CustomFieldKind.TEXT) }
            }
            .addCustomField()
        val extra = draft.buildExtraSection()
        assertNotNull(extra)
        assertEquals(1, extra?.fields?.size)
        assertEquals("Serie", extra?.fields?.first()?.label)

        val removed = draft.removeCustomField(draft.customFields.first().id)
            .removeCustomField(draft.customFields.last().id)
        assertNull(removed.buildExtraSection())
    }

    @Test
    fun `from template reads switches, extra fields, and lock state`() {
        val switches = CategorySwitches(
            hasDocuments = true,
            hasBills = true,
            service = CategorySwitches.Service(CategorySwitches.Counter.ENGINE_HOURS, 100),
            belongsTo = Role.HOME,
            grouping = BoxGrouping.GROUPED,
        )
        val base = CategoryTemplate(
            key = "custom.boat",
            name = "Barcă",
            symbol = "sailboat.fill",
            tintRaw = "teal",
        ).withParts(switches.parts(Catalog.builtIn.ownCategories))
            .let { it.choosingGrouping(switches.grouping) ?: it }
        val draft = CustomCategoryDraft(name = "Barcă")
            .addCustomField()
            .let { d -> d.updateCustomField(d.customFields.first().id) { it.copy(label = "Matrikel") } }
        val stored = base.withOwnFields(OwnFields(draft.buildExtraSection()))
        val locks = BinderLocks.unreadable

        val restored = CustomCategoryDraft.from(stored, locks)
        assertEquals("Barcă", restored.name)
        assertTrue(restored.hasDocuments)
        assertTrue(restored.hasBills)
        assertTrue(restored.hasService)
        assertEquals(CategorySwitches.Counter.ENGINE_HOURS, restored.serviceCounter)
        assertEquals(Role.HOME, restored.belongsTo)
        assertEquals(BoxGrouping.GROUPED, restored.grouping)
        assertTrue(restored.isSensitive)
        assertEquals(listOf("Matrikel"), restored.customFields.map { it.label })
    }
}
