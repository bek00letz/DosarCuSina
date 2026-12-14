@file:Suppress("MatchingDeclarationName") // DSStarStyle sits alongside DSStarRating.

package com.ar.dosarcusina.ui.ds

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import com.ar.dosarcusina.core.values.RomanianNumber
import com.ar.dosarcusina.core.wording.Word
import java.math.BigDecimal
import kotlin.math.roundToInt

enum class DSStarStyle { STARS, COMPACT }

/**
 * A 1–5 star rating, matching the iOS app's `DSStarRating`: read-only stars or compact badge when
 * [onRate] is null, or 5 tappable 48 dp buttons where tapping the current rating clears it.
 */
@Composable
fun DSStarRating(
    rating: Double?,
    modifier: Modifier = Modifier,
    style: DSStarStyle = DSStarStyle.STARS,
    onRate: ((Int?) -> Unit)? = null,
) {
    val colors = DS.colors
    val haptics = LocalHapticFeedback.current
    val spoken = if (rating != null) {
        Word.app("%@ din 5 stele", Word.text(formatRating(rating))).written()
    } else {
        Word.app("Fără notă").written()
    }

    if (onRate != null) {
        Row(
            modifier = modifier.semantics { contentDescription = spoken },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (value in 1..MAX_STARS) {
                val buttonLabel = Word.app("Nota %lld din 5", Word.count(value)).written()
                IconButton(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        val current = rating?.roundToInt() ?: 0
                        onRate(if (current == value) null else value)
                    },
                    modifier = Modifier
                        .sizeIn(minWidth = DSControl.minimumHitTarget, minHeight = DSControl.minimumHitTarget)
                        .semantics {
                            contentDescription = buttonLabel
                            selected = rating?.roundToInt() == value
                        },
                ) {
                    StarIcon(value, rating, colors, DSIconSize.large)
                }
            }
        }
    } else if (style == DSStarStyle.COMPACT) {
        if (rating != null) {
            Row(
                modifier = modifier.semantics(mergeDescendants = true) { contentDescription = spoken },
                horizontalArrangement = Arrangement.spacedBy(DSSpace.xxs / 2),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DSIcon(DSSymbol.STAR, STAR_COLOR, size = DSIconSize.small)
                DSText(formatRating(rating), DSTextStyle.SUBHEADLINE, numeric = true)
            }
        }
    } else {
        Row(
            modifier = modifier.semantics(mergeDescendants = true) { contentDescription = spoken },
            horizontalArrangement = Arrangement.spacedBy(DSSpace.xxs / 2),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (value in 1..MAX_STARS) StarIcon(value, rating, colors, DSIconSize.small)
        }
    }
}

@Composable
private fun StarIcon(value: Int, rating: Double?, colors: DSColors, size: androidx.compose.ui.unit.Dp) {
    val filled = (rating ?: 0.0) >= value - FULL_THRESHOLD
    val half = !filled && (rating ?: 0.0) >= value - HALF_THRESHOLD
    val symbol = when {
        filled -> DSSymbol.STAR
        half -> DSSymbol.STAR_HALF
        else -> DSSymbol.STAR_OUTLINE
    }
    DSIcon(symbol, if (filled || half) STAR_COLOR else colors.tertiaryLabel, size = size)
}

private fun formatRating(rating: Double): String =
    RomanianNumber.format(BigDecimal.valueOf(rating), 0, 1, groupsDigits = false)

private const val MAX_STARS = 5
private const val FULL_THRESHOLD = 0.25
private const val HALF_THRESHOLD = 0.75
private val STAR_COLOR = Color(0xFFFFCC00)
