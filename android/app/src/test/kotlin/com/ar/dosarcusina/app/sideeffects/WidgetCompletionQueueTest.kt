package com.ar.dosarcusina.app.sideeffects

import com.ar.dosarcusina.app.graph.PhoneLog
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.widgets.WidgetCompletion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** The widget's taps waiting for the app: one queue per file, so no tap is lost. */
class WidgetCompletionQueueTest {
    @TempDir
    lateinit var dir: File

    @Test
    fun `the widget, its drawing and the app share one queue`() {
        val widgets = File(dir, "widgets")
        val app = WidgetCompletionQueue.inFolder(widgets, PhoneLog {})
        val widget = WidgetCompletionQueue.at(File(File(widgets, "."), WidgetCompletionQueue.FILE_NAME), PhoneLog {})
        assertSame(app, widget)
    }

    @Test
    fun `taps made at once from several places are all kept`() {
        val widgets = File(dir, "widgets")
        val day = CalendarDay(2026, 11, 10)
        val taps = List(40) { WidgetCompletion(UUID.randomUUID(), day) }
        val pool = Executors.newFixedThreadPool(8)
        taps.forEach { tap -> pool.execute { WidgetCompletionQueue.inFolder(widgets, PhoneLog {}).enqueue(tap) } }
        pool.shutdown()
        pool.awaitTermination(10, TimeUnit.SECONDS)
        assertEquals(taps.toSet(), WidgetCompletionQueue.inFolder(widgets, PhoneLog {}).all().toSet())
    }
}
