package com.ar.dosarcusina.store

import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.ar.dosarcusina.store.locks.SectionLocks
import com.ar.dosarcusina.store.schema.BinderDatabase
import com.ar.dosarcusina.store.schema.BinderDatabase_Impl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * The binder's store on this phone: the database ([database]), the files it names beside it
 * ([files]) and this phone's lock choices beside it ([locks]), the one place any of them is opened
 * (the iOS app's `PersistenceController.makeContainer` and `SectionLocks.of`).
 *
 * One step writes at a time ([writing]): what it writes to the files and the database, and what
 * it removes from the files once its transaction is kept, so a file one step copies in is never
 * removed by another. The unit of work ([UnitOfWork]) takes it for every save, an import's
 * included, and is the only code that writes the database.
 *
 * It closes once ([close]): a unit under way saves first, and a unit after it is refused
 * ([BinderClosed]). Reads are ended before it closes by whoever holds it: the app closes a binder
 * only through its one close, which stops and waits for what reads it first.
 */
class BinderStore private constructor(
    val database: BinderDatabase,
    val files: StoreFiles,
    /**
     * Which categories this phone keeps locked: beside the database, never in it, one for each store
     * ([SectionLocks.of]); a store in memory has its own.
     */
    val locks: SectionLocks,
) : AutoCloseable {
    /** Held by whatever writes, for the whole of its step. */
    val writing: Mutex = Mutex()

    /** The unit of work open on each thread, which a unit opened inside it joins. */
    internal val openScope: ThreadLocal<UnitOfWork.Scope?> = ThreadLocal()

    @Volatile
    private var closed = false

    /** Whether the store has closed: nothing reads or writes it any more. */
    val isClosed: Boolean get() = closed

    /**
     * Closes the store once nothing uses it: the unit under way, if one is, saves first and none
     * starts after ([BinderClosed]); then Room closes the database. Closing it again does nothing. Never from
     * inside a unit, which would wait for itself.
     */
    override fun close() {
        check(openScope.get() == null) { "A store is closed outside its units" }
        val closing = runBlocking {
            writing.withLock { (!closed).also { closed = true } }
        }
        if (closing) database.close()
    }

    companion object {
        /** The database's file in a store's folder. */
        const val DATABASE_NAME = "binder.sqlite"

        /** The folder of the files it names, in a store's folder. */
        const val FILES_FOLDER = "files"

        /**
         * The store kept in [folder]: made there the first time, brought to the current version after.
         * [builders] gives Room's builder for its database file: the phone's (with the app's context)
         * in the app, the JVM's ([DatabaseBuilders.JVM]) in the tests. Every caller says which, since
         * the JVM's doesn't exist on the phone.
         */
        fun open(folder: File, builders: DatabaseBuilders): BinderStore {
            folder.mkdirs()
            val database = File(folder, DATABASE_NAME)
            val files = StoreFiles(File(folder, FILES_FOLDER))
            return BinderStore(database(database.path, builders), files, SectionLocks.of(database))
        }

        /**
         * A store whose database lives only in memory, its files in [filesFolder] and its locks in
         * [locks] (their own, gone with it, unless a test hands it some): for the tests, on the JVM
         * (Room's in-memory builder there is the JVM's).
         */
        fun inMemory(filesFolder: File, locks: SectionLocks = SectionLocks(file = null)): BinderStore = BinderStore(
            Room.inMemoryDatabaseBuilder<BinderDatabase> { BinderDatabase_Impl() }.configured().build(),
            StoreFiles(filesFolder),
            locks,
        )

        /** The database in the file at [path], as every open makes it. */
        internal fun database(path: String, builders: DatabaseBuilders): BinderDatabase =
            builders.builder(path) { BinderDatabase_Impl() }.configured().build()

        private fun RoomDatabase.Builder<BinderDatabase>.configured() =
            setDriver(BundledSQLiteDriver())
                .setQueryCoroutineContext(Dispatchers.IO)
                .addMigrations(*BinderMigrations.all)
    }
}

/**
 * A unit opened on a store that has closed ([BinderStore.close]): the binder it was meant for is
 * gone (set aside for an empty one), so nothing of it is read or written. The iOS app's
 * `BinderReopened`.
 */
class BinderClosed : IllegalStateException("The binder was closed before this step")

/**
 * Room's builder for the database in a file: where the JVM and the phone differ. Room's JVM builder
 * takes the file alone and the phone's takes the app's context too, so the store asks for one here
 * and configures it the same way for both (the bundled SQLite, the migrations): one database, opened
 * one way. [factory] makes the database Room generated for the store.
 */
fun interface DatabaseBuilders {
    fun builder(path: String, factory: () -> BinderDatabase): RoomDatabase.Builder<BinderDatabase>

    companion object {
        /** The JVM's: the store's tests and anything off the phone. */
        val JVM = DatabaseBuilders { path, factory -> Room.databaseBuilder(path, factory) }
    }
}

/**
 * Every migration of the database, oldest first: one for each version after the first, from the
 * version before. Each is pinned by `StoreVersionsTest`, which opens a database of every committed
 * version.
 */
object BinderMigrations {
    val all: Array<androidx.room3.migration.Migration> = emptyArray()
}
