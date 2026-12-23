package com.ar.dosarcusina.ui.add

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.app.graph.AppGraph
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.locks.LockLowering
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.templates.OwnFields
import com.ar.dosarcusina.store.templates.TemplateStore
import com.ar.dosarcusina.ui.ds.DSButtonRole
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSDiscardGuard
import com.ar.dosarcusina.ui.ds.DSErrorState
import com.ar.dosarcusina.ui.ds.DSNotice
import com.ar.dosarcusina.ui.ds.DSNoticeKind
import com.ar.dosarcusina.ui.ds.DSPinnedActionScaffold
import com.ar.dosarcusina.ui.ds.DSPrimaryButton
import com.ar.dosarcusina.ui.ds.DSRevealsValidation
import com.ar.dosarcusina.ui.ds.DSSecondaryButton
import com.ar.dosarcusina.ui.ds.DSSheetTopBar
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextField
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSToggleField
import com.ar.dosarcusina.ui.ds.DSValidation
import com.ar.dosarcusina.ui.ds.DSValidationReveal
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import com.ar.dosarcusina.ui.locks.LocalUnlockSession
import com.ar.dosarcusina.ui.locks.LockedWording
import com.ar.dosarcusina.ui.locks.UnlockSession
import com.ar.dosarcusina.ui.shell.DSDialog
import com.ar.dosarcusina.ui.shell.FormOutcome
import com.ar.dosarcusina.ui.shell.FormSaves
import com.ar.dosarcusina.ui.shell.LocalAppGraph
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.LocalScreenSheet
import com.ar.dosarcusina.ui.shell.rememberBinderView
import com.ar.dosarcusina.ui.shell.rememberDraft
import com.ar.dosarcusina.ui.shell.rememberFormSaves
import com.ar.dosarcusina.ui.shell.undoToast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Creates or edits a custom category (`TemplateStore`). Preserves exact public signature expected by
 * [com.ar.dosarcusina.ui.shell].
 */
@Composable
fun CustomCategoryForm(editingKey: String? = null, onSaved: (templateKey: String) -> Unit = {}) {
    val sheet = LocalScreenSheet.current
    val (snap, locks) = rememberBinderView()
    val existing = editingKey?.let { key -> snap.all(Tables.templates).firstOrNull { it.key == key } }

    if (editingKey != null && existing == null) {
        Scaffold(topBar = { DSSheetTopBar(title = Word.app("Categorie nouă").written()) }) { padding ->
            DSErrorState(
                title = Word.app("Nu mai e aici").written(),
                message = Word.app("Poate a fost ștearsă. Închide și alege alta.").written(),
                onRetry = { sheet?.close() },
                modifier = Modifier.fillMaxSize().padding(padding),
            )
        }
        return
    }

    val baseline = remember(existing?.key, locks) { CustomCategoryDraft.from(existing, locks) }
    val sectionCount = remember(existing?.key, snap) {
        existing?.let { tpl -> snap.all(Tables.assets).count { it.templateKey == tpl.key } } ?: 0
    }
    CustomCategoryEditor(
        existing = existing,
        baseline = baseline,
        sectionCount = sectionCount,
        onSaved = { savedKey ->
            onSaved(savedKey)
            sheet?.close()
        },
        onDeleted = { sheet?.close() },
    )
}

@Composable
private fun CustomCategoryEditor(
    existing: CategoryTemplate?,
    baseline: CustomCategoryDraft,
    sectionCount: Int,
    onSaved: (String) -> Unit,
    onDeleted: () -> Unit,
) {
    val binder = LocalOpenBinder.current
    val graph = LocalAppGraph.current
    val session = LocalUnlockSession.current
    val scope = rememberCoroutineScope()
    var draft by rememberDraft(existing?.key) { baseline }
    var revealAttempt by remember { mutableIntStateOf(0) }
    val saves = rememberFormSaves<String>(existing?.key)
    val deletes = rememberFormSaves<Unit>(existing?.key)
    // What the change would pause read, or Face ID asked, before the save: the button waits for it.
    var preparing by remember { mutableStateOf(false) }
    val isSaving = preparing || saves.isSaving || deletes.isSaving
    // What the form says after a save, and what it asks before one, come back with it too.
    var saveError by rememberDraft<String?>(existing?.key) { null }
    var pendingEffects by rememberDraft<TemplateStore.SwitchEffects?>(existing?.key) { null }
    var confirmDelete by rememberDraft(existing?.key) { false }

    saves.Outcome { outcome -> outcome.handled(onSaved) { saveError = it } }
    deletes.Outcome { outcome -> outcome.handled({ onDeleted() }) { saveError = it } }

    // Saves the category as the form shows it now: Face ID first when its lock is turned off, then
    // once, away from the main thread.
    fun executeSave(changingDeadlines: Boolean) {
        if (!draft.canSave || isSaving) {
            if (!draft.canSave) revealAttempt += 1
            return
        }
        saveError = null
        val shown = draft
        val wasSensitive = baseline.isSensitive
        preparing = true
        scope.launch {
            val failed = saves.saveAfterFaceId(
                binder,
                lowering = { resolveLockLowering(existing, wasSensitive, shown.isSensitive, session) },
            ) { lowered ->
                persistCustomCategory(binder, graph, existing, wasSensitive, shown, changingDeadlines, lowered)
            }
            preparing = false
            failed?.let { saveError = SaveFailureWording.message(it, formKept = true) }
        }
    }

    fun onSubmitTap() {
        if (!draft.canSave || isSaving) {
            if (!draft.canSave) revealAttempt += 1
            return
        }
        val edited = existing?.takeIf { !it.isBuiltIn }
        if (edited == null) return executeSave(false)
        // What the change would pause or bring back is read from the store away from the main thread;
        // the form holds as it saves meanwhile, and asks before saving when there is something to say.
        preparing = true
        val switches = draft.switches
        scope.launch {
            val read = runCatching { withContext(Dispatchers.IO) { binder.templates.effects(switches, edited) } }
            preparing = false
            read.onSuccess { effects -> if (effects.isEmpty) executeSave(false) else pendingEffects = effects }
                .onFailure { saveError = SaveFailureWording.message(it, formKept = true) }
        }
    }

    DSDiscardGuard(hasChanges = draft.hasChangesFrom(baseline) && !isSaving)
    SwitchEffectsDialog(pendingEffects, onDismiss = { pendingEffects = null }) { change ->
        pendingEffects = null
        executeSave(change)
    }
    DeleteCategoryDialog(confirmDelete, onDismiss = { confirmDelete = false }) {
        confirmDelete = false
        existing?.let { deletes.deleting(binder, it) }
    }

    val title = existing?.name?.takeIf { it.isNotBlank() } ?: Word.app("Categorie nouă").written()
    Scaffold(topBar = { DSSheetTopBar(title = title) }) { padding ->
        CustomCategoryBody(
            draft, existing, sectionCount, revealAttempt, isSaving, saveError,
            Modifier.fillMaxSize().padding(padding),
            onDraftChange = { draft = it },
            onSave = ::onSubmitTap,
            onRequestDelete = { confirmDelete = true },
        )
    }
}

@Suppress("LongParameterList")
@Composable
private fun CustomCategoryBody(
    draft: CustomCategoryDraft,
    existing: CategoryTemplate?,
    sectionCount: Int,
    revealAttempt: Int,
    isSaving: Boolean,
    saveError: String?,
    modifier: Modifier,
    onDraftChange: (CustomCategoryDraft) -> Unit,
    onSave: () -> Unit,
    onRequestDelete: () -> Unit,
) {
    val isBuiltIn = existing?.isBuiltIn == true
    DSPinnedActionScaffold(
        modifier = modifier,
        action = {
            DSPrimaryButton(
                title = Word.app("Salvează").written(),
                onClick = onSave,
                enabled = !isSaving,
                modifier = Modifier.fillMaxWidth(),
            )
        },
    ) { innerPadding ->
        DSRevealsValidation(reveal = DSValidationReveal(revealAttempt)) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(innerPadding)
                    .padding(horizontal = DSSpace.m, vertical = DSSpace.m)
                    .dsReadableWidth(),
                verticalArrangement = Arrangement.spacedBy(DSSpace.m),
            ) {
                saveError?.let { DSNotice(kind = DSNoticeKind.ERROR, title = it) }
                if (!isBuiltIn) {
                    DSTextField(
                        title = Word.app("Cum se numește").written(),
                        value = draft.name,
                        onValueChange = { onDraftChange(draft.copy(name = it)) },
                        validation = if (draft.name.isBlank()) DSValidation.requiredMissing else DSValidation.Valid,
                        placeholder = Word.app("Nume, număr, piesă, meseriaș…").written(),
                    )
                    CategoryAppearanceSection(
                        draft,
                        showsTintPicker = OFFERS_A_TINT && existing == null,
                        onDraftChange = onDraftChange,
                    )
                    CategorySwitchesSection(draft, onDraftChange)
                    CategoryCustomFieldsSection(draft, onDraftChange)
                }
                ProtectionCard(draft = draft, onDraftChange = onDraftChange)
                if (existing != null) {
                    CategoryDeleteCard(isBuiltIn = isBuiltIn, sectionCount = sectionCount, onDelete = onRequestDelete)
                }
            }
        }
    }
}

@Composable
private fun ProtectionCard(draft: CustomCategoryDraft, onDraftChange: (CustomCategoryDraft) -> Unit) {
    val unlockLabel = LockedWording.deviceUnlock
    DSCard {
        DSToggleField(
            title = Word.app("Protecție").written(),
            isOn = draft.isSensitive,
            onToggle = { onDraftChange(draft.copy(isSensitive = it)) },
            footnote = unlockLabel,
        )
    }
}

@Composable
private fun CategoryDeleteCard(isBuiltIn: Boolean, sectionCount: Int, onDelete: () -> Unit) {
    if (isBuiltIn) {
        DSCard {
            DSText(
                text = Word.app(
                    "Categoriile incluse nu se pot șterge, dar le poți ascunde de pe ecranul principal.",
                ).written(),
                style = DSTextStyle.FOOTNOTE,
            )
        }
    } else if (sectionCount > 0) {
        DSCard {
            DSText(
                text = Word.app(
                    "Categoria are încă %lld secțiuni. Mută-le sau șterge-le mai întâi.",
                    Word.count(sectionCount),
                ).written(),
                style = DSTextStyle.FOOTNOTE,
            )
        }
    } else {
        DSSecondaryButton(
            title = Word.app("Șterge categoria").written(),
            onClick = onDelete,
            role = DSButtonRole.DESTRUCTIVE,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun SwitchEffectsDialog(
    effects: TemplateStore.SwitchEffects?,
    onDismiss: () -> Unit,
    onConfirm: (changingDeadlines: Boolean) -> Unit,
) {
    val message = if (effects != null && effects.pausing.isNotEmpty()) {
        Word.app(
            "Revizia e încă programată la %@. O pun pe pauză? O pornești din nou oricând.",
            Word.text(effects.pausing.first().title),
        ).written()
    } else if (effects != null && effects.resuming.isNotEmpty()) {
        Word.app(
            "Revizia e pe pauză la %@. O pornesc din nou?",
            Word.text(effects.resuming.first().title),
        ).written()
    } else {
        Word.app("Schimbă ce ține minte categoria.").written()
    }
    DSDialog(
        visible = effects != null,
        title = Word.app("Schimbă ce ține minte categoria.").written(),
        message = message,
        confirmTitle = Word.app("Da, schimbă-le").written(),
        dismissTitle = Word.app("Lasă-le pe pauză").written(),
        onConfirm = { onConfirm(true) },
        onDismissRequest = onDismiss,
    )
}

@Composable
private fun DeleteCategoryDialog(visible: Boolean, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    DSDialog(
        visible = visible,
        title = Word.app("Șterge categoria").written(),
        confirmTitle = Word.app("Șterge categoria").written(),
        dismissTitle = Word.app("Renunță").written(),
        role = DSButtonRole.DESTRUCTIVE,
        onConfirm = onConfirm,
        onDismissRequest = onDismiss,
    )
}

@Suppress("LongParameterList")
/** A save's outcome on the form: [onDone] with what was saved, else why it didn't work ([onFailure]). */
private fun <T> FormOutcome<T>.handled(onDone: (T) -> Unit, onFailure: (String) -> Unit) = when (this) {
    is FormOutcome.Saved -> onDone(value)
    is FormOutcome.Refused -> onFailure(SaveFailureWording.message(reason, formKept = true))
}

/**
 * Asks Face ID when the save turns a lock off ([lowering]), then runs [save] with its answer, once, away
 * from the main thread: why it can't save, when Face ID didn't confirm.
 */
private suspend fun FormSaves<String>.saveAfterFaceId(
    binder: OpenBinder,
    lowering: suspend () -> LockLowering?,
    save: (LockLowering?) -> String,
): Throwable? {
    val confirmed = runCatching { lowering() }.getOrElse { return it }
    run(binder, save = { save(confirmed) }, keep = { it })
    return null
}

/** Deletes [target], once, away from the main thread, with its „Anulează”. */
private fun FormSaves<Unit>.deleting(binder: OpenBinder, target: CategoryTemplate) = run(
    binder,
    save = { binder.templates.delete(target) },
    toast = { receipt -> undoToast(target.name, receipt) },
    keep = {},
)

private suspend fun resolveLockLowering(
    existing: CategoryTemplate?,
    wasSensitive: Boolean,
    nextSensitive: Boolean,
    session: UnlockSession,
): LockLowering? {
    if (existing == null || !wasSensitive || nextSensitive) return null
    val reason = Word.app("Protecția a rămas pornită. Ca s-o oprești, confirmă că ești tu.").written()
    return session.confirmLowering(reason) ?: throw IllegalStateException(reason)
}

@Suppress("LongParameterList")
private fun persistCustomCategory(
    binder: OpenBinder,
    graph: AppGraph,
    existing: CategoryTemplate?,
    wasSensitive: Boolean,
    draft: CustomCategoryDraft,
    changingDeadlines: Boolean,
    lowering: LockLowering?,
): String {
    val extraSection = draft.buildExtraSection()
    if (existing == null) {
        val made = binder.templates.createCustom(
            name = draft.name.trim(),
            symbol = draft.symbolSystemName,
            switches = draft.switches,
            tint = draft.tintRaw,
            isSensitive = draft.isSensitive,
            ownFields = OwnFields(extraSection),
        )
        return made.key
    }
    if (!existing.isBuiltIn) {
        binder.templates.editCustom(
            template = existing,
            name = draft.name.trim(),
            symbol = draft.symbolSystemName,
            switches = draft.switches,
            changingDeadlines = changingDeadlines,
            order = graph.boxOrder,
            ownFields = OwnFields(extraSection),
        )
    }
    if (draft.isSensitive != wasSensitive) {
        binder.templates.setSensitive(existing, draft.isSensitive, lowering)
    }
    return existing.key
}

/**
 * Whether a new category of one's own offers a colour. The iPhone's form has none: every category of
 * one's own is the catalog's grey ([TemplateStore.DEFAULT_TINT]), and Android does what the iPhone
 * does. The picker this switch drew first is kept off as the way back.
 */
private const val OFFERS_A_TINT = false
