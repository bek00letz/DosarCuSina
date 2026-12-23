package com.ar.dosarcusina.ui.upcoming

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.core.wording.formattedCompact
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.UndoReceipt
import com.ar.dosarcusina.store.examples.ExampleSectionQuestion
import com.ar.dosarcusina.store.history.HistoryActions
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.HistoryEntry
import com.ar.dosarcusina.ui.dosar.DosarSnapshotQueries
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSCenteredScroll
import com.ar.dosarcusina.ui.ds.DSDateField
import com.ar.dosarcusina.ui.ds.DSDelayedProgress
import com.ar.dosarcusina.ui.ds.DSDiscardGuard
import com.ar.dosarcusina.ui.ds.DSEmptyState
import com.ar.dosarcusina.ui.ds.DSExamplePrompt
import com.ar.dosarcusina.ui.ds.DSNotice
import com.ar.dosarcusina.ui.ds.DSNoticeKind
import com.ar.dosarcusina.ui.ds.DSPinnedActionScaffold
import com.ar.dosarcusina.ui.ds.DSPrimaryButton
import com.ar.dosarcusina.ui.ds.DSReadOnlyValueRow
import com.ar.dosarcusina.ui.ds.DSSheetTopBar
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSTextField
import com.ar.dosarcusina.ui.ds.LocalToday
import com.ar.dosarcusina.ui.shell.FormOutcome
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.LocalScreenSheet
import com.ar.dosarcusina.ui.shell.RouteLock
import com.ar.dosarcusina.ui.shell.RouteLockGate
import com.ar.dosarcusina.ui.shell.UnnamedLock
import com.ar.dosarcusina.ui.shell.rememberBinderView
import com.ar.dosarcusina.ui.shell.rememberDraft
import com.ar.dosarcusina.ui.shell.rememberFormSaves
import com.ar.dosarcusina.ui.shell.undoToast
import java.time.ZoneId
import java.util.UUID

/**
 * Adds a dated note to a section's Istoric ([assetId]) or edits the note on an existing
 * [HistoryEntry] ([entryId]). Preserves exact constructor parameters across the shell contract.
 */
@Composable
fun HistoryNoteSheet(entryId: UUID? = null, assetId: UUID? = null, onSaved: () -> Unit = {}) {
    val sheet = LocalScreenSheet.current
    val (snap, _) = rememberBinderView()
    val entry = remember(snap, entryId) {
        entryId?.let { id -> snap.all(Tables.history).firstOrNull { it.id == id } }
    }
    val asset = remember(snap, assetId, entry) {
        val entryAssetPk = entry?.asset
        when {
            assetId != null -> snap.all(Tables.assets).firstOrNull { it.id == assetId }
            entryAssetPk != null -> snap.row(Tables.assets, entryAssetPk)
            else -> null
        }
    }
    val isMissing = (entryId != null && entry == null) || (entryId == null && asset == null)
    if (isMissing) {
        MissingHistoryTarget(onClose = { sheet?.close?.invoke() ?: onSaved() })
        return
    }
    // Behind its record's own lock wherever it opens (Urmează's toast is open): its section's, else
    // its deadline's; a section's dated note behind that section's.
    val lock = remember(snap, entry, asset) {
        when {
            entry != null -> DosarSnapshotQueries.routeLockFor(entry, snap)
            asset != null -> RouteLock.Section(asset.id)
            else -> RouteLock.UnknownSection
        }
    }
    val close: () -> Unit = { sheet?.close?.invoke() ?: onSaved() }
    RouteLockGate(lock = lock, inSheet = true, onClose = close, unnamed = UnnamedLock.SECTION) {
        LoadedHistoryNoteSheet(entry = entry, asset = asset, onSaved = onSaved)
    }
}

@Composable
private fun LoadedHistoryNoteSheet(
    entry: HistoryEntry?,
    asset: Asset?,
    onSaved: () -> Unit,
) {
    val binder = LocalOpenBinder.current
    val sheet = LocalScreenSheet.current
    val zone = LocalToday.current.zone
    val isEditing = entry != null
    // The note and the day as the sheet opened stay with the draft: "changed" is from what the person saw.
    val initialNote by rememberDraft(entry?.id, asset?.id) { entry?.note.orEmpty() }
    val today = LocalToday.current.day
    val openedOn by rememberDraft(entry?.id, asset?.id) { today }

    var note by rememberDraft(entry?.id, asset?.id) { initialNote }
    var day by rememberDraft(entry?.id, asset?.id) { openedOn }
    val saves = rememberFormSaves<Unit>(entry?.id, asset?.id)
    // What the form says after a save (a question, why it failed) comes back with it too.
    var failure by rememberDraft<String?>(entry?.id, asset?.id) { null }
    var exampleQuestion by rememberDraft<ExampleSectionQuestion?>(entry?.id, asset?.id) { null }
    val isSaving = saves.isSaving

    val hasChanges = note != initialNote || (!isEditing && day != openedOn)
    val canSave = if (isEditing) note.trim() != initialNote.trim() else note.isNotBlank()

    saves.Outcome { outcome ->
        when (val err = (outcome as? FormOutcome.Refused)?.reason) {
            null -> {
                onSaved()
                sheet?.close?.invoke()
            }
            is ExampleSectionQuestion -> exampleQuestion = err
            else -> failure = SaveFailureWording.message(err, formKept = true)
        }
    }

    // Keeps the note as the form shows it now: once, away from the main thread.
    val save: () -> Unit = save@{
        if (saves.isSaving) return@save
        failure = null
        val shown = note
        val shownDay = day
        saves.run(
            binder,
            save = { saveHistoryNote(binder.history, entry, asset, shown, shownDay, zone) },
            toast = { receipt -> undoToast(Word.app("Am păstrat nota.").written(), receipt) },
            keep = {},
        )
    }

    DSDiscardGuard(hasChanges = hasChanges && !isSaving)
    DSExamplePrompt(question = exampleQuestion, onDismiss = { exampleQuestion = null }, onKeep = save)

    Column(modifier = Modifier.fillMaxSize()) {
        DSSheetTopBar(
            title = Word.app(if (isEditing) "Schimbă nota" else "Adaugă o notă").written(),
        )
        HistoryNoteBody(
            entry = entry, isEditing = isEditing, day = day, onDayChange = { day = it },
            note = note, onNoteChange = { note = it }, today = today, zone = zone,
            isSaving = isSaving, canSave = canSave, failure = failure, onSave = save,
        )
    }
}

@Composable
private fun HistoryNoteBody(
    entry: HistoryEntry?,
    isEditing: Boolean,
    day: CalendarDay,
    onDayChange: (CalendarDay) -> Unit,
    note: String,
    onNoteChange: (String) -> Unit,
    today: CalendarDay,
    zone: ZoneId,
    isSaving: Boolean,
    canSave: Boolean,
    failure: String?,
    onSave: () -> Unit,
) {
    DSPinnedActionScaffold(
        action = {
            DSPrimaryButton(
                title = Word.app("Salvează").written(),
                onClick = onSave,
                enabled = !isSaving && canSave,
            )
        },
    ) { padding ->
        DSCenteredScroll(modifier = Modifier.padding(padding)) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(DSSpace.m),
                verticalArrangement = Arrangement.spacedBy(DSSpace.m),
            ) {
                failure?.let { DSNotice(DSNoticeKind.ERROR, it) }
                HistoryNoteFieldsCard(entry, isEditing, day, onDayChange, note, onNoteChange, today, zone)
                if (isSaving) DSDelayedProgress()
            }
        }
    }
}

@Composable
private fun HistoryNoteFieldsCard(
    entry: HistoryEntry?,
    isEditing: Boolean,
    day: CalendarDay,
    onDayChange: (CalendarDay) -> Unit,
    note: String,
    onNoteChange: (String) -> Unit,
    today: CalendarDay,
    zone: ZoneId,
) {
    DSCard {
        Column(verticalArrangement = Arrangement.spacedBy(DSSpace.m)) {
            if (!isEditing) {
                DSDateField(
                    title = Word.app("Data").written(),
                    day = day,
                    onDayChange = { picked -> picked?.let(onDayChange) },
                    maxDay = today,
                    isRequired = true,
                    allowsClearing = false,
                )
            } else if (entry != null) {
                DSReadOnlyValueRow(
                    label = Word.app("Data").written(),
                    value = DosarFormat.longDay(CalendarDay.of(entry.occurredAt, zone)),
                )
                entry.totalCostAmount?.let { amount ->
                    val money = Money(amount, entry.totalCostCurrency ?: Money.DEFAULT_CURRENCY)
                    DSReadOnlyValueRow(
                        label = Word.app("Cât a costat").written(),
                        value = money.formattedCompact(),
                    )
                }
            }
            DSTextField(
                title = Word.app("Notă").written(),
                value = note,
                onValueChange = onNoteChange,
                placeholder = Word.app("Fără notă").written(),
                singleLine = false,
            )
        }
    }
}

@Composable
private fun MissingHistoryTarget(onClose: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize()) {
        DSSheetTopBar(title = Word.app("Notă").written())
        DSEmptyState(
            title = Word.app("A fost șters sau mutat. Găsești restul în Dosar.").written(),
            message = Word.app("Fără notă").written(),
            symbol = DSSymbol.DOCUMENT,
            actionTitle = Word.app("Închide").written(),
            onAction = onClose,
        )
    }
}

private fun saveHistoryNote(
    history: HistoryActions,
    entry: HistoryEntry?,
    asset: Asset?,
    note: String,
    day: CalendarDay,
    zone: ZoneId,
): UndoReceipt =
    if (entry != null) history.setNote(entry, note)
    else history.addNote(asset = requireNotNull(asset), note = note, occurredAt = day.noon(zone)).receipt
