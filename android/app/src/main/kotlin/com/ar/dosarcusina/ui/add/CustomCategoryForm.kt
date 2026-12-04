package com.ar.dosarcusina.ui.add

import androidx.compose.runtime.Composable
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.shell.ScreenPlaceholder

/**
 * A category of one's own („Altceva…”, or editing an existing custom category).
 * Placeholder: the Adaugă tab's agent replaces it in place.
 */
@Suppress("UnusedParameter")
@Composable
fun CustomCategoryForm(editingKey: String? = null, onSaved: (templateKey: String) -> Unit = {}) {
    ScreenPlaceholder(Word.app("Adaugă o secțiune"), DSSymbol.BINDER)
}
