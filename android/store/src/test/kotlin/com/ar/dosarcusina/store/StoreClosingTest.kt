package com.ar.dosarcusina.store

import com.ar.dosarcusina.catalog.Catalog
import com.ar.dosarcusina.store.locks.CategoryLocks
import com.ar.dosarcusina.store.schema.Asset
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Closing the store while it is read and written: Room closes every connection at once, even one a
 * read is running on, which in the bundled SQLite stops the whole process. The store closes only
 * once what is under way has ended, and refuses, cleanly, whatever comes after.
 */
// A close that waits for itself would hang the run: each test fails after two minutes instead.
@Timeout(value = 120, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class StoreClosingTest {
    @Test
    fun `the store closes under readers and writers without stopping the process`() {
        val pool = Executors.newFixedThreadPool(WORKERS)
        try {
            repeat(CYCLES) { cycle ->
                val store = BinderStore.open(scratchFolder("closing-"), DatabaseBuilders.JVM)
                val unit = UnitOfWork(store, CategoryLocks(store.locks, Catalog.builtIn), PersistenceLog {}, { NOW })
                unit.perform { step -> step.insert(asset("VW Golf 2018")) }
                val started = CountDownLatch(WORKERS)
                val ended = CountDownLatch(WORKERS)
                val refused = AtomicInteger()
                repeat(WORKERS) { worker ->
                    pool.execute {
                        started.countDown()
                        try {
                            while (true) {
                                if (worker % 2 == 0) {
                                    runBlocking { store.reading(BinderSnapshot::read) }
                                } else {
                                    unit.perform { step -> step.insert(asset("Dacia Logan $cycle")) }
                                }
                            }
                        } catch (_: BinderClosed) {
                            refused.incrementAndGet()
                        } finally {
                            ended.countDown()
                        }
                    }
                }
                started.await()
                store.close()
                assertTrue(ended.await(WAIT_SECONDS, TimeUnit.SECONDS), "Every reader and writer stopped")
                // Each was refused as the store closed, none met a closed database.
                assertEquals(WORKERS, refused.get())
            }
        } finally {
            pool.shutdownNow()
        }
    }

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
        const val WORKERS = 6
        const val CYCLES = 40
        const val WAIT_SECONDS = 30L
        const val SHORT_MILLIS = 200L
    }
}
