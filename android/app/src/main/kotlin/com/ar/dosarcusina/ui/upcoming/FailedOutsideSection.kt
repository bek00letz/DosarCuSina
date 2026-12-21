package com.ar.dosarcusina.ui.upcoming

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.core.attention.AttentionEntry
import com.ar.dosarcusina.core.attention.AttentionModel
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSCompactButton
import com.ar.dosarcusina.ui.ds.DSDueBadge
import com.ar.dosarcusina.ui.ds.DSListRow
import com.ar.dosarcusina.ui.ds.DSRowSeparator
import com.ar.dosarcusina.ui.ds.DSSectionHeader
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSStatus
import com.ar.dosarcusina.ui.ds.DSStatusBadge
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.shell.LocalAppGraph
import java.util.UUID

/** Resolves open [AttentionEntry] items for obligations whose outside action failed to save. */
@Composable
internal fun rememberFailedEntries(state: UpcomingState, today: CalendarDay): List<AttentionEntry> {
    val graph = LocalAppGraph.current
    val failures by graph.outsideFailures.failures.collectAsState()
    return remember(failures, state.rowsById, today) {
        // Only while its deadline is still on the cycle the tap was for: one closed since is forgotten.
        failures.mapNotNull { failure ->
            state.rowsById[failure.obligationId]
                ?.takeIf { failure.isFor(it.snapshot.status, it.snapshot.dueDay) }
                ?.let { meta -> AttentionModel.entry(meta.snapshot, today) }
        }.sortedBy { it.deadline.dueDay }
    }
}

/** Section at the top of Urmează surfacing obligations whose widget or notification action failed to save. */
@Composable
internal fun FailedOutsideSection(
    entries: List<AttentionEntry>,
    rowsById: Map<UUID, UpcomingRowMeta>,
    isUnlocked: Boolean,
    today: CalendarDay,
    onOpenObligation: (UUID) -> Unit,
    onCompleteRow: (UpcomingRowMeta) -> Unit,
    onSnoozeRow: (UpcomingRowMeta) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        DSSectionHeader(
            title = Word.app("Nu s-a salvat").written(),
            count = entries.size,
        )
        DSCard {
            entries.forEachIndexed { idx, entry ->
                if (idx > 0) DSRowSeparator()
                val meta = rowsById[entry.id]
                UpcomingDeadlineRow(
                    entry = entry,
                    meta = meta,
                    isUnlocked = isUnlocked,
                    today = today,
                    showSnooze = true,
                    onOpen = { onOpenObligation(entry.id) },
                    onComplete = { meta?.let(onCompleteRow) },
                    onSnooze = { meta?.let(onSnoozeRow) },
                )
            }
        }
        DSText(
            text = Word.app("Fă-o din nou de aici.").written(),
            style = DSTextStyle.FOOTNOTE,
            color = DS.colors.secondaryLabel,
        )
    }
}

@Composable
internal fun UpcomingDeadlineRow(
    entry: AttentionEntry,
    meta: UpcomingRowMeta?,
    isUnlocked: Boolean,
    today: CalendarDay,
    showSnooze: Boolean,
    onOpen: () -> Unit,
    onComplete: () -> Unit,
    onSnooze: () -> Unit,
) {
    val masked = meta?.isMasked(isUnlocked) == true
    val title = meta?.displayTitle(isUnlocked) ?: entry.deadline.title
    val subtitle = if (masked) {
        null
    } else {
        listOfNotNull(meta?.displaySectionName(isUnlocked), meta?.displaySubtitle(isUnlocked, today))
            .joinToString(" · ")
            .ifEmpty { null }
    }
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        DSListRow(
            title = title,
            subtitle = subtitle,
            showsChevron = true,
            trailing = {
                if (masked) {
                    DSStatusBadge(DSStatus.SOON, Word.app("Termen protejat").written())
                } else {
                    DSDueBadge(
                        entry.urgency, entry.daysRemaining, today = today,
                        due = entry.deadline.dueDay, precision = entry.deadline.duePrecision,
                    )
                }
            },
            modifier = Modifier.clickable(onClick = onOpen),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
            DSCompactButton(
                title = Word.app("Am rezolvat").written(),
                symbol = DSSymbol.DONE,
                onClick = onComplete,
            )
            if (showSnooze) {
                DSCompactButton(
                    title = Word.app("Amână").written(),
                    symbol = DSSymbol.SOON,
                    onClick = onSnooze,
                )
            }
        }
    }
}
