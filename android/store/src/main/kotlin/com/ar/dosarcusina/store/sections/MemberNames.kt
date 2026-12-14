package com.ar.dosarcusina.store.sections

import com.ar.dosarcusina.core.values.RomanianText
import java.util.UUID

/**
 * The one rule for which of the household's people a name on a paper is, as iOS
 * `CaptureMapping.matchingMember`: where a holder's document is filed, and who a policy insures
 * ([Policyholders.person], after its CNP). Never a comparison of names of one's own.
 */
object MemberNames {
    /** The words of a name for comparing people: folded (no case, no diacritics), in any order. */
    fun words(name: String): List<String> =
        RomanianText.fold(name).split { !it.isLetter() }.filter { it.isNotEmpty() }

    /**
     * The person [holderName] is: the one with exactly its names, in any order, or else the only one
     * whose names (at least two, the surname among them when [holderSurname] is known) are all among
     * it, so „Corina Manole” matches „Manole Corina Ioana”. Null when no one is, or more than one.
     */
    fun matching(holderSurname: String?, holderName: String, among: List<Pair<UUID, String>>): UUID? {
        val holder = words(holderName)
        if (holder.isEmpty()) return null
        val sorted = holder.sorted()
        among.firstOrNull { words(it.second).sorted() == sorted }?.let { return it.first }
        val holderSet = holder.toSet()
        val surname = holderSurname?.let(::words)?.toSet().orEmpty()
        val partial = among.filter { (_, name) ->
            val words = words(name).toSet()
            words.size >= 2 && holderSet.containsAll(words) && (surname.isEmpty() || words.any { it in surname })
        }
        return partial.singleOrNull()?.first
    }

    private inline fun String.split(isSeparator: (Char) -> Boolean): List<String> {
        val parts = mutableListOf<String>()
        val current = StringBuilder()
        for (ch in this) {
            if (isSeparator(ch)) {
                parts += current.toString()
                current.clear()
            } else {
                current.append(ch)
            }
        }
        parts += current.toString()
        return parts
    }
}
