package com.ar.dosarcusina.ui.upcoming

import androidx.compose.runtime.Composable
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.shell.ScreenPlaceholder
import java.util.UUID

/**
 * Adds or edits a note on a history entry ([entryId]) or a dated note on a section ([assetId]).
 * Placeholder: the Urmează tab's agent replaces it in place.
 */
@Suppress("UnusedParameter")
@Composable
fun HistoryNoteSheet(entryId: UUID? = null, assetId: UUID? = null, onSaved: () -> Unit = {}) {
    ScreenPlaceholder(Word.app("Notă"), DSSymbol.DOCUMENT)
}
