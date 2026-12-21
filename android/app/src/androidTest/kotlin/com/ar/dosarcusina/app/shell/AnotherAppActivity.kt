package com.ar.dosarcusina.app.shell

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * Another app, for the tests on the phone: an empty screen in a process and a task of its own, which
 * opens the file it was given (its data, with its type) with [EXTRA_APP] as Files or an email app
 * does, without asking for a new task, then stays under what opens.
 */
class AnotherAppActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        val file = intent.data ?: return
        startActivity(
            Intent(Intent.ACTION_VIEW).apply {
                setPackage(intent.getStringExtra(EXTRA_APP))
                setDataAndType(file, intent.type)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            },
        )
    }

    companion object {
        /** The package of the app the file is opened with. */
        const val EXTRA_APP: String = "dosar.test.app"
    }
}
