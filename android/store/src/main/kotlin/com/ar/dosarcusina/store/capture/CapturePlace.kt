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
 * Where saving a review puts its paper, by the locks that will cover it: what the automatic reading
 * asks about before a page goes to the person's AI provider ([isProtected]), and what a paper not saved
 * yet is said to be headed for while it waits in De verificat ([categories]), as the iOS app's
 * `CaptureReview.headsForProtectedPlace` and `placeCategories`. Read off the review the person is shown.
 */
object CapturePlace {
    /**
     * Whether the paper goes behind a lock, or is taken from there, by the one lock rule ([BinderLocks]):
     * any of the [categories] it is headed for is locked, or the section that already keeps the same paper
     * (a kept copy) is. A section that can't be found counts as locked.
     */
    fun isProtected(review: CaptureReview, view: BinderView, locks: BinderLocks): Boolean =
        keptPaperIsLocked(review, view, locks) || categories(review, view)?.any { locks.isLocked(it) } ?: true

    /**
     * The categories whose lock covers the paper once it is saved; none when its section can't be found:
     * - the section it goes to, and every section that one is filed under;
     * - the category the paper is filed in: a personal document's under a person, a bill's or a
     *   contract's subscription under a home, a new section's category, and a new person's category;
     * - while no place is chosen, the categories its reading suggests and the kind's own category.
     */
    fun categories(review: CaptureReview, view: BinderView): Set<String>? =
        when (val destination = review.destination) {
            CaptureReview.Destination.AttachOnly -> suggestedCategories(review).toSet()
            is CaptureReview.Destination.Section -> under(destination.asset, view)
            is CaptureReview.Destination.UnderHome -> under(destination.home, view)?.plus(destination.templateKey)
            is CaptureReview.Destination.NewSection -> {
                val holder = review.selectedHolder
                val above = when {
                    holder != null -> under(holder, view)
                    review.newHolderName != null -> setOfNotNull(newPersonCategory(view))
                    else -> emptySet()
                }
                above?.plus(destination.templateKey)
            }
        }

    /** Where a reading places a paper no one placed yet: the categories it suggests, and the kind's own. */
    private fun suggestedCategories(review: CaptureReview): List<String> =
        CaptureSuggestion.templateKeys(review.result.suggestions) + listOfNotNull(review.kind.profile.templateKey)

    /** The categories of [section] and of every section it is filed under; none when it can't be found. */
    private fun under(section: Asset, view: BinderView): Set<String>? {
        val found = view.row(Tables.assets, section.pk) ?: return null
        val seen = mutableSetOf<Long>()
        return generateSequence(found) { node -> node.parent?.let { view.row(Tables.assets, it) } }
            .takeWhile { seen.add(it.pk) }
            .mapTo(mutableSetOf()) { it.templateKey }
    }

    /** The category a new person is made in. */
    private fun newPersonCategory(view: BinderView): String? =
        view.all(Tables.templates).template(withRole = Role.HOLDER)?.key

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
