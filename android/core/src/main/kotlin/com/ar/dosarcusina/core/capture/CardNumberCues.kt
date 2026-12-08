package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.text.CardNumberRuns
import com.ar.dosarcusina.core.text.TextPattern

/** What tells a card number on a page from other digits of the same shape, backed by [CardNumberCuesData]. */
object CardNumberCues {
    enum class Evidence { NO_NUMBER, BARE, WITH_CUES }

    fun evidence(cues: CardNumberCuesData, text: CaptureText): Evidence {
        val lines = text.original
        var found = false
        var withCue = false
        for (index in lines.indices) {
            val numbers = CardNumberRuns.cardNumbers(lines[index])
            if (numbers.isNotEmpty()) {
                found = true
                val from = maxOf(0, index - cues.nearLines)
                val to = minOf(lines.lastIndex, index + cues.nearLines)
                val nearFolded = text.folded.subList(from, to + 1).joinToString("\n")
                val nearOriginal = lines.subList(from, to + 1).joinToString("\n")
                val hit = (cues.groupingIsACue && numbers.any { isGroupedLikeACard(it) }) ||
                    cues.nearbyWords.any { CaptureText.containsWord(it, nearFolded) } ||
                    TextPattern.first(cues.expiryPattern, nearOriginal) != null
                if (hit) {
                    withCue = true
                    break
                }
            }
        }
        val page = if (found && !withCue) text.joinedFolded else ""
        return when {
            withCue || cues.pageWords.any { CaptureText.containsWord(it, page) } -> Evidence.WITH_CUES
            found -> Evidence.BARE
            else -> Evidence.NO_NUMBER
        }
    }

    internal fun isGroupedLikeACard(run: CardNumberRuns.Run): Boolean =
        run.groupSizes.size > 1 && run.printedLikeACard
}
