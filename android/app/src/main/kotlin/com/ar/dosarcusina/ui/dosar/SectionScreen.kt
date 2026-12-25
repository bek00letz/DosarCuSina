@file:Suppress("TooManyFunctions", "MatchingDeclarationName") // Section screen and sheet state.

package com.ar.dosarcusina.ui.dosar

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.catalog.SectionPocket
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.locks.BinderLocks
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.sections.ChildrenOnDelete
import com.ar.dosarcusina.store.sections.CodePlace
import com.ar.dosarcusina.store.sections.SectionPlaces
import com.ar.dosarcusina.store.templates.behavior
import com.ar.dosarcusina.ui.add.DeadlineForm
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSButtonRole
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSCompactButton
import com.ar.dosarcusina.ui.ds.DSErrorState
import com.ar.dosarcusina.ui.ds.DSMoreAction
import com.ar.dosarcusina.ui.ds.DSMoreActionsToolbar
import com.ar.dosarcusina.ui.ds.DSSecondaryButton
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSToastTone
import com.ar.dosarcusina.ui.ds.DSTopBar
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import com.ar.dosarcusina.ui.readiness.SituationsCard
import com.ar.dosarcusina.ui.shell.AddSectionRequest
import com.ar.dosarcusina.ui.shell.AppRoute
import com.ar.dosarcusina.ui.shell.DSDialog
import com.ar.dosarcusina.ui.shell.DSSheet
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.LocalShellRouter
import com.ar.dosarcusina.ui.shell.SaveKind
import com.ar.dosarcusina.ui.shell.ScreenSaves
import com.ar.dosarcusina.ui.shell.ShellRouter
import com.ar.dosarcusina.ui.shell.ShellSheet
import com.ar.dosarcusina.ui.shell.rememberBinderView
import com.ar.dosarcusina.ui.shell.rememberScreenSaves
import com.ar.dosarcusina.ui.shell.undoToast
import com.ar.dosarcusina.ui.upcoming.HistoryNoteSheet
import java.util.UUID

private const val ACTION_MOVE_SECTION = "move"
private const val ACTION_DELETE_SECTION = "delete"

sealed interface SectionSheetState {
    data class AddDeadline(val assetId: UUID) : SectionSheetState
    data class AddNote(val assetId: UUID) : SectionSheetState

    /** A person or firm for the page's section. */
    data object AddProvider : SectionSheetState
    data class KeyFact(val factId: UUID?) : SectionSheetState
    data class FullList(val pocket: PagePocket) : SectionSheetState

    companion object {
        private const val DEADLINE = "deadline"
        private const val NOTE = "note"
        private const val PERSON = "person"
        private const val FACT = "fact"
        private const val POCKET_LIST = "pocket"
        private const val CATEGORY_LIST = "category"
        private const val NONE = "-"

        /**
         * The sheet open on a section's page, kept in the page's saved state by [written], so it comes
         * back when Android closes the app in the background.
         */
        val saver: Saver<SectionSheetState?, String> =
            Saver(save = { state -> state?.let { written(it) } }, restore = { read(it) })

        /** The sheet as words: its kind, then what it is for. */
        fun written(state: SectionSheetState): String = when (state) {
            is AddDeadline -> "$DEADLINE ${state.assetId}"
            is AddNote -> "$NOTE ${state.assetId}"
            AddProvider -> PERSON
            is KeyFact -> "$FACT ${state.factId ?: NONE}"
            is FullList -> when (val pocket = state.pocket) {
                is PagePocket.Listed -> "$POCKET_LIST ${pocket.pocket.raw}"
                is PagePocket.Category -> "$CATEGORY_LIST ${pocket.key} ${pocket.name}"
            }
        }

        /** The sheet [written] wrote; null for words it can't read back (nothing opens then). */
        fun read(text: String): SectionSheetState? {
            val parts = text.split(' ', limit = 3)
            val argument = parts.getOrNull(1)
            return when (parts[0]) {
                DEADLINE -> uuid(argument)?.let(::AddDeadline)
                NOTE -> uuid(argument)?.let(::AddNote)
                PERSON -> AddProvider
                FACT -> if (argument == NONE) KeyFact(null) else uuid(argument)?.let(::KeyFact)
                POCKET_LIST -> SectionPocket.of(argument)?.let { FullList(PagePocket.Listed(it)) }
                CATEGORY_LIST -> argument?.let { key ->
                    FullList(PagePocket.Category(key, name = parts.getOrElse(2) { "" }))
                }
                else -> null
            }
        }

        private fun uuid(text: String?): UUID? = text?.let { runCatching { UUID.fromString(it) }.getOrNull() }
    }
}

/**
 * Section page for any asset: routes personal documents to [PersonalDocumentPage] and renders
 * the hero card, secrets, shaped pockets, Situations card, edit/move/delete actions.
 */
@Composable
fun SectionScreen(assetId: UUID) {
    val router = LocalShellRouter.current
    val saves = rememberScreenSaves()
    val (snap, binderLocks) = rememberBinderView(holding = saves.holdsWhatItShowed)
    val templates = remember(snap) { DosarSnapshotQueries.templatesByKey(snap) }
    val asset = remember(snap, assetId) { DosarSnapshotQueries.assetById(snap, assetId) }
    if (asset == null) {
        Column(modifier = Modifier.fillMaxSize().background(DS.colors.background)) {
            DSTopBar(title = "", onBack = router::pop)
            DSErrorState(
                title = Word.app("Nu mai e aici").written(),
                message = Word.app("A fost șters sau mutat. Găsești restul în Dosar.").written(),
            )
        }
        return
    }
    val template = templates[asset.templateKey]
    if (template?.behavior?.role == Role.PERSONAL_DOCUMENT) {
        PersonalDocumentPage(asset, template, snap, binderLocks, saves)
    } else {
        StandardSectionPage(asset, template, snap, binderLocks, saves)
    }
}

@Suppress("LongMethod")
@Composable
private fun StandardSectionPage(
    asset: Asset,
    template: CategoryTemplate?,
    snap: BinderSnapshot,
    locks: BinderLocks,
    saves: ScreenSaves,
) {
    val binder = LocalOpenBinder.current
    val router = LocalShellRouter.current
    val fields = remember(snap, asset) { DosarSnapshotQueries.categoryFields(snap, asset) }
    val hasChildren = remember(snap, asset) { DosarSnapshotQueries.childrenOf(snap, asset).isNotEmpty() }
    val canMove = remember(snap, asset) { SectionPlaces.canMove(snap, asset) }
    val pockets = remember(template) { template.orderedPockets() }
    val showsSituations = template?.behavior?.role in setOf(Role.VEHICLE, Role.HOME, Role.HOLDER)

    // The edit sheet and the page's own sheets come back with the page when Android closes the app in
    // the background, so a photo or a contact being picked there still arrives (SectionSheetState.saver).
    var isEditing by rememberSaveable { mutableStateOf(false) }
    var isMoving by rememberSaveable { mutableStateOf(false) }
    var activeDialog by rememberSaveable(stateSaver = SectionSheetState.saver) { mutableStateOf(null) }
    var confirmingDelete by remember { mutableStateOf(false) }
    var deleteChildrenChoice by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val toolbarActions = remember(canMove) {
        buildList {
            if (canMove) {
                add(
                    DSMoreAction(
                        id = ACTION_MOVE_SECTION,
                        title = Word.app("Mută la…").written(),
                        symbol = DSSymbol.FORWARD_CIRCLE,
                        onClick = { isMoving = true },
                    ),
                )
            }
            add(
                DSMoreAction(
                    id = ACTION_DELETE_SECTION,
                    title = Word.app("Șterge").written(),
                    symbol = DSSymbol.TRASH,
                    role = DSButtonRole.DESTRUCTIVE,
                    onClick = { confirmingDelete = true },
                ),
            )
        }
    }

    fun performDelete(childrenMode: ChildrenOnDelete) {
        confirmingDelete = false
        deleteChildrenChoice = false
        saves.run(
            SaveKind.ONCE,
            binder,
            save = { binder.assets.delete(asset, childrenMode) },
            ends = AppRoute.Asset(asset.id),
            toast = { receipt -> undoToast(Word.app("Șterge").written(), receipt, tone = DSToastTone.DELETED) },
        ) { result -> result.onFailure { errorMessage = SaveFailureWording.message(it, formKept = false) } }
    }

    Column(modifier = Modifier.fillMaxSize().background(DS.colors.background)) {
        DSTopBar(
            title = asset.name,
            onBack = router::pop,
            trailing = {
                DSCompactButton(Word.app("Editează").written(), onClick = { isEditing = true })
                DSMoreActionsToolbar(toolbarActions, enabled = !saves.isSaving)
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
            SectionHero(asset, template, snap, locks, saves)
            SecretFieldsCard(asset, fields) { isEditing = true }
            SectionPocketList(
                asset = asset,
                template = template,
                snap = snap,
                locks = locks,
                pockets = pockets,
                revealed = emptySet(),
                onAddition = { add -> handlePocketAddition(add, asset, asset.id, router) { activeDialog = it } },
                onSeeAll = { pocket -> activeDialog = SectionSheetState.FullList(pocket) },
                onEditFact = { row ->
                    val factId = row.id.let { raw -> runCatching { UUID.fromString(raw) }.getOrNull() }
                    activeDialog = SectionSheetState.KeyFact(factId)
                },
            )
            if (showsSituations) {
                SituationsCard(asset.id)
            }
            asset.notes?.takeIf { it.isNotBlank() }?.let { noteText ->
                DSCard {
                    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
                        DSText(Word.app("Note").written(), DSTextStyle.FOOTNOTE, color = DS.colors.secondaryLabel)
                        Column {
                            DSText(noteText, DSTextStyle.BODY)
                            CodeNotice(CodePlace.SectionNote(asset), Modifier.padding(top = DSSpace.s))
                        }
                    }
                }
            }
            DSSecondaryButton(
                title = Word.app("Șterge").written(),
                onClick = { confirmingDelete = true },
                symbol = DSSymbol.TRASH,
                role = DSButtonRole.DESTRUCTIVE,
            )
        }
    }

    DSSheet(visible = isEditing, onDismissRequest = { isEditing = false }) {
        AssetEditSheet(asset, template, snap) { isEditing = false }
    }
    DSSheet(visible = isMoving, onDismissRequest = { isMoving = false }) {
        MoveAssetSheet(asset, snap) { isMoving = false }
    }
    SectionAuxiliarySheets(asset, snap, locks, activeDialog) { activeDialog = null }

    DSDialog(
        visible = confirmingDelete && !hasChildren,
        title = Word.app("Ștergi „%@”?", Word.text(asset.name)).written(),
        message = SectionWording.deleteMessage(asset.name, hasChildren = false),
        confirmTitle = Word.app("Șterge").written(),
        dismissTitle = Word.app("Păstrează").written(),
        role = DSButtonRole.DESTRUCTIVE,
        onConfirm = { performDelete(ChildrenOnDelete.KEEP) },
        onDismissRequest = { confirmingDelete = false },
    )
    DSDialog(
        visible = confirmingDelete && hasChildren,
        title = Word.app("Ștergi „%@”?", Word.text(asset.name)).written(),
        message = SectionWording.deleteMessage(asset.name, hasChildren = true),
        confirmTitle = Word.app("Șterge tot, cu ce e în el").written(),
        dismissTitle = Word.app("Păstrează").written(),
        role = DSButtonRole.DESTRUCTIVE,
        onConfirm = { performDelete(ChildrenOnDelete.DELETE) },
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

fun handlePocketAddition(
    addition: PocketAddition,
    asset: Asset,
    holderId: UUID?,
    router: ShellRouter,
    openSheet: (SectionSheetState) -> Unit,
) {
    when (addition) {
        PocketAddition.Deadline -> openSheet(SectionSheetState.AddDeadline(asset.id))
        is PocketAddition.Child -> router.sheets.present(
            ShellSheet.AddSection(AddSectionRequest(parentId = asset.id, templateKey = addition.templateKey)),
        )
        PocketAddition.Document -> router.sheets.present(
            ShellSheet.AddDocument(holderId = holderId ?: asset.id),
        )
        is PocketAddition.Visit -> router.sheets.present(ShellSheet.AddVisit(asset.id))
        PocketAddition.Note -> openSheet(SectionSheetState.AddNote(asset.id))
        PocketAddition.Person -> openSheet(SectionSheetState.AddProvider)
        PocketAddition.KeyFact -> openSheet(SectionSheetState.KeyFact(null))
    }
}

@Composable
fun SectionAuxiliarySheets(
    asset: Asset,
    snap: BinderSnapshot,
    locks: BinderLocks,
    state: SectionSheetState?,
    onDismiss: () -> Unit,
) {
    DSSheet(visible = state != null, onDismissRequest = onDismiss) {
        when (state) {
            is SectionSheetState.AddDeadline -> DeadlineForm(assetId = state.assetId, onSaved = onDismiss)
            is SectionSheetState.AddNote -> HistoryNoteSheet(assetId = state.assetId, onSaved = onDismiss)
            SectionSheetState.AddProvider ->
                ProviderEditSheet(provider = null, linkTo = asset, onDismiss = onDismiss)
            is SectionSheetState.KeyFact -> KeyFactEditorSheet(asset, state.factId, onDismiss)
            is SectionSheetState.FullList -> PocketFullListSheet(state.pocket, asset, snap, locks, onDismiss)
            null -> Unit
        }
    }
}
