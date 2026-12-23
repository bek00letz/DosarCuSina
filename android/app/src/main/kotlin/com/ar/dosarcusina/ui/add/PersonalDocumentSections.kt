package com.ar.dosarcusina.ui.add

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.archive.v3.FieldValue
import com.ar.dosarcusina.core.documents.DocumentTypeCatalog
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.schema.keptBlueprints
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSButtonRole
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSCheckRow
import com.ar.dosarcusina.ui.ds.DSChoiceField
import com.ar.dosarcusina.ui.ds.DSCompactButton
import com.ar.dosarcusina.ui.ds.DSLinkButton
import com.ar.dosarcusina.ui.ds.DSSectionHeader
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextField
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSValidation
import com.ar.dosarcusina.ui.ds.LocalToday
import com.ar.dosarcusina.ui.locks.SectionRowGate

@Composable
internal fun DocumentTypeSection(
    draft: PersonalDocumentDraft,
    template: CategoryTemplate,
    onDraftChange: (PersonalDocumentDraft) -> Unit,
) {
    val types = DocumentTypeCatalog.builtIn
    val selectedType = draft.selectedTypeKey?.let { key -> types.types.firstOrNull { it.key == key } }
    val variants = selectedType?.let { types.variants(it.key) }.orEmpty()
    val selectedVariant = draft.selectedVariantKey?.let { key -> variants.firstOrNull { it.key == key } }

    DSCard {
        Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
            DSChoiceField(
                title = Word.app("Ce document e").written(),
                options = types.types,
                optionTitle = { it.label },
                selection = selectedType,
                validation = if (draft.hasTypeSelected()) DSValidation.Valid else DSValidation.requiredMissing,
                onChoose = { type ->
                    if (type != null) {
                        val nextValues = draft.values.with(types.typeField, FieldValue.Text(type.key))
                        onDraftChange(draft.updatingValues(nextValues, template))
                    }
                },
            )
            if (variants.isNotEmpty()) {
                DSChoiceField(
                    title = Word.app("Tip document").written(),
                    options = variants,
                    optionTitle = { it.label },
                    selection = selectedVariant,
                    allowsNone = true,
                    onChoose = { variant ->
                        val nextValues = draft.values.with(types.variantField, variant?.key?.let(FieldValue::Text))
                        onDraftChange(draft.updatingValues(nextValues, template))
                    },
                )
            }
        }
    }
}

@Composable
internal fun DocumentHolderSection(
    holders: List<Asset>,
    fixedHolder: Asset?,
    allowsNoHolder: Boolean,
    draft: PersonalDocumentDraft,
    onDraftChange: (PersonalDocumentDraft) -> Unit,
) {
    if (fixedHolder != null) return
    val options = buildList {
        holders.forEach { add(DocumentHolderChoice.Existing(it)) }
        add(DocumentHolderChoice.NewHolder)
        if (allowsNoHolder) add(DocumentHolderChoice.None)
    }
    val current = when {
        draft.creatingNewHolder -> DocumentHolderChoice.NewHolder
        draft.holderId != null -> holders.firstOrNull { it.id == draft.holderId }
            ?.let(DocumentHolderChoice::Existing) ?: DocumentHolderChoice.None
        else -> DocumentHolderChoice.None
    }
    DSCard {
        Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
            DSChoiceField(
                title = Word.app("Al cui este").written(),
                options = options,
                optionTitle = { choice ->
                    when (choice) {
                        is DocumentHolderChoice.Existing -> choice.holder.name
                        DocumentHolderChoice.NewHolder -> Word.app("Persoană nouă").written()
                        DocumentHolderChoice.None -> Word.app("Fără titular").written()
                    }
                },
                selection = current,
                onChoose = { chosen ->
                    when (chosen) {
                        is DocumentHolderChoice.Existing -> onDraftChange(
                            draft.copy(holderId = chosen.holder.id, creatingNewHolder = false),
                        )
                        DocumentHolderChoice.NewHolder -> onDraftChange(
                            draft.copy(holderId = null, creatingNewHolder = true),
                        )
                        DocumentHolderChoice.None, null -> onDraftChange(
                            draft.copy(holderId = null, creatingNewHolder = false),
                        )
                    }
                },
            )
            if (draft.creatingNewHolder) {
                DSTextField(
                    title = Word.app("Numele persoanei").written(),
                    value = draft.newHolderName,
                    onValueChange = { onDraftChange(draft.copy(newHolderName = it)) },
                    validation = if (draft.newHolderName.isBlank()) {
                        DSValidation.requiredMissing
                    } else {
                        DSValidation.Valid
                    },
                )
            }
        }
    }
}

@Composable
internal fun DocumentFieldsAndAttachmentSection(
    template: CategoryTemplate,
    draft: PersonalDocumentDraft,
    replaceable: ReplaceableDocument?,
    picked: PickedDocument?,
    onDraftChange: (PersonalDocumentDraft) -> Unit,
    onPickFile: () -> Unit,
    onRemoveFile: () -> Unit,
) {
    val today = LocalToday.current.day
    val visibleFields = PersonalDocumentDraft.visibleFields(template, draft.values)
    val blueprints = template.keptBlueprints.items
    if (visibleFields.isNotEmpty()) {
        DSCard {
            Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
                for (field in visibleFields) {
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
    PersonalDocumentDraft.expirySummary(draft.values, template, today)?.let { line ->
        DSText(text = line, style = DSTextStyle.FOOTNOTE, color = DS.colors.secondaryLabel)
    }
    if (replaceable != null) {
        DSCard {
            // The document it replaces, by the one row rule: a locked one is named only as locked.
            val renewalRow: @Composable (String) -> Unit = { subtitle ->
                DSCheckRow(
                    title = Word.app("Ai reînnoit actul").written(),
                    subtitle = subtitle,
                    isOn = draft.closeExistingRenewal,
                    onToggle = { onDraftChange(draft.copy(closeExistingRenewal = it)) },
                )
            }
            SectionRowGate(asset = replaceable.document, locked = renewalRow) {
                renewalRow(replaceable.document.name)
            }
        }
    }
    DocumentAttachmentCard(picked = picked, onPickFile = onPickFile, onRemoveFile = onRemoveFile)
    DSTextField(
        title = Word.app("Note").written(),
        value = draft.notes,
        onValueChange = { onDraftChange(draft.copy(notes = it)) },
        singleLine = false,
    )
}

@Composable
private fun DocumentAttachmentCard(
    picked: PickedDocument?,
    onPickFile: () -> Unit,
    onRemoveFile: () -> Unit,
) {
    DSSectionHeader(title = Word.app("Poza documentului").written())
    DSCard {
        if (picked == null) {
            DSCompactButton(
                title = Word.app("Din Fișiere").written(),
                onClick = onPickFile,
                symbol = DSSymbol.DOCUMENT,
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DSText(text = picked.displayName, style = DSTextStyle.BODY, modifier = Modifier.weight(1f))
                DSLinkButton(
                    title = Word.app("Scoate poza").written(),
                    onClick = onRemoveFile,
                    role = DSButtonRole.DESTRUCTIVE,
                )
            }
        }
    }
}
