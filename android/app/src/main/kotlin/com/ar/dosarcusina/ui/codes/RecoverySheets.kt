package com.ar.dosarcusina.ui.codes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import com.ar.dosarcusina.app.security.codes.CodeVault
import com.ar.dosarcusina.app.security.codes.RecoveryCode
import com.ar.dosarcusina.app.security.codes.RecoveryPrompt
import com.ar.dosarcusina.ui.ds.DSCardNumbers
import com.ar.dosarcusina.ui.ds.DSNotice
import com.ar.dosarcusina.ui.ds.DSNoticeKind
import com.ar.dosarcusina.ui.ds.DSPinnedActionScaffold
import com.ar.dosarcusina.ui.ds.DSPrimaryButton
import com.ar.dosarcusina.ui.ds.DSSecondaryButton
import com.ar.dosarcusina.ui.ds.DSSheetTopBar
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextField
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSValidation
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import com.ar.dosarcusina.ui.shell.DSDialog
import com.ar.dosarcusina.ui.shell.DSSheet
import com.ar.dosarcusina.ui.shell.LocalAppGraph
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import kotlinx.coroutines.launch

/**
 * One of the recovery code's sheets ([screen]; none when it is closed), over the screen that opened it:
 * keeping the code, typing it once the phone's key is gone, typing the old one, or the page.
 */
@Composable
fun RecoverySheet(screen: RecoveryScreen?, onClose: () -> Unit) {
    // What the sheet shows stays while it closes.
    var showing by remember { mutableStateOf(screen) }
    if (screen != null) showing = screen
    val vault = rememberVault()
    DSSheet(visible = screen != null && vault != null, onDismissRequest = onClose) {
        if (vault != null) {
            when (showing) {
                RecoveryScreen.KEEP -> KeepSheet(RecoveryWording.keepTitle, newCode = null, vault, onClose)
                RecoveryScreen.TYPE -> TypeSheet(older = false, vault, onClose)
                RecoveryScreen.TYPE_OLD -> TypeSheet(older = true, vault, onClose)
                RecoveryScreen.PAGE -> PageSheet()
                null -> Unit
            }
        }
    }
}

/**
 * „Păstrează codul de recuperare” after the person saved a code ([RecoveryPrompt]), shown once it [canShow]:
 * nothing open over the tabs, nothing covering the app. Closed without „L-am notat”, it isn't offered again
 * this run; Urmează's note stays until the code is noted.
 */
@Composable
fun RecoveryCodeOffer(prompt: RecoveryPrompt, canShow: Boolean) {
    val wanted by prompt.isWanted.collectAsState()
    var isUp by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(wanted, canShow) {
        if (wanted && canShow && prompt.showsNow()) {
            prompt.offered()
            isUp = true
        }
    }
    RecoverySheet(if (isUp) RecoveryScreen.KEEP else null, onClose = { isUp = false })
}

/** The vault the binder seals codes with, when it seals them with one. */
@Composable
internal fun rememberVault(): CodeVault? {
    val binder = LocalOpenBinder.current
    return remember(binder) { binder.sealer as? CodeVault }
}

/** Step one and a new code: the code, kept hidden until shown, and „L-am notat” once it was shown or copied. */
@Composable
private fun KeepSheet(title: String, newCode: RecoveryCode?, vault: CodeVault, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var seen by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    RecoverySheetFrame(
        title = title,
        // Closing keeps the code: it is there in Setări › Protecție.
        cancelTitle = RecoveryWording.close,
        action = {
            DSPrimaryButton(
                title = RecoveryWording.noted,
                onClick = {
                    scope.launch {
                        if (vault.recovery.markSeen()) onClose() else problem = RecoveryWording.notKept
                    }
                },
                enabled = seen,
            )
        },
        note = problem,
    ) {
        KeepCodeContent(vault, newCode, onShown = { seen = true })
    }
}

/** Typing the recovery code, or the old one ([older]), and „Nu mai am codul” for a new one. */
@Composable
private fun TypeSheet(older: Boolean, vault: CodeVault, onClose: () -> Unit) {
    val binder = LocalOpenBinder.current
    val log = LocalAppGraph.current.log
    val scope = rememberCoroutineScope()
    val typing = remember(vault) { RecoveryTyping(older, vault, binder.unit, log) }
    val newCode = typing.newCode
    if (newCode != null) {
        KeepSheet(RecoveryWording.newTitle, newCode, vault, onClose)
        return
    }
    RecoverySheetFrame(
        title = if (older) RecoveryWording.typeOldTitle else RecoveryWording.typeTitle,
        cancelTitle = if (typing.opened) RecoveryWording.close else RecoveryWording.cancel,
        action = {
            if (typing.opened) {
                DSPrimaryButton(RecoveryWording.close, onClose)
            } else {
                DSPrimaryButton(
                    title = RecoveryWording.openCodes,
                    onClick = { scope.launch { typing.open() } },
                    enabled = !typing.working && typing.typed.isNotBlank(),
                )
            }
        },
        // The old code's sheet has only its top bar's „Renunță”.
        secondary = if (typing.opened || older) {
            null
        } else {
            { DSSecondaryButton(RecoveryWording.noCode, onClick = { typing.askingWithout = true }) }
        },
        saving = typing.working,
    ) {
        TypeContent(older, typing)
    }
    DSDialog(
        visible = typing.askingWithout,
        title = RecoveryWording.withoutTitle,
        message = RecoveryWording.withoutText,
        confirmTitle = RecoveryWording.makeNew,
        onConfirm = { scope.launch { typing.makeNew() } },
        onDismissRequest = { typing.askingWithout = false },
    )
}

@Composable
private fun TypeContent(older: Boolean, typing: RecoveryTyping) {
    if (typing.opened) {
        DSNotice(DSNoticeKind.SUCCESS, RecoveryWording.opened)
        return
    }
    DSText(if (older) RecoveryWording.typeOldText else RecoveryWording.typeText, DSTextStyle.BODY)
    DSTextField(
        title = RecoveryWording.pageTitle,
        value = typing.typed,
        onValueChange = typing::type,
        validation = typing.problem?.let { DSValidation.Invalid(it) } ?: DSValidation.Valid,
        // Never corrected, suggested or learned by the keyboard; read in any case and with any dash.
        keyboard = KeyboardOptions(
            capitalization = KeyboardCapitalization.Characters,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Password,
        ),
        cardNumbers = DSCardNumbers.NOT_KEPT,
    )
}

/** The page („Cod de recuperare”) over a code's row, for keys that can't be read here. */
@Composable
private fun PageSheet() {
    Column(Modifier.fillMaxWidth()) {
        DSSheetTopBar(title = RecoveryWording.pageTitle, cancelTitle = RecoveryWording.close)
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(DSSpace.m)
                .dsReadableWidth(),
            verticalArrangement = Arrangement.spacedBy(DSSpace.l),
        ) {
            RecoveryCodePage()
        }
    }
}

/** A recovery sheet's top bar, its pinned action and its scrolling content. */
@Composable
private fun RecoverySheetFrame(
    title: String,
    cancelTitle: String,
    action: @Composable () -> Unit,
    note: String? = null,
    secondary: (@Composable () -> Unit)? = null,
    saving: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        DSSheetTopBar(title = title, cancelTitle = cancelTitle)
        DSPinnedActionScaffold(
            action = action,
            note = if (note == null) null else { { DSText(note, DSTextStyle.FOOTNOTE) } },
            secondary = secondary,
            saving = saving,
        ) { padding: PaddingValues ->
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(padding)
                    .padding(DSSpace.m)
                    .dsReadableWidth(),
                verticalArrangement = Arrangement.spacedBy(DSSpace.m),
                content = content,
            )
        }
    }
}
