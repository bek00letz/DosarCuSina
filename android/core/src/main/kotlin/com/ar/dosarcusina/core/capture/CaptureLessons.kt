package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.values.ProviderTaxID
import com.ar.dosarcusina.core.values.RomanianText
import java.nio.ByteBuffer
import java.security.MessageDigest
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
 * else the known utility provider's name, else the printed company name.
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

        fun read(text: CaptureText): IssuerKey? {
            val tax = RomanianFieldExtractor.taxID(text)?.takeIf { it.valid }
            val byTax = tax?.let { byTaxID(it.value) }
            val known = UtilityProviders.named(text)?.let { byName(it.name) }
            val issuer = RomanianFieldExtractor.issuerName(text)?.let { byName(it.first) }
            return byTax ?: known ?: issuer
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

    /** Deterministic UUID (v5-layout SHA-256) matching iOS `CaptureLesson.id`. */
    val id: UUID get() = computeId()

    private fun computeId(): UUID {
        val name = listOf(issuer.rawValue, kind.raw, field, folded).joinToString(FIELD_SEPARATOR)
        val hash = MessageDigest.getInstance("SHA-256")
            .digest((ID_NAMESPACE + name).toByteArray(Charsets.UTF_8))
            .copyOf(UUID_BYTE_COUNT)
        hash[VERSION_INDEX] = ((hash[VERSION_INDEX].toInt() and VERSION_CLEAR) or VERSION_FIVE).toByte()
        hash[VARIANT_INDEX] = ((hash[VARIANT_INDEX].toInt() and VARIANT_CLEAR) or VARIANT_RFC4122).toByte()
        val buffer = ByteBuffer.wrap(hash)
        return UUID(buffer.getLong(), buffer.getLong())
    }

    fun contradicts(other: CaptureLesson): Boolean =
        issuer == other.issuer && kind == other.kind && field != other.field && folded == other.folded

    private companion object {
        const val FIELD_SEPARATOR = "\u001F"
        const val ID_NAMESPACE = "issuer-lesson\u001F"
        const val UUID_BYTE_COUNT = 16
        const val VERSION_INDEX = 6
        const val VARIANT_INDEX = 8
        const val VERSION_CLEAR = 0x0F
        const val VERSION_FIVE = 0x50
        const val VARIANT_CLEAR = 0x3F
        const val VARIANT_RFC4122 = 0x80
    }
}

/** All learned lessons known to a capture run. */
data class LessonBook(val lessons: List<CaptureLesson> = emptyList()) {
    val isEmpty: Boolean get() = lessons.isEmpty()

    fun standing(issuer: IssuerKey, kind: CaptureDocumentKind): List<CaptureLesson> {
        val mine = lessons.filter { it.issuer == issuer && it.kind == kind }
        val contradicted = contradicted(mine)
        return mine.filter { it !in contradicted }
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

        fun contradicted(lessons: List<CaptureLesson>): Set<CaptureLesson> =
            lessons.groupBy { lesson -> listOf(lesson.issuer.rawValue, lesson.kind.raw, lesson.folded) }
                .values
                .filter { group -> group.mapTo(mutableSetOf()) { it.field }.size > 1 }
                .flatten()
                .toSet()
    }
}
