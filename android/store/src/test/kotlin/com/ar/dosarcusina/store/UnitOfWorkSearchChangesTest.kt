package com.ar.dosarcusina.store

import com.ar.dosarcusina.catalog.Catalog
import com.ar.dosarcusina.store.locks.CategoryLocks
import com.ar.dosarcusina.store.locks.SectionLocks
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.search.SearchChanges
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.Instant

/** Pinned behaviour for [UnitOfWork.generation], [UnitOfWork.onSaved], and [Step.searchChanges]. */
class UnitOfWorkSearchChangesTest {
    @TempDir
    lateinit var temp: File

    @Test
    fun `onSaved and generation fire only when changes commit, with touched RecordRefs`() {
        val store = BinderStore.inMemory(temp, SectionLocks(null))
        try {
            val unit = UnitOfWork(store, CategoryLocks(store.locks, Catalog.builtIn), PersistenceLog {}, { NOW })
            val received = ArrayList<SearchChanges>()
            unit.onSaved { received += it }

            // No changes: no notification, generation stays 0.
            unit.perform { it.all(Tables.assets) }
            assertEquals(0L, unit.generation.value)
            assertTrue(received.isEmpty())

            // Insert an asset: fires with that asset ref.
            val made = unit.perform { step ->
                step.insert(Asset(templateKey = "vehicle", name = "VW Golf 2018", createdAt = NOW, updatedAt = NOW))
            }
            assertEquals(1L, unit.generation.value)
            assertEquals(1, received.size)
            assertTrue(RecordRef.of(Tables.assets, made) in received.last().changed)
            assertFalse(received.last().everything)

            // Delete it: fires with deleted ref.
            unit.perform { step ->
                step.delete(step.row(Tables.assets, made.pk)!!)
            }
            assertEquals(2L, unit.generation.value)
            assertTrue(RecordRef.of(Tables.assets, made) in received.last().deleted)
        } finally {
            store.close()
        }
    }

    private companion object {
        val NOW: Instant = Instant.parse("2026-11-26T10:00:00Z")
    }
}
