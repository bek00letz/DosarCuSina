package com.ar.dosarcusina.ui.readiness

import androidx.compose.runtime.Composable
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.shell.ScreenPlaceholder
import java.util.UUID

/**
 * „Situații” card shown on vehicle, home, and person pages (*Vinzi mașina*, *Ai avut o daună*, *Pleci din țară*).
 * Placeholder: the Readiness agent replaces it in place.
 */
@Suppress("UnusedParameter")
@Composable
fun SituationsCard(assetId: UUID) {
    ScreenPlaceholder(Word.app("Situații"), DSSymbol.DONE)
}
