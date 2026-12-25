@file:Suppress("MatchingDeclarationName") // ManualAddMode and ManualAddFlow live together.

package com.ar.dosarcusina.ui.add

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.core.values.RomanianText
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.history.VisitForm
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.ui.dosar.AddPersonalDocumentContent
import com.ar.dosarcusina.ui.dosar.AddPersonalDocumentFlow
import com.ar.dosarcusina.ui.dosar.AddSectionFlow
import com.ar.dosarcusina.ui.dosar.AddVisitContent
import com.ar.dosarcusina.ui.dosar.HolderDocumentFiling
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSEmptyState
import com.ar.dosarcusina.ui.ds.DSListRow
import com.ar.dosarcusina.ui.ds.DSRowSeparator
import com.ar.dosarcusina.ui.ds.DSSheetTopBar
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSTemplateTint
import com.ar.dosarcusina.ui.ds.DSTopBar
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import com.ar.dosarcusina.ui.locks.SectionRowGate
import com.ar.dosarcusina.ui.shell.AddSectionRequest
import com.ar.dosarcusina.ui.shell.LocalLockGate
import com.ar.dosarcusina.ui.shell.RouteLock
import com.ar.dosarcusina.ui.shell.RouteLockGate
import com.ar.dosarcusina.ui.shell.rememberBinderView

/** Steps inside [ManualAddFlow] when adding items manually without a scanned document. */
enum class ManualAddMode {
    MENU,
    PICK_SECTION_FOR_DEADLINE,
    DEADLINE_FORM,
    PICK_SECTION_FOR_VISIT,
    VISIT_FORM,
    PERSONAL_DOCUMENT,
    ADD_SECTION,
    CUSTOM_CATEGORY,
    ;

    companion object {
        /**
         * The step shown for [chosen]: a form for a section only while its section is there ([template]
         * is its category's, null when it isn't) and takes it, else the list it is chosen from.
         */
        fun shown(chosen: ManualAddMode, template: CategoryTemplate?): ManualAddMode = when {
            chosen == DEADLINE_FORM && template == null -> PICK_SECTION_FOR_DEADLINE
            chosen == VISIT_FORM && template?.let(VisitForm::of) == null -> PICK_SECTION_FOR_VISIT
            else -> chosen
        }
    }
}

/**
 * Guided manual-entry sheet launched from [AddRoot]: lets the person pick a section and add a
 * deadline, visit, personal document, new section, or custom category.
 */
@Composable
fun ManualAddFlow(
    initialMode: ManualAddMode = ManualAddMode.MENU,
    onDone: () -> Unit,
) {
    val (snap, _) = rememberBinderView()
    var chosenMode by rememberSaveable(initialMode) { mutableStateOf(initialMode) }
    // The section a form is for, by its id in the sheet's saved state, so the form comes back when
    // Android makes the screen again; read from the binder as it is now.
    var selectedAssetId by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedAsset = remember(snap, selectedAssetId) {
        selectedAssetId?.let { id -> snap.all(Tables.assets).firstOrNull { it.id.toString() == id } }
    }
    val templatesByKey = remember(snap) { snap.all(Tables.templates).associateBy { it.key } }
    // A form whose section isn't there (deleted, or not known after Android closed the app) goes back
    // to choosing one: never an empty page.
    val mode = ManualAddMode.shown(chosenMode, selectedAsset?.let { templatesByKey[it.templateKey] })

    when (mode) {
        ManualAddMode.ADD_SECTION -> AddSectionFlow(request = AddSectionRequest(), onAdded = { _, _ -> onDone() })
        ManualAddMode.CUSTOM_CATEGORY -> CustomCategoryForm(editingKey = null, onSaved = { onDone() })
        ManualAddMode.PERSONAL_DOCUMENT ->
            AddPersonalDocumentFlow(holderId = null, filing = HolderDocumentFiling.HOLDERS_OWN, onFiled = { onDone() })
        else -> ManualAddScaffold(
            initialMode = initialMode,
            mode = mode,
            snap = snap,
            templatesByKey = templatesByKey,
            selectedAsset = selectedAsset,
            onNavigate = { next, asset ->
                if (asset != null) selectedAssetId = asset.id.toString()
                chosenMode = next
            },
            onDone = onDone,
        )
    }
}

@Suppress("LongParameterList")
@Composable
private fun ManualAddScaffold(
    initialMode: ManualAddMode,
    mode: ManualAddMode,
    snap: BinderSnapshot,
    templatesByKey: Map<String, CategoryTemplate>,
    selectedAsset: Asset?,
    onNavigate: (ManualAddMode, Asset?) -> Unit,
    onDone: () -> Unit,
) {
    // A step's title names its section only while the section is open.
    val gate = LocalLockGate.current
    val shownAsset = selectedAsset?.takeUnless { gate.isClosed(RouteLock.Section(it.id)) }
    val title = when (mode) {
        ManualAddMode.PICK_SECTION_FOR_DEADLINE, ManualAddMode.PICK_SECTION_FOR_VISIT ->
            Word.app("Unde adaugi?").written()
        ManualAddMode.DEADLINE_FORM -> shownAsset?.name ?: Word.app("Termen").written()
        ManualAddMode.VISIT_FORM -> shownAsset?.name ?: Word.app("Vizită").written()
        else -> Word.app("Scriu eu").written()
    }
    Scaffold(
        topBar = {
            if (mode == ManualAddMode.MENU || (mode == initialMode && initialMode != ManualAddMode.MENU)) {
                DSSheetTopBar(title = title)
            } else {
                val backTarget = when (mode) {
                    ManualAddMode.DEADLINE_FORM -> ManualAddMode.PICK_SECTION_FOR_DEADLINE
                    ManualAddMode.VISIT_FORM -> ManualAddMode.PICK_SECTION_FOR_VISIT
                    else -> ManualAddMode.MENU
                }
                DSTopBar(title = title, onBack = { onNavigate(backTarget, null) })
            }
        },
    ) { padding ->
        ManualAddBody(
            mode = mode,
            snap = snap,
            templatesByKey = templatesByKey,
            selectedAsset = selectedAsset,
            modifier = Modifier.fillMaxSize().padding(padding),
            onNavigate = onNavigate,
            onDone = onDone,
        )
    }
}

@Suppress("LongParameterList")
@Composable
private fun ManualAddBody(
    mode: ManualAddMode,
    snap: BinderSnapshot,
    templatesByKey: Map<String, CategoryTemplate>,
    selectedAsset: Asset?,
    modifier: Modifier,
    onNavigate: (ManualAddMode, Asset?) -> Unit,
    onDone: () -> Unit,
) {
    when (mode) {
        ManualAddMode.MENU -> ManualMenuList(
            modifier = modifier,
            onPickDeadline = { onNavigate(ManualAddMode.PICK_SECTION_FOR_DEADLINE, null) },
            onPickVisit = { onNavigate(ManualAddMode.PICK_SECTION_FOR_VISIT, null) },
            onPickDocument = { onNavigate(ManualAddMode.PERSONAL_DOCUMENT, null) },
            onPickSection = { onNavigate(ManualAddMode.ADD_SECTION, null) },
            onPickCategory = { onNavigate(ManualAddMode.CUSTOM_CATEGORY, null) },
        )
        ManualAddMode.PICK_SECTION_FOR_DEADLINE -> SectionPickerList(
            sections = remember(snap) { realSections(snap) },
            templatesByKey = templatesByKey,
            modifier = modifier,
            onSelect = { onNavigate(ManualAddMode.DEADLINE_FORM, it) },
            onAddSection = { onNavigate(ManualAddMode.ADD_SECTION, null) },
        )
        ManualAddMode.PICK_SECTION_FOR_VISIT -> SectionPickerList(
            sections = remember(snap, templatesByKey) {
                realSections(snap).filter { asset -> templatesByKey[asset.templateKey]?.let(VisitForm::of) != null }
            },
            templatesByKey = templatesByKey,
            modifier = modifier,
            onSelect = { onNavigate(ManualAddMode.VISIT_FORM, it) },
            onAddSection = { onNavigate(ManualAddMode.ADD_SECTION, null) },
        )
        ManualAddMode.DEADLINE_FORM, ManualAddMode.VISIT_FORM, ManualAddMode.PERSONAL_DOCUMENT ->
            ManualAssetEntryBody(mode, snap, templatesByKey, selectedAsset, modifier, onDone)
        ManualAddMode.ADD_SECTION, ManualAddMode.CUSTOM_CATEGORY -> Unit
    }
}

@Suppress("LongParameterList")
@Composable
private fun ManualAssetEntryBody(
    mode: ManualAddMode,
    snap: BinderSnapshot,
    templatesByKey: Map<String, CategoryTemplate>,
    selectedAsset: Asset?,
    modifier: Modifier,
    onDone: () -> Unit,
) {
    when (mode) {
        ManualAddMode.DEADLINE_FORM -> {
            val asset = selectedAsset ?: return
            SectionStepGate(asset, modifier) { inner ->
                DeadlineFormContent(asset, templatesByKey[asset.templateKey], inner, onSaved = onDone)
            }
        }
        ManualAddMode.VISIT_FORM -> {
            val asset = selectedAsset ?: return
            val form = templatesByKey[asset.templateKey]?.let(VisitForm::of) ?: return
            SectionStepGate(asset, modifier) { inner ->
                AddVisitContent(asset = asset, form = form, modifier = inner, onSaved = onDone)
            }
        }
        else -> {
            val docTpl = PersonalDocumentDraft.documentTemplate(snap) ?: return
            AddPersonalDocumentContent(
                holderId = null,
                filing = HolderDocumentFiling.HOLDERS_OWN,
                template = docTpl,
                modifier = modifier,
                onFiled = { onDone() },
            )
        }
    }
}

/**
 * A step that writes into [asset] (its deadline form, its visit form), drawn only while the section's
 * category is open, behind the one route gate ([RouteLockGate] with [RouteLock.Section]), as the iOS
 * app's `SectionIDLockGate` around each of „Scriu eu”'s steps. Locked, it shows the locked state with
 * „Deblochează” and nothing of the form; its sheets live behind the same lock.
 */
@Composable
private fun SectionStepGate(asset: Asset, modifier: Modifier, content: @Composable (Modifier) -> Unit) {
    Box(modifier) {
        RouteLockGate(lock = RouteLock.Section(asset.id)) { content(Modifier.fillMaxSize()) }
    }
}

@Composable
private fun ManualMenuList(
    modifier: Modifier,
    onPickDeadline: () -> Unit,
    onPickVisit: () -> Unit,
    onPickDocument: () -> Unit,
    onPickSection: () -> Unit,
    onPickCategory: () -> Unit,
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = DSSpace.m, vertical = DSSpace.m)
            .dsReadableWidth(),
        verticalArrangement = Arrangement.spacedBy(DSSpace.m),
    ) {
        DSCard {
            Column {
                DSListRow(
                    title = Word.app("Adaugă o secțiune").written(),
                    symbol = DSSymbol.FOLDER,
                    tint = DS.colors.accent,
                    showsChevron = true,
                    modifier = Modifier.clickable(onClick = onPickSection),
                )
                DSRowSeparator()
                DSListRow(
                    title = Word.app("Un document nou").written(),
                    symbol = DSSymbol.IDENTITY,
                    tint = DS.colors.accent,
                    showsChevron = true,
                    modifier = Modifier.clickable(onClick = onPickDocument),
                )
                DSRowSeparator()
                DSListRow(
                    title = Word.app("Adaugă un termen").written(),
                    symbol = DSSymbol.CALENDAR_ADD,
                    tint = DS.colors.accent,
                    showsChevron = true,
                    modifier = Modifier.clickable(onClick = onPickDeadline),
                )
                DSRowSeparator()
                DSListRow(
                    title = Word.app("Vizită").written(),
                    symbol = DSSymbol.WRENCH,
                    tint = DS.colors.accent,
                    showsChevron = true,
                    modifier = Modifier.clickable(onClick = onPickVisit),
                )
                DSRowSeparator()
                DSListRow(
                    title = Word.app("Categorie nouă").written(),
                    symbol = DSSymbol.ADD_OUTLINE,
                    tint = DS.colors.accent,
                    showsChevron = true,
                    modifier = Modifier.clickable(onClick = onPickCategory),
                )
            }
        }
    }
}

@Composable
private fun SectionPickerList(
    sections: List<Asset>,
    templatesByKey: Map<String, CategoryTemplate>,
    modifier: Modifier,
    onSelect: (Asset) -> Unit,
    onAddSection: () -> Unit,
) {
    val colors = DS.colors
    if (sections.isEmpty()) {
        DSEmptyState(
            title = Word.app("Nimic aici încă").written(),
            message = Word.app(
                "Adaugă un document, o mașină sau o factură și îți spun din timp ce urmează.",
            ).written(),
            actionTitle = Word.app("Adaugă o secțiune").written(),
            onAction = onAddSection,
            modifier = modifier,
        )
        return
    }
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = DSSpace.m, vertical = DSSpace.m)
            .dsReadableWidth(),
    ) {
        DSCard {
            Column {
                sections.forEachIndexed { index, asset ->
                    if (index > 0) DSRowSeparator()
                    val tpl = templatesByKey[asset.templateKey]
                    // A locked section is named only as locked; choosing it opens its step behind the lock.
                    SectionRowGate(asset = asset, onClick = { onSelect(asset) }) {
                        DSListRow(
                            title = asset.name,
                            subtitle = tpl?.name,
                            symbol = DSSymbol.of(asset.symbolOverride ?: tpl?.symbol),
                            tint = DSTemplateTint.color(asset.tintOverrideRaw ?: tpl?.tintRaw, colors),
                            showsChevron = true,
                            modifier = Modifier.clickable { onSelect(asset) },
                        )
                    }
                }
            }
        }
    }
}

private fun realSections(snap: BinderSnapshot): List<Asset> =
    snap.all(Tables.assets)
        .filterNot { it.isExample }
        .sortedWith(compareBy({ RomanianText.fold(it.name) }, { it.name }))
