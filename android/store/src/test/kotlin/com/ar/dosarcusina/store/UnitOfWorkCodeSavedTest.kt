package com.ar.dosarcusina.store

import com.ar.dosarcusina.core.text.SealedText
import com.ar.dosarcusina.store.schema.Asset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * The unit tells once a step of the person's is kept that wrote a code newly sealed to the binder's
 * pair, and never for the app's own steps, undo or a backup's writer, a failed step, or a save that
 * kept its codes as they were.
 */
class UnitOfWorkCodeSavedTest {
    private class ForcedFailure : Exception("Forced")

    private val binder = TestBinderStore()
    private val unit = binder.unit
    private var told = 0

    init {
        unit.onCodeSaved { told += 1 }
    }

    private fun section(code: String, note: String = "") = Asset(
        name = "Carte de identitate",
        templateKey = "other",
        notes = note,
        valuesData = """{"later":{"type":"fromALaterBuild","code":"$code"}}""",
    )

    @Test
    fun aCodeThePersonSavedIsToldOnceTheStepIsKept() {
        unit.perform { step ->
            step.insert(section(PAIR_CODE))
            unit.afterCommit { assertEquals(0, told, "Told after the save, with the rest") }
        }
        assertEquals(1, told)
    }

    @Test
    fun theAppsOwnStepsUndoAndABackupsWriterAreNeverTold() {
        val card = unit.perform(ChangeOrigin.APP) { step -> step.insert(section(PAIR_CODE)) }
        unit.performPrivate { step -> step.insert(section(OTHER_PAIR_CODE)) }
        assertEquals(0, told)
        val typed = unit.performUndoable { step ->
            val row = checkNotNull(step.row(Tables.assets, card.pk))
            step.update(row.copy(valuesData = section(OTHER_PAIR_CODE).valuesData))
        }
        assertEquals(1, told)
        typed.receipt.undo()
        assertEquals(1, told, "The code put back by undo")
    }

    @Test
    fun aStepThatFailedIsNeverTold() {
        assertThrows<ForcedFailure> {
            unit.perform { step ->
                step.insert(section(PAIR_CODE))
                throw ForcedFailure()
            }
        }
        unit.failNextCommitForTesting(ForcedFailure())
        assertThrows<ForcedFailure> { unit.perform { step -> step.insert(section(PAIR_CODE)) } }
        assertEquals(0, told)
    }

    @Test
    fun aSaveThatKeptItsCodeAsItWasOrOneOfTheFirstFormIsNeverTold() {
        val card = unit.perform(ChangeOrigin.APP) { step -> step.insert(section(PAIR_CODE)) }
        unit.perform { step -> step.update(checkNotNull(step.row(Tables.assets, card.pk)).copy(notes = "Pe raft")) }
        unit.perform { step -> step.insert(section(SealedText.PREFIX + "AAAA")) }
        assertEquals(0, told)
        unit.perform { step ->
            val row = checkNotNull(step.row(Tables.assets, card.pk))
            step.update(row.copy(valuesData = section(OTHER_PAIR_CODE).valuesData))
        }
        assertEquals(1, told, "A code typed again over the one before")
    }

    private companion object {
        const val PAIR_CODE = SealedText.V2_PREFIX + "AAAA"
        const val OTHER_PAIR_CODE = SealedText.V2_PREFIX + "BBBB"
    }
}
