package com.ar.dosarcusina.store.learning

import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureLesson
import com.ar.dosarcusina.core.capture.CaptureLessonLearner
import com.ar.dosarcusina.core.capture.IssuerKey
import com.ar.dosarcusina.core.capture.LessonBook
import com.ar.dosarcusina.store.BinderView
import com.ar.dosarcusina.store.Step
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.UndoReceipt
import com.ar.dosarcusina.store.UnitOfWork
import com.ar.dosarcusina.store.locks.BinderLocks
import com.ar.dosarcusina.store.schema.IssuerLesson
import com.ar.dosarcusina.store.view
import java.time.Instant
import java.util.UUID

/** A summary of one issuer's standing learned labels, for Settings / Privacy. */
data class LearnedIssuerSummary(
    val issuerKey: String,
    val issuerName: String,
    val lessonCount: Int,
)

/**
 * Persists, queries and forgets what capture learned about an issuer's printed labels
 * (`IssuerLesson`), matching iOS `IssuerLessons`.
 */
class IssuerLessons(
    private val unit: UnitOfWork,
    private val now: () -> Instant = unit.clock,
) {
    /** Every standing lesson visible under the current locks as a [LessonBook] for capture reading. */
    fun book(locks: BinderLocks? = null): LessonBook = book(unit.view(), locks)

    fun book(view: BinderView, locks: BinderLocks? = null): LessonBook {
        val activeLocks = locks ?: LessonLocks.of(view, unit.locks::binder)
        val items = view.all(Tables.lessons).mapNotNull { row ->
            if (LessonLocks.isProtected(row, activeLocks)) return@mapNotNull null
            val kind = CaptureDocumentKind.ofRaw(row.kindRaw) ?: return@mapNotNull null
            CaptureLesson(issuer = IssuerKey(row.issuerKey), kind = kind, field = row.fieldKey, label = row.label)
        }
        return LessonBook(items)
    }

    /** Issuers with standing visible lessons, grouped and sorted by issuer name. */
    fun issuers(locks: BinderLocks? = null): List<LearnedIssuerSummary> {
        val view = unit.view()
        val activeLocks = locks ?: LessonLocks.of(view, unit.locks::binder)
        val visible = view.all(Tables.lessons).filter { !LessonLocks.isProtected(it, activeLocks) }
        return visible.groupBy { it.issuerKey }
            .map { (key, rows) ->
                val name = rows.maxByOrNull { it.updatedAt }?.issuerName?.takeIf { it.isNotBlank() } ?: key
                LearnedIssuerSummary(issuerKey = key, issuerName = name, lessonCount = rows.size)
            }
            .sortedBy { it.issuerName.lowercase() }
    }

    /**
     * Records the lessons learned from one capture filing (new labels added, contradicted ones
     * forgotten), skipping if the paper belongs to a locked category. In a unit of its own; a filing
     * keeps them in its own unit with [record] on its step.
     */
    fun record(
        outcome: CaptureLessonLearner.Outcome,
        learnedInCategoryKey: String? = null,
        locks: BinderLocks? = null,
    ) {
        if (outcome.learned.isEmpty() && outcome.forgotten.isEmpty()) return
        val activeLocks = locks ?: LessonLocks.of(unit.view(), unit.locks::binder)
        unit.perform(now = now()) { step -> record(step, outcome, learnedInCategoryKey, activeLocks) }
    }

    /**
     * Records [outcome] in [step], the filing's own (iOS `IssuerLessons.record` inside the filing's
     * unit): the paper and its lessons are kept together, and "Anulează" takes both back.
     */
    fun record(
        step: Step,
        outcome: CaptureLessonLearner.Outcome,
        learnedInCategoryKey: String?,
        locks: BinderLocks,
    ) {
        if (outcome.learned.isEmpty() && outcome.forgotten.isEmpty()) return
        val blocked = if (learnedInCategoryKey != null) {
            learnedInCategoryKey in locks.lockedKeys
        } else {
            locks.anySectionLocked
        }
        if (blocked) return
        val forgottenIds = outcome.forgotten.map { it.id }.toSet()
        step.all(Tables.lessons).filter { it.id in forgottenIds }.forEach(step::delete)

        val currentById = step.all(Tables.lessons).associateBy { it.id }
        val stamp = now()
        for (lesson in outcome.learned) {
            upsertLesson(step, lesson, currentById[lesson.id], outcome.issuerName, learnedInCategoryKey, stamp)
        }
    }

    private fun upsertLesson(
        step: Step,
        lesson: CaptureLesson,
        existingRow: IssuerLesson?,
        issuerName: String,
        categoryKey: String?,
        stamp: Instant,
    ) {
        if (existingRow != null) {
            val refreshed = existingRow.copy(
                issuerName = issuerName.ifBlank { existingRow.issuerName },
                label = lesson.label,
                categoryKey = categoryKey ?: existingRow.categoryKey,
                updatedAt = stamp,
            )
            if (refreshed != existingRow) step.update(refreshed)
        } else {
            step.insert(
                IssuerLesson(
                    id = lesson.id,
                    issuerKey = lesson.issuer.rawValue,
                    issuerName = issuerName,
                    kindRaw = lesson.kind.raw,
                    fieldKey = lesson.field,
                    label = lesson.label,
                    categoryKey = categoryKey,
                    createdAt = stamp,
                    updatedAt = stamp,
                ),
            )
        }
    }

    /** Deletes every lesson kept for [issuerKey] (Setări › *Ce am învățat*), undoable from its toast. */
    fun forget(issuerKey: String): UndoReceipt =
        unit.performUndoable(now()) { step ->
            step.all(Tables.lessons).filter { it.issuerKey == issuerKey }.forEach(step::delete)
        }.receipt

    /** Deletes every lesson in the binder (for example when resetting learned issuer labels). */
    fun forgetAll() {
        unit.perform(now = now()) { step ->
            step.all(Tables.lessons).toList().forEach(step::delete)
        }
    }

    /** Removes any duplicate or contradicted lessons across the store. */
    fun settle() {
        unit.perform(now = now()) { step ->
            dropContradicted(step)
        }
    }

    companion object {
        /** Removes any older contradicted lessons within [step]. */
        fun dropContradicted(step: Step) {
            val parsed = step.all(Tables.lessons).mapNotNull { row ->
                val kind = CaptureDocumentKind.ofRaw(row.kindRaw) ?: return@mapNotNull null
                row to CaptureLesson(IssuerKey(row.issuerKey), kind, row.fieldKey, row.label)
            }
            val byId = LinkedHashMap<UUID, Pair<IssuerLesson, CaptureLesson>>()
            for ((row, lesson) in parsed) {
                val existing = byId[lesson.id]
                if (existing != null) {
                    val drop = if (row.updatedAt >= existing.first.updatedAt) existing.first else row
                    val keep = if (drop === row) existing else (row to lesson)
                    step.delete(drop)
                    byId[lesson.id] = keep
                } else {
                    byId[lesson.id] = row to lesson
                }
            }
            val survivors = byId.values.toList()
            for ((row, lesson) in survivors) {
                val hasNewerContradiction = survivors.any { (otherRow, otherLesson) ->
                    otherRow.pk != row.pk &&
                        lesson.contradicts(otherLesson) &&
                        otherRow.updatedAt > row.updatedAt
                }
                if (hasNewerContradiction) step.delete(row)
            }
        }
    }
}
