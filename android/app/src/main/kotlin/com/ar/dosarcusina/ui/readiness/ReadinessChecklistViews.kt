package com.ar.dosarcusina.ui.readiness

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.core.readiness.ReadinessAction
import com.ar.dosarcusina.core.readiness.ReadinessChecklist
import com.ar.dosarcusina.core.readiness.ReadinessGroup
import com.ar.dosarcusina.core.readiness.ReadinessItem
import com.ar.dosarcusina.core.readiness.ReadinessStatus
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSCheckRow
import com.ar.dosarcusina.ui.ds.DSIcon
import com.ar.dosarcusina.ui.ds.DSIconSize
import com.ar.dosarcusina.ui.ds.DSReadinessRow
import com.ar.dosarcusina.ui.ds.DSRowSeparator
import com.ar.dosarcusina.ui.ds.DSSectionHeader
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle

/** Summary verdict line for a [ReadinessChecklist] (matches iOS `ReadinessSummaryLine`). */
@Composable
fun ReadinessSummaryLine(checklist: ReadinessChecklist, modifier: Modifier = Modifier) {
    val colors = DS.colors
    val status = ReadinessSummaryWording.status(checklist)
    val text = ReadinessSummaryWording.text(checklist)
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(DSSpace.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DSIcon(status.symbol, colors.status.of(status), size = DSIconSize.small)
        DSText(text, DSTextStyle.SUBHEADLINE, color = colors.statusText.of(status), numeric = true)
    }
}

/** Renders all [ReadinessGroup] cards in a checklist, with checkable [ReadinessStatus.REMINDER] rows. */
@Composable
fun ReadinessGroupsView(
    groups: List<ReadinessGroup>,
    ticked: Set<String>,
    onToggleTicked: (String) -> Unit,
    onPerformAction: (ReadinessAction) -> Unit,
) {
    val addWord = Word.app("Adaugă").written()
    groups.forEach { group ->
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(DSSpace.s),
        ) {
            DSSectionHeader(group.title.render())
            DSCard {
                group.items.forEachIndexed { index, item ->
                    if (index > 0) DSRowSeparator()
                    ReadinessItemRow(
                        item = item,
                        isTicked = item.id in ticked,
                        addWord = addWord,
                        onToggleTicked = { onToggleTicked(item.id) },
                        onPerformAction = onPerformAction,
                    )
                }
            }
        }
    }
}

@Composable
private fun ReadinessItemRow(
    item: ReadinessItem,
    isTicked: Boolean,
    addWord: String,
    onToggleTicked: () -> Unit,
    onPerformAction: (ReadinessAction) -> Unit,
) {
    val action = item.action
    if (item.status == ReadinessStatus.REMINDER && action == null) {
        DSCheckRow(
            title = item.title.render(),
            isOn = isTicked,
            onToggle = { onToggleTicked() },
            subtitle = item.detail.render(),
            modifier = Modifier.padding(vertical = DSSpace.xxs),
        )
    } else {
        DSReadinessRow(
            status = item.status,
            title = item.title.render(),
            detail = item.detail.render(),
            actionTitle = if (action?.adds == true) addWord else null,
            isTappable = action != null,
            onClick = { action?.let(onPerformAction) },
        )
    }
}
