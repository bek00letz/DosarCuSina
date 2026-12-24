package com.ar.dosarcusina.store.capture

import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.core.capture.CaptureSuggestion
import com.ar.dosarcusina.store.BinderView
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.locks.BinderLocks
import com.ar.dosarcusina.store.locks.DocumentSections
import com.ar.dosarcusina.store.locks.isLocked
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.templates.template

/**
 * Whether saving a review puts its paper behind a lock, or takes it from there: what the automatic
 * reading asks about before a page goes to the person's AI provider, as the iOS app's
 * `CaptureReview.headsForProtectedPlace`. Read off the review the person is shown, by the one lock
 * rule ([BinderLocks]):
 * - the section it goes to, and every section that one is filed under;
 * - the category the paper is filed in: a personal document's under a person, a bill's or a
 *   contract's subscription under a home, a new section's category, and a new person's category;
 * - the section that already keeps the same paper (a kept copy), locked if it can't be found;
 * - while no place is chosen, the categories its reading suggests and the kind's own category.
 */
object CapturePlace {
    fun isProtected(review: CaptureReview, view: BinderView, locks: BinderLocks): Boolean =
        keptPaperIsLocked(review, view, locks) || when (val destination = review.destination) {
            CaptureReview.Destination.AttachOnly -> suggestedCategories(review).any { locks.isLocked(it) }
            is CaptureReview.Destination.Section -> isUnderLock(destination.asset, view, locks)
            is CaptureReview.Destination.UnderHome ->
                locks.isLocked(destination.templateKey) || isUnderLock(destination.home, view, locks)
            is CaptureReview.Destination.NewSection ->
                locks.isLocked(destination.templateKey) ||
                    review.selectedHolder?.let { isUnderLock(it, view, locks) } == true ||
                    (review.newHolderName != null && newPersonIsLocked(view, locks))
        }

    /** Where a reading places a paper no one placed yet: the categories it suggests, and the kind's own. */
    private fun suggestedCategories(review: CaptureReview): List<String> =
        CaptureSuggestion.templateKeys(review.result.suggestions) + listOfNotNull(review.kind.profile.templateKey)

    /** [section] or any section it is filed under is locked; one that can't be found counts as locked. */
    private fun isUnderLock(section: Asset, view: BinderView, locks: BinderLocks): Boolean {
        val found = view.row(Tables.assets, section.pk) ?: return true
        val seen = mutableSetOf<Long>()
        return generateSequence(found) { node -> node.parent?.let { view.row(Tables.assets, it) } }
            .takeWhile { seen.add(it.pk) }
            .any { locks.isLocked(it.templateKey) }
    }

    /** The category a new person is made in is locked. */
    private fun newPersonIsLocked(view: BinderView, locks: BinderLocks): Boolean =
        view.all(Tables.templates).template(withRole = Role.HOLDER)?.let { locks.isLocked(it.key) } ?: false

    /** The same paper is already kept, in a locked section, or in one that can't be found. */
    private fun keptPaperIsLocked(review: CaptureReview, view: BinderView, locks: BinderLocks): Boolean {
        val kept = review.result.document?.let(StoreDocumentRef::fromCore) as? StoreDocumentRef.Kept ?: return false
        val document = view.all(Tables.attachments).firstOrNull { it.id == kept.attachmentId } ?: return true
        val sections = DocumentSections(
            view.all(Tables.assets),
            view.all(Tables.obligations),
            view.all(Tables.history),
            view.all(Tables.items),
            view.all(Tables.readings),
        )
        return locks.isLocked(document, sections)
    }
}
