package com.ar.dosarcusina.ui.add

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.app.drafts.FormDrafts
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.archive.v3.ObligationBlueprint
import com.ar.dosarcusina.catalog.RecurrenceEngine
import com.ar.dosarcusina.catalog.precision
import com.ar.dosarcusina.core.reminders.ReminderClock
import com.ar.dosarcusina.core.urgency.DuePrecision
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.examples.ExampleSectionQuestion
import com.ar.dosarcusina.store.obligations.DeadlineChoice
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.ui.drafts.DeadlineFormKept
import com.ar.dosarcusina.ui.drafts.FormDraft
import com.ar.dosarcusina.ui.drafts.FormDraftColumn
import com.ar.dosarcusina.ui.drafts.KeepsDraft
import com.ar.dosarcusina.ui.drafts.rememberFormDraft
import com.ar.dosarcusina.ui.ds.DSChoiceField
import com.ar.dosarcusina.ui.ds.DSDateField
import com.ar.dosarcusina.ui.ds.DSDiscardGuard
import com.ar.dosarcusina.ui.ds.DSErrorState
import com.ar.dosarcusina.ui.ds.DSExamplePrompt
import com.ar.dosarcusina.ui.ds.DSMultiChoiceField
import com.ar.dosarcusina.ui.ds.DSNotice
import com.ar.dosarcusina.ui.ds.DSNoticeKind
import com.ar.dosarcusina.ui.ds.DSPinnedActionScaffold
import com.ar.dosarcusina.ui.ds.DSPrimaryButton
import com.ar.dosarcusina.ui.ds.DSReminderTimeField
import com.ar.dosarcusina.ui.ds.DSRepeatField
import com.ar.dosarcusina.ui.ds.DSRevealsValidation
import com.ar.dosarcusina.ui.ds.DSSheetTopBar
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSTextField
import com.ar.dosarcusina.ui.ds.DSValidation
import com.ar.dosarcusina.ui.ds.DSValidationReveal
import com.ar.dosarcusina.ui.ds.LocalToday
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import com.ar.dosarcusina.ui.shell.FormOutcome
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.LocalScreenSheet
import com.ar.dosarcusina.ui.shell.rememberBinderView
import com.ar.dosarcusina.ui.shell.rememberDraft
import com.ar.dosarcusina.ui.shell.rememberFormSaves
import com.ar.dosarcusina.ui.upcoming.ReminderPermissionExplanation
import com.ar.dosarcusina.ui.upcoming.rememberReminderPermissionGate
import java.util.UUID

private sealed interface DeadlineChoiceOption {
    data class FromBlueprint(val blueprint: ObligationBlueprint) : DeadlineChoiceOption
    data object Own : DeadlineChoiceOption
}

/**
 * Adds a template or personal deadline onto [assetId]. Preserves the shell-sheet API expected by
 * [com.ar.dosarcusina.ui.shell].
 */
@Composable
fun DeadlineForm(assetId: UUID, onSaved: () -> Unit = {}) {
    val (snap, _) = rememberBinderView()
    val sheet = LocalScreenSheet.current
    val asset = snap.all(Tables.assets).firstOrNull { it.id == assetId }
    if (asset == null) {
        Scaffold(topBar = { DSSheetTopBar(title = Word.app("Termen").written()) }) { padding ->
            DSErrorState(
                title = Word.app("Secțiunea nu mai există").written(),
                message = Word.app("Secțiunea aleasă nu mai există. Alege alta.").written(),
                onRetry = { sheet?.close() },
                modifier = Modifier.fillMaxSize().padding(padding),
            )
        }
        return
    }
    val template = snap.all(Tables.templates).firstOrNull { it.key == asset.templateKey }
    var hasChanges by remember { mutableStateOf(false) }

    DSDiscardGuard(hasChanges = hasChanges)
    Scaffold(topBar = { DSSheetTopBar(title = Word.app("Termen").written()) }) { padding ->
        DeadlineFormContent(
            asset = asset,
            template = template,
            modifier = Modifier.fillMaxSize().padding(padding),
            onHasChanges = { hasChanges = it },
            onSaved = {
                onSaved()
                sheet?.close()
            },
        )
    }
}

/** Reusable body for creating a deadline on [asset], shared with [ManualAddFlow]. */
@Composable
internal fun DeadlineFormContent(
    asset: Asset,
    template: CategoryTemplate?,
    modifier: Modifier = Modifier,
    onHasChanges: (Boolean) -> Unit = {},
    onSaved: () -> Unit,
) {
    val binder = LocalOpenBinder.current
    val (snap, _) = rememberBinderView()
    val saves = rememberFormSaves<Unit>(asset.id)
    val today = LocalToday.current.day
    val values = asset.keptValues.value
    val available = remember(asset.pk, template, snap) { DeadlineDraft.availableBlueprints(snap, asset, template) }
    var draft by rememberDraft(asset.id) { DeadlineDraft.initial(available, values, today) }
    var revealAttempt by remember { mutableIntStateOf(0) }
    // What the form says after a save (a question, why it failed) comes back with it too.
    var saveError by rememberDraft<String?>(asset.id) { null }
    var exampleQuestion by rememberDraft<ExampleSectionQuestion?>(asset.id) { null }

    // Against the form as it opened: what the discard guard asks about and the draft keeps.
    val blank by rememberDraft(asset.id) { draft }
    val hasChanges = draft != blank
    val key = FormDrafts.Key(FormDrafts.Form.NEW_DEADLINE, asset.id).takeUnless { asset.isExample }
    val kept = rememberFormDraft(key, DeadlineFormKept.codec)
    KeepsDraft(
        kept,
        FormDraft.Shown(
            value = draft,
            hasChanges = hasChanges,
            kept = { DeadlineFormKept.kept(it) },
            putBack = { draft = it.offeredIn(available) },
        ),
    )
    LaunchedEffect(hasChanges) { onHasChanges(hasChanges) }
    val selectedBlueprint = available.firstOrNull { it.key == draft.blueprintKey }

    val permissionGate = rememberReminderPermissionGate()

    saves.Outcome { outcome ->
        when (val error = (outcome as? FormOutcome.Refused)?.reason) {
            null -> onSaved()
            is ExampleSectionQuestion -> exampleQuestion = error
            else -> saveError = SaveFailureWording.message(error, formKept = true)
        }
    }

    // Files the deadline as the form shows it now: once, away from the main thread.
    fun performSave() {
        if (saves.isSaving) return
        saveError = null
        val shown = draft
        val blueprint = selectedBlueprint
        saves.run(
            binder,
            save = { saveDeadline(binder, asset, shown, blueprint) },
            keep = {},
            ended = { saved -> if (saved) kept.finish() },
        )
    }

    // A deadline reminds: the first one saved explains the notification question first.
    fun submitSave() {
        if (!draft.canSave(selectedBlueprint, values, today)) {
            revealAttempt += 1
            return
        }
        if (saves.isSaving) return
        permissionGate.beforeSaving { performSave() }
    }

    ReminderPermissionExplanation(permissionGate)
    DSExamplePrompt(question = exampleQuestion, onDismiss = { exampleQuestion = null }, onKeep = { submitSave() })
    DeadlineScaffold(
        modifier = modifier,
        revealAttempt = revealAttempt,
        isSaving = saves.isSaving,
        saveError = saveError,
        available = available,
        selectedBlueprint = selectedBlueprint,
        draft = draft,
        kept = kept,
        values = values,
        today = today,
        onDraftChange = { draft = it },
        onSave = ::submitSave,
    )
}

@Suppress("LongParameterList")
@Composable
private fun DeadlineScaffold(
    modifier: Modifier,
    revealAttempt: Int,
    isSaving: Boolean,
    saveError: String?,
    available: List<ObligationBlueprint>,
    selectedBlueprint: ObligationBlueprint?,
    draft: DeadlineDraft,
    kept: FormDraft<*>,
    values: FieldValues,
    today: CalendarDay,
    onDraftChange: (DeadlineDraft) -> Unit,
    onSave: () -> Unit,
) {
    DSPinnedActionScaffold(
        modifier = modifier,
        action = {
            DSPrimaryButton(
                title = Word.app("Salvează termenul").written(),
                onClick = onSave,
                enabled = !isSaving,
                modifier = Modifier.fillMaxWidth(),
            )
        },
    ) { innerPadding ->
        DSRevealsValidation(reveal = DSValidationReveal(revealAttempt)) {
            FormDraftColumn(
                draft = kept,
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(innerPadding)
                    .padding(horizontal = DSSpace.m, vertical = DSSpace.m)
                    .dsReadableWidth(),
            ) {
                saveError?.let { msg -> DSNotice(kind = DSNoticeKind.ERROR, title = msg) }
                if (available.isNotEmpty()) {
                    BlueprintSelector(available, selectedBlueprint) { bp ->
                        onDraftChange(draft.selectingBlueprint(bp, values, today))
                    }
                }
                DeadlineBodyFields(draft, selectedBlueprint, values, today, onDraftChange)
            }
        }
    }
}

private fun saveDeadline(
    binder: OpenBinder,
    asset: Asset,
    draft: DeadlineDraft,
    selectedBlueprint: ObligationBlueprint?,
) {
    if (selectedBlueprint != null) {
        binder.obligations.create(
            blueprint = selectedBlueprint,
            asset = asset,
            firstDue = draft.dueDay,
            reminderMinuteOfDay = draft.reminderMinuteOfDay,
        )
    } else {
        binder.obligations.create(
            title = draft.title.trim(),
            kind = draft.importance.kind,
            dueDay = requireNotNull(draft.dueDay),
            asset = asset,
            recurrence = draft.repeatChoice.rule,
            reminders = draft.reminders,
            reminderMinuteOfDay = draft.reminderMinuteOfDay,
        )
    }
}

@Composable
private fun BlueprintSelector(
    available: List<ObligationBlueprint>,
    selected: ObligationBlueprint?,
    onSelect: (ObligationBlueprint?) -> Unit,
) {
    val options: List<DeadlineChoiceOption> =
        available.map { DeadlineChoiceOption.FromBlueprint(it) } + DeadlineChoiceOption.Own
    val current: DeadlineChoiceOption =
        selected?.let { DeadlineChoiceOption.FromBlueprint(it) } ?: DeadlineChoiceOption.Own
    DSChoiceField(
        title = Word.app("Ce termen").written(),
        options = options,
        optionTitle = { opt ->
            when (opt) {
                is DeadlineChoiceOption.FromBlueprint -> opt.blueprint.title
                DeadlineChoiceOption.Own -> Word.app("Alt termen").written()
            }
        },
        selection = current,
        onChoose = { opt -> onSelect((opt as? DeadlineChoiceOption.FromBlueprint)?.blueprint) },
    )
}

@Composable
private fun DeadlineBodyFields(
    draft: DeadlineDraft,
    selectedBlueprint: ObligationBlueprint?,
    values: FieldValues,
    today: CalendarDay,
    onDraftChange: (DeadlineDraft) -> Unit,
) {
    val profile = draft.effectiveReminders(selectedBlueprint, values)
    if (selectedBlueprint == null) {
        DSTextField(
            title = Word.app("Nume").written(),
            value = draft.title,
            onValueChange = { onDraftChange(draft.copy(title = it)) },
            validation = if (draft.title.isBlank()) DSValidation.requiredMissing else DSValidation.Valid,
            placeholder = Word.app("ITP, o asigurare, un vaccin, o plată.").written(),
        )
    }
    val autoDueKnown = selectedBlueprint != null && RecurrenceEngine.firstDue(selectedBlueprint, values, today) != null
    // How exactly the chosen deadline's day is known: a month-only one (a first-aid kit) is picked as a month.
    val precision = selectedBlueprint?.precision ?: DuePrecision.DAY
    DSDateField(
        title = if (precision == DuePrecision.MONTH) Word.app("Luna").written() else Word.app("Data").written(),
        day = draft.dueDay,
        onDayChange = { onDraftChange(draft.copy(dueDay = it)) },
        isRequired = !autoDueKnown,
        urgencyRule = profile.rule.reading(precision).urgencyRule,
        precision = precision,
    )
    if (selectedBlueprint == null) {
        OwnDeadlineFields(draft = draft, onDraftChange = onDraftChange)
    }
    DSReminderTimeField(
        minuteOfDay = draft.reminderMinuteOfDay,
        onMinuteChange = { onDraftChange(draft.copy(reminderMinuteOfDay = it)) },
        usualMinuteOfDay = ReminderClock.DEFAULT_MINUTE_OF_DAY,
    )
}

@Composable
private fun OwnDeadlineFields(
    draft: DeadlineDraft,
    onDraftChange: (DeadlineDraft) -> Unit,
) {
    DSRepeatField(
        choice = draft.repeatChoice,
        onChoiceChange = { onDraftChange(draft.copy(repeatChoice = it)) },
    )
    DSChoiceField(
        title = Word.app("Cât de important e").written(),
        options = DeadlineChoice.Importance.entries,
        optionTitle = ImportanceWording::label,
        selection = draft.importance,
        onChoose = { next -> if (next != null) onDraftChange(draft.changingImportance(next)) },
    )
    val rule = draft.reminders.rule
    val anchor = ReminderWording.Anchor.of(rule)
    DSMultiChoiceField(
        title = Word.app("Când te anunț").written(),
        options = ReminderPreset.rows(draft.reminders.leadDays),
        optionTitle = { days -> ReminderWording.rowTitle(days, anchor) },
        selection = draft.reminders.leadDays.toSet(),
        onSelectionChange = { nextSet ->
            val current = draft.reminders.leadDays.toSet()
            val changed = (nextSet - current).firstOrNull() ?: (current - nextSet).firstOrNull()
            if (changed != null) onDraftChange(draft.togglingLeadDay(changed))
        },
        footnote = ReminderWording.sentence(rule),
    )
}
