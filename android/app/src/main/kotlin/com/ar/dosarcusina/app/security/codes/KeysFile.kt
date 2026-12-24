package com.ar.dosarcusina.app.security.codes

import com.ar.dosarcusina.core.values.MachineText
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Base64
import java.util.UUID

/**
 * The phone's own key's private half sealed for it: an AES-256 [key] sealed to the phone's key, and
 * with it the pair's private half and its recovery code ([box], AES-GCM under [nonce]).
 */
class WrappedHalf(val key: ByteArray, val nonce: ByteArray, val box: ByteArray)

/**
 * One pair of keys the binder's codes were sealed to: its [id], its public half ([point]), its private
 * half sealed with its recovery code ([recovery]) and, for the current pair, with the phone's own key
 * ([wrapped]). [codeSeen] is whether the person said they wrote the recovery code down.
 */
class KeptPair(
    val id: PairId,
    val point: ByteArray,
    val recovery: RecoveryBox,
    val wrapped: WrappedHalf?,
    val codeSeen: Boolean,
) {
    fun sealedFor(wrapped: WrappedHalf?): KeptPair = KeptPair(id, point, recovery, wrapped, codeSeen)

    /** The same pair, its recovery code written down. */
    fun markedSeen(): KeptPair = KeptPair(id, point, recovery, wrapped, codeSeen = true)
}

/** What `keys.json` holds: the phone's own key, and every pair, newest (the current one) last. */
class CodeKeys(val phoneKey: PhoneKeyInfo, val pairs: List<KeptPair>) {
    val current: KeptPair get() = pairs.last()

    init {
        require(pairs.isNotEmpty()) { "keys.json always holds a pair" }
    }

    /** The pair a code sealed to [id] was sealed to, when it is one of these. */
    fun pair(id: PairId): KeptPair? = pairs.firstOrNull { it.id == id }

    /** The same pairs, the current one's recovery code written down. */
    fun withCurrentSeen(): CodeKeys = CodeKeys(phoneKey, pairs.dropLast(1) + current.markedSeen())

    /** The same pairs with the current one sealed for [phoneKey], the phone's new key, as [wrapped]. */
    fun rekeyed(phoneKey: PhoneKeyInfo, wrapped: WrappedHalf): CodeKeys =
        CodeKeys(phoneKey, pairs.dropLast(1) + current.sealedFor(wrapped))

    /** How it is written in `keys.json`. */
    fun toJson(): JsonObject = JsonObject(
        mapOf(
            "format" to MachineText.number(FORMAT.toLong()),
            "phoneKey" to JsonObject(
                mapOf(
                    "alias" to JsonPrimitive(phoneKey.alias),
                    "kind" to JsonPrimitive(phoneKey.kind.written),
                    "size" to MachineText.number(phoneKey.size.toLong()),
                ),
            ),
            "pairs" to JsonArray(pairs.map { pairJson(it) }),
        ),
    )

    companion object {
        const val FORMAT = 1

        /** Whether [element] is `keys.json` as a later build writes it, which this build leaves as it is. */
        fun isNewer(element: JsonElement): Boolean {
            val format = ((element as? JsonObject)?.get("format") as? JsonPrimitive)?.intOrNull
            return format != null && format > FORMAT
        }

        /** The keys [element] holds, when it is a `keys.json` this build reads; none otherwise. */
        fun read(element: JsonElement): CodeKeys? = runCatching {
            val root = element.jsonObject
            if (root["format"]?.jsonPrimitive?.intOrNull != FORMAT) return@runCatching null
            val phone = root.getValue("phoneKey").jsonObject
            val info = PhoneKeyInfo(
                alias = phone.text("alias"),
                kind = PhoneKeyKind.read(phone.text("kind")) ?: return@runCatching null,
                size = phone.getValue("size").jsonPrimitive.intOrNull ?: return@runCatching null,
            )
            val pairs = root.getValue("pairs").jsonArray.map { readPair(it.jsonObject) }
            if (pairs.isEmpty() || pairs.dropLast(1).any { it.wrapped != null }) null else CodeKeys(info, pairs)
        }.getOrNull()

        private fun pairJson(pair: KeptPair): JsonObject = JsonObject(
            buildMap {
                put("id", JsonPrimitive(pair.id.hex))
                put("public", bytes(pair.point))
                put(
                    "recovery",
                    JsonObject(
                        mapOf(
                            "salt" to bytes(pair.recovery.salt),
                            "iterations" to MachineText.number(pair.recovery.iterations.toLong()),
                            "nonce" to bytes(pair.recovery.nonce),
                            "box" to bytes(pair.recovery.box),
                        ),
                    ),
                )
                pair.wrapped?.let { wrapped ->
                    put(
                        "wrapped",
                        JsonObject(
                            mapOf(
                                "key" to bytes(wrapped.key),
                                "nonce" to bytes(wrapped.nonce),
                                "box" to bytes(wrapped.box),
                            ),
                        ),
                    )
                }
                put("codeSeen", JsonPrimitive(pair.codeSeen))
            },
        )

        private fun readPair(pair: JsonObject): KeptPair {
            val point = pair.bytes("public")
            val id = PairId(pair.text("id"))
            require(id == CodeSealing.pairId(point)) { "a pair's id is its public half's" }
            val recovery = pair.getValue("recovery").jsonObject
            return KeptPair(
                id = id,
                point = point,
                recovery = RecoveryBox(
                    salt = recovery.bytes("salt"),
                    iterations = requireNotNull(recovery.getValue("iterations").jsonPrimitive.intOrNull),
                    nonce = recovery.bytes("nonce"),
                    box = recovery.bytes("box"),
                ),
                wrapped = pair["wrapped"]?.jsonObject?.let { wrapped ->
                    WrappedHalf(wrapped.bytes("key"), wrapped.bytes("nonce"), wrapped.bytes("box"))
                },
                codeSeen = pair["codeSeen"]?.jsonPrimitive?.booleanOrNull ?: false,
            )
        }

        private fun bytes(value: ByteArray): JsonPrimitive =
            JsonPrimitive(Base64.getEncoder().withoutPadding().encodeToString(value))

        private fun JsonObject.text(key: String): String = getValue(key).jsonPrimitive.content

        private fun JsonObject.bytes(key: String): ByteArray = Base64.getDecoder().decode(text(key))
    }
}

/**
 * Where the codes' keys are kept: `keys.json` in [folder] (the app's `files/secrets/`), beside the binder
 * and never in it. A write goes to `keys.json.new` first, made durable, then the file before it becomes
 * `keys.json.previous` and the new one takes its place, so a write stopped half way leaves one that reads.
 * `.previous` is read only when `keys.json` is missing or isn't keys. Only a file that was read and isn't
 * keys is set aside, as `keys.json.unread-<id>`, and kept; one that couldn't be read just now, or that a
 * later build wrote, stays where it is, and nothing is written over it.
 */
class KeysFileStore(
    private val folder: File,
    /** Makes the folder's own entries durable after a rename (the phone's `fsync` of the folder). */
    private val syncFolder: (File) -> Unit,
) {
    private val main get() = File(folder, NAME)
    private val previous get() = File(folder, "$NAME.previous")
    private val next get() = File(folder, "$NAME.new")

    /** What reading the keys found. */
    sealed interface Read {
        /** No keys were ever kept here. */
        data object None : Read

        /** The keys, from `keys.json` or, when it is missing or isn't keys, from `.previous`. */
        class Found(val keys: CodeKeys) : Read

        /** Keys were kept here and none of them are keys this build reads: nothing is made in their place. */
        data object Unreadable : Read

        /** The keys couldn't be read just now (the phone refused the file); reading later may find them. */
        data object NotNow : Read

        /** A later build of the app wrote the keys: they stay as they are, and closed on this build. */
        data object Newer : Read
    }

    fun read(): Read {
        val current = settled(main)
        val chosen = if (current == Look.Missing || current == Look.NotKeys) settled(previous) else current
        return when (chosen) {
            is Look.Kept -> Read.Found(chosen.keys)
            Look.NotNow -> Read.NotNow
            Look.Newer -> Read.Newer
            Look.Missing, Look.NotKeys -> if (setAside().isEmpty()) Read.None else Read.Unreadable
        }
    }

    /**
     * Keeps [keys] as `keys.json`, the one before it as `.previous`. Refused, with nothing changed, while
     * a file of keys here can't be read just now or was written by a later build, or a file that isn't
     * keys couldn't be set aside: none of them is ever written over.
     */
    fun write(keys: CodeKeys) {
        folder.mkdirs()
        val kept = listOf(main, previous).map { settled(it) }
        if (kept.any { it == Look.NotNow || it == Look.Newer }) throw IOException("The keys kept here stay as they are")
        FileOutputStream(next).use { output ->
            output.write(MachineText.json(keys.toJson()).toByteArray(Charsets.UTF_8))
            output.fd.sync()
        }
        if (main.exists()) moved(main, previous)
        moved(next, main)
        syncFolder(folder)
    }

    /** [from] renamed [to]; it throws when the phone didn't, so a write never goes on past a step that failed. */
    private fun moved(from: File, to: File) {
        if (!from.renameTo(to)) throw IOException("A file of keys couldn't be moved")
    }

    /**
     * Every phone key alias `keys.json` and `.previous` name, so a key neither names can go; none while
     * any file of keys here isn't keys this build reads, set aside or not, since it may name a key still
     * needed.
     */
    fun namedAliases(): Set<String>? {
        if (setAside().isNotEmpty()) return null
        val looks = listOf(main, previous).map { look(it) }.filterNot { it == Look.Missing }
        val kept = looks.filterIsInstance<Look.Kept>()
        return if (kept.size == looks.size) kept.map { it.keys.phoneKey.alias }.toSet() else null
    }

    /** What a file of keys holds, as reading it found. */
    private sealed interface Look {
        data object Missing : Look

        class Kept(val keys: CodeKeys) : Look

        /** The phone didn't give the file just now. */
        data object NotNow : Look

        /** Keys a later build wrote. */
        data object Newer : Look

        /** Read, and not keys at all. */
        data object NotKeys : Look
    }

    private fun look(file: File): Look {
        if (!file.exists()) return Look.Missing
        val text = try {
            file.readText(Charsets.UTF_8)
        } catch (_: IOException) {
            null
        }
        val element = text?.let { MachineText.parseOrNull(it) }
        val keys = element?.let { CodeKeys.read(it) }
        return when {
            text == null -> Look.NotNow
            keys != null -> Look.Kept(keys)
            element != null && CodeKeys.isNewer(element) -> Look.Newer
            else -> Look.NotKeys
        }
    }

    /** [file] as [look] finds it, set aside when it isn't keys; still there after that, it can't be read now. */
    private fun settled(file: File): Look {
        val found = look(file)
        val handled = found != Look.NotKeys || file.renameTo(File(folder, "$NAME.unread-${UUID.randomUUID()}"))
        return if (handled) found else Look.NotNow
    }

    private fun setAside(): List<File> =
        folder.listFiles { file -> file.name.startsWith("$NAME.unread-") }?.toList().orEmpty()

    companion object {
        const val NAME = "keys.json"
    }
}
