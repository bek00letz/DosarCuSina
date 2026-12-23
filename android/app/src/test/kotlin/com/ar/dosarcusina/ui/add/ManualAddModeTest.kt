package com.ar.dosarcusina.ui.add

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * „Scriu eu” made again with a form for a section that isn't there (deleted, or not known after
 * Android closed the app) goes back to choosing the section: never an empty page.
 */
class ManualAddModeTest {
    @Test
    fun `a form whose section isn't there goes back to choosing one`() {
        assertEquals(ManualAddMode.PICK_SECTION_FOR_DEADLINE, ManualAddMode.shown(ManualAddMode.DEADLINE_FORM, null))
        assertEquals(ManualAddMode.PICK_SECTION_FOR_VISIT, ManualAddMode.shown(ManualAddMode.VISIT_FORM, null))
    }

    @Test
    fun `every other step stays as chosen`() {
        ManualAddMode.entries
            .filter { it != ManualAddMode.DEADLINE_FORM && it != ManualAddMode.VISIT_FORM }
            .forEach { assertEquals(it, ManualAddMode.shown(it, null)) }
    }
}
