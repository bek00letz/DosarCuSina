package com.ar.dosarcusina.ui.readiness

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.templates.byKey
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSListRow
import com.ar.dosarcusina.ui.ds.DSRowSeparator
import com.ar.dosarcusina.ui.ds.DSSectionHeader
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.shell.AppRoute
import com.ar.dosarcusina.ui.shell.LocalShellRouter
import com.ar.dosarcusina.ui.shell.rememberBinderView
import java.util.UUID

/**
 * „Situații” pocket on a section's page: offers matching readiness checklists (trip on a household
 * member, sale/claim on a vehicle, claim on a home). Nothing shown when none apply.
 */
@Composable
fun SituationsCard(assetId: UUID) {
    val router = LocalShellRouter.current
    val (snapshot, _) = rememberBinderView()
    val situations = remember(snapshot, assetId) {
        val asset = snapshot.all(Tables.assets).firstOrNull { it.id == assetId }
        val template = asset?.let { snapshot.all(Tables.templates).byKey()[it.templateKey] }
        ReadinessBinderMapper.offeredSituations(template)
    }
    if (situations.isEmpty()) return

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(DSSpace.s),
    ) {
        DSSectionHeader(Word.app("Situații").written())
        DSCard {
            situations.forEachIndexed { index, situation ->
                if (index > 0) DSRowSeparator()
                DSListRow(
                    title = situation.title,
                    modifier = Modifier.clickable(role = Role.Button) {
                        router.push(AppRoute.Readiness(situation.routeFor(assetId)))
                    },
                    subtitle = situation.summary,
                    symbol = situation.symbol,
                    showsChevron = true,
                )
            }
        }
    }
}
