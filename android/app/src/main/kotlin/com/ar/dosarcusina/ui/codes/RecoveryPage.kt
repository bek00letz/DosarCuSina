package com.ar.dosarcusina.ui.codes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.ar.dosarcusina.app.security.codes.ClosedWhy
import com.ar.dosarcusina.app.security.codes.CodeVault
import com.ar.dosarcusina.app.security.codes.RecoveryCode
import com.ar.dosarcusina.app.security.codes.RecoveryReveal
import com.ar.dosarcusina.app.security.codes.RecoveryStatus
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSLinkButton
import com.ar.dosarcusina.ui.ds.DSNotice
import com.ar.dosarcusina.ui.ds.DSNoticeKind
import com.ar.dosarcusina.ui.ds.DSSecretValueRow
import com.ar.dosarcusina.ui.ds.DSSectionHeader
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.SecretRevealOutcome
import com.ar.dosarcusina.ui.locks.LocalUnlockSession
import com.ar.dosarcusina.ui.locks.SecretReveal
import com.ar.dosarcusina.ui.locks.UnlockSession
import com.ar.dosarcusina.ui.settings.SettingsNavigationRow
import com.ar.dosarcusina.ui.settings.SettingsSectionBlock
import kotlinx.coroutines.launch

/**
 * Setări › Protecție › „Cod de recuperare”: where the codes' recovery code stands on this phone. The code
 * itself, hidden until the phone's unlock shows it, while the codes open here; „Se deschide cu codul de
 * recuperare” once the phone's key is gone; keys that can't be read go straight to making a new code; keys
 * the phone doesn't give just now say only that the codes are closed, and are read again when the app is
 * back in front.
 */
@Composable
fun RecoveryCodePage() {
    val vault = rememberVault() ?: return
    val status by vault.recovery.status.collectAsState()
    val scope = rememberCoroutineScope()
    var sheet by remember { mutableStateOf<RecoveryScreen?>(null) }
    // A code just made lives only on this screen: never in its saved state.
    var newCode by remember { mutableStateOf<RecoveryCode?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var making by remember { mutableStateOf(false) }
    val made = newCode
    if (made != null) {
        KeptSection(vault, made, codeSeen = false, onNoted = { newCode = null })
    } else {
        StatusSection(vault, status, problem, making, onType = { sheet = RecoveryScreen.TYPE }) {
            // Once: a second tap while the first works would find no code to replace and hide the new one.
            if (!making) {
                making = true
                scope.launch {
                    newCode = vault.recovery.newCode()
                    problem = if (newCode == null) RecoveryWording.notKept else null
                    making = false
                }
            }
        }
    }
    RecoverySheet(sheet, onClose = { sheet = null })
}

/**
 * Protecție's „Cod de recuperare” row, once the codes have a pair: where they stand, opening the page.
 * Keys the phone doesn't give just now are read again when the app is back in front.
 */
@Composable
fun RecoveryCodeRow(onOpen: () -> Unit) {
    val vault = rememberVault() ?: return
    val status by vault.recovery.status.collectAsState()
    val line = when (status) {
        RecoveryStatus.NoCodeYet -> return
        is RecoveryStatus.Kept -> RecoveryWording.opensElsewhere
        RecoveryStatus.NeedsTheCode, is RecoveryStatus.Closed -> RecoveryWording.closedHere
    }
    SettingsSectionBlock {
        SettingsNavigationRow(
            title = RecoveryWording.pageTitle,
            subtitle = line,
            symbol = DSSymbol.KEY,
            onClick = onOpen,
        )
    }
}

/** What the page says for where the codes stand ([status]). */
@Composable
private fun StatusSection(
    vault: CodeVault,
    status: RecoveryStatus,
    problem: String?,
    making: Boolean,
    onType: () -> Unit,
    onMakeNew: () -> Unit,
) {
    when (status) {
        is RecoveryStatus.Kept -> KeptSection(vault, null, status.codeSeen, onNoted = {})
        RecoveryStatus.NeedsTheCode -> DSNotice(
            DSNoticeKind.WARNING,
            RecoveryWording.opensWithCode,
            actionTitle = RecoveryWording.open,
            onAction = onType,
        )
        is RecoveryStatus.Closed -> ClosedSection(status.why, problem, making, onMakeNew)
        RecoveryStatus.NoCodeYet -> Unit
    }
}

/** The code ([newCode] when one was just made), and „L-am notat” while it isn't noted. */
@Composable
private fun KeptSection(vault: CodeVault, newCode: RecoveryCode?, codeSeen: Boolean, onNoted: () -> Unit) {
    val scope = rememberCoroutineScope()
    var seen by remember(newCode) { mutableStateOf(false) }
    var problem by remember(newCode) { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.m)) {
        if (newCode != null) DSSectionHeader(RecoveryWording.newTitle)
        KeepCodeContent(vault, newCode, onShown = { seen = true })
        if (!codeSeen) {
            DSLinkButton(
                title = RecoveryWording.noted,
                onClick = {
                    scope.launch {
                        val kept = vault.recovery.markSeen()
                        problem = if (kept) null else RecoveryWording.notKept
                        if (kept) onNoted()
                    }
                },
                enabled = seen,
            )
            problem?.let { DSText(it, DSTextStyle.FOOTNOTE, color = DS.colors.statusText.overdue) }
        }
    }
}

/** The codes closed here: for keys that can't be read, what goes without the code and a new one. */
@Composable
private fun ClosedSection(why: ClosedWhy, problem: String?, making: Boolean, onMakeNew: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.m)) {
        val notice = if (why == ClosedWhy.NEWER) RecoveryWording.newer else RecoveryWording.closedHere
        DSNotice(DSNoticeKind.WARNING, notice)
        if (why == ClosedWhy.LOST) {
            DSSectionHeader(RecoveryWording.withoutTitle)
            DSText(RecoveryWording.withoutText, DSTextStyle.BODY)
            DSLinkButton(RecoveryWording.makeNew, onMakeNew, enabled = !making)
            problem?.let { DSText(it, DSTextStyle.FOOTNOTE, color = DS.colors.statusText.overdue) }
        }
    }
}

/**
 * The recovery code's words and its row: hidden, shown or copied after the phone's unlock („Arată codul de
 * recuperare”); shown at once when it was just made ([newCode]) or the phone has no screen lock, which also
 * says that anyone holding the phone opens the codes. [onShown] is told once it was shown or copied.
 */
@Composable
internal fun KeepCodeContent(vault: CodeVault, newCode: RecoveryCode?, onShown: () -> Unit) {
    val session = LocalUnlockSession.current
    var atOnce by remember(newCode) { mutableStateOf(newCode?.grouped) }
    var sheet by remember { mutableStateOf<RecoveryScreen?>(null) }
    LaunchedEffect(session.locksApply) {
        if (atOnce == null && !session.locksApply) {
            (vault.recovery.code(RecoveryWording.showReason, session) as? RecoveryReveal.Shown)
                ?.let { atOnce = it.code.grouped }
        }
    }
    LaunchedEffect(atOnce) { if (atOnce != null) onShown() }
    DSText(if (newCode == null) RecoveryWording.keepText else RecoveryWording.newText, DSTextStyle.BODY)
    DSCard(padding = DSSpace.s) {
        DSSecretValueRow(
            title = RecoveryWording.pageTitle,
            isSet = true,
            onOpen = { revealed(vault, session) { sheet = it } },
            onShown = onShown,
            startsShown = atOnce,
        )
    }
    DSText(RecoveryWording.keepNote, DSTextStyle.FOOTNOTE, color = DS.colors.secondaryLabel)
    if (!session.locksApply) DSNotice(DSNoticeKind.WARNING, RecoveryWording.noScreenLock)
    RecoverySheet(sheet, onClose = { sheet = null })
}

/** The current recovery code asked for with the phone's unlock, as a secret row shows it. */
internal suspend fun revealed(
    vault: CodeVault,
    session: UnlockSession,
    onRecovery: (RecoveryScreen) -> Unit,
): SecretRevealOutcome = when (val reveal = vault.recovery.code(RecoveryWording.showReason, session)) {
    is RecoveryReveal.Shown -> SecretRevealOutcome.Revealed(reveal.code.grouped)
    RecoveryReveal.NotAuthenticated -> SecretRevealOutcome.NotAuthenticated
    is RecoveryReveal.NotShown -> SecretReveal.notOpened(
        reveal.why,
        (vault.recovery.status.value as? RecoveryStatus.Closed)?.why,
        onRecovery,
    )
}
