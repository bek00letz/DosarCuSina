package com.ar.dosarcusina.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import com.ar.dosarcusina.app.graph.AppGraph
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.phone.ShareFileProvider
import com.ar.dosarcusina.app.security.codes.BackupCodes
import com.ar.dosarcusina.app.security.codes.CodeVault
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.archive.ArchiveImportMode
import com.ar.dosarcusina.core.wording.DateStyle
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.codes.RecoveryWording
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSButtonRole
import com.ar.dosarcusina.ui.ds.DSDelayedProgress
import com.ar.dosarcusina.ui.ds.DSLinkButton
import com.ar.dosarcusina.ui.ds.DSNotice
import com.ar.dosarcusina.ui.ds.DSNoticeKind
import com.ar.dosarcusina.ui.ds.DSPinnedActionScaffold
import com.ar.dosarcusina.ui.ds.DSPrimaryButton
import com.ar.dosarcusina.ui.ds.DSSecondaryButton
import com.ar.dosarcusina.ui.ds.DSSecretField
import com.ar.dosarcusina.ui.ds.DSSheetTopBar
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSToastCenter
import com.ar.dosarcusina.ui.ds.LocalToastCenter
import com.ar.dosarcusina.ui.ds.OtherAppLauncher
import com.ar.dosarcusina.ui.ds.OtherAppTask
import com.ar.dosarcusina.ui.ds.OtherApps
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import com.ar.dosarcusina.ui.ds.rememberOtherAppLauncher
import com.ar.dosarcusina.ui.locks.AppLockChoice
import com.ar.dosarcusina.ui.locks.LocalUnlockSession
import com.ar.dosarcusina.ui.locks.UnlockResult
import com.ar.dosarcusina.ui.locks.UnlockSession
import com.ar.dosarcusina.ui.shell.DSDialog
import com.ar.dosarcusina.ui.shell.DSSheet
import com.ar.dosarcusina.ui.shell.LocalAppGraph
import com.ar.dosarcusina.ui.shell.LocalAppNavigator
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.rememberBinderView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.File

private const val STREAM_MODE = "application/octet-stream"

private enum class BackupWorkKind { CONFIRMING, EXPORTING, READING, IMPORTING, RESETTING }

/** What went wrong, said in plain words, and whether it was making a copy (else putting one back). */
private data class BackupProblem(val message: String, val makingACopy: Boolean)

private class BackupScreenState(
    private val context: Context,
    private val graph: AppGraph,
    private val binder: OpenBinder,
    private val unlockSession: UnlockSession,
    private val scope: CoroutineScope,
    /**
     * The copy made for „Salvează pe telefon”, by its path, while the person chooses where it goes:
     * kept with the screen's saved state, so it is still known when their choice comes back to an app
     * the phone let go meanwhile.
     */
    private val pendingSave: MutableState<String?>,
    /** Whether a section is locked now (`BinderLocks.anySectionLocked`), read when the binder is asked for. */
    private val anySectionLocked: () -> Boolean,
) {
    var work by mutableStateOf<BackupWorkKind?>(null)
    var isChoosingPassword by mutableStateOf(false)

    /** The binder's codes closed on this phone, read as the password sheet opens ([choosePassword]). */
    var codesClosedHere by mutableIntStateOf(0)
        private set

    /** The count is being read for the sheet: a second tap waits for it. */
    private var readingCodes = false
    var lockedFile by mutableStateOf<BackupOperations.LockedFile?>(null)
    var pendingImport by mutableStateOf<BackupOperations.PendingImport?>(null)
    var resultText by mutableStateOf<String?>(null)
    var problem by mutableStateOf<BackupProblem?>(null)
    var isConfirmingReset by mutableStateOf(false)
    var keptRefreshTick by mutableIntStateOf(0)

    /**
     * Whether a backup another app opened must wait ([WaitingBackups]): work is under way, a password
     * is asked, or a backup is offered to put back.
     */
    val isBusy: Boolean get() = work != null || lockedFile != null || pendingImport != null

    /**
     * Opens the password sheet once it knows how many codes are closed on this phone, so its note is
     * there from the first frame and nothing moves under the person's eyes.
     */
    fun choosePassword() {
        // A second tap while the count is read, or while the sheet is up, starts nothing.
        if (work != null || readingCodes || isChoosingPassword) return
        readingCodes = true
        scope.launch {
            try {
                codesClosedHere = BackupOperations.codesClosedHere(binder)
                isChoosingPassword = true
            } finally {
                readingCodes = false
            }
        }
    }

    /**
     * Starts [body] as [kind] unless other work is under way: the work is marked started before the
     * first frame after the tap, so a second quick tap finds it running and starts nothing. [body]
     * ends the work itself ([work] back to null) where it hands over to the person or to more work.
     */
    private fun startOnce(kind: BackupWorkKind, body: suspend CoroutineScope.() -> Unit) {
        if (work != null) return
        work = kind
        scope.launch {
            try {
                body()
            } catch (
                // Work that stops on an error ends, so the buttons come back; the error goes on as it was.
                @Suppress("TooGenericExceptionCaught") error: Throwable,
            ) {
                work = null
                throw error
            }
        }
    }

    /**
     * The phone's lock for the whole binder, whenever any lock is on, as iOS's `BackupFlow`: every time,
     * even with the session open, which it leaves as it is. The work is already marked started.
     */
    private suspend fun confirmWholeBinder(reason: String): Boolean = unlockSession.confirmFresh(
        reason = reason,
        whenLocked = AppLockChoice.isOn(graph.preferences.values.value) || anySectionLocked(),
    ) == UnlockResult.SUCCESS

    fun inspectFile(file: File, password: String?) {
        startOnce(BackupWorkKind.READING) {
            val outcome = BackupOperations.inspectWithService(binder, file, password)
            work = null
            when (outcome) {
                is BackupOperations.InspectOutcome.Ready -> pendingImport = outcome.pending
                is BackupOperations.InspectOutcome.NeedsPassword -> lockedFile = outcome.locked
                is BackupOperations.InspectOutcome.Failed ->
                    problem = BackupProblem(outcome.message, makingACopy = false)
            }
        }
    }

    /**
     * A backup to put back, picked here or opened from another app
     * ([com.ar.dosarcusina.ui.shell.AppNavigator.pendingBackup]):
     * copied in a piece at a time ([BackupOperations.stageBackup]), then read, asking for its
     * password if it has one, and offered to add or to replace, as every backup is.
     */
    fun handlePickedUri(uri: Uri?) {
        if (uri == null) return
        startOnce(BackupWorkKind.READING) {
            val staged = BackupOperations.stageBackup(graph.places) { context.contentResolver.openInputStream(uri) }
            work = null
            staged.onSuccess { file -> inspectFile(file, password = null) }
                .onFailure { failed(it, makingACopy = false) }
        }
    }

    /**
     * Where the person chose to save the copy. The picker makes the file before it answers, so a
     * copy that can't go into it (no longer here, or the write failed) takes that file away again
     * and says so: never an empty .dosar that looks like a backup. The answer can come to an app
     * Android closed in the background meanwhile: Setări comes back on this page ([ShellPlaces]),
     * the copy made is found by its path ([pendingSave]) and is written now; one already gone (kept
     * for [BackupOperations.EXPORT_KEPT_FOR]) takes the file away and says the copy wasn't made.
     */
    @Suppress("MaxLineLength") // Long Romanian String Catalog keys must remain single literals for UiWordsTest.
    fun handleSaveUri(uri: Uri?) {
        val file = pendingSave.value?.let(::File)
        pendingSave.value = null
        if (uri == null) {
            file?.let(BackupOperations::discardExport)
            return
        }
        // Marked as work while it lasts, so the buttons wait and a backup opened meanwhile waits too.
        // Not startOnce: the person's choice of where the copy goes is always taken, never dropped.
        val marks = work == null
        if (marks) work = BackupWorkKind.EXPORTING
        scope.launch {
            try {
                when (val outcome = BackupOperations.saveCopyInto(context, uri, file)) {
                    BackupOperations.SavedCopy.Saved -> Unit
                    BackupOperations.SavedCopy.CopyGone -> problem = BackupProblem(
                        Word.app(
                            "Copia s-a oprit înainte să fie gata și nu a rămas nimic pe jumătate. Fă-o din nou când vrei.",
                        ).written(),
                        makingACopy = true,
                    )
                    is BackupOperations.SavedCopy.Failed -> failed(outcome.error, makingACopy = true)
                }
            } finally {
                if (marks) work = null
            }
        }
    }

    /** Says what went wrong, making a copy or putting one back, in plain words. */
    private fun failed(error: Throwable, makingACopy: Boolean) {
        problem = BackupProblem(SaveFailureWording.message(error, formKept = false), makingACopy)
    }

    fun startExport(
        password: String?,
        saveToDevice: Boolean,
        saveLauncher: OtherAppLauncher<String>,
        toasts: DSToastCenter?,
    ) {
        startOnce(BackupWorkKind.CONFIRMING) {
            val reason = Word.app("Fă o copie de siguranță a dosarului.").written()
            // One question before anything is written: the phone's unlock for the codes a backup with a
            // password carries, which stands for the whole binder's, else the whole binder's alone.
            val codes = try {
                BackupOperations.carrying(
                    binder,
                    password,
                    // Opened by this phone's keys; without them none opens and nothing is asked for them.
                    open = { codes ->
                        (binder.sealer as? CodeVault)?.backups?.open(codes, reason, unlockSession)
                            ?: BackupCodes.Opened(emptyMap(), asked = false)
                    },
                    confirm = { confirmWholeBinder(reason) },
                )
            } catch (_: BackupOperations.CodesDidNotOpen) {
                problem = BackupProblem(RecoveryWording.tryAgain, makingACopy = true)
                null
            }
            if (codes == null) {
                work = null
                return@startOnce
            }
            work = BackupWorkKind.EXPORTING
            val outcome = BackupOperations.exportToBackupsCache(binder, graph.places, password, codes = codes)
            work = null
            outcome.onSuccess { file ->
                if (saveToDevice) {
                    pendingSave.value = file.path
                    // With no Files to save into, the toast says so and the copy made goes, as when
                    // the person closes the picker.
                    if (!saveLauncher.launch(BackupOperations.exportFileName())) handleSaveUri(null)
                } else {
                    shareBackupFile(context, toasts, file)
                }
            }.onFailure { failed(it, makingACopy = true) }
        }
    }

    fun runImport(pending: BackupOperations.PendingImport, mode: ArchiveImportMode) {
        if (work != null) return
        pendingImport = null
        startOnce(BackupWorkKind.CONFIRMING) {
            val reason = when (mode) {
                ArchiveImportMode.REPLACE -> Word.app("Înlocuiește tot dosarul cu copia.").written()
                ArchiveImportMode.MERGE -> Word.app("Adaugă în dosar ce e în copie.").written()
            }
            if (!confirmWholeBinder(reason)) {
                // Not confirmed: the backup's choice comes back, as on the iPhone.
                pendingImport = pending
                work = null
                return@startOnce
            }
            work = BackupWorkKind.IMPORTING
            val outcome = BackupOperations.importPending(binder, graph.places, pending, mode)
            work = null
            keptRefreshTick++
            outcome.onSuccess { imported -> resultText = BackupWording.result(imported) }
                .onFailure { failed(it, makingACopy = false) }
        }
    }

    fun restoreKeptCopy(copy: File) {
        startOnce(BackupWorkKind.READING) {
            val staged = BackupOperations.copyIntoStaging(graph.places) { dst ->
                copy.copyTo(dst, overwrite = true)
            }
            work = null
            staged.onSuccess { file -> inspectFile(file, password = null) }
                .onFailure { failed(it, makingACopy = false) }
        }
    }

    fun resetBinder() {
        isConfirmingReset = false
        startOnce(BackupWorkKind.CONFIRMING) {
            // The whole binder is set aside, as „Înlocuiește tot” replaces it: the same ask.
            if (!confirmWholeBinder(Word.app("Confirmă că ești tu.").written())) {
                work = null
                return@startOnce
            }
            work = BackupWorkKind.RESETTING
            // The old binder is set aside whole, its codes included (AppGraph.resetBinder): no copy
            // of it is kept here, where it would read as one kept before „Înlocuiește tot”.
            graph.resetBinder()
            keptRefreshTick++
            work = null
        }
    }
}

/** Backup section: `.dosar` export (share / save with optional password), import, kept copies, and reset. */
@Composable
fun BackupSettingsSection() {
    val context = LocalContext.current
    val graph = LocalAppGraph.current
    val binder = LocalOpenBinder.current
    val unlockSession = LocalUnlockSession.current
    val (_, binderLocks) = rememberBinderView()
    val scope = rememberCoroutineScope()

    val currentLocks by rememberUpdatedState(binderLocks)
    val pendingSave = rememberSaveable { mutableStateOf<String?>(null) }
    val state = remember(binder) {
        BackupScreenState(context, graph, binder, unlockSession, scope, pendingSave) { currentLocks.anySectionLocked }
    }
    val saveLauncher = rememberOtherAppLauncher(
        OtherAppTask.FILES,
        ActivityResultContracts.CreateDocument(BackupOperations.EXPORT_MIME_TYPE),
        state::handleSaveUri,
    )
    val openLauncher = rememberOtherAppLauncher(
        OtherAppTask.FILES,
        ActivityResultContracts.OpenDocument(),
        state::handlePickedUri,
    )
    val keptFiles = remember(state.keptRefreshTick, state.resultText) { KeptCopies.list(graph.places.keptCopies) }
    // A backup another app opened lands here, as one picked with „Pune înapoi o copie”, once the app
    // lock is open and no other backup work or question is up: until then it waits with the navigator.
    val navigator = LocalAppNavigator.current
    LaunchedEffect(navigator, state) {
        WaitingBackups.arrivals(navigator) { state.isBusy }.collect { state.handlePickedUri(it.toUri()) }
    }

    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.l)) {
        BackupMainCard(
            state = state,
            onExportClick = state::choosePassword,
            onImportClick = { openLauncher.launch(arrayOf(BackupOperations.OPEN_MIME_TYPE)) },
        )
        if (keptFiles.isNotEmpty()) {
            KeptCopiesSection(
                copies = keptFiles,
                enabled = state.work == null,
                onRestore = state::restoreKeptCopy,
                onDelete = { copy ->
                    copy.delete()
                    state.keptRefreshTick++
                },
            )
        }
        ResetBinderCard(enabled = state.work == null, onResetClick = { state.isConfirmingReset = true })
    }

    BackupDialogsHost(state, saveLauncher)
}

@Suppress("MaxLineLength")
@Composable
private fun BackupMainCard(
    state: BackupScreenState,
    onExportClick: () -> Unit,
    onImportClick: () -> Unit,
) {
    SettingsSectionBlock(
        header = Word.app("Copie de siguranță").written(),
        footer = Word.app(
            "Copia conține tot dosarul, inclusiv actele de identitate și pozele lor. Codurile PIN și cele secrete intră doar într-o copie cu parolă.",
        ).written(),
    ) {
        SettingsNavigationRow(
            title = Word.app("Fă o copie de siguranță").written(),
            symbol = DSSymbol.SHARE,
            enabled = state.work == null,
            onClick = onExportClick,
        )
        SettingsRowDivider()
        SettingsNavigationRow(
            title = Word.app("Pune înapoi o copie").written(),
            symbol = DSSymbol.FOLDER,
            enabled = state.work == null,
            onClick = onImportClick,
        )
        val working = state.work == BackupWorkKind.EXPORTING ||
            state.work == BackupWorkKind.READING ||
            state.work == BackupWorkKind.IMPORTING
        if (working) {
            Box(Modifier.padding(vertical = DSSpace.xs)) { DSDelayedProgress() }
        }
        state.resultText?.let { text ->
            SettingsRowDivider()
            DSNotice(DSNoticeKind.SUCCESS, text, modifier = Modifier.padding(vertical = DSSpace.xs))
        }
    }
}

@Suppress("MaxLineLength")
@Composable
private fun ResetBinderCard(enabled: Boolean, onResetClick: () -> Unit) {
    SettingsSectionBlock(
        footer = Word.app(
            "Dosarul de acum nu se șterge: rămâne deoparte pe telefon, neatins. Aplicația pornește goală; dacă ai o copie de siguranță, o pui înapoi din Setări.",
        ).written(),
    ) {
        SettingsNavigationRow(
            title = Word.app("Pornește cu un dosar gol").written(),
            symbol = DSSymbol.REFRESH,
            tint = DS.colors.status.overdue,
            showsChevron = false,
            enabled = enabled,
            onClick = onResetClick,
        )
    }
}

@Suppress("MaxLineLength")
@Composable
private fun BackupDialogsHost(
    state: BackupScreenState,
    saveLauncher: OtherAppLauncher<String>,
) {
    val toasts = LocalToastCenter.current
    DSSheet(visible = state.isChoosingPassword, onDismissRequest = { state.isChoosingPassword = false }) {
        BackupPasswordSheet(
            codesClosedHere = state.codesClosedHere,
            onShare = { password ->
                state.isChoosingPassword = false
                state.startExport(password, saveToDevice = false, saveLauncher = saveLauncher, toasts = toasts)
            },
            onSaveToDevice = { password ->
                state.isChoosingPassword = false
                state.startExport(password, saveToDevice = true, saveLauncher = saveLauncher, toasts = toasts)
            },
        )
    }
    state.lockedFile?.let { file ->
        BackupPasswordPrompt(
            locked = file,
            onOpen = { typed ->
                state.lockedFile = null
                state.inspectFile(file.file, typed)
            },
            onCancel = {
                state.lockedFile = null
                file.file.delete()
            },
        )
    }
    state.pendingImport?.let { pending ->
        BackupImportConfirmDialog(
            pending = pending,
            onMerge = { state.runImport(pending, ArchiveImportMode.MERGE) },
            onReplace = { state.runImport(pending, ArchiveImportMode.REPLACE) },
            onCancel = {
                state.pendingImport = null
                pending.file.delete()
            },
        )
    }
    DSDialog(
        visible = state.isConfirmingReset,
        title = Word.app("Pornești cu un dosar gol?").written(),
        message = Word.app(
            "Dosarul de acum nu se șterge: rămâne deoparte pe telefon, neatins. Aplicația pornește goală; dacă ai o copie de siguranță, o pui înapoi din Setări.",
        ).written(),
        confirmTitle = Word.app("Pornește cu un dosar gol").written(),
        dismissTitle = Word.app("Nu acum").written(),
        role = DSButtonRole.DESTRUCTIVE,
        onConfirm = state::resetBinder,
        onDismissRequest = { state.isConfirmingReset = false },
    )
    BackupProblemDialog(state)
}

/** What went wrong, under a title that says whether a copy was being made or put back. */
@Composable
private fun BackupProblemDialog(state: BackupScreenState) {
    val problem = state.problem
    DSDialog(
        visible = problem != null,
        title = if (problem?.makingACopy == true) {
            Word.app("Copia nu s-a făcut").written()
        } else {
            Word.app("Copia nu s-a pus înapoi").written()
        },
        message = problem?.message,
        confirmTitle = Word.app("Închide").written(),
        onConfirm = { state.problem = null },
        onDismissRequest = { state.problem = null },
    )
}

@Composable
private fun KeptCopiesSection(
    copies: List<File>,
    enabled: Boolean,
    onRestore: (File) -> Unit,
    onDelete: (File) -> Unit,
) {
    var deleting by remember { mutableStateOf<File?>(null) }
    SettingsSectionBlock {
        copies.forEachIndexed { index, copy ->
            if (index > 0) SettingsRowDivider()
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = DSSpace.xs),
                verticalArrangement = Arrangement.spacedBy(DSSpace.xs),
            ) {
                DSText(Word.app("Copia dosarului de dinainte de „Înlocuiește tot”").written(), DSTextStyle.BODY)
                KeptCopies.keptAt(copy)?.let { kept ->
                    val day = DosarFormat.write(kept, DateStyle.LONG_DAY)
                    val time = DosarFormat.time(kept)
                    DSText(
                        Word.app("Păstrată pe %@, la %@", Word.text(day), Word.text(time)).written(),
                        DSTextStyle.FOOTNOTE,
                        color = DS.colors.secondaryLabel,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(DSSpace.m)) {
                    DSLinkButton(Word.app("Adaugă copia în dosar").written(), { if (enabled) onRestore(copy) })
                    DSLinkButton(
                        Word.app("Șterge copia").written(),
                        { if (enabled) deleting = copy },
                        role = DSButtonRole.DESTRUCTIVE,
                    )
                }
            }
        }
    }
    DSDialog(
        visible = deleting != null,
        title = Word.app("Ștergi copia?").written(),
        message = Word.app("Copia se șterge de pe telefon și nu mai poate fi adăugată înapoi.").written(),
        confirmTitle = Word.app("Șterge copia").written(),
        dismissTitle = Word.app("Păstrează").written(),
        role = DSButtonRole.DESTRUCTIVE,
        onConfirm = {
            deleting?.let(onDelete)
            deleting = null
        },
        onDismissRequest = { deleting = null },
    )
}

@Suppress("MaxLineLength")
@Composable
private fun BackupPasswordSheet(
    codesClosedHere: Int,
    onShare: (String?) -> Unit,
    onSaveToDevice: (String?) -> Unit,
) {
    // Never saveable: a password must not be written into the screen's saved state.
    var password by remember { mutableStateOf("") }
    var repeated by remember { mutableStateOf("") }
    val rule = BackupPasswordRule(password, repeated)
    // „Salvează” saves what the fields say: no password while both are empty, the password once it
    // is ready, and nothing in between, so a password typed but not repeated never gives a copy
    // without one.
    val typedNothing = password.isEmpty() && repeated.isEmpty()

    Column(Modifier.fillMaxWidth()) {
        DSSheetTopBar(title = Word.app("Copie de siguranță").written())
        DSPinnedActionScaffold(
            action = {
                DSPrimaryButton(
                    title = Word.app("Fă copia cu parolă").written(),
                    onClick = { onShare(password) },
                    symbol = DSSymbol.LOCK,
                    enabled = rule.isReady,
                )
            },
            secondary = {
                Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
                    DSSecondaryButton(
                        title = Word.app("Fă copia fără parolă").written(),
                        onClick = { onShare(null) },
                    )
                    DSLinkButton(
                        title = Word.app("Salvează").written(),
                        onClick = { onSaveToDevice(if (rule.isReady) password else null) },
                        enabled = typedNothing || rule.isReady,
                    )
                }
            },
        ) { padding ->
            BackupPasswordFieldsBody(
                padding = padding,
                codesClosedHere = codesClosedHere,
                password = password,
                repeated = repeated,
                rule = rule,
                onPasswordChange = { password = it },
                onRepeatedChange = { repeated = it },
            )
        }
    }
}

@Suppress("MaxLineLength")
@Composable
private fun BackupPasswordFieldsBody(
    padding: PaddingValues,
    codesClosedHere: Int,
    password: String,
    repeated: String,
    rule: BackupPasswordRule,
    onPasswordChange: (String) -> Unit,
    onRepeatedChange: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .verticalScroll(rememberScrollState())
            .padding(padding)
            .padding(DSSpace.m)
            .dsReadableWidth(),
        verticalArrangement = Arrangement.spacedBy(DSSpace.m),
    ) {
        DSText(
            Word.app(
                "Copia conține tot dosarul, inclusiv actele de identitate și pozele lor. Codurile PIN și cele secrete intră doar într-o copie cu parolă.",
            ).written(),
            DSTextStyle.BODY,
        )
        BackupWording.closedHere(codesClosedHere)?.let { DSNotice(DSNoticeKind.INFO, it) }
        DSText(
            Word.app(
                "Cu o parolă, copia nu se poate deschide fără ea, nici dacă fișierul ajunge la altcineva.",
            ).written(),
            DSTextStyle.BODY,
        )
        DSSecretField(
            Word.app("Parolă").written(),
            password,
            onPasswordChange,
            validation = rule.passwordValidation,
        )
        DSSecretField(
            Word.app("Scrie parola din nou").written(),
            repeated,
            onRepeatedChange,
            validation = rule.repeatValidation,
        )
        DSNotice(
            DSNoticeKind.WARNING,
            Word.app(
                "Dacă uiți parola, copia nu mai poate fi deschisă de nimeni. Pune-o undeva sigur, de exemplu în Parole.",
            ).written(),
        )
    }
}

@Composable
private fun BackupPasswordPrompt(
    locked: BackupOperations.LockedFile,
    onOpen: (String) -> Unit,
    onCancel: () -> Unit,
) {
    var typed by remember { mutableStateOf("") }
    val message = when (locked.asked) {
        BackupOperations.PasswordAsked.WRONG -> Word.app(
            "Parola nu deschide copia. Verifică literele mari și mici și încearcă din nou.",
        ).written()
        BackupOperations.PasswordAsked.NOTHING_TYPED -> Word.app(
            "Nu ai scris nicio parolă. Scrie parola pe care ai ales-o când ai făcut copia.",
        ).written()
        BackupOperations.PasswordAsked.FIRST -> Word.app(
            "Scrie parola pe care ai ales-o când ai făcut copia.",
        ).written()
    }

    DSSheet(visible = true, onDismissRequest = onCancel) {
        Column(Modifier.fillMaxWidth()) {
            DSSheetTopBar(title = Word.app("Copia are parolă").written())
            Column(
                modifier = Modifier.padding(DSSpace.m).dsReadableWidth(),
                verticalArrangement = Arrangement.spacedBy(DSSpace.m),
            ) {
                DSText(message, DSTextStyle.BODY)
                DSSecretField(Word.app("Parola copiei").written(), typed, { typed = it })
                DSPrimaryButton(Word.app("Deschide").written(), onClick = { onOpen(typed) })
                DSSecondaryButton(Word.app("Nu acum").written(), onClick = onCancel)
            }
        }
    }
}

@Composable
private fun BackupImportConfirmDialog(
    pending: BackupOperations.PendingImport,
    onMerge: () -> Unit,
    onReplace: () -> Unit,
    onCancel: () -> Unit,
) {
    DSSheet(visible = true, onDismissRequest = onCancel) {
        Column(Modifier.fillMaxWidth()) {
            DSSheetTopBar(title = Word.app("Pui înapoi copia?").written())
            Column(
                modifier = Modifier.padding(DSSpace.m).dsReadableWidth(),
                verticalArrangement = Arrangement.spacedBy(DSSpace.m),
            ) {
                DSText(BackupWording.summary(pending.summary), DSTextStyle.BODY)
                DSText(
                    BackupWording.replaceWarning(pending.codesGoing),
                    DSTextStyle.FOOTNOTE,
                    color = DS.colors.secondaryLabel,
                )
                DSPrimaryButton(Word.app("Adaug-o la ce am acum").written(), onMerge)
                DSSecondaryButton(
                    Word.app("Înlocuiește tot ce e aici").written(),
                    onReplace,
                    role = DSButtonRole.DESTRUCTIVE,
                )
                DSLinkButton(Word.app("Nu acum").written(), onCancel)
            }
        }
    }
}

private fun shareBackupFile(context: Context, toasts: DSToastCenter?, file: File) {
    val uri: Uri = ShareFileProvider.uriFor(context, BackupOperations.BACKUPS_PROVIDER_BUCKET, file.name)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = STREAM_MODE
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    OtherApps.share(context, toasts, intent, Word.app("Copie de siguranță").written())
}
