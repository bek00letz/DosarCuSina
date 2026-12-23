package com.ar.dosarcusina.app.share

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.util.UUID

/**
 * What a share's confirmation said once its items were in: the items it delivered and what didn't
 * arrive. Kept beside the inbox under the share's name ([ShareInbox.keepOutcome]), so a share run
 * again after Android closed the app under its confirmation says it again and receives nothing: no
 * second copy from the sender, no second entry in the share log, no second notice. A share that
 * saved nothing, or that was stopped, keeps none and runs again.
 */
internal data class ShareOutcome(val items: List<UUID>, val notArrived: ShareFailure.Missed?) {
    val count: Int get() = items.size

    fun keep(share: UUID, inbox: ShareInbox) = inbox.keepOutcome(share, encoded())

    /**
     * The confirmation said again. Its next step is worked out as it is now: the notice may be gone and
     * the items filed since.
     */
    fun said(inbox: ShareInbox, center: InboxNoticeCenter): ShareConfirmation.Phase {
        val waiting = inbox.waitingItems().orEmpty().map { it.id }.toSet()
        val announced = center.announced().orEmpty()
        val noticeUp = items.any { it in waiting && it in announced }
        val next = if (noticeUp) InboxNotice.NextStep.TAP_NOTICE else InboxNotice.NextStep.OPEN_APP
        return ShareConfirmation.Phase.Saved(count, next, notArrived)
    }

    private fun encoded(): JsonObject = buildJsonObject {
        put(VERSION, JsonPrimitive(CURRENT_VERSION))
        put(ITEMS, buildJsonArray { items.forEach { add(JsonPrimitive(it.toString().lowercase())) } })
        notArrived?.failed?.let { put(FAILED, part(it)) }
        notArrived?.left?.takeIf { it.isNotEmpty() }?.let { left ->
            put(LEFT, buildJsonArray { left.forEach { add(part(it)) } })
        }
    }

    private fun part(part: ShareFailure.Missed.Part): JsonObject = buildJsonObject {
        put(FILES, JsonPrimitive(part.files))
        put(FAILURE, JsonPrimitive(part.failure.stored))
        put(OF_REASON, JsonPrimitive(part.ofReason))
    }

    companion object {
        private const val CURRENT_VERSION = 1
        private const val VERSION = "version"
        private const val ITEMS = "items"
        private const val FAILED = "failed"
        private const val LEFT = "left"
        private const val FILES = "files"
        private const val FAILURE = "failure"
        private const val OF_REASON = "ofReason"

        /** [share]'s kept outcome; none when it has none, or it can't be read as one. */
        fun kept(share: UUID, inbox: ShareInbox): ShareOutcome? = inbox.keptOutcome(share)?.let(::decoded)

        private fun decoded(obj: JsonObject): ShareOutcome? {
            val version = (obj[VERSION] as? JsonPrimitive)?.intOrNull
            val items = (obj[ITEMS] as? JsonArray)?.mapNotNull { entry ->
                (entry as? JsonPrimitive)?.contentOrNull?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            }
            if (version == null || version > CURRENT_VERSION || items.isNullOrEmpty()) return null
            val failed = (obj[FAILED] as? JsonObject)?.let(::decodedPart)
            val left = (obj[LEFT] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let(::decodedPart) }.orEmpty()
            val missed = if (failed == null && left.isEmpty()) null else ShareFailure.Missed(failed, left)
            return ShareOutcome(items, missed)
        }

        private fun decodedPart(obj: JsonObject): ShareFailure.Missed.Part? {
            val files = (obj[FILES] as? JsonPrimitive)?.intOrNull ?: return null
            val failure = ShareFailure.of((obj[FAILURE] as? JsonPrimitive)?.contentOrNull) ?: return null
            val ofReason = (obj[OF_REASON] as? JsonPrimitive)?.intOrNull
            return ShareFailure.Missed.Part(files, failure, ofReason)
        }
    }
}
