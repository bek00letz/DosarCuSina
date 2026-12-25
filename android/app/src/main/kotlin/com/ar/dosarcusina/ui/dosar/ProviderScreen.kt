// Provider detail screen with contact actions, rating, debounced notes, jobs, and sections.
@file:Suppress("TooManyFunctions")

package com.ar.dosarcusina.ui.dosar

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.core.wording.formattedCompact
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.locks.BinderLocks
import com.ar.dosarcusina.store.providers.ProviderDetails
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.HistoryEntry
import com.ar.dosarcusina.store.schema.Provider
import com.ar.dosarcusina.store.sections.CodePlace
import com.ar.dosarcusina.ui.ds.Clipboard
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSButtonRole
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSCompactButton
import com.ar.dosarcusina.ui.ds.DSErrorState
import com.ar.dosarcusina.ui.ds.DSListRow
import com.ar.dosarcusina.ui.ds.DSPrimaryButton
import com.ar.dosarcusina.ui.ds.DSRowSeparator
import com.ar.dosarcusina.ui.ds.DSRowValue
import com.ar.dosarcusina.ui.ds.DSSecondaryButton
import com.ar.dosarcusina.ui.ds.DSSectionHeader
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSStarRating
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextField
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSToast
import com.ar.dosarcusina.ui.ds.DSToastTone
import com.ar.dosarcusina.ui.ds.DSToggleField
import com.ar.dosarcusina.ui.ds.DSTopBar
import com.ar.dosarcusina.ui.ds.LocalToastCenter
import com.ar.dosarcusina.ui.ds.LocalToday
import com.ar.dosarcusina.ui.ds.OtherApps
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import com.ar.dosarcusina.ui.locks.LockedRow
import com.ar.dosarcusina.ui.locks.LockedWording
import com.ar.dosarcusina.ui.locks.SectionRowGate
import com.ar.dosarcusina.ui.shell.AppRoute
import com.ar.dosarcusina.ui.shell.DSDialog
import com.ar.dosarcusina.ui.shell.DSSheet
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.LocalShellRouter
import com.ar.dosarcusina.ui.shell.SaveKind
import com.ar.dosarcusina.ui.shell.ScreenSaves
import com.ar.dosarcusina.ui.shell.rememberAutoSavedText
import com.ar.dosarcusina.ui.shell.rememberBinderView
import com.ar.dosarcusina.ui.shell.rememberChosenValue
import com.ar.dosarcusina.ui.shell.rememberScreenSaves
import com.ar.dosarcusina.ui.shell.showUndo
import com.ar.dosarcusina.ui.shell.undoToast
import kotlinx.coroutines.delay
import java.util.UUID

private const val NOTES_DEBOUNCE_MILLIS = 700L

/** Provider detail screen: contact actions, interactive rating, debounced notes, jobs, linked sections. */
@Composable
fun ProviderScreen(providerId: UUID) {
    val router = LocalShellRouter.current
    val saves = rememberScreenSaves()
    val (snap, _) = rememberBinderView(holding = saves.holdsWhatItShowed)
    val provider = remember(snap, providerId) {
        snap.all(Tables.providers).firstOrNull { it.id == providerId }
    }
    if (provider == null) {
        Column(modifier = Modifier.fillMaxSize().background(DS.colors.background)) {
            DSTopBar(title = "", onBack = router::pop)
            DSErrorState(
                title = Word.app("Nu mai e aici").written(),
                message = Word.app("A fost șters sau mutat. Găsești restul în Dosar.").written(),
            )
        }
        return
    }
    ProviderContent(provider, snap, saves)
}

@Suppress("LongMethod")
@Composable
private fun ProviderContent(provider: Provider, snap: BinderSnapshot, saves: ScreenSaves) {
    val binder = LocalOpenBinder.current
    val router = LocalShellRouter.current
    val toasts = LocalToastCenter.current
    val context = LocalContext.current

    // Comes back with the page when Android closes the app in the background: a contact being picked arrives.
    var isEditing by rememberSaveable { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val typed = rememberAutoSavedText(provider.id, provider.notes.orEmpty())
    val current by rememberUpdatedState(provider)
    // Only the notes are laid over what is stored now; the rest of the card stays as stored.
    val sendNotes = { text: String ->
        typed.send(text, saves, binder) {
            val start = ProviderDetails.of(current)
            binder.providers.update(current, start.copy(notes = it), startedFrom = start)
        }
    }
    LaunchedEffect(typed.text) {
        delay(NOTES_DEBOUNCE_MILLIS)
        sendNotes(typed.text)
    }
    DisposableEffect(provider.id) {
        onDispose { sendNotes(typed.text) }
    }
    // The notice about a code in the notes waits until the field is left and shows what is saved, so it
    // never comes and goes while the person types.
    var isWritingNotes by remember(provider.id) { mutableStateOf(false) }
    val notesAreSaved = typed.text.trim() == provider.notes.orEmpty().trim()
    val manualStars = rememberChosenValue(provider.manualRating)
    val callAgain = rememberChosenValue(provider.wouldCallAgain ?: false)
    val failed = { error: Throwable -> errorMessage = SaveFailureWording.message(error, formKept = false) }

    val jobs = remember(snap, provider) { DosarSnapshotQueries.jobsForProvider(snap, provider) }
    val sections = remember(snap, provider) { DosarSnapshotQueries.sectionsForProvider(snap, provider) }
    val jobRatings = remember(jobs) { jobs.mapNotNull { it.rating } }
    val jobsRating = remember(snap, provider) { DosarSnapshotQueries.providerRating(snap, provider) }
    val rating = if (jobRatings.isEmpty()) manualStars.shown?.toDouble() else jobsRating

    Column(modifier = Modifier.fillMaxSize().background(DS.colors.background)) {
        DSTopBar(
            title = provider.name,
            onBack = router::pop,
            trailing = {
                DSCompactButton(Word.app("Editează").written(), onClick = { isEditing = true })
            },
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .dsReadableWidth()
                .padding(DSSpace.m),
            verticalArrangement = Arrangement.spacedBy(DSSpace.xl),
        ) {
            ProviderHeaderCard(provider)
            ProviderContactCard(
                phone = provider.phone,
                onCall = { provider.phone?.let { OtherApps.call(context, toasts, it) } },
                onMessage = { provider.phone?.let { OtherApps.message(context, toasts, it) } },
                onCopy = {
                    provider.phone?.let {
                        Clipboard.copy(context, it, Clipboard.Kind.ORDINARY)
                        toasts?.show(DSToast(title = Word.app("Am copiat numărul").written()))
                    }
                },
            )
            ProviderOpinionCard(
                rating = rating,
                hasJobRatings = jobRatings.isNotEmpty(),
                wouldCallAgain = callAgain.shown,
                onRate = { stars ->
                    manualStars.choose(saves, binder, stars, { binder.providers.setRating(current, it) }, failed)
                },
                onToggleCallAgain = { value ->
                    val save = { chosen: Boolean -> binder.providers.setWouldCallAgain(current, chosen) }
                    callAgain.choose(saves, binder, value, save, failed)
                },
            )
            Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
                DSSectionHeader(Word.app("Note").written())
                DSCard {
                    DSTextField(
                        title = Word.app("Note").written(),
                        value = typed.text,
                        onValueChange = { typed.text = it },
                        modifier = Modifier.onFocusChanged { isWritingNotes = it.hasFocus },
                        placeholder = Word.app("Program, prețuri, cum ajungi la el").written(),
                        footnote = Word.app("Se salvează pe măsură ce scrii.").written(),
                        singleLine = false,
                    )
                    // A firm has no section to keep a code in: the notice only says so.
                    CodeNotice(
                        CodePlace.FirmNote(provider),
                        Modifier.padding(top = DSSpace.s),
                        isShown = !isWritingNotes && notesAreSaved,
                    )
                }
            }
            ProviderJobsCard(jobs, snap)
            ProviderSectionsCard(sections)
            DSSecondaryButton(
                title = Word.app("Șterge din agendă").written(),
                onClick = { confirmingDelete = true },
                symbol = DSSymbol.TRASH,
                role = DSButtonRole.DESTRUCTIVE,
            )
        }
    }

    DSSheet(visible = isEditing, onDismissRequest = { isEditing = false }) {
        ProviderEditSheet(provider = provider, linkTo = null, onDismiss = { isEditing = false })
    }

    DSDialog(
        visible = confirmingDelete,
        title = Word.app("Ștergi „%@” din agendă?", Word.text(provider.name)).written(),
        message = Word.app("Lucrările rămân în istoric, doar fără numele lui.").written(),
        confirmTitle = Word.app("Șterge").written(),
        dismissTitle = Word.app("Păstrează").written(),
        role = DSButtonRole.DESTRUCTIVE,
        onConfirm = {
            confirmingDelete = false
            // The words just typed are saved first, in the page's order, so „Anulează” brings them back too.
            sendNotes(typed.text)
            saves.run(
                SaveKind.ONCE,
                binder,
                save = { binder.providers.delete(provider) },
                ends = AppRoute.Provider(provider.id),
                toast = { receipt ->
                    undoToast(Word.app("Șterge din agendă").written(), receipt, tone = DSToastTone.DELETED)
                },
            ) { result -> result.onFailure { errorMessage = SaveFailureWording.message(it, formKept = false) } }
        },
        onDismissRequest = { confirmingDelete = false },
    )

    errorMessage?.let { msg ->
        DSDialog(
            visible = true,
            title = Word.app("Nu am putut salva. Încearcă din nou; dacă tot nu merge, repornește aplicația.").written(),
            message = msg,
            confirmTitle = Word.app("Închide").written(),
            onConfirm = { errorMessage = null },
            onDismissRequest = { errorMessage = null },
        )
    }
}

@Composable
private fun ProviderHeaderCard(provider: Provider) {
    val tradeLine = remember(provider) { ProviderSummary.tradeLine(provider) }
    DSCard(padding = DSSpace.l) {
        Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
            DSText(provider.name, DSTextStyle.DISPLAY)
            tradeLine?.let { DSText(it, DSTextStyle.HEADLINE, color = DS.colors.secondaryLabel) }
            provider.phone?.takeIf { it.isNotBlank() }?.let { DSText(it, DSTextStyle.BODY, numeric = true) }
            provider.email?.takeIf { it.isNotBlank() }?.let { DSText(it, DSTextStyle.BODY) }
            provider.address?.takeIf { it.isNotBlank() }?.let {
                DSText(it, DSTextStyle.SUBHEADLINE, color = DS.colors.secondaryLabel)
            }
        }
    }
}

@Composable
private fun ProviderContactCard(
    phone: String?,
    onCall: () -> Unit,
    onMessage: () -> Unit,
    onCopy: () -> Unit,
) {
    if (phone.isNullOrBlank()) {
        DSCard {
            Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xxs)) {
                DSText(Word.app("Nu ai trecut un telefon").written(), DSTextStyle.HEADLINE)
                DSText(
                    Word.app("Adaugă-l din Editează și îl suni de aici.").written(),
                    DSTextStyle.SUBHEADLINE,
                    color = DS.colors.secondaryLabel,
                )
            }
        }
        return
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(DSSpace.s)) {
        DSPrimaryButton(
            title = Word.app("Sună").written(),
            onClick = onCall,
            symbol = DSSymbol.PHONE,
            modifier = Modifier.weight(1f),
        )
        DSSecondaryButton(
            title = Word.app("Mesaj").written(),
            onClick = onMessage,
            modifier = Modifier.weight(1f),
        )
        DSSecondaryButton(
            title = Word.app("Copiază").written(),
            onClick = onCopy,
            symbol = DSSymbol.COPY,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ProviderOpinionCard(
    rating: Double?,
    hasJobRatings: Boolean,
    wouldCallAgain: Boolean,
    onRate: (Int?) -> Unit,
    onToggleCallAgain: (Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        DSSectionHeader(Word.app("Părerea ta").written())
        DSCard {
            Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
                DSStarRating(
                    rating = rating,
                    onRate = if (hasJobRatings) null else onRate,
                )
                if (hasJobRatings) {
                    DSText(
                        Word.app("Stelele sunt media notelor date lucrărilor lui.").written(),
                        DSTextStyle.FOOTNOTE,
                        color = DS.colors.secondaryLabel,
                    )
                }
                DSRowSeparator()
                DSToggleField(
                    title = Word.app("Aș chema din nou").written(),
                    isOn = wouldCallAgain,
                    onToggle = onToggleCallAgain,
                )
            }
        }
    }
}

@Composable
private fun ProviderJobsCard(jobs: List<HistoryEntry>, snap: BinderSnapshot) {
    val router = LocalShellRouter.current
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        DSSectionHeader(Word.app("Ce a lucrat").written(), count = jobs.size.takeIf { it > 0 })
        DSCard(padding = DSSpace.xs) {
            if (jobs.isEmpty()) {
                DSText(
                    Word.app("Nicio lucrare notată încă.").written(),
                    DSTextStyle.SUBHEADLINE,
                    color = DS.colors.secondaryLabel,
                    modifier = Modifier.padding(DSSpace.m),
                )
                return@DSCard
            }
            jobs.forEachIndexed { idx, entry ->
                if (idx > 0) DSRowSeparator()
                val asset = entry.asset?.let { snap.row(Tables.assets, it) }
                val day = DosarFormat.day(CalendarDay.of(entry.occurredAt, LocalToday.current.zone))
                if (asset != null) {
                    SectionRowGate(
                        asset = asset,
                        onClick = { router.push(AppRoute.HistoryEntry(entry.id)) },
                        locked = {
                            LockedRow(
                                title = LockedWording.job,
                                onClick = { router.push(AppRoute.HistoryEntry(entry.id)) },
                            )
                        },
                    ) {
                        val cost = DosarSnapshotQueries.effectiveEntryCost(snap, entry)?.formattedCompact()
                        DSListRow(
                            title = entry.title,
                            subtitle = listOf(asset.name, day).joinToString(" · "),
                            showsChevron = true,
                            modifier = Modifier.clickable { router.push(AppRoute.HistoryEntry(entry.id)) },
                            trailing = cost?.let { text -> { DSRowValue(text) } },
                        )
                    }
                } else {
                    val cost = DosarSnapshotQueries.effectiveEntryCost(snap, entry)?.formattedCompact()
                    DSListRow(
                        title = entry.title,
                        subtitle = day,
                        showsChevron = true,
                        modifier = Modifier.clickable { router.push(AppRoute.HistoryEntry(entry.id)) },
                        trailing = cost?.let { text -> { DSRowValue(text) } },
                    )
                }
            }
        }
    }
}

@Composable
private fun ProviderSectionsCard(sections: List<Asset>) {
    if (sections.isEmpty()) return
    val router = LocalShellRouter.current
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        DSSectionHeader(Word.app("Are grijă de").written(), count = sections.size)
        DSCard(padding = DSSpace.xs) {
            sections.forEachIndexed { idx, section ->
                if (idx > 0) DSRowSeparator()
                SectionRowGate(asset = section) {
                    DSListRow(
                        title = section.name,
                        showsChevron = true,
                        modifier = Modifier.clickable { router.push(AppRoute.Asset(section.id)) },
                    )
                }
            }
        }
    }
}
