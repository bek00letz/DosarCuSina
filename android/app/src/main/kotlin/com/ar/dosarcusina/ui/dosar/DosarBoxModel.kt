@file:Suppress("TooManyFunctions") // Pure layout, ordering, and box-builder model tested on JVM.

package com.ar.dosarcusina.ui.dosar

import androidx.compose.ui.graphics.Color
import com.ar.dosarcusina.catalog.BinderBoxID
import com.ar.dosarcusina.catalog.BinderLayout
import com.ar.dosarcusina.catalog.Box
import com.ar.dosarcusina.catalog.BoxGrouping
import com.ar.dosarcusina.catalog.SectionOffers
import com.ar.dosarcusina.catalog.noun
import com.ar.dosarcusina.core.attention.BoxStatus
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.locks.BinderLocks
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.templates.behavior
import com.ar.dosarcusina.store.templates.groupsSections
import com.ar.dosarcusina.ui.ds.DSBoxTone
import com.ar.dosarcusina.ui.ds.DSColors
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.ds.DSTemplateTint
import com.ar.dosarcusina.ui.shell.AppRoute
import java.time.ZoneId
import java.util.UUID

/** One rendered box on the Dosar grid. */
data class DosarBoxItem(
    val id: BinderBoxID,
    val title: String,
    val symbol: DSSymbol,
    val tint: Color,
    val photoDigest: String?,
    val statusText: String,
    val tone: DSBoxTone,
    val isExample: Boolean,
    val isLocked: Boolean,
    val route: AppRoute,
    val categoryKey: String? = null,
    val groupingOffer: BoxGrouping? = null,
)

/**
 * Pure ordering, merging, and step-moving operations around `BinderLayout` & `PhoneBoxOrder`,
 * matching iOS `BinderLayoutStore` + `BinderLayout.move`.
 */
object BinderBoxOrderOps {
    /** Merges [saved] order with currently existing [defaults]: saved existing boxes first, new boxes appended. */
    fun merged(saved: List<BinderBoxID>, defaults: List<BinderBoxID>): List<BinderBoxID> {
        if (saved.isEmpty()) return defaults
        val present = defaults.toSet()
        val kept = saved.filter { it in present }
        val keptSet = kept.toSet()
        val added = defaults.filter { it !in keptSet }
        return kept + added
    }

    /** True when [id] can move by [offset] (`-1` forward, `+1` backward) inside [order]. */
    fun canMove(order: List<BinderBoxID>, id: BinderBoxID, offset: Int): Boolean {
        val index = order.indexOf(id)
        if (index < 0) return false
        val target = index + offset
        return target in order.indices && target != index
    }

    /** Returns a new order with [id] shifted by [offset], or [order] unchanged if out of bounds. */
    fun moveBy(order: List<BinderBoxID>, id: BinderBoxID, offset: Int): List<BinderBoxID> {
        val index = order.indexOf(id)
        val target = index + offset
        if (index < 0 || target !in order.indices || target == index) return order
        return order.toMutableList().apply {
            val item = removeAt(index)
            add(target, item)
        }
    }

    /** Formats the categories folded into the add box (`Acte, Garanții, Mașini…`). */
    fun formatAddBoxLine(names: BinderLayout.AddBoxNames): String? {
        if (names.names.isEmpty()) return null
        val joined = names.names.joinToString(COMMA_SEPARATOR)
        return if (names.more) "$joined$ELLIPSIS" else joined
    }

    private const val COMMA_SEPARATOR = ", "
    private const val ELLIPSIS = "…"
}

/** Builds all Dosar boxes, their status lines, and the folded add-box subtitle from a [BinderSnapshot]. */
object BinderBoxBuilder {
    data class GridModel(
        val boxes: List<DosarBoxItem>,
        val order: List<BinderBoxID>,
        val addBoxLine: String?,
        val templateByKey: Map<String, CategoryTemplate>,
    )

    fun build(
        snap: BinderSnapshot,
        locks: BinderLocks,
        savedOrder: List<BinderBoxID>,
        colors: DSColors,
        today: CalendarDay = DosarCalendar.today(),
        zone: ZoneId = DosarCalendar.zone(),
    ): GridModel {
        val templates = DosarSnapshotQueries.templatesByKey(snap)
        val assets = snap.all(Tables.assets)
        val providers = snap.all(Tables.providers)
        val catInfos = templates.values.map(DosarSnapshotQueries::toCategoryInfo)
        val secInfos = assets.map(DosarSnapshotQueries::toSectionInfo)
        val defaults = BinderLayout.defaultOrder(catInfos, secInfos, hasContacts = providers.isNotEmpty())
        val order = BinderBoxOrderOps.merged(savedOrder, defaults)
        val deadlines = DosarSnapshotQueries.deadlines(snap, locks, zone)
        val ctx = BoxContext(snap, templates, catInfos, assets, deadlines, providers.size, locks, colors, today)
        val boxes = order.mapNotNull { boxId -> makeBox(boxId, ctx) }
        val offered = SectionOffers.of(catInfos).inOrder
        val addLine = BinderBoxOrderOps.formatAddBoxLine(BinderLayout.addBoxNames(offered, catInfos, secInfos))
        return GridModel(boxes, order, addLine, templates)
    }

    private class BoxContext(
        val snap: BinderSnapshot,
        val templates: Map<String, CategoryTemplate>,
        val catInfos: List<BinderLayout.CategoryInfo>,
        val assets: List<Asset>,
        val deadlines: List<com.ar.dosarcusina.core.urgency.DeadlineSnapshot>,
        val providerCount: Int,
        val locks: BinderLocks,
        val colors: DSColors,
        val today: CalendarDay,
    )

    private fun makeBox(id: BinderBoxID, ctx: BoxContext): DosarBoxItem? = when (id) {
        is BinderBoxID.Section -> sectionBox(id, ctx)
        is BinderBoxID.Category -> categoryBox(id, ctx)
        BinderBoxID.Agenda -> agendaBox(ctx)
    }

    private fun sectionBox(id: BinderBoxID.Section, ctx: BoxContext): DosarBoxItem? {
        val asset = ctx.assets.firstOrNull { it.id == id.id } ?: return null
        val template = ctx.templates[asset.templateKey]
        val boxLocked = ctx.locks.isLocked(asset.templateKey)
        val descIds = DosarSnapshotQueries.descendantIds(ctx.snap, asset)
        val status = BoxStatus.make(asset.id, descIds, ctx.deadlines, ctx.today)
        val line = status.line(isSensitive = boxLocked) { childSensitive -> childSensitive }
        val sectionCount = ctx.assets.count { it.templateKey == asset.templateKey }
        val groupingOffer = template?.let {
            val current = BoxGrouping.of(it.behavior, it.boxGroupingRaw)
            BoxGrouping.offer(it.behavior, current, sectionCount)
        }
        val tint = DSTemplateTint.color(asset.tintOverrideRaw ?: template?.tintRaw, ctx.colors)
        return DosarBoxItem(
            id = id,
            title = asset.name,
            symbol = DSSymbol.of(asset.symbolOverride ?: template?.symbol),
            tint = tint,
            photoDigest = if (boxLocked) null else asset.photoData,
            statusText = BoxLineWording.statusText(line, ctx.today),
            tone = DSBoxTone.of(status),
            isExample = asset.isExample,
            isLocked = boxLocked,
            route = AppRoute.Asset(asset.id),
            categoryKey = template?.key,
            groupingOffer = groupingOffer,
        )
    }

    private fun categoryBox(id: BinderBoxID.Category, ctx: BoxContext): DosarBoxItem? {
        val template = ctx.templates[id.key] ?: return null
        val info = ctx.catInfos.firstOrNull { it.key == id.key } ?: return null
        val byInfo = ctx.catInfos.associateBy { it.key }
        val heldAssets = ctx.assets.filter { asset ->
            BinderLayout.holds(info, byInfo[asset.templateKey], asset.templateKey)
        }
        val heldIds = heldAssets.map { it.id }.toSet()
        val ownCount = ctx.assets.count { it.templateKey == template.key }
        val boxLocked = ctx.locks.isLocked(template.key)
        val status = BoxStatus.make(heldIds, ctx.deadlines, ctx.today)
        val statusText = if (template.behavior.box == Box.PER_SECTION && template.groupsSections) {
            val counted = status.line(ownCount, template.behavior.noun, boxLocked) { childSensitive -> childSensitive }
            BoxLineWording.countedText(counted, ctx.today)
        } else {
            BoxLineWording.statusText(status.line(boxLocked) { childSensitive -> childSensitive }, ctx.today)
        }
        val current = BoxGrouping.of(template.behavior, template.boxGroupingRaw)
        val offer = BoxGrouping.offer(template.behavior, current, ownCount)
        return DosarBoxItem(
            id = id,
            title = template.name,
            symbol = DSSymbol.of(template.symbol),
            tint = DSTemplateTint.color(template.tintRaw, ctx.colors),
            photoDigest = null,
            statusText = statusText,
            tone = DSBoxTone.of(status),
            isExample = heldAssets.isNotEmpty() && heldAssets.all { it.isExample },
            isLocked = boxLocked,
            route = AppRoute.Category(template.key),
            categoryKey = template.key,
            groupingOffer = offer,
        )
    }

    private fun agendaBox(ctx: BoxContext): DosarBoxItem = DosarBoxItem(
        id = BinderBoxID.Agenda,
        title = Word.app("Agendă").written(),
        symbol = DSSymbol.PEOPLE,
        tint = DSTemplateTint.color(AGENDA_TINT, ctx.colors),
        photoDigest = null,
        statusText = if (ctx.providerCount > 0) {
            Word.app("%lld contacte", Word.count(ctx.providerCount)).written()
        } else {
            Word.app("Nimeni încă").written()
        },
        tone = DSBoxTone.NEUTRAL,
        isExample = false,
        isLocked = false,
        route = AppRoute.Agenda,
    )

    private const val AGENDA_TINT = "teal"
}
