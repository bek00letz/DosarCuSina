package com.ar.dosarcusina.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.ar.dosarcusina.app.BuildConfig
import com.ar.dosarcusina.app.ai.AIProvider
import com.ar.dosarcusina.app.ai.AISettingsStore
import com.ar.dosarcusina.app.sideeffects.ReminderChannels
import com.ar.dosarcusina.catalog.Box as CatalogBox
import com.ar.dosarcusina.core.reminders.ReminderClock
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.locks.BinderLocks
import com.ar.dosarcusina.store.templates.behavior
import com.ar.dosarcusina.store.templates.byKey
import com.ar.dosarcusina.ui.codes.RecoveryCodePage
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSheetTopBar
import com.ar.dosarcusina.ui.ds.DSTopBar
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import com.ar.dosarcusina.ui.locks.AppLockChoice
import com.ar.dosarcusina.ui.locks.LockedWording
import com.ar.dosarcusina.ui.shell.LocalAppGraph
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.PREF_NOTIFICATIONS_ON
import com.ar.dosarcusina.ui.shell.SettingsSection
import com.ar.dosarcusina.ui.shell.rememberBinderView
import com.ar.dosarcusina.ui.upcoming.LocalReminderPermission
import com.ar.dosarcusina.ui.upcoming.ReminderAuthorization
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Settings (`Setări`): hub listing each page with its plain-language status, plus pushed detail
 * pages matching iOS `SettingsPages.swift` (omitting iOS-only iCloud & Spotlight settings).
 */
@Composable
fun SettingsScreen(initialSection: SettingsSection?) {
    // The pages open are kept with the sheet, so Setări comes back on the page the person left (and
    // a picker opened there answers it) when Android closes the app in the background.
    val pages = rememberSaveable(initialSection, saver = SettingsPage.openPagesSaver) {
        SettingsPage.opening(initialSection).toMutableStateList()
    }
    val currentPage = pages.lastOrNull()

    BackHandler(enabled = pages.isNotEmpty()) { pages.removeAt(pages.lastIndex) }

    Column(modifier = Modifier.fillMaxSize().background(DS.colors.background)) {
        // Setări is a sheet: its first page closes it („Închide”, as on the iPhone), a page inside goes back to it.
        if (currentPage == null) {
            DSSheetTopBar(title = Word.app("Setări").written(), cancelTitle = Word.app("Închide").written())
        } else {
            DSTopBar(title = currentPage.title, onBack = { pages.removeAt(pages.lastIndex) })
        }
        if (currentPage == null) {
            SettingsHub(onOpenPage = { page -> pages.add(page) })
        } else {
            SettingsPageBody(
                page = currentPage,
                onOpenPage = { page -> pages.add(page) },
            )
        }
    }
}

@Composable
private fun SettingsHub(onOpenPage: (SettingsPage) -> Unit) {
    val context = LocalContext.current
    val graph = LocalAppGraph.current
    val binder = LocalOpenBinder.current
    val prefs by graph.preferences.values.collectAsState()
    val (snapshot, binderLocks) = rememberBinderView()
    val repairState by binder.repairs.state.collectAsState()
    val lockGeneration by binder.locks.choices.generation.collectAsState()
    val aiSettings = remember(context, graph.preferences) {
        AISettingsStore.forGraph(context, graph.preferences)
    }
    val aiRevision by aiSettings.revision.collectAsState()
    // Read again whenever the app comes back to the front (ReminderPermission).
    val permissionStatus = LocalReminderPermission.current?.status

    val statusContext = remember(
        snapshot, binderLocks, prefs, repairState, lockGeneration, aiRevision, permissionStatus,
    ) {
        SettingsHubStatus(
            systemAllowed = permissionStatus?.let { it == ReminderAuthorization.AUTHORIZED }
                ?: ReminderChannels.appMayNotify(context),
            notificationsOn = (prefs[PREF_NOTIFICATIONS_ON] as? JsonPrimitive)?.booleanOrNull ?: true,
            minuteOfDay = (prefs[PREF_REMINDER_MINUTE] as? JsonPrimitive)?.intOrNull
                ?: ReminderClock.DEFAULT_MINUTE_OF_DAY,
            appLockOn = AppLockChoice.isOn(prefs),
            needsChoosingAgain = binder.locks.choices.needsChoosingAgain,
            snapshot = snapshot,
            binderLocks = binderLocks,
            repairsCount = repairState.pending.size,
            readyAIProvider = aiSettings.current?.provider,
        )
    }
    val hasExamples = remember(snapshot) { snapshot.all(Tables.assets).any { it.isExample } }
    val groups = remember(hasExamples) { SettingsPage.groups(hasExamples) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = DSSpace.m, vertical = DSSpace.m),
        verticalArrangement = Arrangement.spacedBy(DSSpace.l),
    ) {
        groups.forEachIndexed { groupIndex, group ->
            item(key = "group-$groupIndex") {
                SettingsSectionBlock(modifier = Modifier.dsReadableWidth()) {
                    group.forEachIndexed { index, page ->
                        if (index > 0) SettingsRowDivider()
                        SettingsNavigationRow(
                            title = page.title,
                            subtitle = statusContext.status(page),
                            symbol = page.symbol,
                            onClick = { onOpenPage(page) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsPageBody(
    page: SettingsPage,
    onOpenPage: (SettingsPage) -> Unit,
) {
    if (page == SettingsPage.REPAIRS) {
        Box(modifier = Modifier.fillMaxSize()) {
            DataRepairsScreen(suggestionsOnly = false)
        }
        return
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = DSSpace.m, vertical = DSSpace.m)
            .dsReadableWidth(),
        verticalArrangement = Arrangement.spacedBy(DSSpace.l),
    ) {
        when (page) {
            SettingsPage.NOTIFICATIONS -> NotificationsSettingsSection()
            SettingsPage.PROTECTION ->
                ProtectionSettingsSection(onOpenRecovery = { onOpenPage(SettingsPage.RECOVERY_CODE) })
            SettingsPage.RECOVERY_CODE -> RecoveryCodePage()
            SettingsPage.DOSAR_SCREEN -> DosarScreenSettingsSection()
            SettingsPage.BACKUP -> BackupSettingsSection()
            SettingsPage.AI -> AiSettingsSection(onOpenLearned = { onOpenPage(SettingsPage.LEARNED) })
            SettingsPage.LEARNED -> IssuerLessonsSection()
            SettingsPage.EXAMPLES -> ExamplesSettingsSection()
            SettingsPage.ABOUT ->
                AboutSettingsSection(onOpenShareProblems = { onOpenPage(SettingsPage.SHARE_PROBLEMS) })
            SettingsPage.SHARE_PROBLEMS -> ShareProblemsSection()
            SettingsPage.REPAIRS -> Unit
        }
    }
}

private class SettingsHubStatus(
    private val systemAllowed: Boolean,
    private val notificationsOn: Boolean,
    private val minuteOfDay: Int,
    private val appLockOn: Boolean,
    private val needsChoosingAgain: Boolean,
    private val snapshot: BinderSnapshot,
    private val binderLocks: BinderLocks,
    private val repairsCount: Int,
    private val readyAIProvider: AIProvider?,
) {
    fun status(page: SettingsPage): String = when (page) {
        SettingsPage.NOTIFICATIONS -> SettingsStatus.notifications(systemAllowed, notificationsOn, minuteOfDay)
        SettingsPage.PROTECTION -> SettingsStatus.protection(
            appLock = appLockOn,
            lockedCategories = binderLocks.lockedKeys.size,
            unlockName = LockedWording.deviceUnlock,
            needsChoosingAgain = needsChoosingAgain,
        )
        SettingsPage.DOSAR_SCREEN -> {
            val hidden = snapshot.all(Tables.templates).byKey().values
                .count { it.behavior.box != CatalogBox.INSIDE_OTHER && !it.isOnHome }
            SettingsStatus.dosarScreen(hidden)
        }
        SettingsPage.BACKUP -> SettingsStatus.backup()
        SettingsPage.AI -> readyAIProvider?.displayName ?: SettingsStatus.ai()
        SettingsPage.LEARNED -> SettingsStatus.learned(IssuerLessonsHelper.issuerCount(snapshot))
        SettingsPage.REPAIRS -> SettingsStatus.repairs(repairsCount)
        SettingsPage.EXAMPLES -> SettingsStatus.examples()
        SettingsPage.ABOUT -> SettingsStatus.about(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
        SettingsPage.SHARE_PROBLEMS, SettingsPage.RECOVERY_CODE -> ""
    }
}
