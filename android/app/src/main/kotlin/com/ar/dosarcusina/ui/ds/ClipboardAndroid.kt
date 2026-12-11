@file:Suppress("MatchingDeclarationName") // Mirrors iOS Clipboard name without clashing with stdlib/compose.

package com.ar.dosarcusina.ui.ds

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle

/**
 * The one way the app puts a value on the clipboard, matching the iOS app's `Clipboard`
 * (`ios/DosarCuSina/Views/DesignSystem/Components/Clipboard.swift`).
 */
object Clipboard {
    enum class Kind {
        /** A phone number or policy number. */
        ORDINARY,

        /** A personal value (CNP, document number, locked section value) or PIN: sensitive & cleared after 60 s. */
        PERSONAL,
    }

    const val PERSONAL_LIFETIME_MILLIS: Long = 60_000L

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    fun copy(context: Context, text: String, kind: Kind) {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val clip = ClipData.newPlainText("", text)
        if (kind == Kind.PERSONAL && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        manager.setPrimaryClip(clip)
        if (kind == Kind.PERSONAL) {
            mainHandler.postDelayed({ clearIfUnchanged(manager, text) }, PERSONAL_LIFETIME_MILLIS)
        }
    }

    private fun clearIfUnchanged(manager: ClipboardManager, copied: String) {
        val current = manager.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
        if (current == copied) manager.clearPrimaryClip()
    }
}
