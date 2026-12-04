package com.ar.dosarcusina.ui.onboarding

import androidx.compose.runtime.Composable
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.shell.ScreenPlaceholder

/**
 * First-run welcome flow offering examples, restoring a `.dosar` backup, or starting empty.
 * Placeholder: the Adaugă tab's agent replaces it in place.
 */
@Suppress("UnusedParameter")
@Composable
fun OnboardingFlow(onFinish: () -> Unit) {
    ScreenPlaceholder(Word.app("Dosar"), DSSymbol.BINDER)
}
