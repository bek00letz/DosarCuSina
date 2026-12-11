package com.ar.dosarcusina.app.graph

import com.ar.dosarcusina.store.BinderStore
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * „Pornește cu un dosar gol” and the recovery screen start a new binder without deleting the old
 * one: its database and its documents move, as they are, into a folder of their own beside the
 * binder (iOS `PersistenceController.moveStoreAside`). The lock files and the repair ledger stay
 * where they are, so the new binder starts with this phone's locks.
 */
object BinderAside {
    /** The folder every set-aside binder goes into, one subfolder each. */
    const val FOLDER: String = "binder-aside"

    private val stamp: DateTimeFormatter =
        DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)

    /** What makes up the binder itself in [binder]: the database with its journal, and the documents. */
    fun isBinderItself(name: String): Boolean =
        name.startsWith(BinderStore.DATABASE_NAME) || name == BinderStore.FILES_FOLDER

    /**
     * Moves the binder in [binder] aside and returns where it went; none when there was nothing to
     * move. Throws when a part can't be moved, having moved nothing it could not move whole: the
     * binder is never deleted.
     */
    fun move(binder: File, now: Instant): File? {
        val parts = binder.listFiles { file -> isBinderItself(file.name) }.orEmpty().sortedBy { it.name }
        if (parts.isEmpty()) return null
        val root = File(binder.parentFile ?: binder, FOLDER)
        var target = File(root, stamp.format(now))
        var n = 1
        while (target.exists()) target = File(root, "${stamp.format(now)}-${n++}")
        if (!target.mkdirs()) throw IOException("The set-aside folder could not be made.")
        for (part in parts) {
            Files.move(part.toPath(), File(target, part.name).toPath())
        }
        return target
    }
}
