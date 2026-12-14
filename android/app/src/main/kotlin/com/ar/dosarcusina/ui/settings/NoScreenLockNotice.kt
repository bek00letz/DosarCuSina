package com.ar.dosarcusina.ui.settings

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.ds.DSNotice
import com.ar.dosarcusina.ui.ds.DSNoticeKind

/** The locks are the phone's screen lock: without one nothing locks until it is set (UnlockSession). */
@Suppress("MaxLineLength") // A catalog key is read whole by UiWordsTest.
@Composable
internal fun NoScreenLockNotice() {
    val context = LocalContext.current
    DSNotice(
        kind = DSNoticeKind.INFO,
        title = Word.app("Telefonul nu are cod").written(),
        message = Word.app(
            "Protecțiile de aici folosesc codul telefonului. Până pui unul în Configurări, totul se deschide fără să întreb.",
        ).written(),
        actionTitle = Word.app("Deschide Configurări").written(),
        onAction = { openScreenLockSettings(context) },
    )
}

/** The phone's security settings, where a screen lock is set; the settings' first page where a phone has none. */
private fun openScreenLockSettings(context: Context) {
    val opened = runCatching {
        context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess
    if (!opened) {
        runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}
