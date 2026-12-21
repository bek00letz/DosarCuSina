package com.ar.dosarcusina.core.widgets

import com.ar.dosarcusina.core.attention.AttentionModel
import com.ar.dosarcusina.core.deadlines.DeadlineChange
import com.ar.dosarcusina.core.urgency.AttentionUrgency
import com.ar.dosarcusina.core.urgency.DeadlineSnapshot
import com.ar.dosarcusina.core.urgency.DuePrecision
import com.ar.dosarcusina.core.urgency.UrgencyRule
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.MachineText
import com.ar.dosarcusina.core.values.StoredDay
import com.ar.dosarcusina.core.wording.WhenWording
import com.ar.dosarcusina.core.wording.Word
import java.time.Instant
import java.util.UUID
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/** One widget „Gata” completion that has not yet been drained into the store, or recorded as done. */
data class WidgetCompletion(
    val obligationId: UUID,
    val dueDay: CalendarDay,
    /**
     * When the person tapped it: the deadline is closed on that moment, however late the app applies
     * it (iOS's `requestedAt`). Null for one queued before taps carried it.
     */
    val requestedAt: Instant? = null,
)

/** One rendered row on a Home Screen widget. */
data class WidgetRow(
    val id: UUID,
    val title: String,
    val subtitle: String?,
    val symbol: String,
    val tint: String,
    val daysRemaining: Int,
    val urgency: AttentionUrgency,
    val whenText: String,
    val dueDay: CalendarDay,
    val deepLink: String,
    /**
     * „Gata” is offered only when closing asks nothing the widget cannot ask: never for locked
     * sections (which require unlock first) and never when closing asks a new day or document.
     */
    val canComplete: Boolean,
)

/**
 * Snapshot written by the app to `widgets/feed.json` and read by widget providers, matching iOS
 * `WidgetFeed` (`ios/Shared/WidgetFeed.swift`).
 */
data class WidgetFeed(
    val version: Int = CURRENT_VERSION,
    val generatedAt: Instant,
    val needsActionCount: Int,
    val items: List<Item>,
) {
    data class Item(
        val obligationId: UUID,
        val assetId: UUID?,
        val title: String,
        val assetName: String?,
        val symbol: String,
        val tint: String,
        val dueDate: CalendarDay,
        val kind: String,
        val isSensitive: Boolean,
        val deepLink: String,
        val urgency: UrgencyRule?,
        val closesInTheApp: Boolean?,
    )

    companion object {
        const val FILE_NAME: String = "widget-snapshot.json"
        const val CURRENT_VERSION: Int = 1
        const val MAX_ITEMS: Int = 8

        /** Builds a widget feed in attention order from non-example deadlines. */
        fun build(
            deadlines: List<DeadlineSnapshot>,
            today: CalendarDay,
            generatedAt: Instant,
            unassignedName: String = Word.app("Fără secțiune").written(),
        ): WidgetFeed {
            val outside = DeadlineSnapshot.forOutside(deadlines)
            val digest = AttentionModel.digest(
                deadlines = outside,
                today = today,
                unassignedName = unassignedName,
            )
            val ordered = (digest.now + digest.soon.flatMap { it.entries })
                .distinctBy { it.deadline.id }
                .take(MAX_ITEMS)
            val items = ordered.map { entry ->
                val d = entry.deadline
                val sensitive = d.isSensitive
                Item(
                    obligationId = d.id,
                    assetId = d.sectionId,
                    title = if (sensitive) Word.widgets("Termen protejat").written() else d.title,
                    assetName = if (sensitive) null else d.sectionName,
                    symbol = if (sensitive) "lock.fill" else d.symbol,
                    tint = d.tint,
                    dueDate = d.dueDay,
                    kind = d.kind,
                    isSensitive = sensitive,
                    deepLink = "dosarcusina://obligation/${d.id.toString().lowercase()}",
                    urgency = d.urgencyRule,
                    closesInTheApp = d.closesInTheApp,
                )
            }
            return WidgetFeed(
                version = CURRENT_VERSION,
                generatedAt = generatedAt,
                needsActionCount = digest.needsActionCount,
                items = items,
            )
        }

        fun encode(feed: WidgetFeed): String = MachineText.json(toJson(feed))

        fun decode(text: String): WidgetFeed? {
            val root = MachineText.parseOrNull(text) as? JsonObject ?: return null
            val version = root["version"]?.jsonPrimitive?.intOrNull ?: return null
            if (version > CURRENT_VERSION) return null
            val generatedAt = MachineText.moment(root["generatedAt"]?.jsonPrimitive?.content ?: return null)
                ?: return null
            val needsActionCount = root["needsActionCount"]?.jsonPrimitive?.intOrNull ?: return null
            val rawItems = root["items"] as? JsonArray ?: return null
            val items = rawItems.mapNotNull { decodeItem(it as? JsonObject ?: return null) }
            return WidgetFeed(version, generatedAt, needsActionCount, items)
        }

        private fun toJson(feed: WidgetFeed): JsonObject = buildJsonObject {
            put("version", JsonPrimitive(feed.version))
            put("generatedAt", JsonPrimitive(MachineText.moment(feed.generatedAt)))
            put("needsActionCount", JsonPrimitive(feed.needsActionCount))
            put(
                "items",
                buildJsonArray {
                    for (item in feed.items) {
                        add(itemToJson(item))
                    }
                },
            )
        }

        private fun itemToJson(item: Item): JsonObject = buildJsonObject {
            put("obligationId", JsonPrimitive(item.obligationId.toString().lowercase()))
            put("assetId", item.assetId?.let { JsonPrimitive(it.toString().lowercase()) } ?: JsonNull)
            put("title", JsonPrimitive(item.title))
            put("assetName", item.assetName?.let(::JsonPrimitive) ?: JsonNull)
            put("symbol", JsonPrimitive(item.symbol))
            put("tint", JsonPrimitive(item.tint))
            put("dueDate", JsonPrimitive(StoredDay.text(item.dueDate)))
            put("kind", JsonPrimitive(item.kind))
            put("isSensitive", JsonPrimitive(item.isSensitive))
            put("deepLink", JsonPrimitive(item.deepLink))
            item.urgency?.let { rule ->
                put(
                    "urgency",
                    buildJsonObject {
                        put("graceDays", JsonPrimitive(rule.graceDays))
                        put("firstLeadDays", JsonPrimitive(rule.firstLeadDays))
                        put("maxWindowDays", JsonPrimitive(rule.maxWindowDays))
                        put("travelMarginDays", JsonPrimitive(rule.travelMarginDays))
                        // Written only for a month-only deadline, so every other rule reads as before.
                        if (rule.duePrecision != DuePrecision.DAY) {
                            put("duePrecision", JsonPrimitive(rule.duePrecision.stored))
                        }
                    },
                )
            }
            item.closesInTheApp?.let { put("closesInTheApp", JsonPrimitive(it)) }
        }

        private fun decodeItem(obj: JsonObject): Item? {
            val obligationId = parseUuid(obj["obligationId"]?.jsonPrimitive?.content) ?: return null
            val assetId = (obj["assetId"] as? JsonPrimitive)?.takeIf { it.isString }?.let { parseUuid(it.content) }
            val title = obj["title"]?.jsonPrimitive?.content ?: return null
            val assetName = (obj["assetName"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val symbol = obj["symbol"]?.jsonPrimitive?.content ?: "checklist"
            val tint = obj["tint"]?.jsonPrimitive?.content ?: "gray"
            val dueDate = StoredDay.day(obj["dueDate"]?.jsonPrimitive?.content) ?: return null
            val kind = obj["kind"]?.jsonPrimitive?.content ?: "routine"
            val isSensitive = obj["isSensitive"]?.jsonPrimitive?.booleanOrNull ?: false
            val deepLink = obj["deepLink"]?.jsonPrimitive?.content ?: return null
            val urgency = (obj["urgency"] as? JsonObject)?.let(::decodeUrgency)
            val closesInTheApp = (obj["closesInTheApp"] as? JsonPrimitive)?.booleanOrNull
            return Item(
                obligationId = obligationId,
                assetId = assetId,
                title = title,
                assetName = assetName,
                symbol = symbol,
                tint = tint,
                dueDate = dueDate,
                kind = kind,
                isSensitive = isSensitive,
                deepLink = deepLink,
                urgency = urgency,
                closesInTheApp = closesInTheApp,
            )
        }

        private fun decodeUrgency(u: JsonObject): UrgencyRule = UrgencyRule(
            graceDays = u["graceDays"]?.jsonPrimitive?.intOrNull ?: 0,
            firstLeadDays = u["firstLeadDays"]?.jsonPrimitive?.intOrNull ?: 0,
            maxWindowDays = u["maxWindowDays"]?.jsonPrimitive?.intOrNull ?: 0,
            travelMarginDays = u["travelMarginDays"]?.jsonPrimitive?.intOrNull ?: 0,
            duePrecision = DuePrecision.stored((u["duePrecision"] as? JsonPrimitive)?.takeIf { it.isString }?.content),
        )

        private fun parseUuid(raw: String?): UUID? = if (raw == null) null else try {
            UUID.fromString(raw)
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

/** Projects [WidgetFeed] onto visible [WidgetRow]s for [today], omitting completed cycles. */
object WidgetContent {
    fun rows(
        feed: WidgetFeed?,
        completed: List<WidgetCompletion>,
        today: CalendarDay,
        protectedTitle: String = Word.widgets("Termen protejat").written(),
        limit: Int = WidgetLayout.ROW_LIMIT,
    ): List<WidgetRow> {
        if (feed == null || limit <= 0) return emptyList()
        val done = completed.map { "${it.obligationId.toString().lowercase()}|${StoredDay.text(it.dueDay)}" }.toSet()
        return feed.items.mapNotNull { item ->
            val key = "${item.obligationId.toString().lowercase()}|${StoredDay.text(item.dueDate)}"
            if (key in done) return@mapNotNull null
            val days = today.daysTo(item.dueDate)
            val urgency = (item.urgency ?: UrgencyRule.NO_REMINDERS).urgency(item.dueDate, today)
            WidgetRow(
                id = item.obligationId,
                title = if (item.isSensitive) protectedTitle else item.title,
                subtitle = if (item.isSensitive) null else item.assetName,
                symbol = if (item.isSensitive) "lock.fill" else item.symbol,
                tint = item.tint,
                daysRemaining = days,
                urgency = urgency,
                whenText = WhenWording.standalone(
                    urgency, days, today, item.dueDate, item.urgency?.duePrecision ?: DuePrecision.DAY,
                ),
                dueDay = item.dueDate,
                deepLink = item.deepLink,
                // A widget can't ask to unlock (DeadlineChange, the one rule), nor a new day or a document.
                canComplete = !DeadlineChange.CLOSE.asksToUnlock(item.isSensitive) && item.closesInTheApp != true,
            )
        }.take(limit)
    }

    fun needsActionCount(rows: List<WidgetRow>): Int = rows.count { it.urgency.isAlarming }
}
