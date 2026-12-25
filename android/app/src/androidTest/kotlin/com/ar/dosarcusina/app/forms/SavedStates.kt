package com.ar.dosarcusina.app.forms

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Parcel
import androidx.test.core.app.ActivityScenario
import com.ar.dosarcusina.app.MainActivity
import com.ar.dosarcusina.app.paths.OnThePhone
import java.util.concurrent.CopyOnWriteArrayList

/**
 * What Android saves of the app's screen as it makes it again, as the bytes it would write: what a
 * form keeps in memory only must never be in them.
 */
internal class SavedStates : Application.ActivityLifecycleCallbacks {
    private val saved = CopyOnWriteArrayList<ByteArray>()

    /** Runs [step] while watching what the activity of [scenario] saves. */
    fun watching(scenario: ActivityScenario<MainActivity>, step: () -> Unit) {
        val app = OnThePhone.app as Application
        app.registerActivityLifecycleCallbacks(this)
        try {
            step()
        } finally {
            app.unregisterActivityLifecycleCallbacks(this)
        }
        check(saved.isNotEmpty()) { "The activity saved nothing as it was made again: $scenario" }
    }

    /** Whether [words] are in anything saved, written as a saved state's text is (UTF-16) or as UTF-8. */
    fun holds(words: String): Boolean {
        val forms = listOf(words.toByteArray(Charsets.UTF_16LE), words.toByteArray(Charsets.UTF_8))
        return saved.any { bytes -> forms.any { bytes.contains(it) } }
    }

    override fun onActivityPostSaveInstanceState(activity: Activity, outState: Bundle) {
        if (activity !is MainActivity) return
        val parcel = Parcel.obtain()
        try {
            parcel.writeBundle(outState)
            saved += parcel.marshall()
        } finally {
            parcel.recycle()
        }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

    override fun onActivityStarted(activity: Activity) = Unit

    override fun onActivityResumed(activity: Activity) = Unit

    override fun onActivityPaused(activity: Activity) = Unit

    override fun onActivityStopped(activity: Activity) = Unit

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

    override fun onActivityDestroyed(activity: Activity) = Unit

    private fun ByteArray.contains(part: ByteArray): Boolean =
        (0..size - part.size).any { start -> part.indices.all { this[start + it] == part[it] } }
}
