package com.ar.dosarcusina.archive

import com.ar.dosarcusina.archive.binder.Binder
import com.ar.dosarcusina.archive.binder.BinderAsset
import com.ar.dosarcusina.archive.v3.CustomFact
import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.Ids
import com.ar.dosarcusina.archive.v3.JsonRecord
import com.ar.dosarcusina.archive.v3.UnreadableRecord
import com.ar.dosarcusina.archive.v3.jsonObject
import com.ar.dosarcusina.core.text.SealedText
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.util.UUID

/**
 * One code of a section in `data/secrets.json` (shared/schemas/dosar-v3.md, "Codes"), as the iOS app's
 * `DossierV3.Secret`: a secret field's value ([field]) or a secret row under Date importante ([fact], the
 * whole row but its value, which `assets.json` leaves out). Its code is in one of two forms:
 * - [value], the code itself: only inside a backup with a password, which seals the whole archive; a
 *   reader takes it only from one, and seals it with the phone's key on the way in;
 * - [sealed], the code as the phone keeps it: in a copy kept on the phone, which never leaves it, and for
 *   a code the writer couldn't open; a reader keeps it only when one of the phone's keys opens it.
 */
data class SecretRecord(
    val asset: String,
    val field: String? = null,
    val fact: CustomFact? = null,
    val value: String? = null,
    val sealed: String? = null,
) {
    fun toJson(): JsonObject = jsonObject {
        put("asset", asset)
        put("field", field)
        put("fact", fact?.toJson())
        put("value", value)
        put("sealed", sealed)
    }

    companion object {
        /** One entry, read on its own: null for one this build can't read, so the rest still come in. */
        fun readOrNull(json: JsonElement): SecretRecord? = try {
            val record = JsonRecord.of(json)
            SecretRecord(
                asset = record.string("asset"),
                field = record.stringOrNull("field"),
                fact = record.objOrNull("fact")?.let { CustomFact.codec.decode(it) ?: throw UnreadableRecord() },
                value = record.stringOrNull("value"),
                sealed = record.stringOrNull("sealed"),
            )
        } catch (_: UnreadableRecord) {
            null
        }
    }
}

/** How a backup carries the sections' codes, as the iOS app's `BinderCodes.Carrying`. */
sealed interface CodeCarrying {
    /** Left out: a backup without a password. */
    data object LeftOut : CodeCarrying

    /** As the phone keeps them, sealed: a copy kept on the phone, which never leaves it. */
    data object AsKept : CodeCarrying

    /**
     * The codes themselves, inside a backup with a password, which seals the whole archive: [opened] gives
     * each code the phone opened by its sealed form; one it couldn't open goes as it is kept.
     */
    class Opened(val opened: Map<String, String>) : CodeCarrying
}

/**
 * What an import asks of the phone's keys for the codes a backup carries, without asking the person
 * anything: the phone's `CodeVault` in the app, none in tests that bring no codes ([NONE]).
 */
interface PhoneCodes {
    /** [plain] sealed as the phone keeps a new code, or null while the phone seals none. */
    fun seal(plain: String): String?

    /**
     * Whether a key the phone keeps opens [sealed], by its form alone: false only for one whose key the
     * phone doesn't keep at all; a code that waits on something (a recovery code, keys read again) opens.
     */
    fun opens(sealed: String): Boolean

    companion object {
        /** A phone that seals no code and opens none. */
        val NONE: PhoneCodes = object : PhoneCodes {
            override fun seal(plain: String): String? = null

            override fun opens(sealed: String): Boolean = false
        }
    }
}

/**
 * The codes a section keeps, as one list: its secret fields' sealed values and its secret rows with a
 * code, as the iOS app's `BinderCodes`. What a backup carries, what a copy kept on the phone carries, and
 * what the backup screen counts, all read here.
 */
object SectionCodes {
    /** One code of a section, as the phone keeps it: a field's ([field]) or a row's ([fact], its value left out). */
    data class Code(val field: String?, val fact: CustomFact?, val sealed: String)

    /** The codes [asset] keeps: each sealed value it reads, and each secret row with a code. */
    fun of(asset: BinderAsset): List<Code> {
        val fields = SecretRules.sealedValues(asset.values.value).storage.toSortedMap().mapNotNull { (key, value) ->
            (value as? FieldValue.Text)?.value?.takeIf(SealedText::isSealed)?.let { Code(key, null, it) }
        }
        val rows = SecretRules.secretFacts(asset.customFacts).items.filter { SealedText.isSealed(it.value) }
            .map { Code(null, it.copy(value = ""), it.value) }
        return fields + rows
    }

    /** How many codes each section keeps, for the sections that keep any. */
    fun countBySection(binder: Binder): Map<UUID, Int> =
        binder.assets.associate { it.id to of(it).size }.filterValues { it > 0 }

    /** Every sealed code the binder keeps: what a backup with a password opens before it is written. */
    fun sealedIn(binder: Binder): List<String> = binder.assets.flatMap { asset -> of(asset).map(Code::sealed) }

    /** The archive's entries for [asset]'s codes, carried as [carrying] says. */
    fun entries(asset: BinderAsset, carrying: CodeCarrying): List<SecretRecord> {
        if (carrying == CodeCarrying.LeftOut) return emptyList()
        return of(asset).map { code ->
            val opened = (carrying as? CodeCarrying.Opened)?.opened?.get(code.sealed)
            SecretRecord(
                asset = Ids.text(asset.id), field = code.field, fact = code.fact,
                value = opened, sealed = code.sealed.takeIf { opened == null },
            )
        }
    }
}
