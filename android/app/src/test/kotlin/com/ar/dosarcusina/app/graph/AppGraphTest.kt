package com.ar.dosarcusina.app.graph

import com.ar.dosarcusina.app.security.KeystoreSecretSealer
import com.ar.dosarcusina.store.BinderStore
import com.ar.dosarcusina.store.ChangeOrigin
import com.ar.dosarcusina.store.DatabaseBuilders
import com.ar.dosarcusina.store.PersistenceLog
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.UndoFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * The launch sequence: the binder opens away from the thread that starts it, once, and is ready only
 * after the app's start-up steps.
 */
class AppGraphTest {
    @TempDir
    lateinit var root: File

    private val direct = Executor { it.run() }
    private val lines = ArrayList<String>()
    private val places by lazy { AppPlaces.under(files = File(root, "files"), cache = File(root, "cache")) }
    private val openedOn = ArrayList<String>()

    /** The JVM's builder, noting the thread each database is built on. */
    private val databases = DatabaseBuilders { path, factory ->
        openedOn += Thread.currentThread().name
        DatabaseBuilders.JVM.builder(path, factory)
    }

    private fun graph(): AppGraph =
        AppGraph(places, databases, PhoneLog(lines::add), direct, KeystoreSecretSealer.ephemeral(), clock = { NOW })

    @Test
    fun `making the graph reads and writes nothing`() {
        graph()
        assertFalse(root.resolve("files").exists())
        assertFalse(root.resolve("cache").exists())
        assertTrue(openedOn.isEmpty())
    }

    @Test
    fun `the binder opens away from the thread that starts it, and is ready once launch has run`() = runBlocking {
        val graph = graph()
        assertSame(BinderState.Opening, graph.binder.value)
        val background = Executors.newSingleThreadExecutor { Thread(it, "p4wiring-background") }
        // The app's scope: what follows the open binder (reminders, the widget) runs in it until the test ends.
        val appScope = CoroutineScope(SupervisorJob())
        try {
            graph.start(appScope, background.asCoroutineDispatcher()).join()
        } finally {
            background.shutdown()
        }
        // Coroutines name the thread after the work it runs too („… @coroutine#2”) while assertions are on.
        assertTrue(openedOn.single().startsWith("p4wiring-background"), openedOn.toString())
        val binder = assertInstanceOf(BinderState.Ready::class.java, graph.binder.value).binder
        // Launch installed the built-in categories before the binder was ready.
        assertTrue(templateIds(binder).isNotEmpty())
        assertSame(binder, graph.ready())
        assertTrue(lines.isEmpty(), "Nothing failed: $lines")
        assertTrue(places.database.isFile)
        binder.close()
        appScope.cancel()
    }

    @Test
    fun `starting twice opens the binder once`() = runBlocking {
        val graph = graph()
        val scope = CoroutineScope(SupervisorJob())
        val first = graph.start(scope)
        assertSame(first, graph.start(scope))
        first.join()
        assertEquals(1, openedOn.size)
        graph.ready()?.close()
        scope.cancel()
    }

    @Test
    fun `what an earlier run kept for undo goes as the app starts`() {
        val earlier = File(places.undo, UUID.randomUUID().toString()).apply { mkdirs() }
        File(earlier, "picture").writeText("bytes")
        val current = File(places.undo, UndoFiles.run).apply { mkdirs() }
        assertInstanceOf(BinderState.Ready::class.java, graph().open())
        assertFalse(earlier.exists())
        assertTrue(current.exists())
    }

    @Test
    fun `the next start opens the same binder`() {
        val first = assertInstanceOf(BinderState.Ready::class.java, graph().open()).binder
        val ids = templateIds(first)
        runBlocking { first.close() }
        val again = assertInstanceOf(BinderState.Ready::class.java, graph().open()).binder
        assertEquals(ids, templateIds(again))
        runBlocking { again.close() }
    }

    @Test
    fun `a binder that can't be opened says so by its kind, and the log keeps no path`() {
        // A file where the binder's folder should be.
        File(root, "files").mkdirs()
        places.binder.writeText("not a folder")
        val graph = graph()
        val state = assertInstanceOf(BinderState.CouldNotOpen::class.java, graph.open())
        assertNotEquals("", state.kind)
        assertEquals(1, lines.size)
        assertTrue(lines.single().startsWith("${PersistenceLog.Level.ERROR.name} Opening the binder: "))
        assertFalse(lines.single().contains(root.path), lines.single())
    }

    @Test
    fun `starting with an empty binder sets the old one aside, whole, and keeps this phone's locks`() = runBlocking {
        val graph = graph()
        assertInstanceOf(BinderState.Ready::class.java, graph.retryOpening())
        val document = File(places.binder, "files/page.heic").apply { parentFile?.mkdirs(); writeText("page") }
        val lockFile = File(places.binder, "locks.json").apply { writeText("{}") }

        assertInstanceOf(BinderState.Ready::class.java, graph.resetBinder()).binder.close()

        val aside = File(places.binder.parentFile, BinderAside.FOLDER).listFiles().orEmpty().single()
        assertTrue(File(aside, BinderStore.DATABASE_NAME).isFile)
        assertEquals("page", File(aside, "files/page.heic").readText())
        assertFalse(document.exists())
        assertTrue(lockFile.exists())
        assertTrue(places.database.isFile)
        // The binder set aside still opens as it was.
        BinderStore.open(aside, databases).close()
    }

    @Test
    fun `nothing to set aside is no error`() {
        assertEquals(null, BinderAside.move(File(root, "empty").apply { mkdirs() }, NOW))
    }

    private fun templateIds(binder: OpenBinder): Set<String> =
        binder.unit.perform(ChangeOrigin.APP) { step -> step.all(Tables.templates).map { it.key }.toSet() }

    private companion object {
        val NOW: Instant = Instant.parse("2026-11-26T09:00:00Z")
    }
}
