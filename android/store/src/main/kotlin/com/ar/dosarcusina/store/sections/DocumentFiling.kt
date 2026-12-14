package com.ar.dosarcusina.store.sections

import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.PlannedObligation
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.store.UnitOfWork
import com.ar.dosarcusina.store.documents.KeptPaper
import com.ar.dosarcusina.store.obligations.ObligationActions
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.schema.Obligation

/**
 * A new personal document from its form, in one save: the section ([AssetActions.create]), its picture
 * or PDF ([KeptPaper]) and, when it renews one the holder had, the old one's renewal closed for the cycle
 * the form showed ([ObligationActions.complete]). Everything is saved or nothing is: a renewal closed
 * meanwhile (from a reminder, another device) refuses before anything is written.
 */
class DocumentFiling(
    private val unit: UnitOfWork,
    private val assets: AssetActions,
    private val obligations: ObligationActions,
) {
    /** The renewal of the document this one replaces, and the cycle of it the form showed. */
    data class Closing(val renewal: Obligation, val cycle: CalendarDay)

    /** Files [document] with its [paper], closing [closing] with it; gives the new section. */
    fun file(document: NewDocument, paper: KeptPaper?, closing: Closing?): Asset {
        // Asked first, before anything is written: a cycle closed meanwhile is never closed again.
        closing?.let { obligations.requireOpen(it.renewal, it.cycle) }
        return unit.perform { _ ->
            val made = assets.create(
                name = document.name,
                template = document.template,
                values = document.values,
                notes = document.notes,
                obligations = document.obligations,
                parent = document.parent,
                newParent = document.newParent,
                paper = paper,
            )
            closing?.let { obligations.complete(it.renewal, cycle = it.cycle) }
            made
        }
    }

    /** What [AssetActions.create] is given for the new document. */
    data class NewDocument(
        val name: String,
        val template: CategoryTemplate,
        val values: FieldValues,
        val notes: String?,
        val obligations: List<PlannedObligation>,
        val parent: Asset?,
        val newParent: NewParent?,
    )
}
