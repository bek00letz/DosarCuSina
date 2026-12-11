package com.ar.dosarcusina.app.phone

import com.ar.dosarcusina.core.values.MachineText
import com.ar.dosarcusina.store.PersistenceLog
import kotlinx.serialization.json.JsonElement
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Shared atomic JSON/text file persistence for small app-private side-effect state (failed outside
 * actions, queued widget completions, scheduled reminder metadata, and share inbox records).
 */
object JsonFileStore {
    fun readText(file: File, log: PersistenceLog, operation: String): String? {
        if (!file.exists()) return null
        var text: String? = null
        log.attempt(operation) { text = file.readText() }
        return text
    }

    fun readJson(file: File, log: PersistenceLog, operation: String): JsonElement? =
        readText(file, log, operation)?.let(MachineText::parseOrNull)

    fun writeJson(file: File, element: JsonElement, log: PersistenceLog, operation: String): Boolean {
        val text = MachineText.json(element)
        return log.attempt(operation) { writeTextAtomic(file, text) }
    }

    fun writeTextAtomic(file: File, text: String) {
        val folder = requireNotNull(file.absoluteFile.parentFile) { "File must live inside a parent folder" }
        folder.mkdirs()
        val partial = File.createTempFile(file.name + "-", ".part", folder)
        try {
            partial.writeText(text)
            try {
                Files.move(
                    partial.toPath(),
                    file.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: UnsupportedOperationException) {
                Files.move(partial.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (
            @Suppress("TooGenericExceptionCaught") error: Exception,
        ) {
            partial.delete()
            throw error
        }
    }
}
