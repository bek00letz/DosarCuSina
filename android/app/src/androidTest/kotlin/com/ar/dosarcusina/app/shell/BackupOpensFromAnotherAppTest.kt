package com.ar.dosarcusina.app.shell

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ar.dosarcusina.app.MainActivity
import com.ar.dosarcusina.app.appGraph
import com.ar.dosarcusina.app.graph.BinderState
import com.ar.dosarcusina.app.phone.ShareFileProvider
import com.ar.dosarcusina.ui.settings.BackupOperations
import com.ar.dosarcusina.ui.shell.PREF_ONBOARDING_DONE
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A backup another app opens with the app (a tap in Files, an attachment) lands straight in Setări's
 * „Pune înapoi o copie”: copied in, read, and offered to add or to replace, as one picked there is.
 */
@RunWith(AndroidJUnit4::class)
class BackupOpensFromAnotherAppTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun aBackupOpenedFromAnotherAppShowsWhatItHolds() {
        waitFor("the binder to open") { context.appGraph.binder.value is BinderState.Ready }
        // Past onboarding, so the shell takes the route (onboarding holds routes back).
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            context.appGraph.preferences[PREF_ONBOARDING_DONE] = JsonPrimitive(true)
        }
        val binder = (context.appGraph.binder.value as BinderState.Ready).binder
        val backup = runBlocking { BackupOperations.exportToBackupsCache(binder, context.appGraph.places, null) }
            .getOrThrow()
        try {
            val uri = ShareFileProvider.uriFor(context, BackupOperations.BACKUPS_PROVIDER_BUCKET, backup.name)
            val opened = Intent(Intent.ACTION_VIEW).apply {
                setClass(context, MainActivity::class.java)
                setDataAndType(uri, BackupOperations.EXPORT_MIME_TYPE)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ActivityScenario.launch<MainActivity>(opened).use {
                waitFor("the backup's summary, offered to put back", { shownTexts().joinToString(" | ") }) {
                    showsText(QUESTION)
                }
            }
        } finally {
            backup.delete()
        }
    }

    /**
     * Whether any window on the screen shows [text], read as the phone's accessibility reads it: every
     * node walked, since Compose's nodes answer no search by text of their own.
     */
    private fun showsText(text: String): Boolean = shownTexts().any { text in it }

    /** Every text and description the windows on the screen show, the sheets' included. */
    private fun shownTexts(): List<String> {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        val roots: List<AccessibilityNodeInfo> =
            automation.windows.mapNotNull { it.root } + listOfNotNull(automation.rootInActiveWindow)
        val texts = mutableListOf<String>()
        val waiting = ArrayDeque(roots)
        var visited = 0
        while (waiting.isNotEmpty() && visited < MOST_NODES) {
            val node = waiting.removeFirst()
            visited += 1
            listOfNotNull(node.text, node.contentDescription).mapTo(texts) { it.toString() }
            for (index in 0 until node.childCount) node.getChild(index)?.let(waiting::addLast)
        }
        return texts
    }

    private fun waitFor(what: String, shown: () -> String = { "" }, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + WAIT_MS
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < deadline) {
                "Waited ${WAIT_MS / 1000} s for $what; on screen: ${shown()}"
            }
            SystemClock.sleep(POLL_MS)
        }
    }

    private companion object {
        /** The restore's question over the backup's summary (BackupImportConfirmDialog). */
        const val QUESTION = "Pui înapoi copia?"

        /** How long a phone may take to open the binder and draw: far more than it needs, a bound only. */
        const val WAIT_MS = 30_000L
        const val POLL_MS = 200L

        /** Far more nodes than the app's screens and sheets hold: a bound on the walk only. */
        const val MOST_NODES = 5_000
    }
}
