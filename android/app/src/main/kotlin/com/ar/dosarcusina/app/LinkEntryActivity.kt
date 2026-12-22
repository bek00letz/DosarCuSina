package com.ar.dosarcusina.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import com.ar.dosarcusina.ui.ds.OwnScreens

/**
 * Where a `dosarcusina://` link another app opens arrives: no screen of its own (the manifest gives it
 * no display), it hands the link to the binder's screens in the app's own task and closes, so they
 * open there, at its root, whoever opened the link and however. [MainActivity] reads the link as it
 * always did: its route waits in the navigator, behind the app lock while it is up.
 *
 * The app's own notifications and widget open [MainActivity] directly, by name, and never pass here.
 */
class LinkEntryActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent?.data?.let { OwnScreens.open(this, forwarding(this, it)) }
        finish()
    }

    companion object {
        /** Opens the app's own task (or brings it to the front) on [MainActivity] with [link]. */
        fun forwarding(context: Context, link: Uri): Intent =
            Intent(Intent.ACTION_VIEW, link, context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
    }
}
