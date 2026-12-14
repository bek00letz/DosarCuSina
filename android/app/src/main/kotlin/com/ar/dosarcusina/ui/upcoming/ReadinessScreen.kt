package com.ar.dosarcusina.ui.upcoming

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.catalog.Role
import com.ar.dosarcusina.core.readiness.ReadinessRoute
import com.ar.dosarcusina.core.readiness.ReadinessSituation
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.templates.byKey
import com.ar.dosarcusina.store.templates.key
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSEmptyState
import com.ar.dosarcusina.ui.ds.DSMoreAction
import com.ar.dosarcusina.ui.ds.DSMoreActionsToolbar
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSTopBar
import com.ar.dosarcusina.ui.ds.LocalToday
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import com.ar.dosarcusina.ui.locks.LocalUnlockSession
import com.ar.dosarcusina.ui.locks.LockedGateView
import com.ar.dosarcusina.ui.locks.LockedWording
import com.ar.dosarcusina.ui.readiness.ClaimChecklistSection
import com.ar.dosarcusina.ui.readiness.ReadinessBinderMapper
import com.ar.dosarcusina.ui.readiness.SaleChecklistSection
import com.ar.dosarcusina.ui.readiness.TripChecklistSection
import com.ar.dosarcusina.ui.readiness.title
import com.ar.dosarcusina.ui.shell.LocalShellRouter
import com.ar.dosarcusina.ui.shell.RouteLock
import com.ar.dosarcusina.ui.shell.ScreenLock
import com.ar.dosarcusina.ui.shell.rememberBinderView
import java.util.UUID

/**
 * A situation's checklist (`AppRoute.Readiness`): „Pleci din țară”, „Vinzi mașina”, „Ai avut o daună”.
 * Reads the binder through [ReadinessEngine], and gates sensitive sections behind [LockedGateView].
 */
@Composable
fun ReadinessScreen(route: ReadinessRoute) {
    val router = LocalShellRouter.current
    val unlockSession = LocalUnlockSession.current
    val (snapshot, binderLocks) = rememberBinderView()
    val engine = remember { ReadinessBinderMapper.engine() }
    val zone = LocalToday.current.zone
    val readinessAssets = remember(snapshot, binderLocks, zone) {
        ReadinessBinderMapper.map(snapshot, binderLocks, zone = zone)
    }
    val holderTemplateKey = remember(snapshot) {
        snapshot.all(Tables.templates).byKey().key(Role.HOLDER)
    }
    var toolbarActions by remember { mutableStateOf<List<DSMoreAction>>(emptyList()) }

    val situation = routeSituation(route)
    val requiredAssetId = routeAssetId(route)
    val missingRecord = requiredAssetId != null && readinessAssets.none { it.id == requiredAssetId }
    val readsSensitive = remember(route, readinessAssets) {
        engine.readsSensitive(route, readinessAssets)
    }
    val screenLock = when (route) {
        is ReadinessRoute.Sale -> RouteLock.Section(route.assetID)
        is ReadinessRoute.Claim -> RouteLock.Section(route.assetID)
        is ReadinessRoute.Trip -> if (readsSensitive) RouteLock.UnknownSection else RouteLock.Open
    }

    ScreenLock(screenLock) {
        Column(modifier = Modifier.fillMaxSize().background(DS.colors.background)) {
            DSTopBar(
                title = situation.title,
                onBack = { router.pop() },
                trailing = { DSMoreActionsToolbar(toolbarActions) },
            )
            ReadinessBody(
                route = route,
                situation = situation,
                missingRecord = missingRecord,
                readsSensitive = readsSensitive,
                readinessAssets = readinessAssets,
                holderTemplateKey = holderTemplateKey,
                engine = engine,
                unlockSession = unlockSession,
                onToolbarActionsChange = { toolbarActions = it },
            )
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun ReadinessBody(
    route: ReadinessRoute,
    situation: com.ar.dosarcusina.core.readiness.ReadinessSituation,
    missingRecord: Boolean,
    readsSensitive: Boolean,
    readinessAssets: List<com.ar.dosarcusina.core.readiness.ReadinessAsset>,
    holderTemplateKey: String?,
    engine: com.ar.dosarcusina.core.readiness.ReadinessEngine,
    unlockSession: com.ar.dosarcusina.ui.locks.UnlockSession,
    onToolbarActionsChange: (List<DSMoreAction>) -> Unit,
) {
    when {
        missingRecord -> MissingRecordBody()
        readsSensitive && !unlockSession.isUnlocked -> LockedGateView(
            title = Word.app("„%@” e protejat", Word.text(situation.title)).written(),
            message = Word.app(
                "Deschide cu %@ ca să vezi ce e înăuntru.",
                Word.text(LockedWording.deviceUnlock),
            ).written(),
            reason = Word.app("Deschide secțiunea „%@”.", Word.text(situation.title)).written(),
            session = unlockSession,
        )
        else -> when (route) {
            is ReadinessRoute.Trip -> TripChecklistSection(
                holderID = route.holderID,
                assets = readinessAssets,
                holderTemplateKey = holderTemplateKey,
                engine = engine,
                onToolbarActionsChange = onToolbarActionsChange,
            )
            is ReadinessRoute.Sale -> SaleChecklistSection(
                assetId = route.assetID,
                assets = readinessAssets,
                engine = engine,
            )
            is ReadinessRoute.Claim -> ClaimChecklistSection(
                assetId = route.assetID,
                assets = readinessAssets,
                engine = engine,
            )
        }
    }
}

@Composable
private fun MissingRecordBody() {
    Box(modifier = Modifier.fillMaxSize().padding(DSSpace.m)) {
        DSEmptyState(
            title = Word.app("Nu mai e aici").written(),
            message = Word.app("Secțiunea nu mai există").written(),
            symbol = DSSymbol.FOLDER,
            modifier = Modifier.dsReadableWidth(),
        )
    }
}

private fun routeSituation(route: ReadinessRoute): ReadinessSituation = when (route) {
    is ReadinessRoute.Trip -> ReadinessSituation.TRIP
    is ReadinessRoute.Sale -> ReadinessSituation.SALE
    is ReadinessRoute.Claim -> ReadinessSituation.CLAIM
}

private fun routeAssetId(route: ReadinessRoute): UUID? = when (route) {
    is ReadinessRoute.Trip -> null
    is ReadinessRoute.Sale -> route.assetID
    is ReadinessRoute.Claim -> route.assetID
}
