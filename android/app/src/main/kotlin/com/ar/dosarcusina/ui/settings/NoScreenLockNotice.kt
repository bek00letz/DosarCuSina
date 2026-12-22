package com.ar.dosarcusina.ui.settings

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.ds.DSNotice
import com.ar.dosarcusina.ui.ds.DSNoticeKind
import com.ar.dosarcusina.ui.ds.DSToastCenter
import com.ar.dosarcusina.ui.ds.LocalToastCenter
import com.ar.dosarcusina.ui.ds.OtherAppTask
import com.ar.dosarcusina.ui.ds.OtherApps

/** The locks are the phone's screen lock: without one nothing locks until it is set (UnlockSession). */
@Suppress("MaxLineLength") // A catalog key is read whole by UiWordsTest.
@Composable
internal fun NoScreenLockNotice() {
    val context = LocalContext.current
    val toasts = LocalToastCenter.current
    DSNotice(
        kind = DSNoticeKind.INFO,
        title = Word.app("Telefonul nu are cod").written(),
        message = Word.app(
            "Protecțiile de aici folosesc codul telefonului. Până pui unul în Configurări, totul se deschide fără să întreb.",
        ).written(),
        actionTitle = Word.app("Deschide Configurări").written(),
        onAction = { openScreenLockSettings(context, toasts) },
    )
}

/** The phone's security settings, where a screen lock is set; the settings' first page where a phone has none. */
private fun openScreenLockSettings(context: Context, toasts: DSToastCenter?) {
    OtherApps.open(
        context,
        toasts,
        OtherAppTask.PHONE_SETTINGS,
        Intent(Settings.ACTION_SECURITY_SETTINGS),
        Intent(Settings.ACTION_SETTINGS),
    )
}
