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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.schema.CategoryTemplate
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
import com.ar.dosarcusina.ui.shell.DSDialog
import com.ar.dosarcusina.ui.shell.LocalAppGraph
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.LocalScreenSheet
import com.ar.dosarcusina.ui.shell.handled
import com.ar.dosarcusina.ui.shell.rememberBinderView
import com.ar.dosarcusina.ui.shell.rememberDraft
import com.ar.dosarcusina.ui.shell.rememberFormSaves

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

    // The category as the sheet opened stays with the draft: "changed" and whether it was locked are what
    // the person saw.
    val baseline by rememberDraft(existing?.key) { CustomCategoryDraft.from(existing, locks) }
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
    val saving = remember(binder, scope, saves, deletes) {
        CustomCategorySaving(binder, graph, session, scope, saves, deletes)
    }
    val isSaving = saving.isSaving
    // What the form says after a save, and what it asks before one, come back with it too.
    var saveError by rememberDraft<String?>(existing?.key) { null }
    var pendingEffects by rememberDraft<TemplateStore.SwitchEffects?>(existing?.key) { null }
    var confirmDelete by rememberDraft(existing?.key) { false }

    saves.Outcome { outcome -> outcome.handled(onSaved) { saveError = it } }
    deletes.Outcome { outcome -> outcome.handled({ onDeleted() }) { saveError = it } }

    // Whether the form can save now: a refusal shows what is missing, a save under way does nothing.
    fun ready(): Boolean {
        if (!draft.canSave) revealAttempt += 1
        return draft.canSave && !isSaving
    }

    fun onSubmitTap() {
        if (!ready()) return
        saveError = null
        saving.submit(existing, baseline.isSensitive, draft, ask = { pendingEffects = it }) { saveError = it }
    }

    fun executeSave(changingDeadlines: Boolean) {
        if (!ready()) return
        saveError = null
        saving.save(existing, baseline.isSensitive, draft, changingDeadlines) { saveError = it }
    }

    DSDiscardGuard(hasChanges = draft.hasChangesFrom(baseline) && !isSaving)
    SwitchEffectsDialog(pendingEffects, onDismiss = { pendingEffects = null }) { change ->
        pendingEffects = null
        executeSave(change)
    }
    DeleteCategoryDialog(confirmDelete, onDismiss = { confirmDelete = false }) {
        confirmDelete = false
        existing?.let(saving::delete)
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

/**
 * Whether a new category of one's own offers a colour. The iPhone's form has none: every category of
 * one's own is the catalog's grey ([TemplateStore.DEFAULT_TINT]), and Android does what the iPhone
 * does. The picker this switch drew first is kept off as the way back.
 */
private const val OFFERS_A_TINT = false
