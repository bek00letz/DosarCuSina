package com.ar.dosarcusina.archive

import com.ar.dosarcusina.archive.binder.BinderAsset
import com.ar.dosarcusina.archive.v3.CustomFact
import com.ar.dosarcusina.archive.v3.DossierPackage
import com.ar.dosarcusina.archive.v3.FieldDefinition
import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.archive.v3.Ids
import com.ar.dosarcusina.core.text.PaymentCardNumbers
import com.ar.dosarcusina.core.text.SealedText
import com.ar.dosarcusina.core.values.KeptList
import java.util.UUID

/**
 * The codes a backup carries (`data/secrets.json`, [SecretRecord]) as an import lays them over the
 * sections it writes, by the rules of the iOS app's `DossierImporter` (shared/schemas/dosar-v3.md, "Codes"):
 * - where the archive's copy of a section is written, each code it carries takes the place of the phone's
 *   for the same field or row, sealed with the phone's key ([laid]);
 * - where the phone's copy stays (adding, its copy as new or newer), only a code of it that none of the
 *   phone's keys opens may take the backup's, and only when both copies are the same version ([overDead]);
 * - a backup never clears a code: a field or row it carries none for keeps the phone's own;
 * - a code the phone can't take ([PhoneCodes]), one for a field the category doesn't keep secret, one for a
 *   section the archive doesn't have, and one the reader couldn't read stay out, and are counted ([notBack]).
 */
internal class IncomingCodes(pack: DossierPackage, private val codes: PhoneCodes) {
    private val byAsset: Map<UUID?, List<SecretRecord>> = pack.secrets.groupBy { Ids.parse(it.asset) }

    /** The codes the backup carried that didn't come back. */
    var notBack: Int = pack.secretsNotRead
        private set

    init {
        // The codes for sections the archive doesn't have don't come back.
        val archived = pack.assets.mapNotNull { Ids.parse(it.id) }.toSet()
        notBack += byAsset.filterKeys { it == null || it !in archived }.values.sumOf { it.size }
    }

    /** [asset], the archive's copy as it is written, with the archive's codes laid over what it keeps. */
    fun laid(asset: BinderAsset, fields: List<FieldDefinition>?): BinderAsset =
        lay(byAsset[asset.id].orEmpty(), asset, fields)

    /**
     * [here], the phone's copy that stays, with the backup's code where the phone keeps one for the same
     * field or row that none of its keys opens: taken when both copies are the same version ([sameVersion]),
     * else left, and counted as not back. A field or row with no code here stays as it is.
     */
    fun overDead(here: BinderAsset, sameVersion: Boolean, fields: List<FieldDefinition>?): BinderAsset {
        val dead = byAsset[here.id].orEmpty().filter { entry ->
            val kept = when {
                entry.field != null && entry.fact == null -> here.values.value[entry.field]?.textValue
                entry.fact != null && entry.field == null ->
                    here.customFacts.items.firstOrNull { it.id == entry.fact.id && it.isSecret }?.value
                else -> null
            }
            kept != null && SealedText.isSealed(kept) && !codes.opens(kept)
        }
        return when {
            dead.isEmpty() -> here
            sameVersion -> lay(dead, here, fields)
            else -> here.also { notBack += dead.size }
        }
    }

    private fun lay(entries: List<SecretRecord>, asset: BinderAsset, fields: List<FieldDefinition>?): BinderAsset {
        var values = asset.values.value
        var facts = asset.customFacts
        for (entry in entries) {
            val sealed = sealedCode(entry)
            val field = entry.field
            val fact = entry.fact
            when {
                // An empty code is no code: nothing to bring back.
                sealed == null -> if (entry.value?.trim()?.isEmpty() != true) notBack += 1
                // Only a field the category keeps secret, while it applies (a PIN goes with a passport).
                field != null && fact == null && keepsSecret(fields, field, values) ->
                    values = values.with(field, FieldValue.Text(sealed))
                field == null && fact != null ->
                    facts = withRow(facts, fact.copy(isSecret = true, isSensitive = true, value = sealed))
                else -> notBack += 1
            }
        }
        return asset.copy(values = asset.values.replacingValue(values), customFacts = facts)
    }

    /** Whether [key] is a field the category keeps secret and that applies to [values]. */
    private fun keepsSecret(fields: List<FieldDefinition>?, key: String, values: FieldValues): Boolean =
        fields.orEmpty().any { it.key == key && it.isSecret && it.applies(values) }

    /** [facts] with [row] in the place of the row with its id, or after the others when there is none. */
    private fun withRow(facts: KeptList<CustomFact>, row: CustomFact): KeptList<CustomFact> =
        if (facts.items.any { it.id == row.id }) {
            facts.replacingItems(facts.items.map { if (it.id == row.id) row else it })
        } else {
            facts.replacingEntries(KeptList.made(listOf(row), CustomFact.codec, CustomFact::id))
        }

    /** An entry's code as the phone keeps it: the code itself sealed with its key, or a sealed one it opens. */
    private fun sealedCode(entry: SecretRecord): String? {
        entry.sealed?.let { return it.takeIf(codes::opens) }
        val plain = PaymentCardNumbers.redact(entry.value?.trim().orEmpty())
        return if (plain.isEmpty()) null else codes.seal(plain)
    }
}
