package com.ar.dosarcusina.ui.add

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.catalog.BinderLayout
import com.ar.dosarcusina.catalog.PlannedObligation
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.catalog.SectionOffers
import com.ar.dosarcusina.catalog.precision
import com.ar.dosarcusina.core.urgency.DuePrecision
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.schema.keptBlueprints
import com.ar.dosarcusina.store.schema.keptSections
import com.ar.dosarcusina.store.templates.behavior
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSCheckRow
import com.ar.dosarcusina.ui.ds.DSChoiceField
import com.ar.dosarcusina.ui.ds.DSCompactButton
import com.ar.dosarcusina.ui.ds.DSDateField
import com.ar.dosarcusina.ui.ds.DSListRow
import com.ar.dosarcusina.ui.ds.DSNotice
import com.ar.dosarcusina.ui.ds.DSNoticeKind
import com.ar.dosarcusina.ui.ds.DSPinnedActionScaffold
import com.ar.dosarcusina.ui.ds.DSPrimaryButton
import com.ar.dosarcusina.ui.ds.DSRevealsValidation
import com.ar.dosarcusina.ui.ds.DSSectionHeader
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSTemplateTint
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextField
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSValidation
import com.ar.dosarcusina.ui.ds.DSValidationReveal
import com.ar.dosarcusina.ui.ds.dsReadableWidth

private sealed interface SectionParentChoice {
    data class Existing(val asset: Asset) : SectionParentChoice
    data object NewHolder : SectionParentChoice
    data object None : SectionParentChoice
}

@Composable
internal fun CategoryPickerBody(
    offers: SectionOffers,
    templatesByKey: Map<String, CategoryTemplate>,
    showAll: Boolean,
    modifier: Modifier = Modifier,
    onToggleShowAll: () -> Unit,
    onSelectCategory: (CategoryTemplate) -> Unit,
    onCreateCustomCategory: () -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = DSSpace.m, vertical = DSSpace.m)
            .dsReadableWidth(),
        verticalArrangement = Arrangement.spacedBy(DSSpace.m),
    ) {
        if (offers.shortlist.isNotEmpty()) {
            DSSectionHeader(title = Word.app("Cele mai des folosite").written())
            CategoryOfferCard(offers.shortlist, templatesByKey, onSelectCategory)
        }
        if (offers.others.isNotEmpty()) {
            if (showAll) {
                DSSectionHeader(title = Word.app("Alte categorii").written())
                CategoryOfferCard(offers.others, templatesByKey, onSelectCategory)
            } else {
                DSCompactButton(
                    title = Word.app("Mai multe").written(),
                    onClick = onToggleShowAll,
                    symbol = DSSymbol.CHEVRON,
                )
            }
        }
        DSCard {
            DSListRow(
                title = Word.app("Altceva…").written(),
                subtitle = Word.app("Îi dai tu un nume și alegi ce ține minte.").written(),
                symbol = DSSymbol.ADD_OUTLINE,
                tint = DS.colors.accent,
                showsChevron = true,
                modifier = Modifier.clickable(onClick = onCreateCustomCategory),
            )
        }
    }
}

@Composable
private fun CategoryOfferCard(
    items: List<BinderLayout.CategoryInfo>,
    templatesByKey: Map<String, CategoryTemplate>,
    onSelect: (CategoryTemplate) -> Unit,
) {
    val colors = DS.colors
    DSCard {
        Column {
            items.forEachIndexed { index, info ->
                val template = templatesByKey[info.key] ?: return@forEachIndexed
                if (index > 0) com.ar.dosarcusina.ui.ds.DSRowSeparator()
                DSListRow(
                    title = AddSectionDraft.offerTitle(template),
                    symbol = DSSymbol.of(template.symbol),
                    tint = DSTemplateTint.color(template.tintRaw, colors),
                    showsChevron = true,
                    modifier = Modifier.clickable { onSelect(template) },
                )
            }
        }
    }
}

@Suppress("LongParameterList")
@Composable
internal fun AddSectionDetailsBody(
    template: CategoryTemplate,
    draft: AddSectionDraft,
    possibleParents: List<Asset>,
    fixedParent: Asset?,
    planned: List<PlannedObligation>,
    computedDocumentName: String?,
    revealAttempt: Int,
    isSaving: Boolean,
    saveError: String?,
    modifier: Modifier = Modifier,
    onDraftChange: (AddSectionDraft) -> Unit,
    onSave: () -> Unit,
) {
    DSPinnedActionScaffold(
        modifier = modifier,
        action = {
            DSPrimaryButton(
                title = Word.app("Adaugă").written(),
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
                SectionNameAndParentCard(
                    template = template,
                    draft = draft,
                    possibleParents = possibleParents,
                    fixedParent = fixedParent,
                    computedDocumentName = computedDocumentName,
                    onDraftChange = onDraftChange,
                )
                SectionDynamicFields(template = template, draft = draft, onDraftChange = onDraftChange)
                if (planned.isNotEmpty()) {
                    SectionPlannedObligations(planned = planned, draft = draft, onDraftChange = onDraftChange)
                }
                DSTextField(
                    title = Word.app("Note").written(),
                    value = draft.notes,
                    onValueChange = { onDraftChange(draft.copy(notes = it)) },
                    singleLine = false,
                )
                DSText(
                    text = Word.app("Detaliile le completezi oricând din pagina secțiunii, cu Editează.").written(),
                    style = DSTextStyle.FOOTNOTE,
                    color = DS.colors.secondaryLabel,
                )
            }
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun SectionNameAndParentCard(
    template: CategoryTemplate,
    draft: AddSectionDraft,
    possibleParents: List<Asset>,
    fixedParent: Asset?,
    computedDocumentName: String?,
    onDraftChange: (AddSectionDraft) -> Unit,
) {
    val nameValidation = if (draft.effectiveName(template, computedDocumentName).isEmpty()) {
        DSValidation.Invalid(Word.app("Scrie un nume pentru secțiunea nouă.").written())
    } else {
        DSValidation.Valid
    }
    DSTextField(
        title = Word.app("Nume").written(),
        value = draft.name,
        onValueChange = { onDraftChange(draft.copy(name = it)) },
        placeholder = computedDocumentName ?: Word.app("Numele secțiunii noi").written(),
        validation = nameValidation,
    )
    val belongRole = template.behavior.mayBelongTo
    if (fixedParent == null && belongRole != null) {
        ParentPickerBlock(
            role = belongRole,
            possibleParents = possibleParents,
            draft = draft,
            onDraftChange = onDraftChange,
        )
    }
}

@Composable
private fun ParentPickerBlock(
    role: Role,
    possibleParents: List<Asset>,
    draft: AddSectionDraft,
    onDraftChange: (AddSectionDraft) -> Unit,
) {
    val options = buildList {
        possibleParents.forEach { add(SectionParentChoice.Existing(it)) }
        if (role == Role.HOLDER) add(SectionParentChoice.NewHolder)
        add(SectionParentChoice.None)
    }
    val current: SectionParentChoice = when {
        draft.creatingNewHolder -> SectionParentChoice.NewHolder
        draft.selectedParentId != null -> possibleParents.firstOrNull { it.id == draft.selectedParentId }
            ?.let(SectionParentChoice::Existing) ?: SectionParentChoice.None
        else -> SectionParentChoice.None
    }
    DSChoiceField(
        title = BelongingWording.fieldTitle(role),
        options = options,
        optionTitle = { choice ->
            when (choice) {
                is SectionParentChoice.Existing -> choice.asset.name
                SectionParentChoice.NewHolder -> Word.app("Persoană nouă").written()
                SectionParentChoice.None -> Word.app("Niciuna").written()
            }
        },
        selection = current,
        footnote = BelongingWording.fieldFootnote(role),
        onChoose = { choice ->
            when (choice) {
                is SectionParentChoice.Existing ->
                    onDraftChange(draft.copy(selectedParentId = choice.asset.id, creatingNewHolder = false))
                SectionParentChoice.NewHolder ->
                    onDraftChange(draft.copy(selectedParentId = null, creatingNewHolder = true))
                SectionParentChoice.None, null ->
                    onDraftChange(draft.copy(selectedParentId = null, creatingNewHolder = false))
            }
        },
    )
    if (draft.creatingNewHolder) {
        DSTextField(
            title = Word.app("Numele persoanei").written(),
            value = draft.newHolderName,
            onValueChange = { onDraftChange(draft.copy(newHolderName = it)) },
            validation = if (draft.newHolderName.isBlank()) DSValidation.requiredMissing else DSValidation.Valid,
        )
    }
}

@Composable
private fun SectionDynamicFields(
    template: CategoryTemplate,
    draft: AddSectionDraft,
    onDraftChange: (AddSectionDraft) -> Unit,
) {
    val blueprints = template.keptBlueprints.items
    for (section in template.keptSections.items) {
        val visible = AddSectionDraft.visibleFields(section.fields, draft.values)
        if (visible.isEmpty()) continue
        if (section.title.isNotBlank()) DSSectionHeader(title = section.title)
        DSCard {
            Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
                for (field in visible) {
                    FieldEditor(
                        field = field,
                        values = draft.values,
                        onValuesChange = { next -> onDraftChange(draft.updatingValues(next, template)) },
                        urgencyRule = FieldValuesCheck.urgencyRuleForField(field.key, draft.values, blueprints),
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionPlannedObligations(
    planned: List<PlannedObligation>,
    draft: AddSectionDraft,
    onDraftChange: (AddSectionDraft) -> Unit,
) {
    DSSectionHeader(title = Word.app("Termene").written())
    DSCard {
        Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
            for (plan in planned) {
                val key = plan.blueprint.key
                // A month-only deadline (a first-aid kit) is written and picked as its month.
                val precision = plan.blueprint.precision
                val subtitle = plan.firstDue?.let { DosarFormat.day(it, precision) }
                    ?: Word.app("Alege data primului termen.").written()
                val needsDatePicker = plan.firstDue == null || draft.obligationFirstDates[key] != null
                DSCheckRow(
                    title = plan.blueprint.title,
                    isOn = plan.isSelected,
                    subtitle = subtitle,
                    onToggle = { ticked ->
                        onDraftChange(draft.copy(obligationOverrides = draft.obligationOverrides + (key to ticked)))
                    },
                    detail = if (plan.isSelected && needsDatePicker) {
                        {
                            DSDateField(
                                title = if (precision == DuePrecision.MONTH) {
                                    Word.app("Luna").written()
                                } else {
                                    Word.app("Data").written()
                                },
                                day = plan.firstDue,
                                onDayChange = { day ->
                                    val nextMap = if (day == null) {
                                        draft.obligationFirstDates - key
                                    } else {
                                        draft.obligationFirstDates + (key to day)
                                    }
                                    onDraftChange(draft.copy(obligationFirstDates = nextMap))
                                },
                                isRequired = true,
                                precision = precision,
                            )
                        }
                    } else {
                        null
                    },
                )
            }
        }
    }
}
