package com.ar.dosarcusina.app.sideeffects

import com.ar.dosarcusina.app.phone.JsonFileStore
import com.ar.dosarcusina.store.PersistenceLog
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.time.Instant

/** One reminder the app set an alarm for: what it is and what it said when it was set ([fingerprint]). */
data class ScheduledReminderEntry(
    val identifier: String,
    val obligationId: String?,
    val cycleIso: String?,
    val fireAtMillis: Long,
    val fingerprint: String,
)

/**
 * The reminders the app set alarms for, and what each said, so a pass leaves alone the ones that
 * haven't changed. Never the word on what is pending by itself: the phone forgets every alarm when it
 * restarts or the app is stopped from its settings, and this file stays (and a move to a new phone
 * would bring it, were it not left out of both backup rules). So a reminder counts as pending only
 * while the phone still holds its alarm ([alarmIsSet]) and its moment is still ahead, as the iPhone
 * app reads the system's own pending requests (`NotificationReconciler.apply`, `client.pending()`).
 */
class ScheduledReminderLedger(
    private val file: File,
    private val log: PersistenceLog,
    /** Whether the phone still holds the alarm for a reminder (a `PendingIntent` that is still there). */
    private val alarmIsSet: (String) -> Boolean,
    private val clock: () -> Instant = Instant::now,
) {
    private val lock = Any()

    /**
     * Each reminder still pending, with what it said: the ones whose alarm the phone forgot, or whose
     * moment has passed, are left out, and out of the file, so the next pass sets them again.
     */
    fun pending(): Map<String, ScheduledReminderEntry> = synchronized(lock) {
        val stored = read()
        val now = clock().toEpochMilli()
        val kept = stored.filterValues { it.fireAtMillis > now && alarmIsSet(it.identifier) }
        if (kept.size != stored.size) write(kept)
        kept
    }

    /** The phone forgot every alarm (it restarted, the app was updated): nothing is pending. */
    fun forgetAll() = synchronized(lock) {
        if (read().isNotEmpty()) write(emptyMap())
    }

    fun record(entries: List<ScheduledReminderEntry>) = synchronized(lock) {
        if (entries.isEmpty()) return@synchronized
        write(read() + entries.associateBy { it.identifier })
    }

    fun remove(identifiers: Set<String>) = synchronized(lock) {
        if (identifiers.isEmpty()) return@synchronized
        write(read() - identifiers)
    }

    private fun read(): Map<String, ScheduledReminderEntry> {
        val array = JsonFileStore.readJson(file, log, "Reading scheduled reminders") as? JsonArray
            ?: return emptyMap()
        return array.mapNotNull(::decode).associateBy { it.identifier }
    }

    private fun write(entries: Map<String, ScheduledReminderEntry>) {
        val array = buildJsonArray {
            for (entry in entries.values) {
                add(
                    buildJsonObject {
                        put("identifier", JsonPrimitive(entry.identifier))
                        entry.obligationId?.let { put("obligationId", JsonPrimitive(it)) }
                        entry.cycleIso?.let { put("cycleIso", JsonPrimitive(it)) }
                        put("fireAtMillis", JsonPrimitive(entry.fireAtMillis))
                        put("fingerprint", JsonPrimitive(entry.fingerprint))
                    },
                )
            }
        }
        JsonFileStore.writeJson(file, array, log, "Writing scheduled reminders")
    }

    private fun decode(element: JsonElement): ScheduledReminderEntry? {
        val obj = element as? JsonObject ?: return null
        val id = obj["identifier"]?.jsonPrimitive?.content ?: return null
        val fp = obj["fingerprint"]?.jsonPrimitive?.content ?: return null
        return ScheduledReminderEntry(
            identifier = id,
            obligationId = (obj["obligationId"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
            cycleIso = (obj["cycleIso"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
            fireAtMillis = obj["fireAtMillis"]?.jsonPrimitive?.longOrNull ?: 0L,
            fingerprint = fp,
        )
    }

    companion object {
        /** Where the ledger is kept, in the app's reminders folder; left out of both backup rules. */
        const val FILE_NAME: String = "scheduled.json"
    }
}
