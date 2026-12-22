package com.ar.dosarcusina.ui.settings

import android.Manifest
import android.content.Context
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ar.dosarcusina.app.graph.AppGraph
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.sideeffects.ReminderChannels
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.catalog.Box
import com.ar.dosarcusina.catalog.BoxGrouping
import com.ar.dosarcusina.catalog.CategorySwitches
import com.ar.dosarcusina.core.reminders.ReminderClock
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.templates.behavior
import com.ar.dosarcusina.store.templates.byKey
import com.ar.dosarcusina.store.templates.groupingOffer
import com.ar.dosarcusina.store.templates.groupsSections
import com.ar.dosarcusina.store.templates.switches
import com.ar.dosarcusina.ui.add.CustomCategoryForm
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSLinkButton
import com.ar.dosarcusina.ui.ds.DSNotice
import com.ar.dosarcusina.ui.ds.DSNoticeKind
import com.ar.dosarcusina.ui.ds.DSReminderTimeField
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.LocalToastCenter
import com.ar.dosarcusina.ui.ds.OtherAppTask
import com.ar.dosarcusina.ui.ds.rememberOtherAppLauncher
import com.ar.dosarcusina.ui.locks.LocalUnlockSession
import com.ar.dosarcusina.ui.locks.LockedWording
import com.ar.dosarcusina.ui.locks.UnlockResult
import com.ar.dosarcusina.ui.locks.UnlockSession
import com.ar.dosarcusina.ui.shell.DSDialog
import com.ar.dosarcusina.ui.shell.DSSheet
import com.ar.dosarcusina.ui.shell.LocalAppGraph
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.PREF_APP_LOCK
import com.ar.dosarcusina.ui.shell.PREF_NOTIFICATIONS_ASKED
import com.ar.dosarcusina.ui.shell.PREF_NOTIFICATIONS_ON
import com.ar.dosarcusina.ui.shell.rememberBinderView
import com.ar.dosarcusina.ui.upcoming.LocalReminderPermission
import com.ar.dosarcusina.ui.upcoming.ReminderAuthorization
import com.ar.dosarcusina.ui.upcoming.StayActiveHolder
import com.ar.dosarcusina.ui.upcoming.StayActiveRow
import com.ar.dosarcusina.ui.upcoming.openNotificationSettings
import com.ar.dosarcusina.ui.upcoming.rememberAppStaysActive
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import java.time.Instant

/** Notifications settings page: system permission status, in-app switch, and usual reminder time. */
@Composable
fun NotificationsSettingsSection() {
    val context = LocalContext.current
    val toasts = LocalToastCenter.current
    val graph = LocalAppGraph.current
    val binder = LocalOpenBinder.current
    val prefs by graph.preferences.values.collectAsState()
    val shared = LocalReminderPermission.current
    val notificationsOn = (prefs[PREF_NOTIFICATIONS_ON] as? JsonPrimitive)?.booleanOrNull ?: true
    val permission: NotificationPermissionState
    val canRequest: Boolean
    if (SETTINGS_ASKS_BY_ITSELF || shared == null) {
        permission = rememberNotificationPermissionState(context, graph, binder)
        val notificationsAsked = (prefs[PREF_NOTIFICATIONS_ASKED] as? JsonPrimitive)?.booleanOrNull == true
        canRequest = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notificationsAsked
    } else {
        // „Pornește notificările” is the person's own request, as the explanation's „Continuă” is.
        permission = NotificationPermissionState(
            systemAllowed = shared.status == ReminderAuthorization.AUTHORIZED,
            request = shared::ask,
        )
        canRequest = shared.status == ReminderAuthorization.NOT_DETERMINED
    }
    val minuteOfDay = (prefs[PREF_REMINDER_MINUTE] as? JsonPrimitive)?.intOrNull ?: ReminderClock.DEFAULT_MINUTE_OF_DAY
    val footer = listOfNotNull(
        Word.app("Amintirile vin la ora asta, dacă un termen nu are ora lui.").written(),
        remember(minuteOfDay) { springForwardNote(minuteOfDay) },
    ).joinToString(" ")

    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.l)) {
        SettingsSectionBlock(header = Word.app("Notificări").written(), footer = footer) {
            // The big notice only when the app may not notify at all; a channel turned off in the phone's
            // settings stops only its own kind, and gets a quiet row of its own.
            val channels = rememberReminderChannels(context)
            val stayActive = rememberAppStaysActive()
            val layout = NotificationSettingsLayout.of(
                appMayNotify = permission.systemAllowed,
                canAsk = canRequest,
                notificationsOn = notificationsOn,
                channels = channels,
                staysActive = stayActive.state,
            )
            NotificationPermissionBlock(
                block = layout.block,
                notificationsOn = notificationsOn,
                onToggle = { graph.preferences[PREF_NOTIFICATIONS_ON] = JsonPrimitive(it) },
                onRequestPermission = permission.request,
                onOpenSystemSettings = { openNotificationSettings(context, toasts) },
            )
            QuietNotificationRows(layout, stayActive)
            SettingsRowDivider()
            DSReminderTimeField(
                minuteOfDay = minuteOfDay,
                usualMinuteOfDay = ReminderClock.DEFAULT_MINUTE_OF_DAY,
                onMinuteChange = { chosen ->
                    val fallback = ReminderClock.DEFAULT_MINUTE_OF_DAY
                    graph.preferences[PREF_REMINDER_MINUTE] = JsonPrimitive(chosen ?: fallback)
                },
            )
        }
    }
}

/** The quiet rows under „Notificări”'s switch, as [NotificationSettingsLayout] says, each after a divider. */
@Composable
private fun QuietNotificationRows(layout: NotificationSettingsLayout, stayActive: StayActiveHolder) {
    for (channel in layout.channelsOff) {
        SettingsRowDivider()
        ChannelOffRow(channel)
    }
    if (layout.mayBePutToSleep) {
        SettingsRowDivider()
        StayActiveRow(stayActive)
    }
}

/**
 * Settings asked for notifications with a question of its own. Switched off: it asks through the
 * app's one [com.ar.dosarcusina.ui.upcoming.ReminderPermission], as the explanation before a save does.
 */
private const val SETTINGS_ASKS_BY_ITSELF = false

private class NotificationPermissionState(
    val systemAllowed: Boolean,
    val request: () -> Unit,
)

@Composable
private fun rememberNotificationPermissionState(
    context: Context,
    graph: AppGraph,
    binder: OpenBinder,
): NotificationPermissionState {
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var systemAllowed by remember {
        mutableStateOf(ReminderChannels.appMayNotify(context))
    }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                systemAllowed = ReminderChannels.appMayNotify(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val permissionLauncher = rememberOtherAppLauncher(
        OtherAppTask.PERMISSION,
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        graph.preferences[PREF_NOTIFICATIONS_ASKED] = JsonPrimitive(true)
        systemAllowed = granted || ReminderChannels.appMayNotify(context)
        scope.launch { graph.sideEffects.reconcileNow(binder) }
    }
    return NotificationPermissionState(
        systemAllowed = systemAllowed,
        request = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        },
    )
}

@Composable
private fun NotificationPermissionBlock(
    block: NotificationSettingsLayout.Block,
    notificationsOn: Boolean,
    onToggle: (Boolean) -> Unit,
    onRequestPermission: () -> Unit,
    onOpenSystemSettings: () -> Unit,
) {
    if (block == NotificationSettingsLayout.Block.SWITCH) {
        val subtitle = if (notificationsOn) {
            Word.app("Pe acest telefon îți amintesc la timp de termene.").written()
        } else {
            Word.app("Oprite pe acest telefon. Termenele rămân în Urmează.").written()
        }
        DSToggleRow(
            title = Word.app("Notificări").written(),
            checked = notificationsOn,
            onCheckedChange = onToggle,
            subtitle = subtitle,
        )
    } else if (block == NotificationSettingsLayout.Block.ASK) {
        Column(
            modifier = Modifier.padding(vertical = DSSpace.xs),
            verticalArrangement = Arrangement.spacedBy(DSSpace.s),
        ) {
            DSNotice(DSNoticeKind.INFO, Word.app("Nu ai ales încă dacă primești amintiri.").written())
            DSLinkButton(Word.app("Pornește notificările").written(), onRequestPermission)
        }
    } else {
        Column(
            modifier = Modifier.padding(vertical = DSSpace.xs),
            verticalArrangement = Arrangement.spacedBy(DSSpace.s),
        ) {
            DSNotice(DSNoticeKind.ERROR, Word.app("Notificările sunt oprite").written())
            DSText(
                Word.app("Fără ele nu îți pot aminti de ITP, RCA sau acte. Le pornești din Configurări, la Notificări.")
                    .written(),
                DSTextStyle.FOOTNOTE,
                color = DS.colors.secondaryLabel,
            )
            DSLinkButton(Word.app("Deschide Configurări").written(), onOpenSystemSettings)
        }
    }
}

private class ProtectionController(
    private val graph: AppGraph,
    private val binder: OpenBinder,
    private val unlockSession: UnlockSession,
    private val scope: CoroutineScope,
) {
    var errorMessage by mutableStateOf<String?>(null)
    var isConfirming by mutableStateOf(false)
    private val confirmReason: String get() = Word.app("Confirmă că ești tu.").written()

    fun toggleAppLock(next: Boolean) {
        if (isConfirming) return
        scope.launch {
            isConfirming = true
            try {
                if (next) {
                    val result = unlockSession.unlock(confirmReason)
                    if (result == UnlockResult.SUCCESS) {
                        keepAppLock(true)
                    } else {
                        result.feedbackMessage?.let { errorMessage = it }
                    }
                } else {
                    unlockSession.confirmLowering(confirmReason) ?: return@launch
                    keepAppLock(false)
                }
            } finally {
                isConfirming = false
            }
        }
    }

    /**
     * The whole-app lock, on disk before it counts: a choice that can't be kept leaves the lock as it
     * was and says so, never a lock that reads as on now and off after the app restarts.
     */
    private suspend fun keepAppLock(on: Boolean) {
        try {
            withContext(Dispatchers.IO) { graph.preferences.keep(PREF_APP_LOCK, JsonPrimitive(on)) }
        } catch (@Suppress("TooGenericExceptionCaught") error: Exception) {
            errorMessage = SaveFailureWording.message(error, formKept = false)
        }
    }

    fun toggleCategoryLock(template: CategoryTemplate, next: Boolean, waiting: Boolean) {
        if (isConfirming || waiting) return
        scope.launch {
            isConfirming = true
            try {
                val lowering = if (!next && binder.locks.isSensitive(template)) {
                    unlockSession.confirmLowering(confirmReason) ?: return@launch
                } else {
                    null
                }
                withContext(Dispatchers.IO) { binder.templates.setSensitive(template, next, lowering) }
            } catch (@Suppress("TooGenericExceptionCaught") error: Exception) {
                errorMessage = SaveFailureWording.message(error, formKept = false)
            } finally {
                isConfirming = false
            }
        }
    }

    fun keepLocksAsTheyAre() {
        if (isConfirming) return
        scope.launch {
            isConfirming = true
            try {
                val lowering = unlockSession.confirmLowering(confirmReason) ?: return@launch
                withContext(Dispatchers.IO) { binder.templates.keepLocksAsTheyAre(lowering) }
            } catch (@Suppress("TooGenericExceptionCaught") error: Exception) {
                errorMessage = SaveFailureWording.message(error, formKept = false)
            } finally {
                isConfirming = false
            }
        }
    }
}

/** Security / Protecție settings page: app lock + per-category locks behind UnlockSession lowering checks. */
@Composable
fun ProtectionSettingsSection() {
    val graph = LocalAppGraph.current
    val binder = LocalOpenBinder.current
    val unlockSession = LocalUnlockSession.current
    val scope = rememberCoroutineScope()
    val prefs by graph.preferences.values.collectAsState()
    val (snapshot, _) = rememberBinderView()
    val lockGeneration by binder.locks.choices.generation.collectAsState()

    val controller = remember(binder) { ProtectionController(graph, binder, unlockSession, scope) }
    val appLockOn = (prefs[PREF_APP_LOCK] as? JsonPrimitive)?.booleanOrNull == true
    val waiting = remember(lockGeneration) { binder.locks.choices.needsChoosingAgain }
    val templates = remember(snapshot, lockGeneration) {
        val used = snapshot.all(Tables.assets).map { it.templateKey }.toSet()
        snapshot.all(Tables.templates).byKey().values.sortedBy { it.homeOrder }.filter { tpl ->
            tpl.key in used || tpl.behavior.box == Box.WHOLE_CATEGORY || binder.locks.isSensitive(tpl)
        }
    }
    val unlockName = LockedWording.deviceUnlock

    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.l)) {
        if (!unlockSession.locksApply) NoScreenLockNotice()
        if (waiting) {
            LocksNotReadSection(unlockName, controller::keepLocksAsTheyAre)
        }
        SettingsSectionBlock(header = unlockName) {
            DSToggleRow(
                title = Word.app("Blochează aplicația").written(),
                checked = appLockOn,
                onCheckedChange = controller::toggleAppLock,
                subtitle = Word.app("Ceri %@ la fiecare deschidere.", Word.text(unlockName)).written(),
                enabled = !controller.isConfirming,
            )
        }
        SettingsSectionBlock(
            header = Word.app("Categorii protejate").written(),
            footer = LockedWording.opensWith(unlockName),
        ) {
            templates.forEachIndexed { index, template ->
                if (index > 0) SettingsRowDivider()
                DSToggleRow(
                    title = template.name,
                    checked = binder.locks.isSensitive(template),
                    onCheckedChange = { controller.toggleCategoryLock(template, it, waiting) },
                    symbol = DSSymbol.of(template.symbol),
                    enabled = !waiting && !controller.isConfirming,
                )
            }
        }
    }

    DSDialog(
        visible = controller.errorMessage != null,
        title = Word.app("Protecție").written(),
        message = controller.errorMessage,
        confirmTitle = Word.app("Închide").written(),
        onConfirm = { controller.errorMessage = null },
        onDismissRequest = { controller.errorMessage = null },
    )
}

@Suppress("MaxLineLength")
@Composable
private fun LocksNotReadSection(unlockName: String, onKeepLocks: () -> Unit) {
    SettingsSectionBlock {
        Column(
            modifier = Modifier.padding(vertical = DSSpace.xs),
            verticalArrangement = Arrangement.spacedBy(DSSpace.s),
        ) {
            DSNotice(DSNoticeKind.ERROR, Word.app("Nu am putut citi ce categorii ai protejat").written())
            DSText(
                Word.app(
                    "Până alegi din nou, toate secțiunile cer %@. Păstrează protecțiile, apoi oprește-le pe cele pe care nu le vrei.",
                    Word.text(unlockName),
                ).written(),
                DSTextStyle.FOOTNOTE,
                color = DS.colors.secondaryLabel,
            )
            DSLinkButton(Word.app("Păstrează protecțiile").written(), onKeepLocks)
        }
    }
}

/** Ecranul Dosar settings page: category visibility, single-box grouping, reset order, and custom categories. */
@Composable
fun DosarScreenSettingsSection() {
    val graph = LocalAppGraph.current
    val binder = LocalOpenBinder.current
    val scope = rememberCoroutineScope()
    val (snapshot, _) = rememberBinderView()
    val boxOrder by graph.boxOrder.changes.collectAsState(initial = graph.boxOrder.saved)

    var errorMessage by remember { mutableStateOf<String?>(null) }
    var editingCustomKey by remember { mutableStateOf<String?>(null) }

    val allTemplates = remember(snapshot) { snapshot.all(Tables.templates).byKey().values.sortedBy { it.homeOrder } }
    val visibleInHomeSettings = remember(allTemplates) { allTemplates.filter { it.behavior.box != Box.INSIDE_OTHER } }
    val customTemplates = remember(allTemplates) { allTemplates.filter { !it.isBuiltIn } }
    val assetCounts = remember(snapshot) { snapshot.all(Tables.assets).groupingBy { it.templateKey }.eachCount() }

    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.l)) {
        HomeVisibilityBlock(
            templates = visibleInHomeSettings,
            assetCounts = assetCounts,
            hasCustomOrder = boxOrder.isNotEmpty(),
            onSetOnHome = { template, isOn ->
                scope.launch {
                    runCatching { withContext(Dispatchers.IO) { binder.templates.setOnHome(template, isOn) } }
                        .onFailure { errorMessage = SaveFailureWording.message(it, formKept = false) }
                }
            },
            onSetGrouping = { template, grouped ->
                val next = if (grouped) BoxGrouping.GROUPED else BoxGrouping.SEPARATE
                scope.launch {
                    runCatching {
                        withContext(Dispatchers.IO) { binder.templates.setGrouping(template, next, graph.boxOrder) }
                    }.onFailure { errorMessage = SaveFailureWording.message(it, formKept = false) }
                }
            },
            onResetOrder = { graph.boxOrder.reset() },
        )
        if (customTemplates.isNotEmpty()) {
            CustomCategoriesBlock(customTemplates) { template -> editingCustomKey = template.key }
        }
    }

    DSSheet(visible = editingCustomKey != null, onDismissRequest = { editingCustomKey = null }) {
        CustomCategoryForm(editingKey = editingCustomKey, onSaved = { editingCustomKey = null })
    }
    DSDialog(
        visible = errorMessage != null,
        title = Word.app("Ecranul Dosar").written(),
        message = errorMessage,
        confirmTitle = Word.app("Închide").written(),
        onConfirm = { errorMessage = null },
        onDismissRequest = { errorMessage = null },
    )
}

@Composable
private fun HomeVisibilityBlock(
    templates: List<CategoryTemplate>,
    assetCounts: Map<String, Int>,
    hasCustomOrder: Boolean,
    onSetOnHome: (CategoryTemplate, Boolean) -> Unit,
    onSetGrouping: (CategoryTemplate, Boolean) -> Unit,
    onResetOrder: () -> Unit,
) {
    SettingsSectionBlock(
        header = Word.app("Pe ecranul Dosar").written(),
        footer = Word.app("Ce ascunzi de aici nu se șterge; îl găsești în Caută.").written(),
    ) {
        templates.forEachIndexed { index, template ->
            if (index > 0) SettingsRowDivider()
            DSToggleRow(
                title = template.name,
                checked = template.isOnHome,
                onCheckedChange = { onSetOnHome(template, it) },
                symbol = DSSymbol.of(template.symbol),
            )
            val count = assetCounts[template.key] ?: 0
            if (template.isOnHome && template.groupingOffer(count) != null) {
                DSToggleRow(
                    title = Word.app("„%@” într-o singură cutie", Word.text(template.name)).written(),
                    checked = template.groupsSections,
                    onCheckedChange = { onSetGrouping(template, it) },
                    modifier = Modifier.padding(start = DSSpace.l),
                )
            }
        }
        if (templates.isNotEmpty() && hasCustomOrder) {
            SettingsRowDivider()
            DSLinkButton(
                title = Word.app("Pune casetele în ordinea de la început").written(),
                onClick = onResetOrder,
            )
        }
    }
}

@Composable
private fun CustomCategoriesBlock(
    customTemplates: List<CategoryTemplate>,
    onEdit: (CategoryTemplate) -> Unit,
) {
    SettingsSectionBlock(
        header = Word.app("Categoriile tale").written(),
        footer = Word.app("Alege ce ține minte fiecare. Categoriile incluse în aplicație rămân cum sunt.").written(),
    ) {
        customTemplates.forEachIndexed { index, template ->
            if (index > 0) SettingsRowDivider()
            SettingsNavigationRow(
                title = template.name,
                subtitle = customCategorySummary(template),
                symbol = DSSymbol.of(template.symbol),
                onClick = { onEdit(template) },
            )
        }
    }
}

private fun customCategorySummary(template: CategoryTemplate): String? {
    val switches = template.switches
    val parts = buildList {
        if (switches.hasDocuments) add(Word.app("Documente").written())
        if (switches.hasBills) add(Word.app("Abonamente").written())
        when (switches.service?.counter) {
            CategorySwitches.Counter.TIME -> add(Word.app("Revizii după timp").written())
            CategorySwitches.Counter.KILOMETRES -> add(Word.app("Revizii după kilometri").written())
            CategorySwitches.Counter.ENGINE_HOURS -> add(Word.app("Revizii după ore").written())
            null -> Unit
        }
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

private fun springForwardNote(minuteOfDay: Int): String? =
    ReminderClock.springForward(minuteOfDay, Instant.now(), DosarCalendar.zone())?.let { skipped ->
        Word.app(
            "Pe %@, când se trece la ora de vară, îți amintesc la %@.",
            Word.text(DosarFormat.longDay(skipped.day)),
            Word.text(DosarFormat.time(skipped.remindsAt)),
        ).written()
    }
