package com.ar.dosarcusina.ui.add

import androidx.compose.runtime.Composable
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.shell.ScreenPlaceholder
import java.util.UUID

/**
 * „Adaugă un termen” on a section: offers remaining blueprints and „Alt termen”.
 * Placeholder: the Adaugă tab's agent replaces it in place.
 */
@Suppress("UnusedParameter")
@Composable
fun DeadlineForm(assetId: UUID, onSaved: () -> Unit = {}) {
    ScreenPlaceholder(Word.app("Termen"), DSSymbol.CALENDAR)
}
