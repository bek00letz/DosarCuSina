package com.ar.dosarcusina.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSTopBar
import com.ar.dosarcusina.ui.shell.LocalShellRouter

/** Binder simplification suggestions opened from `Urmează › Din timp`, wrapping [DataRepairsScreen]. */
@Composable
fun SuggestionsScreen() {
    val router = LocalShellRouter.current
    Column(modifier = Modifier.fillMaxSize().background(DS.colors.background)) {
        DSTopBar(
            title = Word.app("Sugestii").written(),
            onBack = { router.pop() },
        )
        DataRepairsScreen(suggestionsOnly = true)
    }
}
