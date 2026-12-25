package com.ar.dosarcusina.app.graph

import com.ar.dosarcusina.store.BinderStore
import java.io.File

/**
 * Where the app keeps what it keeps, in its own storage: one place for each, decided here once.
 *
 * - [binder]: the binder's store (its database, the files it names, this phone's lock choices and the
 *   repair list's ledger beside the database), in the app's files, which a move to a new phone brings
 *   along and Android's cloud backup never takes (`res/xml/data_extraction_rules.xml`).
 * - [preferences]: this phone's own small things ([com.ar.dosarcusina.app.phone.PhonePreferences]),
 *   apart from the store, so starting the binder again leaves them.
 * - [undo]: the pictures an undoable step took, kept only while its "Anulează" can bring them back, in
 *   the app's cache, which the phone may empty and a move never brings.
 * - [backups]: kept safety copies and staged imports/exports in cache.
 * - [share]: neutral temporary files prepared for „Trimite”.
 * - [pageCopies]: the cache folder the temporary copies of pages being worked on are written to
 *   ([com.ar.dosarcusina.app.phone.PageCopies]), the phone's own cache folder.
 * - [secrets]: the keys the binder's codes are sealed to (`keys.json`,
 *   [com.ar.dosarcusina.app.security.codes.KeysFileStore]), beside the binder and never in it, so
 *   starting the binder again keeps them for the codes the binder set aside still holds.
 * - [drafts]: what forms keep of what the person typed and hasn't saved
 *   ([com.ar.dosarcusina.app.drafts.FormDrafts]), on this phone only: a move to a new phone leaves it.
 */
data class AppPlaces(
    val binder: File,
    val preferences: File,
    val undo: File,
    val backups: File = File(undo.parentFile ?: undo, "backups"),
    val share: File = File(undo.parentFile ?: undo, "share"),
    val widgets: File = File(binder.parentFile ?: binder, "widgets"),
    val reminders: File = File(binder.parentFile ?: binder, "reminders"),
    val inbox: File = File(binder.parentFile ?: binder, "inbox"),
    val pageCopies: File = undo.parentFile ?: undo,
    val secrets: File = File(binder.parentFile ?: binder, "secrets"),
    val drafts: File = File(binder.parentFile ?: binder, "drafts"),
) {
    /** The binder's database file, which the lock choices and the repair ledger sit beside. */
    val database: File get() = File(binder, BinderStore.DATABASE_NAME)

    /** Safety copies kept before „Înlocuiește tot” (newest three stay). */
    val keptCopies: File get() = File(binder.parentFile ?: binder, "kept-copies")

    companion object {
        /**
         * The places under the app's files folder ([files]) and cache folder ([cache]), with the pages'
         * temporary copies in [pageCopies], the phone's cache folder for the app.
         */
        fun under(files: File, cache: File, pageCopies: File = cache): AppPlaces = AppPlaces(
            binder = File(files, "binder"),
            preferences = File(files, "preferences.json"),
            undo = File(cache, "Anulare"),
            backups = File(cache, "backups"),
            share = File(cache, "share"),
            widgets = File(files, "widgets"),
            reminders = File(files, "reminders"),
            secrets = File(files, "secrets"),
            inbox = File(files, "inbox"),
            pageCopies = pageCopies,
            drafts = File(files, "drafts"),
        )
    }
}
