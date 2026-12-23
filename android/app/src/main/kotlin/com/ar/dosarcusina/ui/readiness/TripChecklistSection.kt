package com.ar.dosarcusina.ui.readiness

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.core.readiness.ReadinessAction
import com.ar.dosarcusina.core.readiness.ReadinessAsset
import com.ar.dosarcusina.core.readiness.ReadinessChecklist
import com.ar.dosarcusina.core.readiness.ReadinessEngine
import com.ar.dosarcusina.core.readiness.ReadinessScenario
import com.ar.dosarcusina.core.readiness.TravelData
import com.ar.dosarcusina.core.readiness.TripCandidates
import com.ar.dosarcusina.core.readiness.TripPlan
import com.ar.dosarcusina.core.readiness.TripRegion
import com.ar.dosarcusina.core.readiness.TripTraveller
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSButtonRole
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSCardNumbers
import com.ar.dosarcusina.ui.ds.DSCheckRow
import com.ar.dosarcusina.ui.ds.DSDateField
import com.ar.dosarcusina.ui.ds.DSEmptyState
import com.ar.dosarcusina.ui.ds.DSIcon
import com.ar.dosarcusina.ui.ds.DSIconSize
import com.ar.dosarcusina.ui.ds.DSMoreAction
import com.ar.dosarcusina.ui.ds.DSPinnedActionScaffold
import com.ar.dosarcusina.ui.ds.DSPrimaryButton
import com.ar.dosarcusina.ui.ds.DSRevealsValidation
import com.ar.dosarcusina.ui.ds.DSRowSeparator
import com.ar.dosarcusina.ui.ds.DSSecondaryButton
import com.ar.dosarcusina.ui.ds.DSSectionHeader
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextField
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSValidation
import com.ar.dosarcusina.ui.ds.DSValidationReveal
import com.ar.dosarcusina.ui.ds.LocalToday
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import com.ar.dosarcusina.ui.shell.AddSectionRequest
import com.ar.dosarcusina.ui.shell.DSDialog
import com.ar.dosarcusina.ui.shell.LocalAppGraph
import com.ar.dosarcusina.ui.shell.LocalShellRouter
import com.ar.dosarcusina.ui.shell.ShellSheet
import java.util.UUID

private sealed interface TripEditing {
    data object New : TripEditing
    data class Existing(val id: UUID) : TripEditing
}

private class TripStateHolder(
    private val graph: com.ar.dosarcusina.app.graph.AppGraph,
    private val holderID: UUID?,
    private val assets: List<ReadinessAsset>,
    private val engine: ReadinessEngine,
    private val today: CalendarDay,
) {
    var trips by mutableStateOf(graph.trips.load(today))
    val relevant: List<TripPlan>
        get() = trips.filter { plan -> holderID == null || TripTraveller.Member(holderID) in plan.travellers }
    var shownId by mutableStateOf(if (relevant.size == 1) relevant.first().id else null)
    var editing by mutableStateOf<TripEditing?>(if (relevant.isEmpty()) TripEditing.New else null)
    var draft by mutableStateOf(
        if (relevant.isEmpty()) {
            TripDraft.of(engine.defaultTrip(today, today, holderID, assets), withDates = false)
        } else {
            TripDraft()
        },
    )
    var reveal by mutableStateOf(DSValidationReveal())
    var ticked by mutableStateOf(emptySet<String>())
    var pendingAction by mutableStateOf<ReadinessAction?>(null)
    var isConfirmingRemoval by mutableStateOf(false)

    val shown: TripPlan? get() = trips.firstOrNull { it.id == shownId }

    fun startNewTrip() {
        draft = TripDraft.of(engine.defaultTrip(today, today, holderID, assets), withDates = false)
        reveal = DSValidationReveal()
        editing = TripEditing.New
    }

    fun showChecklist() {
        val targetId = (editing as? TripEditing.Existing)?.id ?: UUID.randomUUID()
        val plan = draft.toPlan(targetId)
        if (plan == null) {
            reveal = reveal.revealed()
            return
        }
        graph.trips.save(plan)
        trips = graph.trips.load(today)
        if (shownId != plan.id) ticked = emptySet()
        shownId = plan.id
        editing = null
        reveal = DSValidationReveal()
    }

    fun removeShown() {
        val id = shownId ?: return
        graph.trips.remove(id)
        trips = graph.trips.load(today)
        ticked = emptySet()
        val next = relevant
        shownId = next.singleOrNull()?.id
        if (next.isEmpty()) startNewTrip()
    }
}

/**
 * „Pleci din țară”: questions (when, where, who, car, pet), saved trip list, and checklist view,
 * matching iOS `TripChecklistView.swift`.
 */
@Composable
fun TripChecklistSection(
    holderID: UUID?,
    assets: List<ReadinessAsset>,
    holderTemplateKey: String?,
    engine: ReadinessEngine,
    onToolbarActionsChange: (List<DSMoreAction>) -> Unit,
) {
    val graph = LocalAppGraph.current
    val router = LocalShellRouter.current
    val today = LocalToday.current.day
    val state = remember(holderID) { TripStateHolder(graph, holderID, assets, engine, today) }

    val toolbarActions = remember(state.editing, state.shown, state.relevant.size) {
        tripToolbarActions(state)
    }
    LaunchedEffect(toolbarActions) { onToolbarActionsChange(toolbarActions) }

    val activeEditing = state.editing
    val activeShown = state.shown
    when {
        activeEditing != null -> TripQuestionsScreen(
            draft = state.draft,
            onDraftChange = { state.draft = it },
            reveal = state.reveal,
            candidates = engine.tripCandidates(assets),
            holderTemplateKey = holderTemplateKey,
            canCancel = activeEditing is TripEditing.Existing || activeShown != null || state.relevant.isNotEmpty(),
            isEditingExisting = activeEditing is TripEditing.Existing,
            onSubmit = state::showChecklist,
            onCancel = {
                state.editing = null
                state.reveal = DSValidationReveal()
            },
            onAddMember = { key -> router.sheets.present(ShellSheet.AddSection(AddSectionRequest(templateKey = key))) },
        )
        activeShown != null -> TripChecklistBody(
            plan = activeShown,
            checklist = remember(activeShown, assets, today) {
                engine.checklist(ReadinessScenario.Trip(activeShown), assets, today)
            },
            ticked = state.ticked,
            onEdit = {
                state.draft = TripDraft.of(activeShown, withDates = true)
                state.reveal = DSValidationReveal()
                state.editing = TripEditing.Existing(activeShown.id)
            },
            onToggleTicked = { id -> state.ticked = if (id in state.ticked) state.ticked - id else state.ticked + id },
            onAction = { state.pendingAction = it },
        )
        else -> TripListScreen(
            plans = state.relevant,
            assets = assets,
            today = today,
            engine = engine,
            onSelect = { plan ->
                if (state.shownId != plan.id) state.ticked = emptySet()
                state.shownId = plan.id
            },
            onAdd = state::startNewTrip,
        )
    }

    ReadinessActionsHost(pendingAction = state.pendingAction, onConsumed = { state.pendingAction = null })
    TripDeleteDialog(state)
}

@Composable
private fun TripDeleteDialog(state: TripStateHolder) {
    DSDialog(
        visible = state.isConfirmingRemoval,
        title = Word.app("Ștergi călătoria?").written(),
        message = Word.app("Actele și termenele rămân în dosar. Se șterge doar planul călătoriei.").written(),
        confirmTitle = Word.app("Șterge călătoria").written(),
        dismissTitle = Word.app("Nu acum").written(),
        role = DSButtonRole.DESTRUCTIVE,
        onConfirm = {
            state.isConfirmingRemoval = false
            state.removeShown()
        },
        onDismissRequest = { state.isConfirmingRemoval = false },
    )
}

private fun tripToolbarActions(state: TripStateHolder): List<DSMoreAction> {
    if (state.editing != null || state.shown == null) return emptyList()
    return buildList {
        if (state.relevant.size > 1) {
            add(
                DSMoreAction("all", Word.app("Toate călătoriile").written(), DSSymbol.BINDER) {
                    state.shownId = null
                },
            )
        }
        add(DSMoreAction("new", Word.app("Altă călătorie").written(), DSSymbol.ADD) { state.startNewTrip() })
        add(
            DSMoreAction(
                "remove",
                Word.app("Șterge călătoria").written(),
                DSSymbol.TRASH,
                DSButtonRole.DESTRUCTIVE,
            ) { state.isConfirmingRemoval = true },
        )
    }
}

@Composable
private fun TripChecklistBody(
    plan: TripPlan,
    checklist: ReadinessChecklist,
    ticked: Set<String>,
    onEdit: () -> Unit,
    onToggleTicked: (String) -> Unit,
    onAction: (ReadinessAction) -> Unit,
) {
    Column(
        modifier = Modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = DSSpace.m, vertical = DSSpace.m)
            .dsReadableWidth(),
        verticalArrangement = Arrangement.spacedBy(DSSpace.xl),
    ) {
        DSCard {
            Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
                Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xxs)) {
                    DSText(TripWording.departure(plan), DSTextStyle.TITLE)
                    DSText(TripWording.back(plan), DSTextStyle.SUBHEADLINE, color = DS.colors.secondaryLabel)
                }
                ReadinessSummaryLine(checklist)
                DSSecondaryButton(
                    title = Word.app("Schimbă călătoria").written(),
                    onClick = onEdit,
                    symbol = DSSymbol.CALENDAR,
                )
            }
        }
        if (checklist.groups.isEmpty()) {
            DSEmptyState(
                title = Word.app("Nimic de pregătit încă").written(),
                message = Word.app("Alege cine pleacă, cu ce mașină sau cu ce animal, și îți spun ce e pregătit.")
                    .written(),
                symbol = DSSymbol.DONE,
                actionTitle = Word.app("Schimbă călătoria").written(),
                onAction = onEdit,
            )
        } else {
            ReadinessGroupsView(
                groups = checklist.groups,
                ticked = ticked,
                onToggleTicked = onToggleTicked,
                onPerformAction = onAction,
            )
        }
    }
}

@Composable
private fun TripListScreen(
    plans: List<TripPlan>,
    assets: List<ReadinessAsset>,
    today: CalendarDay,
    engine: ReadinessEngine,
    onSelect: (TripPlan) -> Unit,
    onAdd: () -> Unit,
) {
    DSPinnedActionScaffold(
        action = {
            DSPrimaryButton(
                title = Word.app("Adaugă o călătorie").written(),
                onClick = onAdd,
                symbol = DSSymbol.ADD,
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(DSSpace.m)
                .dsReadableWidth(),
            verticalArrangement = Arrangement.spacedBy(DSSpace.s),
        ) {
            DSSectionHeader(Word.app("Călătoriile tale").written())
            plans.forEach { plan ->
                val checklist = remember(plan, assets, today) {
                    engine.checklist(ReadinessScenario.Trip(plan), assets, today)
                }
                DSCard(modifier = Modifier.clickable { onSelect(plan) }) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(DSSpace.s),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(DSSpace.xs),
                        ) {
                            DSText(TripWording.departure(plan), DSTextStyle.HEADLINE)
                            DSText(TripWording.back(plan), DSTextStyle.SUBHEADLINE, color = DS.colors.secondaryLabel)
                            ReadinessSummaryLine(checklist)
                        }
                        DSIcon(DSSymbol.CHEVRON, DS.colors.tertiaryLabel, size = DSIconSize.small)
                    }
                }
            }
        }
    }
}

@Composable
private fun TripQuestionsScreen(
    draft: TripDraft,
    onDraftChange: (TripDraft) -> Unit,
    reveal: DSValidationReveal,
    candidates: TripCandidates,
    holderTemplateKey: String?,
    canCancel: Boolean,
    isEditingExisting: Boolean,
    onSubmit: () -> Unit,
    onCancel: () -> Unit,
    onAddMember: (String) -> Unit,
) {
    DSRevealsValidation(reveal = reveal) {
        DSPinnedActionScaffold(
            action = {
                DSPrimaryButton(
                    title = Word.app("Vezi ce-ți trebuie").written(),
                    onClick = onSubmit,
                    symbol = DSSymbol.DONE,
                )
            },
            secondary = if (canCancel) {
                {
                    val cancelTitle = Word.app(if (isEditingExisting) "Renunță la schimbări" else "Renunță").written()
                    DSSecondaryButton(cancelTitle, onCancel)
                }
            } else {
                null
            },
        ) { padding ->
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(padding)
                    .padding(DSSpace.m)
                    .dsReadableWidth(),
                verticalArrangement = Arrangement.spacedBy(DSSpace.xl),
            ) {
                TripDatesAndRegionForm(draft, onDraftChange)
                TripParticipantsForm(draft, onDraftChange, candidates, holderTemplateKey, onAddMember)
            }
        }
    }
}

@Composable
private fun TripDatesAndRegionForm(draft: TripDraft, onDraftChange: (TripDraft) -> Unit) {
    val rules = TravelData.builtIn.rules
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
        DSSectionHeader(Word.app("Când").written())
        DSCard {
            Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
                DSDateField(
                    title = Word.app("Pleci pe").written(),
                    day = draft.start,
                    onDayChange = { onDraftChange(draft.copy(start = it)) },
                    isRequired = true,
                )
                DSDateField(
                    title = Word.app("Te întorci pe").written(),
                    day = draft.end,
                    onDayChange = { onDraftChange(draft.copy(end = it)) },
                    isRequired = true,
                    validator = { end ->
                        val start = draft.start
                        if (start != null && end < start) {
                            DSValidation.Invalid(
                                Word.app(
                                    "Întoarcerea e înainte de plecare. Alege o zi de după %@.",
                                    Word.text(DosarFormat.dayMonth(start)),
                                ).written(),
                            )
                        } else {
                            DSValidation.Valid
                        }
                    },
                )
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
        DSSectionHeader(Word.app("Unde").written())
        DSCard {
            Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
                TripRegion.entries.forEachIndexed { index, region ->
                    if (index > 0) DSRowSeparator()
                    DSCheckRow(
                        title = region.title,
                        isOn = draft.region == region,
                        onToggle = { onDraftChange(draft.copy(region = region)) },
                        subtitle = region.summary(rules),
                        isRadio = true,
                    )
                }
                DSRowSeparator()
                DSTextField(
                    title = Word.app("Țara sau orașul").written(),
                    value = draft.destination,
                    onValueChange = { onDraftChange(draft.copy(destination = it)) },
                    placeholder = Word.app("Grecia").written(),
                    footnote = Word.app("Doar pentru tine, ca să recunoști călătoria.").written(),
                    // The phone forgets a destination that holds a card number, so nothing is said about one.
                    cardNumbers = DSCardNumbers.NOT_KEPT,
                )
            }
        }
    }
}

@Composable
private fun TripParticipantsForm(
    draft: TripDraft,
    onDraftChange: (TripDraft) -> Unit,
    candidates: TripCandidates,
    holderTemplateKey: String?,
    onAddMember: (String) -> Unit,
) {
    TravellersSelectionCard(draft, onDraftChange, candidates, holderTemplateKey, onAddMember)
    if (candidates.vehicles.isNotEmpty()) {
        TripOptionCard(
            header = Word.app("Mergi cu mașina").written(),
            options = candidates.vehicles,
            selected = draft.vehicles,
            onToggle = { id ->
                val next = if (id in draft.vehicles) draft.vehicles - id else draft.vehicles + id
                onDraftChange(draft.copy(vehicles = next))
            },
        )
    }
    if (candidates.pets.isNotEmpty()) {
        TripOptionCard(
            header = Word.app("Vine și un animal").written(),
            options = candidates.pets,
            selected = draft.pets,
            onToggle = { id ->
                val next = if (id in draft.pets) draft.pets - id else draft.pets + id
                onDraftChange(draft.copy(pets = next))
            },
        )
    }
}

@Composable
private fun TravellersSelectionCard(
    draft: TripDraft,
    onDraftChange: (TripDraft) -> Unit,
    candidates: TripCandidates,
    holderTemplateKey: String?,
    onAddMember: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
        DSSectionHeader(Word.app("Cine pleacă").written())
        DSCard {
            if (candidates.travellers.isEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
                    DSText(
                        Word.app("Nu ai încă persoane în dosar. Adaugă-te, cu actele tale, ca să le verific.")
                            .written(),
                        DSTextStyle.SUBHEADLINE,
                    )
                    holderTemplateKey?.let { key ->
                        DSSecondaryButton(
                            title = Word.app("Adaugă o persoană").written(),
                            onClick = { onAddMember(key) },
                            symbol = DSSymbol.PERSON,
                        )
                    }
                }
            } else {
                candidates.travellers.forEachIndexed { index, candidate ->
                    if (index > 0) DSRowSeparator()
                    val on = candidate.traveller in draft.travellers
                    DSCheckRow(
                        title = candidate.name.render(),
                        isOn = on,
                        onToggle = {
                            val next = if (on) {
                                draft.travellers - candidate.traveller
                            } else {
                                draft.travellers + candidate.traveller
                            }
                            onDraftChange(draft.copy(travellers = next))
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun TripOptionCard(
    header: String,
    options: List<TripCandidates.Option>,
    selected: Set<UUID>,
    onToggle: (UUID) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
        DSSectionHeader(header)
        DSCard {
            options.forEachIndexed { index, option ->
                if (index > 0) DSRowSeparator()
                DSCheckRow(
                    title = option.name,
                    isOn = option.id in selected,
                    onToggle = { onToggle(option.id) },
                )
            }
        }
    }
}
