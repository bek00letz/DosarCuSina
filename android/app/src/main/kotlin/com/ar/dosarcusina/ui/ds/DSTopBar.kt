package com.ar.dosarcusina.ui.ds

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import com.ar.dosarcusina.core.wording.Word

/**
 * Top bar for pushed screens and sheets: keeps chrome quiet, shows a back button or cancel action,
 * the screen's title as an accessibility heading, and optional trailing actions ([DSMoreActionsToolbar]).
 */
@Composable
fun DSTopBar(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val colors = DS.colors
    Column(modifier = modifier.fillMaxWidth().background(colors.background)) {
        Row(
            modifier = Modifier
                .dsReadableWidth()
                .heightIn(min = DSControl.minimumHitTarget)
                .padding(horizontal = DSSpace.s, vertical = DSSpace.xs),
            horizontalArrangement = Arrangement.spacedBy(DSSpace.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                leading != null -> leading()
                onBack != null -> {
                    val backLabel = Word.app("Înapoi").written()
                    IconButton(onClick = onBack, modifier = Modifier.semantics { contentDescription = backLabel }) {
                        DSIcon(DSSymbol.BACK, colors.accent)
                    }
                }
            }
            DSText(
                title,
                DSTextStyle.HEADLINE,
                Modifier.weight(1f).padding(horizontal = DSSpace.xs).semantics { heading() },
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            trailing?.invoke(this)
        }
        DSHairline()
    }
}

/** Standard sheet header with [DSCancelButton] on the left and optional [trailing] action on the right. */
@Composable
fun DSSheetTopBar(
    title: String,
    modifier: Modifier = Modifier,
    cancelTitle: String = Word.app("Renunță").written(),
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    DSTopBar(
        title = title,
        modifier = modifier,
        leading = { DSCancelButton(title = cancelTitle) },
        trailing = trailing,
    )
}
