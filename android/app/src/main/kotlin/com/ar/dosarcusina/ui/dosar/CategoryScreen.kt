@file:Suppress("TooManyFunctions") // Category listings by holder, warranty, monthly cost, and plain list.

package com.ar.dosarcusina.ui.dosar

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.ar.dosarcusina.archive.v3.FieldDefinition
import com.ar.dosarcusina.catalog.BoxGrouping
import com.ar.dosarcusina.catalog.Listing
import com.ar.dosarcusina.catalog.SubscriptionFields
import com.ar.dosarcusina.core.subscriptions.SubscriptionGroup
import com.ar.dosarcusina.core.subscriptions.SubscriptionMath
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.MoneyTotals
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.core.wording.formatted
import com.ar.dosarcusina.core.wording.formattedCompact
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.locks.BinderLocks
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.schema.keptValues
import com.ar.dosarcusina.store.templates.behavior
import com.ar.dosarcusina.ui.add.CustomCategoryForm
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSCard
import com.ar.dosarcusina.ui.ds.DSCompactButton
import com.ar.dosarcusina.ui.ds.DSEmptyState
import com.ar.dosarcusina.ui.ds.DSErrorState
import com.ar.dosarcusina.ui.ds.DSListRow
import com.ar.dosarcusina.ui.ds.DSNotice
import com.ar.dosarcusina.ui.ds.DSNoticeKind
import com.ar.dosarcusina.ui.ds.DSRowSeparator
import com.ar.dosarcusina.ui.ds.DSRowValue
import com.ar.dosarcusina.ui.ds.DSSecondaryButton
import com.ar.dosarcusina.ui.ds.DSSectionHeader
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.DSToast
import com.ar.dosarcusina.ui.ds.DSTopBar
import com.ar.dosarcusina.ui.ds.LocalToastCenter
import com.ar.dosarcusina.ui.ds.LocalToday
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import com.ar.dosarcusina.ui.locks.AppLockGate
import com.ar.dosarcusina.ui.locks.LocalUnlockSession
import com.ar.dosarcusina.ui.locks.LockedGateView
import com.ar.dosarcusina.ui.locks.LockedWording
import com.ar.dosarcusina.ui.locks.SectionRowGate
import com.ar.dosarcusina.ui.shell.AddSectionRequest
import com.ar.dosarcusina.ui.shell.AppRoute
import com.ar.dosarcusina.ui.shell.DSSheet
import com.ar.dosarcusina.ui.shell.LocalAppGraph
import com.ar.dosarcusina.ui.shell.LocalLockGate
import com.ar.dosarcusina.ui.shell.LocalOpenBinder
import com.ar.dosarcusina.ui.shell.LocalShellRouter
import com.ar.dosarcusina.ui.shell.RouteLock
import com.ar.dosarcusina.ui.shell.ScreenLock
import com.ar.dosarcusina.ui.shell.ShellSheet
import com.ar.dosarcusina.ui.shell.rememberBinderView
import com.ar.dosarcusina.ui.shell.rememberScreenSaves

/** Category page listing sections grouped by holder, warranty, monthly cost, or plain list. */
@Composable
fun CategoryScreen(templateKey: String) {
    val router = LocalShellRouter.current
    val lockGate = LocalLockGate.current
    val session = LocalUnlockSession.current
    val (snap, binderLocks) = rememberBinderView()
    val templates = remember(snap) { DosarSnapshotQueries.templatesByKey(snap) }
    val template = templates[templateKey]
    if (template == null) {
        Column(modifier = Modifier.fillMaxSize().background(DS.colors.background)) {
            DSTopBar(title = "", onBack = router::pop)
            DSErrorState(
                title = Word.app("Nu mai e aici").written(),
                message = Word.app("A fost șters sau mutat. Găsești restul în Dosar.").written(),
            )
        }
        return
    }
    val isLocked = (lockGate as? AppLockGate)?.isCategoryLocked(template.key)
        ?: binderLocks.isLocked(template.key)
    if (isLocked) {
        Column(modifier = Modifier.fillMaxSize().background(DS.colors.background)) {
            DSTopBar(title = template.name, onBack = router::pop)
            LockedGateView(
                title = Word.app("„%@” e protejat", Word.text(template.name)).written(),
                message = Word.app("Deschide cu %@ ca să vezi ce e înăuntru.", Word.text(LockedWording.deviceUnlock))
                    .written(),
                reason = Word.app("Deschide secțiunea „%@”.", Word.text(template.name)).written(),
                session = session,
            )
        }
        return
    }
    val screenLock = if (binderLocks.isLocked(template.key)) RouteLock.UnknownSection else RouteLock.Open
    ScreenLock(screenLock) {
        CategoryContent(template, templates, snap)
    }
}

@Composable
private fun CategoryContent(
    template: CategoryTemplate,
    templates: Map<String, CategoryTemplate>,
    snap: BinderSnapshot,
) {
    val binder = LocalOpenBinder.current
    val graph = LocalAppGraph.current
    val router = LocalShellRouter.current
    val toasts = LocalToastCenter.current
    val saves = rememberScreenSaves()
    val assets = remember(snap, template.key) {
        snap.all(Tables.assets).filter { it.templateKey == template.key }
    }
    var isEditingCategory by rememberSaveable { mutableStateOf(false) }

    val currentGrouping = BoxGrouping.of(template.behavior, template.boxGroupingRaw)
    val groupingOffer = BoxGrouping.offer(template.behavior, currentGrouping, assets.size)

    Column(modifier = Modifier.fillMaxSize().background(DS.colors.background)) {
        DSTopBar(
            title = template.name,
            onBack = router::pop,
            trailing = if (!template.isBuiltIn) {
                {
                    DSCompactButton(
                        title = Word.app("Editează").written(),
                        onClick = { isEditingCategory = true },
                    )
                }
            } else {
                null
            },
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .dsReadableWidth()
                .padding(DSSpace.m),
            verticalArrangement = Arrangement.spacedBy(DSSpace.xl),
        ) {
            groupingOffer?.let { offer ->
                DSNotice(
                    kind = DSNoticeKind.INFO,
                    title = BoxLineWording.groupingActionTitle(offer),
                    actionTitle = BoxLineWording.groupingActionTitle(offer),
                    onAction = {
                        regroup(saves, binder, template, offer, graph.boxOrder) { message ->
                            toasts?.show(DSToast.failure(message))
                        }
                    },
                )
            }

            when (template.behavior.listing) {
                Listing.BY_HOLDER -> HolderDocumentsSection(snap, templates, template)
                Listing.BY_WARRANTY -> WarrantySections(snap, template, assets)
                Listing.BY_MONTHLY_COST -> SubscriptionsSection(snap, template, assets)
                Listing.PLAIN -> PlainCategorySection(snap, template, assets)
            }
        }
    }

    DSSheet(visible = isEditingCategory, onDismissRequest = { isEditingCategory = false }) {
        CustomCategoryForm(editingKey = template.key, onSaved = { isEditingCategory = false })
    }
}

@Suppress("MaxLineLength")
@Composable
private fun HolderDocumentsSection(
    snap: BinderSnapshot,
    templates: Map<String, CategoryTemplate>,
    template: CategoryTemplate,
) {
    val router = LocalShellRouter.current
    val groups = remember(snap, templates, template.key) {
        DocumentHolders.groups(snap, templates, template.key)
    }
    val addDoc = { router.sheets.present(ShellSheet.AddPersonalDocument(holderId = null)) }
    if (groups.isEmpty()) {
        DSEmptyState(
            title = Word.app("Niciun act încă").written(),
            message = Word.app("Adaugă buletinul, pașaportul sau permisul. Îți spun cu luni înainte când trebuie reînnoite.").written(),
            symbol = DSSymbol.of(template.symbol),
            actionTitle = Word.app("Adaugă un document").written(),
            onAction = addDoc,
        )
        return
    }
    for (group in groups) {
        Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
            if (group.holder == null) {
                DSSectionHeader(group.title, count = group.documents.size)
            }
            DSCard(padding = DSSpace.xs) {
                group.holder?.let { holder ->
                    SectionRowGate(asset = holder) {
                        DSListRow(
                            title = holder.name,
                            symbol = DSSymbol.PERSON_CIRCLE,
                            showsChevron = true,
                            modifier = Modifier.clickable { router.push(AppRoute.Asset(holder.id)) },
                        )
                    }
                }
                group.documents.forEachIndexed { idx, doc ->
                    if (idx > 0 || group.holder != null) DSRowSeparator()
                    SectionRowGate(asset = doc) {
                        PersonalDocumentRow(snap, doc) { router.push(AppRoute.Asset(doc.id)) }
                    }
                }
            }
        }
    }
    DSSecondaryButton(
        title = Word.app("Adaugă un document").written(),
        onClick = addDoc,
        symbol = DSSymbol.ADD,
    )
}

@Suppress("MaxLineLength")
@Composable
private fun WarrantySections(snap: BinderSnapshot, template: CategoryTemplate, assets: List<Asset>) {
    val router = LocalShellRouter.current
    val addItem = { router.sheets.present(ShellSheet.AddSection(AddSectionRequest(templateKey = template.key))) }
    if (assets.isEmpty()) {
        DSEmptyState(
            title = Word.app("Nicio garanție încă").written(),
            message = Word.app("Adaugă ce ai cumpărat, cu bonul. Când se strică, știi dacă mai e în garanție.").written(),
            symbol = DSSymbol.of(template.symbol),
            actionTitle = Word.app("Adaugă un produs").written(),
            onAction = addItem,
        )
        return
    }
    val today = LocalToday.current.day
    val fields = remember(snap, assets.firstOrNull()) {
        assets.firstOrNull()?.let { DosarSnapshotQueries.categoryFields(snap, it) }.orEmpty()
    }
    val covered = assets.filter {
        AssetFacts.purchase(it.keptValues.value, fields).isUnderWarranty(today) ?: true
    }.sortedBy {
        AssetFacts.purchase(it.keptValues.value, fields).warrantyUntil ?: CalendarDay(9999, 12, 31)
    }
    val expired = assets.filter {
        AssetFacts.purchase(it.keptValues.value, fields).isUnderWarranty(today) == false
    }
    AssetListGroup(Word.app("În garanție").written(), covered, fields) { router.push(AppRoute.Asset(it.id)) }
    AssetListGroup(Word.app("Garanție expirată").written(), expired, fields) { router.push(AppRoute.Asset(it.id)) }
    DSSecondaryButton(
        title = Word.app("Adaugă un produs").written(),
        onClick = addItem,
        symbol = DSSymbol.ADD,
    )
}

@Suppress("MaxLineLength")
@Composable
private fun SubscriptionsSection(snap: BinderSnapshot, template: CategoryTemplate, assets: List<Asset>) {
    val router = LocalShellRouter.current
    val addSub = { router.sheets.present(ShellSheet.AddSection(AddSectionRequest(templateKey = template.key))) }
    if (assets.isEmpty()) {
        DSEmptyState(
            title = Word.app("Niciun abonament încă").written(),
            message = Word.app("Adaugă telefonul, internetul sau streamingul. Vezi cât plătești pe lună și îți amintesc înainte de reînnoire.").written(),
            symbol = DSSymbol.of(template.symbol),
            actionTitle = Word.app("Adaugă un abonament").written(),
            onAction = addSub,
        )
        return
    }
    val monthlyAmounts = assets.mapNotNull { asset ->
        val values = asset.keptValues.value
        SubscriptionMath.monthlyEquivalent(
            values[SubscriptionFields.PRICE]?.moneyValue,
            values[SubscriptionFields.LAST_BILL]?.moneyValue,
            values[SubscriptionFields.CYCLE]?.textValue,
        )
    }
    val monthlyTotal = MoneyTotals.of(monthlyAmounts)
    if (!monthlyTotal.isEmpty) {
        DSCard {
            Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xxs)) {
                DSText(Word.app("Pe lună, în total").written(), DSTextStyle.FOOTNOTE, color = DS.colors.secondaryLabel)
                DSText(monthlyTotal.amounts.joinToString(" · ") { it.formatted() }, DSTextStyle.DISPLAY, numeric = true)
            }
        }
    }
    val fields = remember(snap, assets.firstOrNull()) {
        assets.firstOrNull()?.let { DosarSnapshotQueries.categoryFields(snap, it) }.orEmpty()
    }
    val hasGroups = fields.any { it.key == SubscriptionFields.GROUP }
    val groups = SubscriptionGroup.listing(assets, keepsGroups = hasGroups) { asset ->
        val values = asset.keptValues.value
        SubscriptionGroup.Stored(
            values[SubscriptionFields.GROUP]?.textValue,
            values[SubscriptionFields.SERVICE]?.textValue,
        )
    }
    for (group in groups) {
        val header = group.group?.label ?: Word.app("Abonamente").written()
        AssetListGroup(header, group.items, fields) { router.push(AppRoute.Asset(it.id)) }
    }
    DSSecondaryButton(
        title = Word.app("Adaugă un abonament").written(),
        onClick = addSub,
        symbol = DSSymbol.ADD,
    )
}

@Composable
private fun PlainCategorySection(snap: BinderSnapshot, template: CategoryTemplate, assets: List<Asset>) {
    val router = LocalShellRouter.current
    val addItem = { router.sheets.present(ShellSheet.AddSection(AddSectionRequest(templateKey = template.key))) }
    if (assets.isEmpty()) {
        DSEmptyState(
            title = Word.app("Nimic aici încă").written(),
            message = Word.app("Adaugă primul și îl găsești aici.").written(),
            symbol = DSSymbol.of(template.symbol),
            actionTitle = Word.app("Adaugă").written(),
            onAction = addItem,
        )
        return
    }
    val fields = remember(snap, assets.firstOrNull()) {
        assets.firstOrNull()?.let { DosarSnapshotQueries.categoryFields(snap, it) }.orEmpty()
    }
    AssetListGroup(template.name, assets, fields) { router.push(AppRoute.Asset(it.id)) }
    DSSecondaryButton(
        title = Word.app("Adaugă").written(),
        onClick = addItem,
        symbol = DSSymbol.ADD,
    )
}

@Composable
private fun AssetListGroup(
    title: String,
    items: List<Asset>,
    fields: List<FieldDefinition>,
    onClick: (Asset) -> Unit,
) {
    if (items.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(DSSpace.xs)) {
        DSSectionHeader(title, count = items.size)
        DSCard(padding = DSSpace.xs) {
            items.forEachIndexed { idx, asset ->
                if (idx > 0) DSRowSeparator()
                SectionRowGate(asset = asset) {
                    ChildAssetRow(asset, fields, onClick = { onClick(asset) })
                }
            }
        }
    }
}

@Composable
fun PersonalDocumentRow(snap: BinderSnapshot, document: Asset, onClick: () -> Unit) {
    val fields = remember(snap, document) { DosarSnapshotQueries.categoryFields(snap, document) }
    val subtitle = remember(document.keptValues, fields) {
        DocumentSummary.line(document.keptValues.value, fields)
    }
    DSListRow(
        title = document.name,
        subtitle = subtitle,
        symbol = DSSymbol.IDENTITY,
        showsChevron = true,
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
fun ChildAssetRow(asset: Asset, fields: List<FieldDefinition>, onClick: () -> Unit) {
    val values = asset.keptValues.value
    val purchase = remember(values, fields) { AssetFacts.purchase(values, fields) }
    val subtitle = remember(values, fields, purchase) {
        val parts = mutableListOf<String>()
        AssetFacts.subtitle(values, fields)?.let(parts::add)
        AssetFacts.expiry(values, fields)?.let { parts.add(PocketWording.until(it)) }
            ?: purchase.warrantyUntil?.let { parts.add(PocketWording.warrantyUntil(it)) }
        parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }
    val trailingText = remember(values) {
        SubscriptionMath.monthlyEquivalent(
            values[SubscriptionFields.PRICE]?.moneyValue,
            values[SubscriptionFields.LAST_BILL]?.moneyValue,
            values[SubscriptionFields.CYCLE]?.textValue,
        )?.formattedCompact()
    }
    DSListRow(
        title = asset.name,
        subtitle = subtitle,
        showsChevron = true,
        modifier = Modifier.clickable(onClick = onClick),
        trailing = trailingText?.let { text -> { DSRowValue(text) } },
    )
}
