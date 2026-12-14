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
import androidx.compose.ui.layout.SubcomposeLayout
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
        TitleBesideButtons(
            modifier = Modifier
                .dsReadableWidth()
                .heightIn(min = DSControl.minimumHitTarget)
                .padding(horizontal = DSSpace.s, vertical = DSSpace.xs),
            leading = {
                when {
                    leading != null -> leading()
                    onBack != null -> {
                        val backLabel = Word.app("Înapoi").written()
                        IconButton(onClick = onBack, modifier = Modifier.semantics { contentDescription = backLabel }) {
                            DSIcon(DSSymbol.BACK, colors.accent)
                        }
                    }
                }
            },
            title = { stacked ->
                DSText(
                    title,
                    DSTextStyle.HEADLINE,
                    Modifier.padding(horizontal = DSSpace.xs).semantics { heading() },
                    fontWeight = FontWeight.SemiBold,
                    maxLines = if (stacked) STACKED_TITLE_LINES else 1,
                )
            },
            trailing = { Row(verticalAlignment = Alignment.CenterVertically) { trailing?.invoke(this) } },
        )
        DSHairline()
    }
}

/**
 * The bar's buttons at their own width with the title between them, while the title keeps at
 * least [TopBarLayout.TITLE_SHARE] of the width or all it needs; otherwise (a large text size on a
 * narrow phone) the buttons stay on their line and the title takes the whole line under them, so
 * it is never squeezed to nothing. Decided by measuring, never by the font size.
 */
@Composable
private fun TitleBesideButtons(
    modifier: Modifier,
    leading: @Composable () -> Unit,
    title: @Composable (stacked: Boolean) -> Unit,
    trailing: @Composable () -> Unit,
) {
    SubcomposeLayout(modifier) { constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val width = constraints.maxWidth
        val gap = DSSpace.xs.roundToPx()
        val start = subcompose(TopBarSlot.LEADING, leading).map { it.measure(loose) }
        val end = subcompose(TopBarSlot.TRAILING, trailing).map { it.measure(loose) }
        val startWidth = start.sumOf { it.width }
        val endWidth = end.sumOf { it.width }
        val besideMeasurable = subcompose(TopBarSlot.TITLE) { title(false) }
        val needed = besideMeasurable.maxOfOrNull { it.maxIntrinsicWidth(constraints.maxHeight) } ?: 0
        val room = TopBarLayout.titleRoom(width, startWidth, endWidth, gap)
        val stacked = !TopBarLayout.fitsBeside(room, needed, width)
        val titles = if (stacked) {
            subcompose(TopBarSlot.STACKED_TITLE) { title(true) }.map { it.measure(loose.copy(maxWidth = width)) }
        } else {
            besideMeasurable.map { it.measure(loose.copy(maxWidth = room.coerceAtLeast(0))) }
        }
        val buttonsHeight = maxOf(start.maxOfOrNull { it.height } ?: 0, end.maxOfOrNull { it.height } ?: 0)
        val titleHeight = titles.maxOfOrNull { it.height } ?: 0
        val height = maxOf(
            constraints.minHeight,
            if (stacked) buttonsHeight + titleHeight else maxOf(buttonsHeight, titleHeight),
        )
        layout(width, height) {
            val lineHeight = if (stacked) buttonsHeight else height
            var x = 0
            start.forEach {
                it.placeRelative(x, (lineHeight - it.height) / 2)
                x += it.width
            }
            var endX = width - endWidth
            end.forEach {
                it.placeRelative(endX, (lineHeight - it.height) / 2)
                endX += it.width
            }
            titles.forEach {
                if (stacked) {
                    it.placeRelative(0, buttonsHeight)
                } else {
                    val titleX = if (startWidth > 0) startWidth + gap else 0
                    it.placeRelative(titleX, (height - it.height) / 2)
                }
            }
        }
    }
}

private enum class TopBarSlot { LEADING, TITLE, STACKED_TITLE, TRAILING }

/** The top bar's one rule for where its title goes, apart from drawing so it can be tested. */
internal object TopBarLayout {
    /** The least share of the bar a title beside the buttons keeps, when it needs more. */
    const val TITLE_SHARE = 0.4f

    /** The room between the buttons, a gap kept on each side that has one. */
    fun titleRoom(width: Int, startWidth: Int, endWidth: Int, gap: Int): Int =
        width - startWidth - endWidth - (if (startWidth > 0) gap else 0) - (if (endWidth > 0) gap else 0)

    /** The title stays beside the buttons while it fits whole, or keeps at least [TITLE_SHARE] of the bar. */
    fun fitsBeside(room: Int, needed: Int, width: Int): Boolean =
        room >= needed || room >= width * TITLE_SHARE
}

private const val STACKED_TITLE_LINES = 2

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
