package com.ar.dosarcusina.app.security.codes

import com.ar.dosarcusina.archive.v3.CustomFact
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.core.text.SealedText
import com.ar.dosarcusina.core.values.KeptList
import com.ar.dosarcusina.core.values.KeptObject
import com.ar.dosarcusina.store.BinderView
import com.ar.dosarcusina.store.ChangeOrigin
import com.ar.dosarcusina.store.PersistenceLog
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.UnitOfWork
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.keptFacts
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.schema.withKeptFacts
import com.ar.dosarcusina.store.schema.withKeptValues
import com.ar.dosarcusina.store.security.SecretFieldError
import com.ar.dosarcusina.store.security.SecretSealer
import kotlinx.serialization.json.JsonElement

/**
 * The codes still sealed in the first form ([SealedText.PREFIX]) moved to the binder's current pair:
 * each opened with the key of before and sealed again to the pair, in one app-made step (no change
 * time moves, nothing to undo), wherever its section keeps it, the parts a later build wrote included.
 * A code the key of before doesn't open stays as it is, and so does its key ([LegacyCodes]): it is
 * tried again the next time. A form that opened on a code before it moved and leaves it as it was
 * writes nothing over the moved one (`ThreeWay`).
 */
object CodeMove {
    /** How many codes moved, and how many stayed in the first form. */
    data class Moved(val moved: Int, val left: Int)

    /**
     * Moves them once the keys are ready ([CodeVault.isReady]) and [binder] holds any; nothing otherwise.
     * Codes that stay are logged by their number only.
     */
    fun follow(binder: BinderView, unit: UnitOfWork, vault: CodeVault, legacy: SecretSealer, log: PersistenceLog) {
        if (!vault.isReady || !BinderCodes.holdsFormBefore(binder)) return
        log.attempt(MOVING) {
            val moved = move(unit, vault, legacy)
            if (moved.left > 0) log.write(PersistenceLog.Entry(PersistenceLog.Level.ERROR, MOVING, LEFT))
        }
    }

    /** Every code of the first form sealed again to [vault]'s pair, in one app-made step. */
    fun move(unit: UnitOfWork, vault: CodeVault, legacy: SecretSealer): Moved = unit.perform(ChangeOrigin.APP) { step ->
        var moved = 0
        var left = 0
        val again = { sealed: String ->
            val next = resealed(sealed, vault, legacy)
            if (next == null) left += 1 else moved += 1
            next
        }
        val firstForm = { sealed: String -> if (sealed.startsWith(SealedText.PREFIX)) again(sealed) else null }
        step.all(Tables.assets).forEach { asset -> moving(asset, firstForm)?.let { step.update(it) } }
        Moved(moved, left)
    }

    /** [asset] with its codes sealed again where [again] gives a new form; none when nothing changed. */
    private fun moving(asset: Asset, again: (String) -> String?): Asset? {
        val values = asset.keptValues
        // Each worked out once: the walk answers with the same instance where nothing changed.
        val valuesJson: JsonElement = values.json
        val factsJson: JsonElement = asset.keptFacts.toJson()
        val valuesMoved = BinderCodes.resealing(valuesJson, again)
        val factsMoved = BinderCodes.resealing(factsJson, again)
        if (valuesMoved === valuesJson && factsMoved === factsJson) return null
        var next = asset
        if (valuesMoved !== valuesJson) {
            next = next.withKeptValues(KeptObject.read(valuesMoved, FieldValues.codec, values.value))
        }
        if (factsMoved !== factsJson) {
            next = next.withKeptFacts(KeptList.read(factsMoved, CustomFact.codec, CustomFact::id))
        }
        return next
    }

    /** [sealed] opened with the key of before and sealed to the current pair; none when either can't be done. */
    private fun resealed(sealed: String, vault: CodeVault, legacy: SecretSealer): String? = try {
        vault.seal(legacy.open(sealed)).takeIf { it.startsWith(SealedText.V2_PREFIX) }
    } catch (_: SecretFieldError) {
        null
    }

    private const val MOVING = "codes.moveFirstForm"
    private const val LEFT = "codesLeftInTheFirstForm"
}
