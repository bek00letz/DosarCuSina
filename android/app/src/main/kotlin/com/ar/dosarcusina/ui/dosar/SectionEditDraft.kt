package com.ar.dosarcusina.ui.dosar

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import com.ar.dosarcusina.archive.v3.FieldDefinition
import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.sections.SectionEditStart
import com.ar.dosarcusina.ui.drafts.SectionEditKept

/**
 * A section's „Editează” while the person fills it, as the iOS app's section edit sheet keeps it: the
 * section as the sheet opened ([start], which the save lays the person's changes over), and the name,
 * notes and values typed since. Kept with the sheet through the activity being made again.
 */
class SectionEditDraft(asset: Asset) {
    var start: SectionEditStart by mutableStateOf(SectionEditStart.of(asset))
        private set
    var name by mutableStateOf(asset.name)
    var notes by mutableStateOf(asset.notes.orEmpty())

    /** The values as the person left them, by field. */
    val values: SnapshotStateMap<String, FieldValue> =
        mutableStateMapOf<String, FieldValue>().apply { putAll(asset.keptValues.value.storage) }

    /** The values as they stand now, with those only a newer version of the app reads as they were. */
    val current: FieldValues get() = FieldValues(values.toMap()).addingUnreadable(start.values)

    /** What a draft of it holds. */
    val shown: SectionEditKept get() = SectionEditKept(name, current, notes, start)

    /** Puts [back], a draft, over what the sheet opened with, whose codes stay ([SectionEditKept.puttingBack]). */
    fun putBack(back: SectionEditKept, fields: List<FieldDefinition>) {
        val over = back.puttingBack(start, fields)
        start = over.start
        name = over.name
        notes = over.notes
        values.clear()
        values.putAll(over.values.storage)
    }

    /** Whether the person changed anything since the sheet opened. */
    val hasChanges: Boolean
        get() = name.trim() != start.name || notes.trim() != start.notes.orEmpty() || current != start.values
}
