package com.ar.dosarcusina.app.share

import com.ar.dosarcusina.core.values.MachineText
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import java.time.Instant
import java.util.UUID

/**
 * The share log: why the last shares that didn't arrive failed, so the next failure can be seen, as
 * the iPhone app's `ShareFailureLog`. The share's activity writes it, the app reads it and empties it
 * („Golește lista”, [clear], with [putBack] for its „Anulează”); every change is one locked write
 * ([ShareInbox.changeFailureLog]), so neither writes over the other's.
 *
 * It keeps kinds only: which way the share tried, the reason ([ShareFailure]), how many files, and the
 * error's kind and number when they are the system's own. Never a file's name, a path, an error's
 * words or anything the file holds. The latest [KEPT] only.
 */
object ShareFailureLog {
    /** How many failures the log keeps; older ones go. */
    const val KEPT: Int = 20

    /**
     * One way a share tried to receive an item, and how it failed. [domain] is the error's kind when
     * it is one of the system's own (Java's or Android's), else „other”; [code] its error number when
     * it names one. Never anything a sending app wrote.
     */
    data class Attempt(val way: String, val failure: ShareFailure, val domain: String, val code: Int) {
        companion object {
            /** A step that failed for a reason the share itself knows: no error to keep. */
            fun of(way: String, failure: ShareFailure): Attempt = Attempt(way, failure, NO_DOMAIN, 0)

            /**
             * The attempt for [error]: the innermost error the system names (the one that says most),
             * else the outermost, by its kind only.
             */
            fun of(way: String, error: Throwable): Attempt {
                val layers = ShareFailure.layers(error)
                val named = layers.lastOrNull(::isSystems)
                return Attempt(
                    way = way,
                    failure = ShareFailure.of(error),
                    domain = named?.javaClass?.name ?: OTHER_DOMAIN,
                    code = named?.let { Errno.of(it)?.code } ?: 0,
                )
            }

            private fun isSystems(error: Throwable): Boolean =
                SYSTEM_PACKAGES.any { error.javaClass.name.startsWith(it) }
        }
    }

    /**
     * One item of a share that didn't arrive: when, the reason told, every way tried, and how many
     * files it held (every file past the limit, for one). [id] keeps two that failed alike in the same
     * second two ([merged]).
     */
    data class Entry(
        val id: UUID = UUID.randomUUID(),
        val at: Instant,
        val failure: ShareFailure,
        val attempts: List<Attempt>,
        /** How many files: one for most. */
        val files: Int = 1,
    )

    /**
     * Keeps [entry] in [inbox]'s log, newest last. A log that can't be written (no room) is left as it
     * was: the share's own outcome is what matters.
     */
    fun record(entry: Entry, inbox: ShareInbox?) {
        if (inbox == null) return
        runCatching { inbox.changeFailureLog { it += entry } }
    }

    /**
     * Empties [inbox]'s log („Golește lista”) and returns what it held, for the toast's „Anulează”
     * ([putBack]). A share may be writing it at the same moment: both change it under one lock, so a
     * failure it keeps meanwhile is never lost, and never brought back by the emptying.
     */
    fun clear(inbox: ShareInbox): List<Entry> {
        var removed: List<Entry> = emptyList()
        inbox.changeFailureLog { entries ->
            removed = entries.toList()
            entries.clear()
        }
        return removed
    }

    /**
     * Puts back exactly what [clear] took („Anulează”), every entry of it, beside anything a share kept
     * since, in time order: the list as it would be had it never been emptied, the latest [KEPT] only.
     */
    fun putBack(entries: List<Entry>, inbox: ShareInbox) {
        inbox.changeFailureLog { current ->
            val together = merged(entries, current.toList())
            current.clear()
            current += together
        }
    }

    /**
     * Two lists of the log as one: each entry once by its id, oldest first (in the order given when two
     * came at the same moment), the latest [KEPT] only.
     */
    fun merged(earlier: List<Entry>, later: List<Entry>): List<Entry> {
        val seen = mutableSetOf<UUID>()
        val unique = (earlier + later).filter { seen.add(it.id) }
        return unique.withIndex()
            .sortedWith(compareBy({ it.value.at }, { it.index }))
            .map { it.value }
            .takeLast(KEPT)
    }

    internal fun encode(entries: List<Entry>): JsonArray = buildJsonArray {
        for (entry in entries) {
            add(
                buildJsonObject {
                    put("id", JsonPrimitive(entry.id.toString().lowercase()))
                    put("at", JsonPrimitive(MachineText.moment(entry.at)))
                    put("failure", JsonPrimitive(entry.failure.stored))
                    put("files", JsonPrimitive(entry.files))
                    put(
                        "attempts",
                        buildJsonArray {
                            for (attempt in entry.attempts) {
                                add(
                                    buildJsonObject {
                                        put("way", JsonPrimitive(attempt.way))
                                        put("failure", JsonPrimitive(attempt.failure.stored))
                                        put("domain", JsonPrimitive(attempt.domain))
                                        put("code", JsonPrimitive(attempt.code))
                                    },
                                )
                            }
                        },
                    )
                },
            )
        }
    }

    /** The entries a log holds, skipping any this build can't read; an entry without an id gets one. */
    internal fun decode(element: JsonElement?): List<Entry> =
        (element as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let(::decodeEntry) }.orEmpty()

    private fun decodeEntry(obj: JsonObject): Entry? {
        val at = obj.text("at")?.let(MachineText::moment) ?: return null
        val failure = ShareFailure.of(obj.text("failure")) ?: return null
        val attempts = (obj["attempts"] as? JsonArray)?.mapNotNull { element ->
            val attempt = element as? JsonObject ?: return@mapNotNull null
            Attempt(
                way = attempt.text("way") ?: return@mapNotNull null,
                failure = ShareFailure.of(attempt.text("failure")) ?: return@mapNotNull null,
                domain = attempt.text("domain") ?: OTHER_DOMAIN,
                code = (attempt["code"] as? JsonPrimitive)?.intOrNull ?: 0,
            )
        }.orEmpty()
        return Entry(
            id = obj.text("id")?.let { runCatching { UUID.fromString(it) }.getOrNull() } ?: UUID.randomUUID(),
            at = at,
            failure = failure,
            attempts = attempts,
            files = maxOf((obj["files"] as? JsonPrimitive)?.intOrNull ?: 1, 1),
        )
    }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** An attempt that failed for a reason the share knows itself. */
    private const val NO_DOMAIN = "none"

    /** An error that isn't the system's own: its kind isn't kept. */
    private const val OTHER_DOMAIN = "other"

    /** The packages whose errors are the system's own, so their kind may be kept. */
    private val SYSTEM_PACKAGES = listOf("java.", "javax.", "android.", "kotlin.")
}
