package com.ar.dosarcusina.app.share

import com.ar.dosarcusina.app.phone.JsonFileStore
import com.ar.dosarcusina.core.values.MachineText
import com.ar.dosarcusina.store.PersistenceLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * Capped 20-entry, 30-day log of why shared files failed to arrive (`ShareFailure`), storing
 * kinds, counts, and timestamps only (never filenames or paths).
 */
class ShareFailureLog(
    private val file: File,
    private val log: PersistenceLog,
    private val clock: () -> Instant = Instant::now,
) {
    data class Entry(
        val failure: ShareFailure,
        val files: Int,
        val at: Instant,
    )

    private val lock = Any()
    private val state = MutableStateFlow(readPruned())

    val entries: StateFlow<List<Entry>> = state.asStateFlow()

    fun reload() {
        synchronized(lock) {
            state.value = readPruned()
        }
    }

    fun record(failure: ShareFailure, files: Int = 1) {
        synchronized(lock) {
            val next = prune(readRaw() + Entry(failure, maxOf(1, files), clock()))
            write(next)
            state.value = next
        }
    }

    fun clear(): List<Entry> = synchronized(lock) {
        val previous = readPruned()
        write(emptyList())
        state.value = emptyList()
        previous
    }

    fun putBack(restored: List<Entry>) {
        if (restored.isEmpty()) return
        synchronized(lock) {
            val merged = prune(readRaw() + restored)
            write(merged)
            state.value = merged
        }
    }

    private fun readPruned(): List<Entry> = prune(readRaw())

    private fun readRaw(): List<Entry> {
        val array = JsonFileStore.readJson(file, log, "Reading share failure log") as? JsonArray ?: return emptyList()
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val failure = ShareFailure.of(obj["failure"]?.jsonPrimitive?.content) ?: return@mapNotNull null
            val files = obj["files"]?.jsonPrimitive?.intOrNull ?: 1
            val at = obj["at"]?.jsonPrimitive?.content?.let(MachineText::moment) ?: return@mapNotNull null
            Entry(failure, maxOf(1, files), at)
        }
    }

    private fun prune(entries: List<Entry>): List<Entry> {
        val cutoff = clock().minus(RETENTION_DAYS, ChronoUnit.DAYS)
        return entries
            .filter { !it.at.isBefore(cutoff) }
            .sortedBy { it.at }
            .takeLast(MAX_ENTRIES)
    }

    private fun write(entries: List<Entry>) {
        val array = buildJsonArray {
            for (entry in entries) {
                add(
                    buildJsonObject {
                        put("failure", JsonPrimitive(entry.failure.stored))
                        put("files", JsonPrimitive(entry.files))
                        put("at", JsonPrimitive(MachineText.moment(entry.at)))
                    },
                )
            }
        }
        JsonFileStore.writeJson(file, array, log, "Writing share failure log")
    }

    companion object {
        const val MAX_ENTRIES: Int = 20
        const val RETENTION_DAYS: Long = 30L
    }
}
