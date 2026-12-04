package com.ar.dosarcusina.ui.settings

import androidx.compose.runtime.Composable
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.shell.ScreenPlaceholder

/**
 * The repair list (`De corectat`) or calm suggestions (`suggestionsOnly = true`).
 * Placeholder: the Settings agent replaces it in place.
 */
@Suppress("UnusedParameter")
@Composable
fun DataRepairsScreen(suggestionsOnly: Boolean = false) {
    ScreenPlaceholder(Word.app("De corectat"), DSSymbol.WARNING)
}
