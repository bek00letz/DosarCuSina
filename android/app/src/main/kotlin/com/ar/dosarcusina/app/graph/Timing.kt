package com.ar.dosarcusina.app.graph

/** Not for merging: times the start on a phone, and stays quiet in the JVM tests. */
object Timing {
    fun sinceStart(): Long = runCatching {
        android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime()
    }.getOrDefault(-1)

    fun log(message: String) {
        runCatching { android.util.Log.i("DosarTiming", message) }
    }
}
