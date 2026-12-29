package com.ar.dosarcusina.store.repairs

import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.catalog.SubscriptionFields
import com.ar.dosarcusina.core.capture.CaptureLesson
import com.ar.dosarcusina.core.capture.IssuerKey
import com.ar.dosarcusina.store.BinderView
import com.ar.dosarcusina.store.Step
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.learning.IssuerLessons
import com.ar.dosarcusina.store.locks.DocumentSections
import com.ar.dosarcusina.store.locks.RecordLock
import com.ar.dosarcusina.store.locks.lock
import com.ar.dosarcusina.store.schema.HistoryEntry
import com.ar.dosarcusina.store.schema.Provider
import com.ar.dosarcusina.store.schema.keptValues

/**
 * A lesson keeps the category its paper was filed in ([com.ar.dosarcusina.store.schema.IssuerLesson.categoryKey]).
 * One learned before lessons kept it (a backup brings it) has none, so Setări › Ce am învățat keeps its
 * issuer without a name while any lock is on. This gives it the category wherever the binder leaves only one
 * answer, as the iOS app's `LessonCategoriesStep`: every section the issuer's firm is linked to, did work in or
 * has papers in, and every subscription with that provider, is of one category, and the kind of paper it was
 * learned from isn't filed in another.
 *
 * Anything less certain stays as it is, behind the locks: no such section, sections of two categories, or a paper
 * or a record of the firm's whose own section can't be found. Only what the app keeps for itself changes, so it
 * runs without asking, as the app's own step: no change time. There is no sync here, so the binder is always
 * whole and there is no arrival to wait for.
 */
object LessonCategoriesStep : DataRepairStep {
    override val id = DataRepairStepId.LESSON_CATEGORIES

    /** Never shown, since the step has no findings: the group of the other step for lessons. */
    override val group = PersonalLessonLabelsStep.group
    override val runsByItself = true

    override fun runByItself(step: Step, context: DataRepairContext): Int {
        val rows = step.all(Tables.lessons).filter { it.categoryKey == null }
        if (rows.isEmpty()) return 0
        val filed = FiledPapers(step)
        val changed = rows.mapNotNull { row ->
            IssuerLessons.lesson(row)
                ?.let { category(it, row.issuerName, filed) }
                ?.let { row.copy(categoryKey = it) }
        }
        changed.forEach(step::update)
        return changed.size
    }

    /** The one category the issuer's papers can have been filed in, or null when that isn't certain. */
    private fun category(lesson: CaptureLesson, issuerName: String, filed: FiledPapers): String? {
        val issuer = Issuer(lesson.issuer, issuerName)
        val byFirm = filed.firms.filter(issuer::isFirm).map(filed::categories)
        val subscriptions = filed.providers.filter { (_, provider) -> issuer.isNamed(provider) }.map { it.first }
        val found = byFirm.flatMapTo(subscriptions.toMutableSet()) { it.orEmpty() }
        val own = lesson.kind.profile.templateKey
        return found.singleOrNull()?.takeIf { only -> byFirm.none { it == null } && (own == null || own == only) }
    }

    /** Who issued the papers a lesson was learned from, as the binder's firms and subscriptions name them. */
    private class Issuer(private val key: IssuerKey, name: String) {
        private val names = setOfNotNull(IssuerKey.byName(name), key.takeIf { it.taxID == null })

        fun isNamed(name: String): Boolean = IssuerKey.byName(name)?.let { it in names } ?: false

        /** The same firm by its CUI, else by its name when no CUI says otherwise. */
        fun isFirm(firm: Provider): Boolean {
            val sameTaxID = firm.taxID != null && firm.taxID == key.taxID
            val mayBeByName = firm.taxID == null || key.taxID == null
            return sameTaxID || (mayBeByName && isNamed(firm.name))
        }
    }

    /** Where the binder files what its firms do and send. */
    private class FiledPapers(private val view: BinderView) {
        private val sections = view.all(Tables.assets)
        private val papersOfFirm = view.all(Tables.attachments).filter { it.provider != null }.groupBy { it.provider }
        private val sectionsOfPapers = DocumentSections(
            sections,
            view.all(Tables.obligations),
            view.all(Tables.history),
            view.all(Tables.items),
            view.all(Tables.readings),
        )
        val firms: List<Provider> = view.all(Tables.providers)

        /** Each subscription's category with the provider it names. */
        val providers: List<Pair<String, String>> = sections.mapNotNull { section ->
            (section.keptValues.value[SubscriptionFields.PROVIDER] as? FieldValue.Text)
                ?.let { section.templateKey to it.value }
        }

        /**
         * The categories of every section [firm] is linked to, did work in or has papers in; null when one of
         * its records or papers belongs to a section that can't be found.
         */
        fun categories(firm: Provider): Set<String>? {
            val records = view.linkedTo(Tables.entryProviders, firm.pk)
                .mapNotNull { view.row(Tables.history, it) }.map { Record(it) }
            val papers = papersOfFirm[firm.pk].orEmpty()
            if (records.any { it.hasUnknownSection } || papers.any(sectionsOfPapers::hasUnknownSection)) return null
            val linked = view.linked(Tables.providerAssets, firm.pk).mapNotNull { view.row(Tables.assets, it) }
            val found = linked + records.mapNotNull { it.section } + papers.flatMap(sectionsOfPapers::of)
            return found.mapTo(mutableSetOf()) { it.templateKey }
        }

        /** A record in Istoric with its section, its own or its deadline's. */
        private inner class Record(entry: HistoryEntry) {
            private val own = entry.asset?.let { view.row(Tables.assets, it) }
            private val deadline = entry.obligation?.let { view.row(Tables.obligations, it) }
            private val ofDeadline = deadline?.asset?.let { view.row(Tables.assets, it) }
            val section = own ?: ofDeadline
            val hasUnknownSection = entry.lock(own, deadline, ofDeadline) == RecordLock.UnknownSection
        }
    }
}
