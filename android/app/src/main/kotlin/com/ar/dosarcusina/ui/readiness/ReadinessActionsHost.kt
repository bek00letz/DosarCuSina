package com.ar.dosarcusina.ui.readiness

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.core.readiness.Citizenship
import com.ar.dosarcusina.core.readiness.ReadinessAction
import com.ar.dosarcusina.core.readiness.ReadinessTarget
import com.ar.dosarcusina.core.readiness.TravelData
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.sections.SectionEditStart
import com.ar.dosarcusina.ui.add.DeadlineForm
import com.ar.dosarcusina.ui.dosar.AddPersonalDocumentFlow
import com.ar.dosarcusina.ui.ds.DSChoiceList
import com.ar.dosarcusina.ui.ds.DSSheetTopBar
import com.ar.dosarcusina.ui.shell.AppRoute
import com.ar.dosarcusina.ui.shell.DSDialog
import com.ar.dosarcusina.ui.shell.DSSheet
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.LocalShellRouter
import com.ar.dosarcusina.ui.shell.SaveKind
import com.ar.dosarcusina.ui.shell.rememberBinderView
import com.ar.dosarcusina.ui.shell.rememberScreenSaves
import java.util.UUID

/** Dispatches checklist [ReadinessAction] taps to navigation, sheets, or citizenship picker. */
@Composable
fun ReadinessActionsHost(
    pendingAction: ReadinessAction?,
    onConsumed: () -> Unit,
) {
    val router = LocalShellRouter.current
    val binder = LocalOpenBinder.current
    val saves = rememberScreenSaves()
    val (snapshot, _) = rememberBinderView()

    // Adding a document comes back when Android closes the app in the background: a file being picked arrives.
    var personalDocHolder by rememberSaveable { mutableStateOf<UUID?>(null) }
    var isAddingPersonalDoc by rememberSaveable { mutableStateOf(false) }
    // So do a new deadline's form, with what was typed in it, and the citizenship being chosen.
    var deadlineAssetId by rememberSaveable { mutableStateOf<UUID?>(null) }
    var citizenshipHolderId by rememberSaveable { mutableStateOf<UUID?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    pendingAction?.let { action ->
        onConsumed()
        when (action) {
            is ReadinessAction.Open -> when (val target = action.target) {
                is ReadinessTarget.Section -> router.push(AppRoute.Asset(target.id))
                is ReadinessTarget.Deadline -> router.push(AppRoute.Obligation(target.id))
            }
            is ReadinessAction.AddPersonalDocument -> {
                personalDocHolder = action.holderID
                isAddingPersonalDoc = true
            }
            is ReadinessAction.AddDocument -> router.push(AppRoute.Asset(action.assetID))
            is ReadinessAction.AddDeadline -> deadlineAssetId = action.assetID
            is ReadinessAction.EditSection -> router.push(AppRoute.Asset(action.assetID))
            is ReadinessAction.ChooseCitizenship -> citizenshipHolderId = action.holderID
        }
    }

    ReadinessActionSheets(
        personalDocHolder = personalDocHolder,
        isAddingPersonalDoc = isAddingPersonalDoc,
        onDismissPersonalDoc = { isAddingPersonalDoc = false },
        onPersonalDocFiled = { docId ->
            isAddingPersonalDoc = false
            router.push(AppRoute.Asset(docId))
        },
        deadlineAssetId = deadlineAssetId,
        onDismissDeadline = { deadlineAssetId = null },
        citizenshipHolderId = citizenshipHolderId,
        onDismissCitizenship = { citizenshipHolderId = null },
        onSelectCitizenship = { memberId, key ->
            saves.run(SaveKind.IN_ORDER, binder, { keepCitizenship(binder, memberId, key) }) { result ->
                result.onFailure { errorMessage = SaveFailureWording.message(it, formKept = false) }
            }
        },
        snapshot = snapshot,
        errorMessage = errorMessage,
        onDismissError = { errorMessage = null },
    )
}

@Suppress("LongParameterList")
@Composable
private fun ReadinessActionSheets(
    personalDocHolder: UUID?,
    isAddingPersonalDoc: Boolean,
    onDismissPersonalDoc: () -> Unit,
    onPersonalDocFiled: (UUID) -> Unit,
    deadlineAssetId: UUID?,
    onDismissDeadline: () -> Unit,
    citizenshipHolderId: UUID?,
    onDismissCitizenship: () -> Unit,
    onSelectCitizenship: (UUID, String) -> Unit,
    snapshot: com.ar.dosarcusina.store.BinderSnapshot,
    errorMessage: String?,
    onDismissError: () -> Unit,
) {
    DSSheet(visible = isAddingPersonalDoc, onDismissRequest = onDismissPersonalDoc) {
        AddPersonalDocumentFlow(holderId = personalDocHolder, onFiled = onPersonalDocFiled)
    }

    DSSheet(visible = deadlineAssetId != null, onDismissRequest = onDismissDeadline) {
        deadlineAssetId?.let { id ->
            DeadlineForm(assetId = id, onSaved = onDismissDeadline)
        }
    }

    citizenshipHolderId?.let { memberId ->
        CitizenshipSheet(
            memberId = memberId,
            snapshot = snapshot,
            onChoose = { option ->
                onDismissCitizenship()
                option?.let { onSelectCitizenship(memberId, it.key) }
            },
            onDismiss = onDismissCitizenship,
        )
    }

    DSDialog(
        visible = errorMessage != null,
        title = Word.app("Nu s-a salvat").written(),
        message = errorMessage,
        confirmTitle = Word.app("Închide").written(),
        onConfirm = onDismissError,
        onDismissRequest = onDismissError,
    )
}

@Composable
private fun CitizenshipSheet(
    memberId: UUID,
    snapshot: com.ar.dosarcusina.store.BinderSnapshot,
    onChoose: (Citizenship.Option?) -> Unit,
    onDismiss: () -> Unit,
) {
    val citizenship = TravelData.builtIn.citizenship
    val member = snapshot.all(Tables.assets).firstOrNull { it.id == memberId }
    val currentKey = member?.let { citizenship.kept(ReadinessBinderMapper.values(it)).firstOrNull() }
    val selection = currentKey?.let { key -> citizenship.options.firstOrNull { it.key == key } }
    val prompt = member?.let {
        Word.app("Ce cetățenie are %@? De ea depind actele cu care călătorește.", Word.text(it.name)).written()
    }

    DSSheet(visible = true, onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth()) {
            DSSheetTopBar(title = Word.app("Cetățenia").written())
            DSChoiceList(
                title = Word.app("Cetățenia").written(),
                options = citizenship.options,
                optionTitle = { it.label },
                selection = selection,
                onChoose = onChoose,
                message = prompt,
            )
        }
    }
}

/**
 * Keeps [chosen] among the person's citizenships, beside those kept already, read as the step's turn
 * comes: a choice made just before it stays. Nothing when they keep it already, or are gone meanwhile.
 */
internal fun keepCitizenship(binder: OpenBinder, memberId: UUID, chosen: String) {
    val member = binder.snapshot.value.all(Tables.assets).firstOrNull { it.id == memberId } ?: return
    val citizenship = TravelData.builtIn.citizenship
    val key = TravelData.builtIn.keys.citizenship
    val stored = member.keptValues.value
    val kept = FieldValue.Choices(citizenship.ordered(citizenship.kept(ReadinessBinderMapper.values(member)) + chosen))
    if (stored[key] == kept) return
    val start = SectionEditStart.of(member)
    binder.assets.update(member, member.name, stored.with(key, kept), member.notes, startedFrom = start)
}
