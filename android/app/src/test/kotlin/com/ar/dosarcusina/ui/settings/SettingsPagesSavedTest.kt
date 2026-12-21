package com.ar.dosarcusina.ui.settings

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.SaverScope
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Setări comes back on the pages the person had open when Android closed the app in the background. */
class SettingsPagesSavedTest {
    private val scope = object : SaverScope {
        override fun canBeSaved(value: Any): Boolean = true
    }

    @Test
    fun `the open pages read back in their order, none open too`() {
        val saver = SettingsPage.openPagesSaver
        val cases = listOf(
            emptyList(),
            listOf(SettingsPage.BACKUP),
            listOf(SettingsPage.ABOUT, SettingsPage.SHARE_PROBLEMS),
        )
        for (open in cases) {
            val saved = with(saver) { scope.save(mutableStateListOf(*open.toTypedArray())) }
            assertEquals(open, saved?.let(saver::restore)?.toList())
        }
    }

    @Test
    fun `a page this build doesn't know is left out`() {
        val restored = SettingsPage.openPagesSaver.restore(arrayListOf("SOMEWHERE_NEW", SettingsPage.AI.name))
        assertEquals(listOf(SettingsPage.AI), restored?.toList())
    }
}
