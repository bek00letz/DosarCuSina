package com.ar.dosarcusina.ui.readiness

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.core.readiness.ReadinessAction
import com.ar.dosarcusina.core.readiness.ReadinessAsset
import com.ar.dosarcusina.core.readiness.ReadinessEngine
import com.ar.dosarcusina.core.readiness.ReadinessPolicy
import com.ar.dosarcusina.core.readiness.ReadinessScenario
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.ds.Clipboard
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSActionValueRow
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSCheckRow
import com.ar.dosarcusina.ui.ds.DSEmptyState
import com.ar.dosarcusina.ui.ds.DSReadOnlyValueRow
import com.ar.dosarcusina.ui.ds.DSRowSeparator
import com.ar.dosarcusina.ui.ds.DSSectionHeader
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSValueAction
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import java.util.UUID

/** „Vinzi mașina”: what the buyer asks for, what to settle first, and what to cancel after. */
@Composable
fun SaleChecklistSection(
    assetId: UUID,
    assets: List<ReadinessAsset>,
    engine: ReadinessEngine,
) {
    val today = remember { DosarCalendar.today() }
    val checklist = remember(assetId, assets, today) {
        engine.checklist(ReadinessScenario.Sale(assetId), assets, today)
    }
    val carName = remember(assetId, assets) { assets.firstOrNull { it.id == assetId }?.name }
    var ticked by remember { mutableStateOf(emptySet<String>()) }
    var pendingAction by remember { mutableStateOf<ReadinessAction?>(null) }

    Column(
        modifier = Modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = DSSpace.m, vertical = DSSpace.m)
            .dsReadableWidth(),
        verticalArrangement = Arrangement.spacedBy(DSSpace.xl),
    ) {
        DSCard {
            Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
                carName?.let { DSText(it, DSTextStyle.TITLE) }
                ReadinessSummaryLine(checklist)
            }
        }
        ReadinessGroupsView(
            groups = checklist.groups,
            ticked = ticked,
            onToggleTicked = { id -> ticked = if (id in ticked) ticked - id else ticked + id },
            onPerformAction = { pendingAction = it },
        )
    }

    ReadinessActionsHost(pendingAction = pendingAction, onConsumed = { pendingAction = null })
}

/** „Ai avut o daună”: the policy to call, with number & phone, plus photos & papers checklist. */
@Composable
fun ClaimChecklistSection(
    assetId: UUID,
    assets: List<ReadinessAsset>,
    engine: ReadinessEngine,
) {
    val today = remember { DosarCalendar.today() }
    var chosenPolicy by remember { mutableStateOf<String?>(null) }
    var ticked by remember { mutableStateOf(emptySet<String>()) }
    var pendingAction by remember { mutableStateOf<ReadinessAction?>(null) }

    val checklist = remember(assetId, chosenPolicy, assets, today) {
        engine.checklist(ReadinessScenario.Claim(assetId, chosenPolicy), assets, today)
    }
    val isSensitive = remember(assetId, assets) { assets.firstOrNull { it.id == assetId }?.isSensitive ?: true }

    Column(
        modifier = Modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = DSSpace.m, vertical = DSSpace.m)
            .dsReadableWidth(),
        verticalArrangement = Arrangement.spacedBy(DSSpace.xl),
    ) {
        if (checklist.policyOptions.isEmpty()) {
            DSEmptyState(
                title = Word.app("Nicio asigurare în dosar").written(),
                message = Word.app(
                    "Adaugă polița pe pagina secțiunii și aici găsești numărul și telefonul de daune.",
                ).written(),
                symbol = DSSymbol.SHIELD,
            )
        } else {
            if (checklist.policyOptions.size > 1) {
                PolicyOptionsPicker(
                    options = checklist.policyOptions,
                    selectedKey = checklist.policy?.blueprintKey,
                    onSelect = { chosenPolicy = it },
                )
            }
            checklist.policy?.let { policy ->
                PolicyCallCard(
                    policy = policy,
                    showsWhen = checklist.policyOptions.size == 1,
                    isSensitive = isSensitive,
                )
            }
            ReadinessGroupsView(
                groups = checklist.groups,
                ticked = ticked,
                onToggleTicked = { id -> ticked = if (id in ticked) ticked - id else ticked + id },
                onPerformAction = { pendingAction = it },
            )
        }
    }

    ReadinessActionsHost(pendingAction = pendingAction, onConsumed = { pendingAction = null })
}

@Composable
private fun PolicyOptionsPicker(
    options: List<ReadinessPolicy>,
    selectedKey: String?,
    onSelect: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
        DSSectionHeader(Word.app("Ce asigurare folosești").written())
        DSCard {
            options.forEachIndexed { index, option ->
                if (index > 0) DSRowSeparator()
                DSCheckRow(
                    title = option.title,
                    isOn = selectedKey == option.blueprintKey,
                    onToggle = { onSelect(option.blueprintKey) },
                    subtitle = option.whenToUse?.render(),
                    isRadio = true,
                )
            }
        }
    }
}

@Composable
private fun PolicyCallCard(
    policy: ReadinessPolicy,
    showsWhen: Boolean,
    isSensitive: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.s)) {
        DSSectionHeader(policy.title)
        DSCard {
            Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
                policy.insurer?.let { DSText(it, DSTextStyle.HEADLINE) }
                if (showsWhen) {
                    policy.whenToUse?.let {
                        DSText(it.render(), DSTextStyle.SUBHEADLINE, color = DS.colors.secondaryLabel)
                    }
                }
                policy.claimsPhone?.let { phone ->
                    if (policy.insurer != null || showsWhen) DSRowSeparator()
                    DSActionValueRow(
                        title = Word.app("Telefon pentru daune").written(),
                        value = phone,
                        action = DSValueAction.CALL,
                    )
                }
                policy.policyNumber?.let { number ->
                    DSRowSeparator()
                    DSActionValueRow(
                        title = Word.app("Număr poliță").written(),
                        value = number,
                        action = DSValueAction.COPY,
                        copyKind = if (isSensitive) Clipboard.Kind.PERSONAL else Clipboard.Kind.ORDINARY,
                    )
                }
                policy.policyholderClass?.let { ownerClass ->
                    DSRowSeparator()
                    DSReadOnlyValueRow(
                        label = Word.app("Clasa proprietarului").written(),
                        value = ownerClass,
                    )
                }
                DSText(
                    Word.app("Sună cât mai repede, înainte să repari ceva.").written(),
                    DSTextStyle.FOOTNOTE,
                    Modifier.padding(top = DSSpace.xxs),
                    color = DS.colors.secondaryLabel,
                )
            }
        }
    }
}
