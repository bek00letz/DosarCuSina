package com.ar.dosarcusina.ui.upcoming

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.app.drafts.FormDrafts
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.archive.v3.ReminderProfile
import com.ar.dosarcusina.core.deadlines.defaultProfile
import com.ar.dosarcusina.core.urgency.DuePrecision
import com.ar.dosarcusina.core.values.RecurrenceInterval
import com.ar.dosarcusina.core.wording.DayCount
import com.ar.dosarcusina.core.wording.DueWording
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.UndoReceipt
import com.ar.dosarcusina.store.examples.ExampleSectionQuestion
import com.ar.dosarcusina.store.obligations.DeadlineCategory
import com.ar.dosarcusina.store.obligations.DeadlineChoice
import com.ar.dosarcusina.store.obligations.DeadlineEdit
import com.ar.dosarcusina.store.obligations.DeadlineReminders
import com.ar.dosarcusina.store.obligations.ObligationActions
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.ui.drafts.DeadlineEditKept
import com.ar.dosarcusina.ui.drafts.FormDraft
import com.ar.dosarcusina.ui.drafts.FormDraftColumn
import com.ar.dosarcusina.ui.drafts.KeepsDraft
import com.ar.dosarcusina.ui.drafts.rememberFormDraft
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSCenteredScroll
import com.ar.dosarcusina.ui.ds.DSCheckRow
import com.ar.dosarcusina.ui.ds.DSChoiceField
import com.ar.dosarcusina.ui.ds.DSCompactButton
import com.ar.dosarcusina.ui.ds.DSDateField
import com.ar.dosarcusina.ui.ds.DSDelayedProgress
import com.ar.dosarcusina.ui.ds.DSDiscardGuard
import com.ar.dosarcusina.ui.ds.DSExamplePrompt
import com.ar.dosarcusina.ui.ds.DSLinkButton
import com.ar.dosarcusina.ui.ds.DSNotice
import com.ar.dosarcusina.ui.ds.DSNoticeKind
import com.ar.dosarcusina.ui.ds.DSPinnedActionScaffold
import com.ar.dosarcusina.ui.ds.DSPrimaryButton
import com.ar.dosarcusina.ui.ds.DSReminderTimeField
import com.ar.dosarcusina.ui.ds.DSRepeatField
import com.ar.dosarcusina.ui.ds.DSRevealsValidation
import com.ar.dosarcusina.ui.ds.DSSheetTopBar
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSStepsStepper
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextField
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSValidation
import com.ar.dosarcusina.ui.ds.DSValidationReveal
import com.ar.dosarcusina.ui.ds.LocalToday
import com.ar.dosarcusina.ui.ds.RepeatChoice
import com.ar.dosarcusina.ui.shell.FormOutcome
import com.ar.dosarcusina.ui.shell.LocalAppGraph
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.rememberBinderView
import com.ar.dosarcusina.ui.shell.rememberDraft
import com.ar.dosarcusina.ui.shell.rememberFormSaves
import com.ar.dosarcusina.ui.shell.undoToast
import java.util.UUID

private const val DEFAULT_CUSTOM_LEAD_DAYS = 10

/**
 * Sheet editing one deadline's name & importance (only when [Obligation.isPersonsOwn]), due day,
 * repeat rule, reminder lead days, follow-up, and own reminder time via [ObligationActions.edit].
 */
@Composable
fun DeadlineEditSheet(obligationId: UUID, onDismiss: () -> Unit) {
    val (snap, _) = rememberBinderView()
    val obligation = remember(snap, obligationId) {
        snap.all(Tables.obligations).firstOrNull { it.id == obligationId }
    } ?: return
    LoadedDeadlineEditSheet(snap = snap, obligation = obligation, onDismiss = onDismiss)
}

/** Where the sheet's draft is kept; none for an example's deadline. */
private fun editDraftKey(obligation: Obligation): FormDrafts.Key? =
    FormDrafts.Key(FormDrafts.Form.DEADLINE_EDIT, obligation.id).takeUnless { obligation.isExample }

@Composable
private fun LoadedDeadlineEditSheet(
    snap: BinderSnapshot,
    obligation: Obligation,
    onDismiss: () -> Unit,
) {
    val binder = LocalOpenBinder.current
    val graph = LocalAppGraph.current
    val zone = LocalToday.current.zone
    val usualMinute = remember(graph) { UpcomingSnapshotBuilder.usualReminderMinute(graph.preferences) }

    // What the sheet opened with, kept as long as it is up, like the draft: a save elsewhere meanwhile
    // (another device, a reminder) never moves it, so only what the person changed here is written
    // (`ObligationActions.edit` lays each changed part over what is stored then).
    var start by rememberDraft(obligation.id) { DeadlineEdit.of(snap, obligation, zone) }
    val restorable = remember(snap, obligation) { DeadlineReminders.restorable(snap, obligation) }
    // How exactly its day is known: a month-only one (a first-aid kit) is picked and said as its month.
    val precision = remember(snap, obligation) { DeadlineCategory.duePrecision(snap, obligation) }
    var draft by rememberDraft(obligation.id) { start }
    var reveal by remember { mutableStateOf(DSValidationReveal()) }
    val kept = rememberFormDraft(editDraftKey(obligation), DeadlineEditKept.codec)
    val putBack: (DeadlineEditKept) -> Unit = { back ->
        val over = back.puttingBack(opened = DeadlineEdit.of(snap, obligation, zone))
        start = over.start
        draft = over.edit
    }
    KeepsDraft(kept, FormDraft.Shown(DeadlineEditKept(draft, start), draft != start, { it.kept() }, putBack))
    val saves = rememberFormSaves<Unit>(obligation.id)
    // What the form says after a save (a question, why it failed) comes back with it too.
    var failure by rememberDraft<String?>(obligation.id) { null }
    var exampleQuestion by rememberDraft<ExampleSectionQuestion?>(obligation.id) { null }
    val isSaving = saves.isSaving

    saves.Outcome { outcome ->
        when (val err = (outcome as? FormOutcome.Refused)?.reason) {
            null -> onDismiss()
            is ExampleSectionQuestion -> exampleQuestion = err
            else -> failure = SaveFailureWording.message(err, formKept = true)
        }
    }

    val permissionGate = rememberReminderPermissionGate()
    // Saves the edit as the sheet shows it now: once, away from the main thread.
    val commit: () -> Unit = commit@{
        if (saves.isSaving) return@commit
        failure = null
        val edited = draft
        val from = start
        saves.run(
            binder,
            save = { EditSaved(binder.obligations.edit(obligation, edited, from)) },
            toast = { saved -> saved.receipt?.let { undoToast(editedToast(edited, from, precision), it) } },
            keep = {},
            ended = { saved -> if (saved) kept.finish() },
        )
    }
    val saveEdit: () -> Unit = saveEdit@{
        if (saves.isSaving) return@saveEdit
        if (!draft.canSave) {
            reveal = reveal.revealed()
        } else {
            // The first save that adds or changes reminders explains the notification question first;
            // an edit that leaves them as they were saves at once.
            permissionGate.beforeSaving(reminds = draft.changesReminders(start), save = commit)
        }
    }

    ReminderPermissionExplanation(permissionGate)
    DSDiscardGuard(hasChanges = draft != start && !isSaving)
    DSExamplePrompt(question = exampleQuestion, onDismiss = { exampleQuestion = null }, onKeep = saveEdit)

    Column(modifier = Modifier.fillMaxSize()) {
        DSSheetTopBar(title = Word.app("Editează termenul").written())
        DeadlineEditBody(
            draft, start, kept, { draft = it }, restorable, precision, usualMinute, reveal, isSaving, failure, saveEdit,
        )
    }
}

@Composable
private fun DeadlineEditBody(
    draft: DeadlineEdit,
    start: DeadlineEdit,
    kept: FormDraft<*>,
    onDraftChange: (DeadlineEdit) -> Unit,
    restorable: ReminderProfile?,
    precision: DuePrecision,
    usualMinute: Int,
    reveal: DSValidationReveal,
    isSaving: Boolean,
    failure: String?,
    onSave: () -> Unit,
) {
    DSPinnedActionScaffold(
        action = {
            DSPrimaryButton(
                title = Word.app("Salvează").written(),
                onClick = onSave,
                enabled = !isSaving && draft != start,
            )
        },
    ) { padding ->
        DSRevealsValidation(reveal) {
            DSCenteredScroll(modifier = Modifier.padding(padding)) {
                FormDraftColumn(kept, Modifier.fillMaxWidth().padding(DSSpace.m)) {
                    failure?.let { DSNotice(DSNoticeKind.ERROR, it) }
                    IdentityAndScheduleCard(draft = draft, precision = precision, onDraftChange = onDraftChange)
                    ReminderPermissionNotice()
                    RemindersEditCard(draft, onDraftChange, restorable, precision, usualMinute)
                    if (isSaving) DSDelayedProgress()
                }
            }
        }
    }
}

@Composable
private fun IdentityAndScheduleCard(
    draft: DeadlineEdit,
    precision: DuePrecision,
    onDraftChange: (DeadlineEdit) -> Unit,
) {
    DSCard {
        Column(verticalArrangement = Arrangement.spacedBy(DSSpace.m)) {
            if (draft.isPersonsOwn) {
                DSTextField(
                    title = Word.app("Ce termen").written(),
                    value = draft.title,
                    onValueChange = { onDraftChange(draft.copy(title = it)) },
                    validation = if (draft.title.isBlank()) {
                        DSValidation.Invalid(Word.app("Scrie ce trebuie făcut, apoi salvează.").written())
                    } else {
                        DSValidation.Valid
                    },
                )
            }
            val currentImportance = draft.importance
            if (draft.offersImportance && currentImportance != null) {
                DSChoiceField(
                    title = Word.app("Cât de important e").written(),
                    options = DeadlineChoice.Importance.entries,
                    optionTitle = ::deadlineImportanceTitle,
                    selection = currentImportance,
                    onChoose = { picked -> picked?.let { onDraftChange(draft.choosing(it)) } },
                    footnote = DueWording.consequence(currentImportance.kind.defaultProfile.consequence),
                )
            }
            DSDateField(
                title = if (precision == DuePrecision.MONTH) {
                    Word.app("Luna").written()
                } else {
                    Word.app("Când e termenul").written()
                },
                day = draft.dueDay,
                onDayChange = { picked -> picked?.let { onDraftChange(draft.copy(dueDay = it)) } },
                isRequired = true,
                allowsClearing = false,
                precision = precision,
            )
            if (draft.offersRepeat) {
                val repeatChoice = RepeatChoice.fromRule(draft.recurrence) ?: RepeatChoice.NEVER
                DSRepeatField(
                    choice = repeatChoice,
                    onChoiceChange = { next -> onDraftChange(draft.copy(recurrence = next.rule)) },
                )
            }
        }
    }
}

@Composable
private fun RemindersEditCard(
    draft: DeadlineEdit,
    onDraftChange: (DeadlineEdit) -> Unit,
    restorable: ReminderProfile?,
    precision: DuePrecision,
    usualMinute: Int,
) {
    var addingCustomDay by remember { mutableStateOf(false) }
    var customDays by remember { mutableIntStateOf(DEFAULT_CUSTOM_LEAD_DAYS) }
    var restoredNote by remember { mutableStateOf<String?>(null) }

    DSCard {
        Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
            DSText(Word.app("Când te anunț").written(), DSTextStyle.HEADLINE)
            ReminderPreset.rows(draft.reminders.leadDays).forEach { day ->
                DSCheckRow(
                    title = ReminderWording.rowTitle(day, precision),
                    isOn = day in draft.reminders.leadDays,
                    onToggle = {
                        val updated = ReminderPreset.toggling(day, draft.reminders.leadDays)
                        onDraftChange(draft.copy(reminders = updatingProfile(draft.reminders, leadDays = updated)))
                    },
                )
            }
            CustomLeadDaySection(
                isOpen = addingCustomDay,
                customDays = customDays,
                onToggleOpen = { addingCustomDay = !addingCustomDay },
                onValueChange = { customDays = it },
                onAdd = {
                    val updated = (draft.reminders.leadDays + customDays).distinct().sortedDescending()
                    onDraftChange(draft.copy(reminders = updatingProfile(draft.reminders, leadDays = updated)))
                    addingCustomDay = false
                },
            )
            DSCheckRow(
                title = Word.app("Amintește-mi și a doua zi după termen").written(),
                isOn = draft.reminders.followUpAfterLapse,
                onToggle = { checked ->
                    onDraftChange(draft.copy(reminders = updatingProfile(draft.reminders, followUp = checked)))
                },
            )
            DSReminderTimeField(
                minuteOfDay = draft.reminderMinuteOfDay,
                onMinuteChange = { onDraftChange(draft.copy(reminderMinuteOfDay = it)) },
                usualMinuteOfDay = usualMinute,
                startsCollapsed = true,
            )
            if (restorable != null && draft.reminders != restorable) {
                DSLinkButton(
                    title = Word.app("Revino la cele obișnuite").written(),
                    onClick = {
                        onDraftChange(draft.copy(reminders = restorable))
                        restoredNote = ReminderWording.summary(restorable.leadDays, precision)
                    },
                )
            }
            restoredNote?.let {
                DSText(Word.app("Am pus la loc cele obișnuite. %@", Word.text(it)).written(), DSTextStyle.FOOTNOTE)
            }
        }
    }
}

@Composable
private fun CustomLeadDaySection(
    isOpen: Boolean,
    customDays: Int,
    onToggleOpen: () -> Unit,
    onValueChange: (Int) -> Unit,
    onAdd: () -> Unit,
) {
    if (!isOpen) {
        DSLinkButton(title = Word.app("Altă zi").written(), onClick = onToggleOpen)
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(DSSpace.s),
        ) {
            DSStepsStepper(
                value = customDays,
                onValueChange = onValueChange,
                range = ReminderPreset.customRange,
                unit = RecurrenceInterval.Unit.DAY,
                label = Word.app("Altă zi").written(),
                valueText = DayCount.phrase(customDays),
                modifier = Modifier.weight(1f),
            )
            DSCompactButton(title = Word.app("Adaugă").written(), onClick = onAdd)
        }
    }
}

private fun updatingProfile(
    profile: ReminderProfile,
    leadDays: List<Int> = profile.leadDays,
    followUp: Boolean = profile.followUpAfterLapse,
): ReminderProfile = ReminderProfile(
    leadDays = leadDays,
    consequence = profile.consequence,
    graceDays = profile.graceDays,
    followUpAfterLapse = followUp,
    travelMarginDays = profile.travelMarginDays,
)

/** What an edit's save gave: its undo, none when nothing changed. */
private class EditSaved(val receipt: UndoReceipt?)

/** The toast after an edit: the new day when it moved, else the deadline's name. */
private fun editedToast(edited: DeadlineEdit, start: DeadlineEdit, precision: DuePrecision): String =
    if (edited.dueDay != start.dueDay) {
        DueWording.rescheduled(edited.dueDay, precision)
    } else {
        Word.app("Am salvat „%@”.", Word.text(edited.title.trim())).written()
    }

internal fun deadlineImportanceTitle(importance: DeadlineChoice.Importance): String = when (importance) {
    DeadlineChoice.Importance.LEGAL -> Word.app("Obligatoriu prin lege").written()
    DeadlineChoice.Importance.MONEY -> Word.app("Ține de bani").written()
    DeadlineChoice.Importance.HEALTH -> Word.app("Ține de sănătate").written()
    DeadlineChoice.Importance.REMINDER -> Word.app("Doar să nu uit").written()
}
