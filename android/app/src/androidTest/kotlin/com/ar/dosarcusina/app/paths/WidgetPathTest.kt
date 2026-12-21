package com.ar.dosarcusina.app.paths

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ar.dosarcusina.app.widgets.UpcomingWidgetProvider
import com.ar.dosarcusina.core.widgets.WidgetFeed
import com.ar.dosarcusina.store.Tables
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The widget's path: a deadline saved in the app reaches the widget's snapshot through the side
 * effects' pass, and the widget, placed on a home screen (this test is that home screen), draws it.
 */
@RunWith(AndroidJUnit4::class)
class WidgetPathTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun aSavedDeadlineReachesTheWidget() {
        val binder = OnThePhone.binder()
        val (car, _) = OnThePhone.carWithDeadline(binder, TITLE, inDays = -1)
        val app = OnThePhone.app
        val host = AppWidgetHost(app, HOST_ID)
        var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID
        try {
            val feed = File(OnThePhone.graph.places.widgets, WidgetFeed.FILE_NAME)
            OnThePhone.waitFor("the widget's snapshot") { feed.isFile && feed.readText().contains(TITLE) }

            OnThePhone.shell("appwidget grantbind --package ${app.packageName} --user 0")
            val manager = AppWidgetManager.getInstance(app)
            widgetId = host.allocateAppWidgetId()
            val provider = ComponentName(app, UpcomingWidgetProvider::class.java)
            assertTrue("The widget could be placed", manager.bindAppWidgetIdIfAllowed(widgetId, provider))
            val info = manager.getAppWidgetInfo(widgetId)
            assertNotNull(info)

            var view: AppWidgetHostView? = null
            instrumentation.runOnMainSync {
                host.startListening()
                view = host.createView(app, widgetId, info)
            }
            OnThePhone.waitFor("the widget to show $TITLE") {
                var shows = false
                instrumentation.runOnMainSync { shows = texts(checkNotNull(view)).any { it.contains(TITLE) } }
                shows
            }
        } finally {
            instrumentation.runOnMainSync { host.stopListening() }
            if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) host.deleteAppWidgetId(widgetId)
            binder.refreshSnapshot()
            binder.snapshot.value.all(Tables.assets).firstOrNull { it.id == car.id }?.let { binder.assets.delete(it) }
        }
    }

    private fun texts(view: View): List<String> = when (view) {
        is TextView -> listOf(view.text.toString())
        is ViewGroup -> (0 until view.childCount).flatMap { texts(view.getChildAt(it)) }
        else -> emptyList()
    }

    private companion object {
        const val TITLE = "Schimb ulei VW"
        const val HOST_ID = 4_210
    }
}
