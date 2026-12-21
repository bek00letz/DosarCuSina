package com.ar.dosarcusina.app.sideeffects

import com.ar.dosarcusina.app.phone.JsonFileStore
import com.ar.dosarcusina.core.reminders.ShownMoment
import com.ar.dosarcusina.core.values.StoredDay
import com.ar.dosarcusina.store.PersistenceLog
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.time.Instant

/** A reminder shown since the last pass: which one, its cycle, and its moment (kept until a pass is past it). */
data class ShownSincePass(val moment: ShownMoment, val fireAt: Instant)

/**
 * When reminders were last planned, which kinds could show then, and the reminders shown since:
 * what [com.ar.dosarcusina.core.reminders.MissedReminders] needs to find a reminder whose moment
 * passed while the phone was off, and to never show one twice.
 */
data class ReminderPass(
    val at: Instant,
    /** The reminders ahead of time could show then (and so were planned). */
    val reminders: Boolean,
    /** The last reminders of a deadline that matters could show then. */
    val timeSensitive: Boolean,
    val shown: List<ShownSincePass> = emptyList(),
) {
    /** A reminder of this kind was planned at this pass. */
    fun planned(isTimeSensitive: Boolean): Boolean = if (isTimeSensitive) timeSensitive else reminders

    /** The reminders shown since, as [com.ar.dosarcusina.core.reminders.MissedReminders] compares them. */
    val shownMoments: Set<ShownMoment> get() = shown.map { it.moment }.toSet()

    /** This pass with one more reminder shown. */
    fun showing(shown: ShownSincePass): ReminderPass = copy(shown = this.shown + shown)

    companion object {
        /**
         * The pass made [at], with what [allowed] let show; it keeps only the reminders shown whose
         * moment is still after it, the only ones a later pass could take for missed.
         */
        fun made(at: Instant, allowed: ReminderChannels.Allowed, before: ReminderPass?): ReminderPass = ReminderPass(
            at = at,
            reminders = allowed.reminders,
            timeSensitive = allowed.timeSensitive,
            shown = before?.shown.orEmpty().filter { it.fireAt.isAfter(at) },
        )
    }
}

/**
 * Keeps the last [ReminderPass] in the app's reminders folder, beside the alarms' ledger. Left out
 * of both backup rules: a new phone starts with none, so nothing from before counts as missed there.
 */
class ReminderPassLog(
    private val file: File,
    private val log: PersistenceLog,
) {
    private val lock = Any()

    fun last(): ReminderPass? = synchronized(lock) { read() }

    /** A pass planned the reminders [at], with what [allowed] let show. */
    fun record(at: Instant, allowed: ReminderChannels.Allowed) = synchronized(lock) {
        write(ReminderPass.made(at, allowed, read()))
    }

    /** A reminder was shown; nothing to keep before the first pass. */
    fun shown(moment: ShownMoment, fireAt: Instant) = synchronized(lock) {
        val last = read() ?: return@synchronized
        write(last.showing(ShownSincePass(moment, fireAt)))
    }

    private fun read(): ReminderPass? {
        val obj = JsonFileStore.readJson(file, log, "Reading the last reminder pass") as? JsonObject ?: return null
        val at = obj["at"]?.jsonPrimitive?.longOrNull ?: return null
        return ReminderPass(
            at = Instant.ofEpochMilli(at),
            reminders = obj["reminders"]?.jsonPrimitive?.booleanOrNull == true,
            timeSensitive = obj["timeSensitive"]?.jsonPrimitive?.booleanOrNull == true,
            shown = (obj["shown"] as? JsonArray).orEmpty().mapNotNull(::decodeShown),
        )
    }

    private fun write(pass: ReminderPass) {
        val obj = buildJsonObject {
            put("at", JsonPrimitive(pass.at.toEpochMilli()))
            put("reminders", JsonPrimitive(pass.reminders))
            put("timeSensitive", JsonPrimitive(pass.timeSensitive))
            put(
                "shown",
                buildJsonArray {
                    for (item in pass.shown) {
                        add(
                            buildJsonObject {
                                put("identifier", JsonPrimitive(item.moment.identifier))
                                item.moment.cycle?.let { put("cycleIso", JsonPrimitive(it.isoString)) }
                                put("fireAtMillis", JsonPrimitive(item.fireAt.toEpochMilli()))
                            },
                        )
                    }
                },
            )
        }
        JsonFileStore.writeJson(file, obj, log, "Writing the last reminder pass")
    }

    private fun decodeShown(element: JsonElement): ShownSincePass? {
        val obj = element as? JsonObject ?: return null
        val identifier = (obj["identifier"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        val fireAt = obj["fireAtMillis"]?.jsonPrimitive?.longOrNull ?: return null
        val cycle = (obj["cycleIso"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.let(StoredDay::day)
        return ShownSincePass(ShownMoment(identifier, cycle), Instant.ofEpochMilli(fireAt))
    }

    companion object {
        /** Where the last pass is kept, in the app's reminders folder; left out of both backup rules. */
        const val FILE_NAME: String = "passes.json"
    }
}
