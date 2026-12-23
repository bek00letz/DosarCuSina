package com.ar.dosarcusina.app.graph

import com.ar.dosarcusina.app.saving.BinderSaves
import com.ar.dosarcusina.app.security.KeystoreSecretSealer
import com.ar.dosarcusina.app.sideeffects.WidgetUpdater
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.ObligationKind
import com.ar.dosarcusina.store.BinderClosed
import com.ar.dosarcusina.store.DatabaseBuilders
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.templates.byKey
import com.ar.dosarcusina.ui.shell.SaveKind
import com.ar.dosarcusina.ui.shell.ScreenSaves
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A binder closes one way ([OpenBinder.close]): what follows it stops, what is under way on it ends,
 * and only then does its store close. Before, „Pornește cu un dosar gol” closed the store under the
 * coordinator's pass and the search index, and the bundled SQLite stopped the whole process.
 */
// A close that waits for itself would hang the run: each test fails after two minutes instead.
@Timeout(value = 120, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class BinderClosingTest {
    @TempDir
    lateinit var root: File

    private val lines = ArrayList<String>()
    private val places by lazy { AppPlaces.under(files = File(root, "files"), cache = File(root, "cache")) }

    private fun graph(widgetUpdater: WidgetUpdater = WidgetUpdater.NO_OP): AppGraph = AppGraph(
        places = places,
        databases = DatabaseBuilders.JVM,
        log = PhoneLog { synchronized(lines) { lines += it } },
        preferencesWriter = { it.run() },
        sealer = KeystoreSecretSealer.ephemeral(),
        widgetUpdater = widgetUpdater,
        clock = { NOW },
    )

    @Test
    fun `starting with an empty binder waits for a pass under way, and a pass after it does nothing`() = runBlocking {
        val holding = AtomicBoolean(false)
        val inPass = CountDownLatch(1)
        val release = CountDownLatch(1)
        // The widget is told at the end of every pass: here, the pass waits there until released.
        val graph = graph(
            WidgetUpdater {
                if (holding.compareAndSet(true, false)) {
                    inPass.countDown()
                    release.await()
                }
            },
        )
        val appScope = CoroutineScope(SupervisorJob())
        graph.start(appScope).join()
        val old = checkNotNull(graph.ready())

        holding.set(true)
        val pass = async(Dispatchers.IO) { graph.sideEffects.reconcileNow(old) }
        assertTrue(inPass.await(WAIT_SECONDS, TimeUnit.SECONDS), "A pass is under way")
        val reset = async(Dispatchers.IO) { graph.resetBinder() }

        // The pass holds the binder: it stays open.
        assertNull(withTimeoutOrNull(SHORT_MILLIS) { reset.await() })
        assertFalse(old.store.isClosed)

        release.countDown()
        pass.await()
        val fresh = assertInstanceOf(BinderState.Ready::class.java, reset.await()).binder
        assertTrue(old.store.isClosed)
        // A pass over the old binder now stops before it reads anything.
        assertNull(graph.sideEffects.reconcileNow(old))

        fresh.close()
        appScope.cancel()
        assertTrue(lines.isEmpty(), "Nothing failed: $lines")
    }

    @Test
    fun `binders written and closed again and again, with the coordinator following, never reach a closed store`() =
        runBlocking {
            val graph = graph()
            val appScope = CoroutineScope(SupervisorJob())
            graph.start(appScope).join()
            val today = CalendarDay.of(NOW, DosarCalendar.zone())
            repeat(CYCLES) {
                val binder = checkNotNull(graph.ready())
                // Each save starts the search index and the coordinator's pass on other threads.
                val vehicle = binder.snapshot.value.all(Tables.templates).byKey().getValue(BuiltInTemplates.Key.VEHICLE)
                val car = binder.assets.create("VW Golf 2018", vehicle, FieldValues())
                binder.obligations.create("RCA", ObligationKind.LEGAL, today.addingDays(20), car)
                // And a pass from outside, as a reminder's receiver runs one.
                val outside = launch(Dispatchers.IO) { graph.sideEffects.reconcileNow(binder) }

                assertInstanceOf(BinderState.Ready::class.java, graph.resetBinder())
                outside.join()
                assertTrue(binder.store.isClosed)
            }
            graph.ready()?.close()
            appScope.cancel()
            assertTrue(lines.isEmpty(), "Nothing failed: $lines")
        }

    @Test
    fun `a screen's save on a binder that was set aside stops quietly, its screen going on`() = runBlocking {
        val graph = graph()
        val appScope = CoroutineScope(SupervisorJob())
        graph.start(appScope).join()
        val old = checkNotNull(graph.ready())
        val vehicle = old.snapshot.value.all(Tables.templates).byKey().getValue(BuiltInTemplates.Key.VEHICLE)
        assertInstanceOf(BinderState.Ready::class.java, graph.resetBinder())

        // A screen's scope, as Compose's: a plain job whose failures would reach the app's handler.
        val failures = ArrayList<Throwable>()
        val screen = CoroutineScope(Job() + CoroutineExceptionHandler { _, error -> failures += error })
        val save = screen.launch(Dispatchers.IO) { old.assets.create("VW Golf 2018", vehicle, FieldValues()) }
        save.join()

        assertTrue(save.isCancelled, "The save on the old binder ended as cancelled")
        assertTrue(failures.isEmpty(), "Nothing reached the app's handler: $failures")
        assertTrue(screen.isActive, "The screen's scope goes on")
        screen.cancel()
        graph.ready()?.close()
        appScope.cancel()
    }

    @Test
    fun `a save tapped as the binder is replaced ends first, and one after it is told the binder has gone`() =
        runBlocking {
            val graph = graph()
            val appScope = CoroutineScope(SupervisorJob())
            graph.start(appScope).join()
            val old = checkNotNull(graph.ready())
            val vehicle = old.snapshot.value.all(Tables.templates).byKey().getValue(BuiltInTemplates.Key.VEHICLE)
            val main = Executors.newSingleThreadExecutor()
            val saves = BinderSaves(appScope, main.asCoroutineDispatcher())
            val screen = ScreenSaves(saves, router = null)
            val inSave = CountDownLatch(1)
            val release = CountDownLatch(1)
            val first = CompletableDeferred<Result<Asset>>()
            main.submit {
                screen.run(SaveKind.ONCE, old, save = {
                    inSave.countDown()
                    release.await()
                    old.assets.create("VW Golf 2018", vehicle, FieldValues())
                }) { first.complete(it) }
            }.get()
            assertTrue(inSave.await(WAIT_SECONDS, TimeUnit.SECONDS), "The save is under way")
            val reset = async(Dispatchers.IO) { graph.resetBinder() }

            // The save holds the binder: it stays open until the save ends, and the save is kept.
            assertNull(withTimeoutOrNull(SHORT_MILLIS) { reset.await() })
            release.countDown()
            assertTrue(first.await().isSuccess)
            assertInstanceOf(BinderState.Ready::class.java, reset.await())
            assertTrue(old.store.isClosed)

            val second = CompletableDeferred<Result<Asset>>()
            main.submit {
                val save = { old.assets.create("Dacia Logan 2020", vehicle, FieldValues()) }
                screen.run(SaveKind.ONCE, old, save) { second.complete(it) }
            }.get()
            assertInstanceOf(BinderClosed::class.java, second.await().exceptionOrNull())

            main.shutdownNow()
            graph.ready()?.close()
            appScope.cancel()
            assertTrue(lines.isEmpty(), "Nothing failed: $lines")
        }

    private companion object {
        val NOW: Instant = Instant.parse("2026-11-26T09:00:00Z")
        const val CYCLES = 25
        const val WAIT_SECONDS = 30L
        const val SHORT_MILLIS = 300L
    }
}
