package com.ar.dosarcusina.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.repairs.DataRepairCenter
import com.ar.dosarcusina.ui.shell.AppRoute
import com.ar.dosarcusina.ui.shell.DSDialog
import com.ar.dosarcusina.ui.shell.SettingsSection
import com.ar.dosarcusina.ui.shell.ShellRouter

/**
 * The calm prompt after launch or an import, when the repair list has a new correction, as the iPhone app's
 * `dataRepairPrompt`: „Am găsit ceva de corectat”, the first thing in words, „Arată-mi” or „Mai târziu”. Shown only
 * when nothing else is in front ([isAllowed]: no sheet, no lock), once per finding. Never for a suggestion
 * ([DataRepairCenter.announcement] holds corrections only): those wait quietly in Urmează › Din timp.
 */
@Composable
fun DataRepairPrompt(center: DataRepairCenter, router: ShellRouter, isAllowed: Boolean) {
    val state by center.state.collectAsState()
    val first = state.announcement.firstOrNull()
    // Once up, it stays until answered: its own dialog makes the shell busy.
    var showing by remember { mutableStateOf(false) }
    LaunchedEffect(first, isAllowed) { if (first != null && isAllowed) showing = true }
    val message = first?.let {
        listOfNotNull(
            DataRepairWording.message(it.subject),
            Word.app("Mai sunt și alte lucruri în listă.").written().takeIf { state.announcement.size > 1 },
            Word.app("Nu schimb nimic fără tine.").written(),
        ).filter { line -> line.isNotEmpty() }.joinToString("\n\n")
    }
    DSDialog(
        visible = showing && first != null,
        title = Word.app("Am găsit ceva de corectat").written(),
        message = message,
        confirmTitle = Word.app("Arată-mi").written(),
        dismissTitle = Word.app("Mai târziu").written(),
        onConfirm = {
            showing = false
            center.announcementShown()
            router.open(AppRoute.Settings(SettingsSection.REPAIRS))
        },
        onDismissRequest = {
            showing = false
            center.announcementShown()
        },
    )
}
