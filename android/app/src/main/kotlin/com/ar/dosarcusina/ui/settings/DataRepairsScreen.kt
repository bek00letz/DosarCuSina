package com.ar.dosarcusina.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.repairs.DataRepairCenter
import com.ar.dosarcusina.store.repairs.DataRepairFinding
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSCompactButton
import com.ar.dosarcusina.ui.ds.DSEmptyState
import com.ar.dosarcusina.ui.ds.DSLinkButton
import com.ar.dosarcusina.ui.ds.DSRowSeparator
import com.ar.dosarcusina.ui.ds.DSSectionHeader
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import com.ar.dosarcusina.ui.shell.DSDialog
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Repair list (`Setări › De corectat`) or suggestions (`Urmează › Din timp`). Nothing changes
 * without a tap; „Lasă așa” is remembered in [DataRepairLedger]. Mirrors iOS `DataRepairsScreen`.
 */
@Composable
fun DataRepairsScreen(suggestionsOnly: Boolean = false) {
    val binder = LocalOpenBinder.current
    val scope = rememberCoroutineScope()
    val state by binder.repairs.state.collectAsState()
    var errorMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(binder, suggestionsOnly) {
        withContext(Dispatchers.IO) {
            runCatching {
                binder.repairs.refresh(announce = false)
                if (!suggestionsOnly) binder.repairs.seen()
            }
        }
    }

    val groups = remember(state, suggestionsOnly) {
        if (suggestionsOnly) binder.repairs.suggestionGroups else binder.repairs.groups
    }

    fun applyFindings(findings: List<DataRepairFinding>) {
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { binder.repairs.apply(findings) } }
                .onFailure { errorMessage = SaveFailureWording.message(it, formKept = false) }
        }
    }

    fun dismissFindings(findings: List<DataRepairFinding>) {
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { binder.repairs.dismiss(findings) } }
                .onFailure { errorMessage = SaveFailureWording.message(it, formKept = false) }
        }
    }

    if (groups.isEmpty()) {
        RepairsEmptyState(suggestionsOnly)
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(vertical = DSSpace.m),
            verticalArrangement = Arrangement.spacedBy(DSSpace.l),
        ) {
            groups.forEach { group ->
                item(key = group.group.name) {
                    RepairGroupBlock(
                        group = group,
                        suggestionsOnly = suggestionsOnly,
                        onApply = ::applyFindings,
                        onDismiss = ::dismissFindings,
                        modifier = Modifier.dsReadableWidth().padding(horizontal = DSSpace.m),
                    )
                }
            }
        }
    }

    DSDialog(
        visible = errorMessage != null,
        title = Word.app("Nu am putut corecta").written(),
        message = errorMessage,
        confirmTitle = Word.app("Închide").written(),
        onConfirm = { errorMessage = null },
        onDismissRequest = { errorMessage = null },
    )
}

@Composable
private fun RepairsEmptyState(suggestionsOnly: Boolean) {
    val title = Word.app(if (suggestionsOnly) "Nicio sugestie acum" else "Totul arată bine").written()
    val message = Word.app(
        if (suggestionsOnly) {
            "Când dosarul poate fi ținut mai simplu, îți spun aici."
        } else {
            "Nu am găsit nimic salvat greșit de o versiune mai veche."
        },
    ).written()
    val symbol = if (suggestionsOnly) DSSymbol.INFO else DSSymbol.DONE
    Box(modifier = Modifier.fillMaxWidth().padding(DSSpace.m)) {
        DSEmptyState(title = title, message = message, symbol = symbol, modifier = Modifier.dsReadableWidth())
    }
}

@Composable
private fun RepairGroupBlock(
    group: DataRepairCenter.Group,
    suggestionsOnly: Boolean,
    onApply: (List<DataRepairFinding>) -> Unit,
    onDismiss: (List<DataRepairFinding>) -> Unit,
    modifier: Modifier = Modifier,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DSSectionHeader(DataRepairWording.groupTitle(group.group), modifier = Modifier.weight(1f))
            if (group.findings.size > 1) {
                Box {
                    DSLinkButton(title = Word.app("Toate").written(), onClick = { menuOpen = true })
                    GroupActionsMenu(
                        expanded = menuOpen,
                        findings = group.findings,
                        suggestionsOnly = suggestionsOnly,
                        onDismissMenu = { menuOpen = false },
                        onApplyAll = onApply,
                        onDismissAll = onDismiss,
                    )
                }
            }
        }
        DSCard {
            group.findings.forEachIndexed { index, finding ->
                if (index > 0) DSRowSeparator()
                RepairFindingRow(
                    finding = finding,
                    onApply = { onApply(listOf(finding)) },
                    onDismiss = { onDismiss(listOf(finding)) },
                )
            }
        }
        DataRepairWording.footnote(group.group)?.let {
            DSText(it, DSTextStyle.FOOTNOTE, color = DS.colors.secondaryLabel)
        }
    }
}

@Composable
private fun GroupActionsMenu(
    expanded: Boolean,
    findings: List<DataRepairFinding>,
    suggestionsOnly: Boolean,
    onDismissMenu: () -> Unit,
    onApplyAll: (List<DataRepairFinding>) -> Unit,
    onDismissAll: (List<DataRepairFinding>) -> Unit,
) {
    val fixable = findings.filter { it.isFixable }
    DropdownMenu(expanded = expanded, onDismissRequest = onDismissMenu) {
        if (fixable.isNotEmpty()) {
            val allTitle = Word.app(if (suggestionsOnly) "Fă-le pe toate" else "Corectează toate").written()
            DropdownMenuItem(
                text = { DSText(allTitle, DSTextStyle.BODY) },
                onClick = {
                    onDismissMenu()
                    onApplyAll(fixable)
                },
            )
        }
        DropdownMenuItem(
            text = { DSText(Word.app("Lasă-le pe toate așa").written(), DSTextStyle.BODY) },
            onClick = {
                onDismissMenu()
                onDismissAll(findings)
            },
        )
    }
}

@Composable
private fun RepairFindingRow(
    finding: DataRepairFinding,
    onApply: () -> Unit,
    onDismiss: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = DSSpace.s),
        verticalArrangement = Arrangement.spacedBy(DSSpace.s),
    ) {
        DSText(DataRepairWording.message(finding.subject), DSTextStyle.BODY)
        Row(horizontalArrangement = Arrangement.spacedBy(DSSpace.s)) {
            if (finding.isFixable) {
                DSCompactButton(title = DataRepairWording.applyTitle(finding), onClick = onApply)
                DSLinkButton(title = Word.app("Lasă așa").written(), onClick = onDismiss)
            } else {
                DSCompactButton(title = Word.app("Am înțeles").written(), onClick = onDismiss)
            }
        }
    }
}
