package com.ar.dosarcusina.ui.upcoming

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.app.sideeffects.OutsideActionFailures
import com.ar.dosarcusina.app.sideeffects.OutsideSurface
import com.ar.dosarcusina.core.attention.DueDate
import com.ar.dosarcusina.core.deadlines.DeadlineChange
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.wording.DueWording
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSListRow
import com.ar.dosarcusina.ui.ds.DSRowSeparator
import com.ar.dosarcusina.ui.ds.DSSectionHeader
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSwipeAction
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.shell.LocalAppGraph
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/** A reminder's or widget's tap that couldn't be saved, with its deadline's row in Urmează. */
internal data class UnsavedTap(val failure: OutsideActionFailures.Failure, val meta: UpcomingRowMeta)

/**
 * What „Nu s-a salvat” says of a tap, as the iPhone's Urmează does
 * (ios/DosarCuSina/Views/Upcoming/UpcomingRoot.swift, `unsavedRow`).
 */
internal object UnsavedTapWording {
    /** „„ITP” nu s-a bifat”, „„ITP” nu s-a amânat”. */
    fun title(change: DeadlineChange?, name: String): String = when (change) {
        DeadlineChange.SNOOZE -> Word.app("„%@” nu s-a amânat", Word.text(name)).written()
        // A tap kept before what was tapped was kept: the widget's „Gata” and „Am rezolvat” are most of them.
        DeadlineChange.CLOSE, null -> Word.app("„%@” nu s-a bifat", Word.text(name)).written()
    }

    /** The deadline's name, or „Un termen protejat” while its category is locked. */
    fun name(meta: UpcomingRowMeta, isUnlocked: Boolean): String =
        if (meta.isMasked(isUnlocked)) Word.app("Un termen protejat").written() else meta.obligation.title

    /** „Din widget, 10 noiembrie”, „Din notificare, 10 noiembrie”; nothing for a tap kept before they were. */
    fun detail(surface: OutsideSurface?, failedAt: Instant?, today: CalendarDay, zone: ZoneId): String? {
        val at = failedAt ?: return null
        val day = DueWording.date(DueDate.of(CalendarDay.of(at, zone), today))
        return when (surface) {
            OutsideSurface.WIDGET -> Word.app("Din widget, %@", Word.text(day)).written()
            OutsideSurface.NOTIFICATION -> Word.app("Din notificare, %@", Word.text(day)).written()
            null -> null
        }
    }

    /** What opening the row does, for TalkBack. */
    val openHint: String get() = Word.app("Deschide termenul ca să-l faci din nou.").written()

    /** The failures still about their deadline as it is, newest first, with its row. */
    fun taps(failures: List<OutsideActionFailures.Failure>, rowsById: Map<UUID, UpcomingRowMeta>): List<UnsavedTap> =
        failures.mapNotNull { failure ->
            rowsById[failure.obligationId]
                ?.takeIf { failure.isFor(it.snapshot.status, it.snapshot.dueDay) }
                ?.let { UnsavedTap(failure, it) }
        }.sortedWith(compareByDescending(nullsFirst()) { it.failure.failedAt })
}

/** The taps under „Nu s-a salvat”, read as the failures change. */
@Composable
internal fun rememberUnsavedTaps(state: UpcomingState): List<UnsavedTap> {
    val graph = LocalAppGraph.current
    val failures by graph.outsideFailures.failures.collectAsState()
    return remember(failures, state.rowsById) { UnsavedTapWording.taps(failures, state.rowsById) }
}

/**
 * „Nu s-a salvat” at the top of Urmează, as on the iPhone: a row per tap that couldn't be saved, saying
 * which and where; it opens the deadline to do it again, and goes once that cycle is done, or with a
 * swipe („Ascunde”).
 */
@Composable
internal fun UnsavedTapsSection(
    taps: List<UnsavedTap>,
    isUnlocked: Boolean,
    today: CalendarDay,
    onOpenObligation: (UUID) -> Unit,
) {
    val graph = LocalAppGraph.current
    val zone = DosarCalendar.zone()
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        DSSectionHeader(title = Word.app("Nu s-a salvat").written())
        DSCard {
            taps.forEachIndexed { index, tap ->
                if (index > 0) DSRowSeparator()
                val id = tap.failure.obligationId
                DSSwipeAction(
                    title = Word.app("Ascunde").written(),
                    symbol = DSSymbol.HIDE,
                    onAction = { graph.outsideFailures.dismiss(id) },
                ) { action ->
                    DSListRow(
                        title = UnsavedTapWording.title(
                            tap.failure.change,
                            UnsavedTapWording.name(tap.meta, isUnlocked),
                        ),
                        subtitle = UnsavedTapWording.detail(tap.failure.surface, tap.failure.failedAt, today, zone),
                        symbol = DSSymbol.REFRESH,
                        showsChevron = true,
                        modifier = action.clickable(onClickLabel = UnsavedTapWording.openHint) {
                            onOpenObligation(id)
                        },
                    )
                }
            }
        }
        DSText(
            text = Word.app("Fă-o din nou de aici.").written(),
            style = DSTextStyle.FOOTNOTE,
            color = DS.colors.secondaryLabel,
        )
    }
}
