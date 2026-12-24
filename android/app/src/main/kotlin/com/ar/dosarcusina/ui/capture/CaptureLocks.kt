package com.ar.dosarcusina.ui.capture

import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.locks.BinderLocks
import com.ar.dosarcusina.store.locks.RecordLock
import com.ar.dosarcusina.store.schema.Asset
import java.util.UUID

/**
 * The locked sections a review's place is behind: the section it files into and every section that
 * one is filed under, each locked by the one lock rule ([BinderLocks]). None for a new section or none;
 * a section that can't be found is [RecordLock.UnknownSection] (locks fail closed).
 */
internal fun sectionLocks(
    destination: CaptureDestination,
    snap: BinderSnapshot,
    binderLocks: BinderLocks,
): Set<RecordLock> {
    val chosen = destination as? CaptureDestination.ExistingAsset ?: return emptySet()
    if (snap.all(Tables.assets).none { it.id == chosen.assetId }) return setOf(RecordLock.UnknownSection)
    return snap.sectionAndItsParents(chosen.assetId)
        .filter { binderLocks.isLocked(it.templateKey) }
        .map { RecordLock.Section(it.id) }
        .toSet()
}

/** A section and every section it is filed under, up to its top. Empty when there is no such section. */
internal fun BinderSnapshot.sectionAndItsParents(id: UUID): Sequence<Asset> =
    generateSequence(all(Tables.assets).firstOrNull { it.id == id }) { node ->
        node.parent?.let { row(Tables.assets, it) }
    }
