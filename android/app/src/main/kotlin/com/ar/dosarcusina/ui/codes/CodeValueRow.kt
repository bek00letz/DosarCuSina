package com.ar.dosarcusina.ui.codes

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.ui.ds.DSSecretValueRow
import com.ar.dosarcusina.ui.ds.SecretRevealOutcome
import com.ar.dosarcusina.ui.locks.LocalUnlockSession
import com.ar.dosarcusina.ui.locks.SecretReveal
import com.ar.dosarcusina.ui.shell.LocalOpenBinder

/**
 * A section's code (an identity card's PIN, an alarm code), [sealed] as the binder keeps it: shown or copied
 * through [SecretReveal], the one way, and, when it doesn't open here, the recovery code's screen its reason
 * offers („Deschide”). Once that screen closes the row starts again, its code hidden as before.
 */
@Composable
fun CodeValueRow(
    title: String,
    sealed: String?,
    reason: String,
    modifier: Modifier = Modifier,
    footnote: String? = null,
) {
    val binder = LocalOpenBinder.current
    val session = LocalUnlockSession.current
    var sheet by remember { mutableStateOf<RecoveryScreen?>(null) }
    var resets by remember { mutableIntStateOf(0) }
    key(resets) {
        DSSecretValueRow(
            title = title,
            isSet = !sealed.isNullOrEmpty(),
            onOpen = {
                val code = sealed?.takeIf { it.isNotEmpty() }
                if (code == null) {
                    SecretRevealOutcome.NotAuthenticated
                } else {
                    SecretReveal(session, binder.sealer, onRecovery = { sheet = it }).open(code, reason)
                }
            },
            modifier = modifier,
            footnote = footnote,
        )
    }
    RecoverySheet(
        sheet,
        onClose = {
            sheet = null
            resets += 1
        },
    )
}
