package com.ar.dosarcusina.app.phone

import com.ar.dosarcusina.store.sections.CodePlace
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.util.Locale

/**
 * The notices about a code in a note that the person put away („Nu e un cod”), as the iOS app's
 * `CodeNoticeDismissals`, under its key: on this phone only, never in the binder or a backup, each as the
 * record's id with its change time (a row's by its section's and its own id), never anything of the text. A
 * change to the record brings the notice back while the text still holds a code; the notice and the
 * suggestion of notes saved before ([com.ar.dosarcusina.store.repairs.CodesInNotesStep]) both leave one put
 * away out.
 */
class PhoneCodeNotices(private val preferences: PhonePreferences) {
    /** The marks of the notices put away, oldest first. */
    val putAway: List<String> get() = PhoneJson.strings(preferences[KEY])

    /** The marks as they change: what a page that shows a notice observes. */
    val changes: Flow<List<String>>
        get() = preferences.values.map { PhoneJson.strings(it[KEY]) }.distinctUntilChanged()

    /** Whether the notice about [place], as its record is now, was put away. */
    fun isPutAway(place: CodePlace): Boolean = mark(place) in putAway

    /** Puts the notice about [place] away until its record changes; the newest [MOST_KEPT] are remembered. */
    fun putAway(place: CodePlace) {
        val mark = mark(place)
        preferences[KEY] = PhoneJson.list((putAway - mark + mark).takeLast(MOST_KEPT))
    }

    /**
     * What a notice would say of [place], none where it says nothing: on an example, or put away. The one
     * answer for the notice and for the Date importante card it keeps on a page.
     */
    fun offer(place: CodePlace): CodePlace.Offer? =
        if (place.isExample || isPutAway(place)) null else place.offer

    /** The record's id, a row's id beside it, and its change time to the second. */
    private fun mark(place: CodePlace): String = listOfNotNull(
        place.recordId.toString().uppercase(Locale.ROOT),
        (place as? CodePlace.Row)?.rowId?.toString()?.uppercase(Locale.ROOT),
        place.changedAt.epochSecond.toString(),
    ).joinToString(":")

    companion object {
        /** The iOS app's key. */
        const val KEY = "codeNotices.dismissed"

        /** How many it remembers: enough for every note a household keeps. */
        const val MOST_KEPT = 500
    }
}
