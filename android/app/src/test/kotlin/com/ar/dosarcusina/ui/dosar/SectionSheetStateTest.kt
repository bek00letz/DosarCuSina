package com.ar.dosarcusina.ui.dosar

import com.ar.dosarcusina.catalog.SectionPocket
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.util.UUID

/** The sheet open on a section's page comes back, as it was, when Android closes the app in the background. */
class SectionSheetStateTest {
    private val id: UUID = UUID.fromString("00000000-0000-4000-8000-000000000001")

    @Test
    fun `every sheet of a section's page reads back as it was written`() {
        val states = listOf(
            SectionSheetState.AddDeadline(id),
            SectionSheetState.AddNote(id),
            SectionSheetState.AddProvider,
            SectionSheetState.KeyFact(null),
            SectionSheetState.KeyFact(id),
        ) + SectionPocket.entries.map { SectionSheetState.FullList(PagePocket.Listed(it)) } +
            SectionSheetState.FullList(PagePocket.Category("plant", "Plante de interior"))
        for (state in states) {
            assertEquals(state, SectionSheetState.read(SectionSheetState.written(state)), state.toString())
        }
    }

    @Test
    fun `words it can't read back open nothing`() {
        assertNull(SectionSheetState.read("something-new $id"))
        assertNull(SectionSheetState.read("deadline not-an-id"))
        assertNull(SectionSheetState.read("pocket somewhere-new"))
    }
}
