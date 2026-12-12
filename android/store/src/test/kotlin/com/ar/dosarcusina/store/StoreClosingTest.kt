package com.ar.dosarcusina.store

import com.ar.dosarcusina.catalog.Catalog
import com.ar.dosarcusina.store.locks.CategoryLocks
import com.ar.dosarcusina.store.schema.Asset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Closing the store: a unit under way saves first, and a unit after it is refused, cleanly. */
class StoreClosingTest {
    @Test
    fun `a unit that starts after the store closed is refused before it reads or writes`() {
        val store = BinderStore.open(scratchFolder("closed-"), DatabaseBuilders.JVM)
        val unit = UnitOfWork(store, CategoryLocks(store.locks, Catalog.builtIn), PersistenceLog {}, { NOW })
        unit.perform { step -> step.insert(asset("VW Golf 2018")) }
        store.close()
        assertTrue(store.isClosed)
        assertThrows(BinderClosed::class.java) { unit.perform { step -> step.insert(asset("Dacia Logan")) } }
        // Closing again changes nothing.
        store.close()
    }

    @Test
    fun `the store waits for a unit under way before it closes`() {
        val store = BinderStore.open(scratchFolder("waiting-"), DatabaseBuilders.JVM)
        val unit = UnitOfWork(store, CategoryLocks(store.locks, Catalog.builtIn), PersistenceLog {}, { NOW })
        val inside = CountDownLatch(1)
        val release = CountDownLatch(1)
        val pool = Executors.newSingleThreadExecutor()
        try {
            val saved = pool.submit<Long> {
                unit.perform { step ->
                    inside.countDown()
                    release.await()
                    step.insert(asset("VW Golf 2018"))
                }
                unit.generation.value
            }
            inside.await()
            val closing = Executors.newSingleThreadExecutor()
            val closed = closing.submit { store.close() }
            // The unit holds the store: closing waits until it has saved.
            assertThrows(java.util.concurrent.TimeoutException::class.java) {
                closed.get(SHORT_MILLIS, TimeUnit.MILLISECONDS)
            }
            release.countDown()
            assertEquals(1L, saved.get(WAIT_SECONDS, TimeUnit.SECONDS))
            closed.get(WAIT_SECONDS, TimeUnit.SECONDS)
            closing.shutdown()
            assertTrue(store.isClosed)
        } finally {
            pool.shutdownNow()
        }
    }

    private fun asset(name: String) = Asset(templateKey = "vehicle", name = name, createdAt = NOW, updatedAt = NOW)

    private companion object {
        val NOW: Instant = Instant.parse("2026-11-26T10:00:00Z")
        const val WAIT_SECONDS = 30L
        const val SHORT_MILLIS = 200L
    }
}
