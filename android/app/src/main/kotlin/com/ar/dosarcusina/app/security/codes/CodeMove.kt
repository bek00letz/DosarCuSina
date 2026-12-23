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
import com.ar.dosarcusina.store.security.BinderCodes
import com.ar.dosarcusina.store.security.SecretFieldError
import com.ar.dosarcusina.store.security.SecretSealer
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
    /**
     * How many codes moved, and how many stayed as they were; of those, how many the current pair refused
     * just now ([refused]: the phone didn't let its key be used), which trying again may move.
     */
    data class Moved(val moved: Int, val left: Int, val refused: Int = 0)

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
    fun move(unit: UnitOfWork, vault: CodeVault, legacy: SecretSealer): Moved =
        resealingEvery(unit, vault, mine = { it.startsWith(SealedText.PREFIX) }, open = legacy::open)

    /**
     * The codes sealed to an older pair moved to the current one with that pair's recovery [code]
     * („Introdu codul de recuperare vechi”), in one app-made step, while the current pair opens here; the
     * older pair stays, for the codes a backup still carries sealed to it. [RecoveryOpening.WRONG_CODE]
     * when it opens no older pair, [RecoveryOpening.TRY_AGAIN] when the step failed or the phone refused
     * its key just now (nothing that stayed is lost: it moves the next time), [RecoveryOpening.NOT_NEEDED]
     * while the current pair doesn't open here. A code the pair doesn't open (damaged) stays sealed to it,
     * and its own row says so: the others moved, so it is [RecoveryOpening.OPENED].
     */
    suspend fun fromOlderPair(
        code: RecoveryCode,
        unit: UnitOfWork,
        vault: CodeVault,
        log: PersistenceLog,
        work: CoroutineDispatcher = Dispatchers.IO,
    ): RecoveryOpening {
        val ready = vault.isReady
        val older = if (ready) vault.recovery.olderPair(code) else null
        return when {
            !ready -> RecoveryOpening.NOT_NEEDED
            older == null -> RecoveryOpening.WRONG_CODE
            else -> older.use { pair ->
                var moved: Moved? = null
                withContext(work) {
                    log.attempt(MOVING_OLDER) {
                        moved = resealingEvery(unit, vault, { CodeSealing.pairIdOf(it) == pair.id }) {
                            CodeSealing.open(it, pair)
                        }
                    }
                }
                val done = moved
                if (done == null || done.refused > 0) RecoveryOpening.TRY_AGAIN else RecoveryOpening.OPENED
            }
        }
    }

    /**
     * Every code [mine] names opened with [open] and sealed again to [vault]'s current pair, in one app-made
     * step; how many moved, and how many stayed as they were.
     */
    private fun resealingEvery(
        unit: UnitOfWork,
        vault: CodeVault,
        mine: (String) -> Boolean,
        open: (String) -> String,
    ): Moved = unit.perform(ChangeOrigin.APP) { step ->
        var moved = 0
        var left = 0
        var refused = 0
        val again = { sealed: String ->
            if (!mine(sealed)) {
                null
            } else {
                val next = resealed(sealed, vault, open)
                if (next is Resealed.Done) moved += 1 else left += 1
                if (next == Resealed.Refused) refused += 1
                (next as? Resealed.Done)?.sealed
            }
        }
        step.all(Tables.assets).forEach { asset -> moving(asset, again)?.let { step.update(it) } }
        Moved(moved, left, refused)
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

    /** How sealing one code again ended. */
    private sealed interface Resealed {
        /** Sealed to the current pair. */
        data class Done(val sealed: String) : Resealed

        /** What opened it doesn't: it stays as it is. */
        data object Damaged : Resealed

        /** The current pair refused it just now: it moves the next time. */
        data object Refused : Resealed
    }

    /** [sealed] opened with [open] and sealed to the current pair. */
    private fun resealed(sealed: String, vault: CodeVault, open: (String) -> String): Resealed {
        val plain = try {
            open(sealed)
        } catch (_: SecretFieldError) {
            return Resealed.Damaged
        }
        return try {
            vault.seal(plain).takeIf { it.startsWith(SealedText.V2_PREFIX) }?.let(Resealed::Done) ?: Resealed.Refused
        } catch (_: SecretFieldError) {
            Resealed.Refused
        }
    }

    private const val MOVING = "codes.moveFirstForm"
    private const val MOVING_OLDER = "codes.moveFromOlderPair"
    private const val LEFT = "codesLeftInTheFirstForm"
}
