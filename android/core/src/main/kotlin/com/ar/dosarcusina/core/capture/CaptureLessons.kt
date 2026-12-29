package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.values.NameBasedId
import com.ar.dosarcusina.core.values.ProviderTaxID
import com.ar.dosarcusina.core.values.RomanianText
import java.time.Instant
import java.util.UUID

/** Known Romanian utility/telecom providers backed by `providers.json` in [CaptureCatalog]. */
object UtilityProviders {
    val all: List<UtilityProviderSpec> get() = CaptureCatalog.builtIn.utilityProviders

    fun named(text: CaptureText): UtilityProviderSpec? = named(inFolded = text.joinedFolded)

    fun named(inFolded: String): UtilityProviderSpec? {
        fun has(words: String): Boolean = CaptureText.containsWord(words, inFolded, RomanianText.WordMatch.WORD)
        return all.firstOrNull { provider ->
            provider.signatures.any { sig ->
                has(sig.words) && (sig.alongside.isEmpty() || sig.alongside.any(::has))
            }
        }
    }
}

/**
 * Who issued a paper, as capture identifies it again on subsequent papers: its CUI when printed and valid,
 * else the name the page names it by ([name]). Read the same way when a lesson is learned and when it is used.
 */
@JvmInline
value class IssuerKey(val rawValue: String) : Comparable<IssuerKey> {
    val taxID: String?
        get() = if (rawValue.startsWith(CUI_PREFIX)) rawValue.drop(CUI_PREFIX.length) else null

    override fun compareTo(other: IssuerKey): Int = rawValue.compareTo(other.rawValue)

    companion object {
        private const val CUI_PREFIX = "cui:"
        private const val NAME_PREFIX = "name:"

        fun byTaxID(text: String): IssuerKey? =
            ProviderTaxID.normalized(text)?.let { IssuerKey(CUI_PREFIX + it) }

        fun byName(text: String): IssuerKey? {
            val compact = RomanianText.compact(text)
            return if (compact.isEmpty()) null else IssuerKey(NAME_PREFIX + compact)
        }

        /** The issuer a page of [kind] names: its CUI, checked; else its name. None when it names none. */
        fun read(text: CaptureText, kind: CaptureDocumentKind): IssuerKey? {
            val tax = RomanianFieldExtractor.taxID(text)?.takeIf { it.valid }
            return tax?.let { byTaxID(it.value) } ?: name(text, kind)?.let(::byName)
        }

        /**
         * The issuer's name as a page of [kind] names it. On a subscription's paper (a bill, a contract) a
         * provider the phone knows ([UtilityProviders]) is its issuer wherever the page names it. On any other
         * paper that word may be anything (a product on a receipt): the issuer is the company printed as one, by
         * the known provider's name when that company is one.
         */
        fun name(text: CaptureText, kind: CaptureDocumentKind): String? {
            val known = if (kind.profile.filing == CaptureFiling.SUBSCRIPTION) UtilityProviders.named(text) else null
            if (known != null) return known.name
            val issuer = RomanianFieldExtractor.issuerName(text)?.first ?: return null
            return UtilityProviders.named(inFolded = RomanianText.fold(issuer))?.name ?: issuer
        }
    }
}

/**
 * One issuer label lesson learned from what the user saved.
 */
data class CaptureLesson(
    val issuer: IssuerKey,
    val kind: CaptureDocumentKind,
    val field: String,
    val label: String,
) {
    val folded: String get() = RomanianText.fold(label)

    /** Deterministic UUID (v5-layout SHA-256) matching iOS `CaptureLesson.id` ([NameBasedId]). */
    val id: UUID
        get() = NameBasedId.make("issuer-lesson", listOf(issuer.rawValue, kind.raw, this.field, folded))

    /**
     * Whether the two give one label of one issuer's paper to two different values. Learned from two papers, the
     * newer stands ([LessonBook.outranked]); found on one paper, neither is learned.
     */
    fun contradicts(other: CaptureLesson): Boolean =
        issuer == other.issuer && kind == other.kind && field != other.field && folded == other.folded
}

/**
 * All learned lessons known to a capture run, in the order they were learned: of two that contradict each other,
 * the later stands.
 */
data class LessonBook(val lessons: List<CaptureLesson> = emptyList()) {
    val isEmpty: Boolean get() = lessons.isEmpty()

    fun standing(issuer: IssuerKey, kind: CaptureDocumentKind): List<CaptureLesson> {
        val mine = lessons.filter { it.issuer == issuer && it.kind == kind }
        val out = outranked(mine)
        return mine.filter { it !in out }
    }

    fun teaching(profile: CaptureKindProfile, issuer: IssuerKey?): CaptureKindProfile {
        if (issuer == null || !profile.learnsIssuerLabels) return profile
        val mine = standing(issuer, profile.kind)
        if (mine.isEmpty()) return profile
        val learnedLabels = mine.groupBy { it.field }
            .entries
            .sortedBy { it.key }
            .map { (field, entries) ->
                val ordered = entries.mapTo(mutableSetOf()) { it.folded }.sortedWith(
                    compareByDescending<String> { it.length }.thenBy { it },
                )
                field to ordered
            }
        return profile.copy(learnedLabels = learnedLabels)
    }

    companion object {
        val EMPTY = LessonBook(emptyList())
        val ROW_REACH: Double = Double.POSITIVE_INFINITY
        const val READING_CONFIDENCE: Double = 0.85

        /**
         * What keeps lessons, in the order they were learned ([learnedAt]), the order that says which of two that
         * contradict each other stands ([outranked]). Two learned at the same moment go by their ids, so every phone
         * puts the same ones in the same order.
         */
        fun <R> inOrder(rows: Collection<R>, learnedAt: (R) -> Instant, id: (R) -> UUID): List<R> =
            rows.sortedWith(compareBy<R> { learnedAt(it) }.thenBy { id(it).toString() })

        /**
         * The lessons a newer one contradicts ([CaptureLesson.contradicts]), of [lessons] in the order they were
         * learned: one label given to two values of one issuer's paper, by two papers or a backup. The value
         * learned last is what the issuer prints there now; the others don't stand.
         */
        fun outranked(lessons: List<CaptureLesson>): Set<CaptureLesson> =
            byLabel(lessons).flatMapTo(mutableSetOf()) { group -> group.filter { it.field != group.last().field } }

        /**
         * The lessons of one paper that contradict each other: a label it prints two values under says neither,
         * whichever was found first.
         */
        fun disputed(lessons: List<CaptureLesson>): Set<CaptureLesson> =
            byLabel(lessons).filter { group -> group.distinctBy { it.field }.size > 1 }.flatten().toSet()

        /** [lessons] by the label they are about: one issuer's, on one kind of paper, in their order. */
        private fun byLabel(lessons: List<CaptureLesson>): Collection<List<CaptureLesson>> =
            lessons.groupBy { listOf(it.issuer.rawValue, it.kind.raw, it.folded) }.values
    }
}
