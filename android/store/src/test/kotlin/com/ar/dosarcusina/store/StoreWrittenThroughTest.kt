package com.ar.dosarcusina.store

import com.ar.dosarcusina.catalog.Catalog
import com.ar.dosarcusina.store.locks.CategoryLocks
import com.ar.dosarcusina.store.schema.Asset
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.time.Instant

/** What the store has kept is in its file once written through, without its write-ahead log beside it. */
class StoreWrittenThroughTest {
    @Test
    fun `what was saved is in the database's own file once written through`() {
        val folder = scratchFolder("written-")
        val store = BinderStore.open(folder, DatabaseBuilders.JVM)
        val copy = scratchFolder("written-copy-")
        try {
            val unit = UnitOfWork(store, CategoryLocks(store.locks, Catalog.builtIn), PersistenceLog {}, { NOW })
            unit.perform { step -> step.insert(Asset(name = "VW Golf 2018", templateKey = "vehicle")) }
            assertTrue(store.writtenThrough())
            // The file alone, as it would be after the phone lost power: the log left behind.
            File(folder, BinderStore.DATABASE_NAME).copyTo(File(copy, BinderStore.DATABASE_NAME))
        } finally {
            store.close()
        }
        val reopened = BinderStore.open(copy, DatabaseBuilders.JVM)
        try {
            val names = runBlocking { reopened.reading { it.assets().all() } }.map { it.name }
            assertEquals(listOf("VW Golf 2018"), names)
        } finally {
            reopened.close()
        }
    }

    @Test
    fun `a store in memory has nothing to write through`() {
        val store = BinderStore.inMemory(scratchFolder("written-memory-"))
        try {
            assertTrue(store.writtenThrough())
        } finally {
            store.close()
        }
    }

    private companion object {
        val NOW: Instant = Instant.parse("2026-11-10T07:00:00Z")
    }
}
