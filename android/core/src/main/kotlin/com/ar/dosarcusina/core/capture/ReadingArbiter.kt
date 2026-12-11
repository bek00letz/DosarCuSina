package com.ar.dosarcusina.core.capture

import com.ar.dosarcusina.core.values.RomanianText
import kotlin.math.max
import kotlin.math.min

/**
 * Decides between competing readers: document kind, field values, and whether a phone reading
 * is weak enough to invite an AI second opinion, mirroring iOS `ReadingArbiter`.
 */
@Suppress("MagicNumber", "TooManyFunctions")
object ReadingArbiter {
    enum class Standing(val level: Int) : Comparable<Standing> {
        ON_DEVICE_MODEL(0),
        PATTERN(1),
        KNOWN_FORMAT(2),
        SECOND_OPINION(3),
        CHECKED(4),
        MACHINE_READABLE_ZONE(5),
    }

    enum class Weakness(val raw: String) {
        UNSURE_KIND("unsureKind"),
        IDENTITY_ESSENTIALS_MISSING("identityEssentialsMissing"),
        FAILED_CHECK("failedCheck"),
        LITTLE_TEXT("littleText"),
        PROVIDER_FORMAT_ALONE("providerFormatAlone"),
    }

    data class KindReading(
        val kind: CaptureDocumentKind,
        val confidence: Double,
        val evidence: CaptureKindEvidence,
    )

    data class SecondOpinionResult(
        val fields: List<CaptureField>,
        val alternatives: List<CaptureFieldAlternative>,
    )

    data class KindArbitration(
        val reading: KindReading,
        val alternatives: List<CaptureAlternative<CaptureDocumentKind>>,
    )

    const val UNSURE_KIND_BELOW = 0.6
    const val SECOND_OPINION_KIND_CONFIDENCE = 0.9
    private const val ON_DEVICE_KIND_CONFIDENCE = 0.65
    private const val AGREEMENT_BOOST = 0.1

    fun standing(field: CaptureField): Standing {
        val mrzTier = field.tier == CaptureTier.DETERMINISTIC || field.tier == CaptureTier.CLOUD_MODEL
        return when {
            field.sourceText == CaptureField.MACHINE_READABLE_SOURCE && mrzTier -> Standing.MACHINE_READABLE_ZONE
            passesOwnCheck(field) -> Standing.CHECKED
            else -> when (field.tier) {
                CaptureTier.CLOUD_MODEL -> Standing.SECOND_OPINION
                CaptureTier.DETERMINISTIC -> Standing.KNOWN_FORMAT
                CaptureTier.HEURISTIC -> Standing.PATTERN
                CaptureTier.ON_DEVICE_MODEL -> Standing.ON_DEVICE_MODEL
            }
        }
    }

    fun passesOwnCheck(field: CaptureField): Boolean = when (field.key) {
        CaptureFieldKeys.PERSONAL_NUMBER ->
            field.value.text?.let(RomanianFieldExtractor::isValidCNP) ?: false
        CaptureFieldKeys.VIN ->
            field.value.text?.let(RomanianFieldExtractor::vinChecksumValid) ?: false
        CaptureFieldKeys.PROVIDER_TAX_ID ->
            field.value.text?.let { RomanianFieldExtractor.isValidCUI(it.filter { ch -> ch.isDigit() }) } ?: false
        CaptureFieldKeys.BIRTH_DATE, CaptureFieldKeys.SEX, CaptureFieldKeys.PAYMENT_CODE ->
            field.tier == CaptureTier.DETERMINISTIC
        else -> false
    }

    fun source(field: CaptureField): CaptureAlternativeSource {
        val rank = standing(field)
        return when {
            rank >= Standing.CHECKED -> CaptureAlternativeSource.Checked(
                machineReadable = rank == Standing.MACHINE_READABLE_ZONE,
            )
            field.tier == CaptureTier.CLOUD_MODEL -> CaptureAlternativeSource.CloudModel
            else -> CaptureAlternativeSource.Phone
        }
    }

    fun prefers(candidate: CaptureField, over: CaptureField): Boolean {
        val newStanding = standing(candidate)
        val oldStanding = standing(over)
        val involvesEvidence = maxOf(newStanding, oldStanding) >= Standing.SECOND_OPINION
        val cloudTieBreak = candidate.tier != over.tier &&
            (candidate.tier == CaptureTier.CLOUD_MODEL || over.tier == CaptureTier.CLOUD_MODEL)
        return when {
            involvesEvidence && newStanding != oldStanding -> newStanding > oldStanding
            involvesEvidence && cloudTieBreak -> candidate.tier == CaptureTier.CLOUD_MODEL
            over.tier == CaptureTier.DETERMINISTIC && candidate.tier != CaptureTier.DETERMINISTIC -> false
            candidate.tier == CaptureTier.DETERMINISTIC && over.tier != CaptureTier.DETERMINISTIC -> true
            candidate.confidence != over.confidence -> candidate.confidence > over.confidence
            newStanding != oldStanding -> newStanding > oldStanding
            else -> candidate.tier.rank < over.tier.rank
        }
    }

    fun admitsLearned(
        learned: CaptureField,
        over: CaptureField?,
        ownLabels: Set<String>,
    ): Boolean {
        if (over == null || over.value == learned.value) return true
        val source = over.sourceText ?: return true
        val folded = RomanianText.fold(source)
        return ownLabels.none { CaptureText.containsWord(it, folded) }
    }

    fun agreedValue(existing: CaptureField, candidate: CaptureField): CaptureValue? {
        if (existing.value == candidate.value) return existing.value
        val first = existing.value.text ?: return null
        val second = candidate.value.text ?: return null
        val byShape = CompositeValue.byKey(existing.key)?.agreement(first, second)?.let { CaptureValue.Text(it) }
        val compactedSame = existing.key == CaptureFieldKeys.DOCUMENT_NUMBER &&
            RomanianText.compact(first) == RomanianText.compact(second)
        return when {
            byShape != null -> byShape
            compactedSame -> existing.value
            else -> null
        }
    }

    fun agreeing(existing: CaptureField, candidate: CaptureField, value: CaptureValue? = null): CaptureField {
        val tier = if (standing(existing) >= standing(candidate)) existing.tier else candidate.tier
        return CaptureField(
            key = existing.key,
            value = value ?: existing.value,
            confidence = max(existing.confidence, candidate.confidence) + AGREEMENT_BOOST,
            sourceText = existing.sourceText ?: candidate.sourceText,
            tier = tier,
        )
    }

    fun secondOpinion(phone: List<CaptureField>, ai: List<CaptureField>): SecondOpinionResult {
        val result = phone.toMutableList()
        val alternatives = mutableListOf<CaptureFieldAlternative>()
        for (candidate in ai) {
            mergeCandidate(candidate, result, alternatives)
        }
        return SecondOpinionResult(result, alternatives)
    }

    private fun mergeCandidate(
        candidate: CaptureField,
        result: MutableList<CaptureField>,
        alternatives: MutableList<CaptureFieldAlternative>,
    ) {
        val index = result.indexOfFirst { it.key == candidate.key }
        if (index < 0) {
            result.add(candidate)
            return
        }
        val existing = result[index]
        val agreed = agreedValue(existing, candidate)
        if (agreed != null) {
            result[index] = agreeing(existing, candidate, agreed)
            return
        }
        val winner = if (prefers(candidate, existing)) candidate else existing
        val loser = if (winner == candidate) existing else candidate
        result[index] = if (standing(winner) >= Standing.CHECKED) winner else disputed(winner)
        alternatives.add(
            CaptureFieldAlternative(
                key = loser.key,
                alternative = CaptureAlternative(loser.value, source(loser)),
            ),
        )
    }

    fun disputed(field: CaptureField): CaptureField = field.copy(
        confidence = min(field.confidence, CaptureConsistency.DISPUTED),
    )

    fun kindIsOpen(phone: KindReading): Boolean =
        phone.confidence < UNSURE_KIND_BELOW && !phone.evidence.isDeterministic

    fun openKind(guess: CaptureDocumentKind, onDeviceModel: CaptureDocumentKind?): CaptureDocumentKind =
        if (onDeviceModel == null || onDeviceModel == CaptureDocumentKind.OTHER) guess else onDeviceModel

    fun kindFromOnDeviceModel(phone: KindReading, model: CaptureDocumentKind?): KindReading {
        if (!kindIsOpen(phone)) return phone
        val chosen = openKind(phone.kind, model)
        if (chosen == phone.kind) return phone
        return KindReading(chosen, ON_DEVICE_KIND_CONFIDENCE, CaptureKindEvidence.ON_DEVICE_MODEL)
    }

    fun kindFromSecondOpinion(phone: KindReading, ai: CaptureDocumentKind?): KindArbitration {
        if (ai == null || ai == CaptureDocumentKind.OTHER) return KindArbitration(phone, emptyList())
        return when {
            ai == phone.kind -> {
                val evidence = if (phone.evidence.isDeterministic) {
                    phone.evidence
                } else {
                    CaptureKindEvidence.SECOND_OPINION
                }
                val updated = KindReading(ai, max(phone.confidence, SECOND_OPINION_KIND_CONFIDENCE), evidence)
                KindArbitration(updated, emptyList())
            }
            phone.evidence.isDeterministic -> KindArbitration(
                phone,
                listOf(CaptureAlternative(ai, CaptureAlternativeSource.CloudModel)),
            )
            else -> KindArbitration(
                KindReading(ai, SECOND_OPINION_KIND_CONFIDENCE, CaptureKindEvidence.SECOND_OPINION),
                listOf(CaptureAlternative(phone.kind, CaptureAlternativeSource.Phone)),
            )
        }
    }

    fun weaknesses(result: CaptureResult): Set<Weakness> {
        val found = mutableSetOf<Weakness>()
        if (result.kindConfidence < UNSURE_KIND_BELOW) found.add(Weakness.UNSURE_KIND)
        if (result.kind.isIdentityDocument &&
            result.kind.profile.essentialKeys.any { key -> result.field(key) == null }
        ) {
            found.add(Weakness.IDENTITY_ESSENTIALS_MISSING)
        }
        val selfCheckFailed = result.fields.any { field ->
            when (field.key) {
                CaptureFieldKeys.PERSONAL_NUMBER, CaptureFieldKeys.PROVIDER_TAX_ID -> !passesOwnCheck(field)
                else -> false
            }
        }
        val hasFailedNotice = CaptureNotice.MachineReadableZoneUnverified in result.notices ||
            CaptureNotice.ValueFailedCheck in result.notices
        if (selfCheckFailed || hasFailedNotice) found.add(Weakness.FAILED_CHECK)
        if (CaptureNotice.LittleTextRecognized in result.notices) found.add(Weakness.LITTLE_TEXT)
        if (result.kindEvidence == CaptureKindEvidence.PROVIDER_FORMAT_ALONE) {
            found.add(Weakness.PROVIDER_FORMAT_ALONE)
        }
        return found
    }

    fun isWeak(result: CaptureResult): Boolean = weaknesses(result).isNotEmpty()
}
