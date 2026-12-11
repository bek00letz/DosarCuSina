package com.ar.dosarcusina.ui.ds

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import com.ar.dosarcusina.core.readiness.ReadinessStatus
import com.ar.dosarcusina.core.wording.Word

/** Maps a [ReadinessStatus] to its [DSStatus] colour token, or null for neutral states. */
fun DSStatus.Companion.of(status: ReadinessStatus): DSStatus? = when (status) {
    ReadinessStatus.PROBLEM -> DSStatus.OVERDUE
    ReadinessStatus.WARNING -> DSStatus.SOON
    ReadinessStatus.OK -> DSStatus.DONE
    ReadinessStatus.MISSING, ReadinessStatus.SUGGESTED, ReadinessStatus.REMINDER -> null
}

val ReadinessStatus.symbol: DSSymbol
    get() = when (this) {
        ReadinessStatus.PROBLEM -> DSSymbol.OVERDUE
        ReadinessStatus.WARNING -> DSSymbol.WARNING
        ReadinessStatus.MISSING -> DSSymbol.ADD_OUTLINE
        ReadinessStatus.SUGGESTED -> DSSymbol.ADD_SUGGESTED
        ReadinessStatus.OK -> DSSymbol.DONE
        ReadinessStatus.REMINDER -> DSSymbol.FORWARD_CIRCLE
    }

val ReadinessStatus.caption: String?
    get() = if (this == ReadinessStatus.SUGGESTED) spokenTitle else null

val ReadinessStatus.spokenTitle: String
    get() = when (this) {
        ReadinessStatus.PROBLEM -> Word.app("De rezolvat").written()
        ReadinessStatus.WARNING -> Word.app("Merită o privire").written()
        ReadinessStatus.MISSING -> Word.app("Nu e în dosar").written()
        ReadinessStatus.SUGGESTED -> Word.app("Opțional").written()
        ReadinessStatus.OK -> Word.app("Pregătit").written()
        ReadinessStatus.REMINDER -> Word.app("De luat").written()
    }

/**
 * One check of a readiness checklist, matching the iOS app's `DSReadinessRow`
 * (`ios/DosarCuSina/Views/DesignSystem/Components/DSReadinessRow.swift`).
 */
@Composable
fun DSReadinessRow(
    status: ReadinessStatus,
    title: String,
    detail: String,
    modifier: Modifier = Modifier,
    actionTitle: String? = null,
    isTappable: Boolean = true,
    onClick: () -> Unit = {},
) {
    val colors = DS.colors
    val dsStatus = DSStatus.of(status)
    val iconColor: Color = dsStatus?.let { colors.status.of(it) } ?: colors.secondaryLabel
    val detailColor: Color = dsStatus?.takeIf { it != DSStatus.DONE }?.let { colors.statusText.of(it) }
        ?: colors.secondaryLabel
    val spoken = listOfNotNull(title, status.spokenTitle, detail, actionTitle?.takeIf { isTappable }).joinToString(", ")

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = DSControl.minimumHitTarget)
            .let { if (isTappable) it.clickable(role = Role.Button, onClick = onClick) else it }
            .padding(vertical = DSSpace.xs)
            .semantics(mergeDescendants = true) { contentDescription = spoken },
        horizontalArrangement = Arrangement.spacedBy(DSSpace.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DSIcon(status.symbol, iconColor, size = DSIconSize.large)
        DSAdaptiveStack(
            modifier = Modifier.weight(1f),
            spacing = DSSpace.s,
            stackedSpacing = DSSpace.xs,
        ) {
            Column(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(DSSpace.xxs / 2)) {
                DSAdaptiveStack(spacing = DSSpace.xs, stackedSpacing = DSSpace.xxs / 2) {
                    DSText(title, DSTextStyle.HEADLINE)
                    status.caption?.let { DSText(it, DSTextStyle.FOOTNOTE, color = colors.secondaryLabel) }
                }
                DSText(detail, DSTextStyle.SUBHEADLINE, color = detailColor)
            }
            if (isTappable && actionTitle != null) {
                DSText(
                    actionTitle,
                    DSTextStyle.SUBHEADLINE,
                    color = colors.accent,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
        if (isTappable && actionTitle == null) {
            DSIcon(DSSymbol.CHEVRON, colors.tertiaryLabel, size = DSIconSize.small)
        }
    }
}
