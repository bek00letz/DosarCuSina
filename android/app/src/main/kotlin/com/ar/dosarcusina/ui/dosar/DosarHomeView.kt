@file:Suppress("TooManyFunctions") // Screen root, grid, empty state, and confirmation dialogs.

package com.ar.dosarcusina.ui.dosar

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.catalog.BinderBoxID
import com.ar.dosarcusina.catalog.BinderLayout
import com.ar.dosarcusina.catalog.BoxGrouping
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSAddBox
import com.ar.dosarcusina.ui.ds.DSBox
import com.ar.dosarcusina.ui.ds.DSBoxGrid
import com.ar.dosarcusina.ui.ds.DSButtonRole
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSCenteredScroll
import com.ar.dosarcusina.ui.ds.DSCompactButton
import com.ar.dosarcusina.ui.ds.DSDelayedProgress
import com.ar.dosarcusina.ui.ds.DSIcon
import com.ar.dosarcusina.ui.ds.DSIconSize
import com.ar.dosarcusina.ui.ds.DSLinkButton
import com.ar.dosarcusina.ui.ds.DSNotice
import com.ar.dosarcusina.ui.ds.DSNoticeKind
import com.ar.dosarcusina.ui.ds.DSPrimaryButton
import com.ar.dosarcusina.ui.ds.DSReadableWidth
import com.ar.dosarcusina.ui.ds.DSSecondaryButton
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSToast
import com.ar.dosarcusina.ui.ds.DSToastTone
import com.ar.dosarcusina.ui.ds.DSTopBar
import com.ar.dosarcusina.ui.ds.dsAtLeastSquare
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import com.ar.dosarcusina.ui.ds.LocalToastCenter
import com.ar.dosarcusina.ui.shell.AddSectionRequest
import com.ar.dosarcusina.ui.shell.AppRoute
import com.ar.dosarcusina.ui.shell.DSDialog
import com.ar.dosarcusina.ui.shell.LocalAppGraph
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.LocalShellRouter
import com.ar.dosarcusina.ui.shell.SettingsSection
import com.ar.dosarcusina.ui.shell.ShellSheet
import com.ar.dosarcusina.ui.shell.rememberBinderView
import com.ar.dosarcusina.ui.shell.showUndo
import kotlinx.coroutines.launch

private const val BOX_PHOTO_SIDE = 240

/**
 * The Dosar tab: one box per top-level section or grouped category, plus Agenda and the Add box.
 */
@Suppress("LongMethod", "MaxLineLength")
@Composable
fun DosarHomeView() {
    val binder = LocalOpenBinder.current
    val graph = LocalAppGraph.current
    val router = LocalShellRouter.current
    val toasts = LocalToastCenter.current
    val (snap, binderLocks) = rememberBinderView()
    val repairState by binder.repairs.state.collectAsState()
    val savedOrder by graph.boxOrder.changes.collectAsState(initial = graph.boxOrder.saved)
    val assets = remember(snap) { snap.all(Tables.assets) }
    val hasExamples = remember(assets) { assets.any { it.isExample } }
    var isLoadingExamples by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DS.colors.background),
    ) {
        DSTopBar(
            title = Word.app("Dosar").written(),
            trailing = {
                DSCompactButton(
                    title = Word.app("Setări").written(),
                    onClick = { router.open(AppRoute.Settings(null)) },
                    symbol = DSSymbol.SETTINGS,
                )
            },
        )
        if (assets.isEmpty()) {
            DosarEmptyHome(
                isLoadingExamples = isLoadingExamples,
                onAddFirst = { router.sheets.present(ShellSheet.AddSection(AddSectionRequest.TopLevel)) },
                onLoadExamples = {
                    isLoadingExamples = true
                    runCatching { binder.examples.loadExamples() }
                        .onSuccess {
                            toasts?.show(
                                DSToast(
                                    title = Word.app("Am pus exemplele. Le ștergi oricând de la capătul dosarului.").written(),
                                ),
                            )
                        }
                        .onFailure { errorMessage = SaveFailureWording.message(it, formKept = false) }
                    isLoadingExamples = false
                },
            )
        } else {
            val grid = BinderBoxBuilder.build(snap, binderLocks, savedOrder, DS.colors)
            DosarGridContent(
                grid = grid,
                repairCount = repairState.pending.size,
                suggestionCount = repairState.suggestions.size,
                hasExamples = hasExamples,
                onOpenRepairs = { router.open(AppRoute.Settings(SettingsSection.REPAIRS)) },
                onOpenAdd = { router.sheets.present(ShellSheet.AddSection(AddSectionRequest.TopLevel)) },
                onError = { errorMessage = it },
            )
        }
    }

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

@Suppress("MaxLineLength")
@Composable
private fun DosarEmptyHome(
    isLoadingExamples: Boolean,
    onAddFirst: () -> Unit,
    onLoadExamples: () -> Unit,
) {
    DSCenteredScroll {
        Column(
            modifier = Modifier
                .dsReadableWidth()
                .padding(DSSpace.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(DSSpace.m),
        ) {
            DSIcon(DSSymbol.BINDER, DS.colors.accent, size = DSIconSize.hero)
            DSText(
                text = Word.app("Dosarul e gol").written(),
                style = DSTextStyle.TITLE,
                textAlign = TextAlign.Center,
            )
            DSText(
                text = Word.app(
                    "Pune aici mașina, casa, actele sau pisica. Îți spun din timp când expiră ceva și țin minte cine a reparat ce.",
                ).written(),
                style = DSTextStyle.BODY,
                color = DS.colors.secondaryLabel,
                textAlign = TextAlign.Center,
            )
            DSPrimaryButton(
                title = Word.app("Adaugă primul lucru").written(),
                onClick = onAddFirst,
                symbol = DSSymbol.ADD,
            )
            if (isLoadingExamples) {
                DSDelayedProgress()
            } else {
                DSSecondaryButton(
                    title = Word.app("Încarcă exemple").written(),
                    onClick = onLoadExamples,
                )
            }
            DSText(
                text = Word.app("Cu exemple vezi cum arată un dosar plin: o mașină, o casă, un câine. Le ștergi cu o atingere, de la capătul dosarului.").written(),
                style = DSTextStyle.FOOTNOTE,
                color = DS.colors.secondaryLabel,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Suppress("LongParameterList", "LongMethod")
@Composable
private fun DosarGridContent(
    grid: BinderBoxBuilder.GridModel,
    repairCount: Int,
    suggestionCount: Int,
    hasExamples: Boolean,
    onOpenRepairs: () -> Unit,
    onOpenAdd: () -> Unit,
    onError: (String) -> Unit,
) {
    val binder = LocalOpenBinder.current
    val graph = LocalAppGraph.current
    val router = LocalShellRouter.current
    val toasts = LocalToastCenter.current
    val haptics = LocalHapticFeedback.current
    val fontScale = LocalDensity.current.fontScale
    var confirmingRemoveExamples by remember { mutableStateOf(false) }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        val plan = DSBoxGrid.plan(maxWidth, maxHeight, fontScale)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .dsReadableWidth(DSReadableWidth.GRID)
                .padding(horizontal = DSSpace.m, vertical = DSSpace.m),
            verticalArrangement = Arrangement.spacedBy(DSSpace.m),
        ) {
            DosarRepairBanners(repairCount, suggestionCount, onOpenRepairs)
            BoxGridRows(
                boxes = grid.boxes,
                columns = plan.columns,
                squares = plan.squares,
                addBoxLine = grid.addBoxLine,
                onOpenBox = { router.open(it.route) },
                onMoveBox = { id, offset ->
                    val next = BinderBoxOrderOps.moveBy(grid.order, id, offset)
                    graph.boxOrder.save(next)
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                },
                canMoveBox = { id, offset -> BinderBoxOrderOps.canMove(grid.order, id, offset) },
                onRegroup = { box, offer ->
                    val template = box.categoryKey?.let(grid.templateByKey::get) ?: return@BoxGridRows
                    val snap = binder.snapshot.value
                    val members = BinderLayout.sectionBoxes(
                        template.key,
                        snap.all(Tables.assets).map(DosarSnapshotQueries::toSectionInfo),
                    )
                    runCatching {
                        binder.templates.setGrouping(template, offer, graph.boxOrder)
                        graph.boxOrder.keepAround(template.key, members, offer == BoxGrouping.GROUPED)
                    }.onFailure { onError(SaveFailureWording.message(it, formKept = false)) }
                },
                onAdd = onOpenAdd,
            )
            if (hasExamples) {
                BinderExamplesNotice(onRequestRemove = { confirmingRemoveExamples = true })
            }
        }
    }

    DSDialog(
        visible = confirmingRemoveExamples,
        title = Word.app("Șterge exemplele").written(),
        message = Word.app("Pleacă doar ce e marcat „Exemplu”. Poți anula.").written(),
        confirmTitle = Word.app("Șterge exemplele").written(),
        dismissTitle = Word.app("Păstrează").written(),
        role = DSButtonRole.DESTRUCTIVE,
        onConfirm = {
            confirmingRemoveExamples = false
            runCatching { binder.examples.removeExamples() }
                .onSuccess { outcome ->
                    val msg = if (outcome.value.isNotEmpty()) {
                        Word.app("Am șters exemplele. Ce ai pus tu în ele a rămas al tău.").written()
                    } else {
                        Word.app("Am șters exemplele.").written()
                    }
                    toasts?.showUndo(msg, outcome.receipt, tone = DSToastTone.DELETED)
                }
                .onFailure { onError(SaveFailureWording.message(it, formKept = false)) }
        },
        onDismissRequest = { confirmingRemoveExamples = false },
    )
}

/**
 * Dosar named what waits in the repair list on top of the boxes, corrections and suggestions alike. Switched off: as
 * on the iPhone, a new correction is said once by the shell's prompt
 * ([com.ar.dosarcusina.ui.settings.DataRepairPrompt]) and waits in Setări, and a suggestion waits as one calm note in
 * Urmează › Din timp.
 */
private const val DOSAR_SHOWS_REPAIR_BANNERS = false

@Composable
private fun DosarRepairBanners(
    repairCount: Int,
    suggestionCount: Int,
    onOpenRepairs: () -> Unit,
) {
    if (!DOSAR_SHOWS_REPAIR_BANNERS) return
    if (repairCount > 0) {
        DSNotice(
            kind = DSNoticeKind.WARNING,
            title = Word.app("%lld lucruri de corectat", Word.count(repairCount)).written(),
            actionTitle = Word.app("Deschide").written(),
            onAction = onOpenRepairs,
        )
    } else if (suggestionCount > 0) {
        DSNotice(
            kind = DSNoticeKind.INFO,
            title = Word.app("%lld sugestii pentru dosar", Word.count(suggestionCount)).written(),
            message = Word.app("Deschide sugestiile. Alegi tu ce se schimbă.").written(),
            actionTitle = Word.app("Deschide").written(),
            onAction = onOpenRepairs,
        )
    }
}

@Suppress("LongParameterList")
@Composable
private fun BoxGridRows(
    boxes: List<DosarBoxItem>,
    columns: Int,
    squares: Boolean,
    addBoxLine: String?,
    onOpenBox: (DosarBoxItem) -> Unit,
    onMoveBox: (BinderBoxID, Int) -> Unit,
    canMoveBox: (BinderBoxID, Int) -> Boolean,
    onRegroup: (DosarBoxItem, BoxGrouping) -> Unit,
    onAdd: () -> Unit,
) {
    val cells: List<DosarBoxItem?> = boxes + listOf<DosarBoxItem?>(null)
    val rows = cells.chunked(columns.coerceAtLeast(1))
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
        for (rowCells in rows) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(DSSpace.s),
            ) {
                for (cell in rowCells) {
                    val tileModifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .dsAtLeastSquare(squares)
                    if (cell != null) {
                        BinderBoxCell(
                            box = cell,
                            modifier = tileModifier,
                            onClick = { onOpenBox(cell) },
                            canMoveBack = canMoveBox(cell.id, -1),
                            canMoveForward = canMoveBox(cell.id, 1),
                            onMoveBack = { onMoveBox(cell.id, -1) },
                            onMoveForward = { onMoveBox(cell.id, 1) },
                            onRegroup = cell.groupingOffer?.let { offer -> { onRegroup(cell, offer) } },
                        )
                    } else {
                        DSAddBox(
                            title = Word.app("Adaugă o secțiune").written(),
                            onClick = onAdd,
                            modifier = tileModifier,
                            detail = addBoxLine,
                        )
                    }
                }
                val emptySlots = columns - rowCells.size
                repeat(emptySlots.coerceAtLeast(0)) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Suppress("LongParameterList")
@Composable
private fun BinderBoxCell(
    box: DosarBoxItem,
    modifier: Modifier,
    onClick: () -> Unit,
    canMoveBack: Boolean,
    canMoveForward: Boolean,
    onMoveBack: () -> Unit,
    onMoveForward: () -> Unit,
    onRegroup: (() -> Unit)?,
) {
    val binder = LocalOpenBinder.current
    var photo by remember(box.photoDigest) { mutableStateOf<ImageBitmap?>(null) }
    var menuOpen by remember { mutableStateOf(false) }

    LaunchedEffect(box.photoDigest) {
        photo = DocumentMedia.loadSectionPhoto(binder, box.photoDigest, BOX_PHOTO_SIDE)
    }

    Box(
        modifier = modifier.combinedClickable(
            onClick = onClick,
            onLongClick = { menuOpen = true },
        ),
    ) {
        DSBox(
            title = box.title,
            symbol = box.symbol,
            tint = box.tint,
            statusText = box.statusText,
            tone = box.tone,
            onClick = onClick,
            modifier = Modifier.fillMaxSize(),
            photo = photo,
            isExample = box.isExample,
            isLocked = box.isLocked,
        )
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            if (canMoveBack) {
                DropdownMenuItem(
                    text = { DSText(Word.app("Mută mai în față").written(), DSTextStyle.BODY) },
                    onClick = {
                        menuOpen = false
                        onMoveBack()
                    },
                )
            }
            if (canMoveForward) {
                DropdownMenuItem(
                    text = { DSText(Word.app("Mută mai în spate").written(), DSTextStyle.BODY) },
                    onClick = {
                        menuOpen = false
                        onMoveForward()
                    },
                )
            }
            box.groupingOffer?.let { offer ->
                if (onRegroup != null) {
                    DropdownMenuItem(
                        text = { DSText(BoxLineWording.groupingActionTitle(offer), DSTextStyle.BODY) },
                        onClick = {
                            menuOpen = false
                            onRegroup()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun BinderExamplesNotice(onRequestRemove: () -> Unit) {
    DSCard {
        Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
            DSText(
                text = Word.app("Ce e marcat „Exemplu” e doar ca să vezi cum arată un dosar plin.").written(),
                style = DSTextStyle.FOOTNOTE,
                color = DS.colors.secondaryLabel,
            )
            DSLinkButton(
                title = Word.app("Șterge exemplele").written(),
                onClick = onRequestRemove,
                role = DSButtonRole.DESTRUCTIVE,
            )
        }
    }
}
