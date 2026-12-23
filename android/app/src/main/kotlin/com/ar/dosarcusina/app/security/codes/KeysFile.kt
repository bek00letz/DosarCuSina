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
}

/** What `keys.json` holds: the phone's own key, and every pair, newest (the current one) last. */
class CodeKeys(val phoneKey: PhoneKeyInfo, val pairs: List<KeptPair>) {
    val current: KeptPair get() = pairs.last()

    init {
        require(pairs.isNotEmpty()) { "keys.json always holds a pair" }
    }

    /** The pair a code sealed to [id] was sealed to, when it is one of these. */
    fun pair(id: PairId): KeptPair? = pairs.firstOrNull { it.id == id }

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
 * `.previous` is read only when `keys.json` is missing or can't be read. A file that can't be read is
 * never written over: it is set aside as `keys.json.unread-<id>` and kept.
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

        /** The keys, from `keys.json` or, when it couldn't be read or is missing, from `.previous`. */
        class Found(val keys: CodeKeys) : Read

        /** Keys were kept here and none of them read: nothing is made in their place. */
        data object Unreadable : Read
    }

    fun read(): Read {
        val fromMain = readable(main)
        if (fromMain != null) return Read.Found(fromMain)
        val fromPrevious = readable(previous)
        return when {
            fromPrevious != null -> Read.Found(fromPrevious)
            setAside().isNotEmpty() -> Read.Unreadable
            else -> Read.None
        }
    }

    /** Keeps [keys] as `keys.json`, the one before it as `.previous`. */
    fun write(keys: CodeKeys) {
        folder.mkdirs()
        // Reading sets aside a file that can't be read, so none is written over: not one turned into
        // `.previous`, nor a `.previous` the current one replaces.
        listOf(main, previous).filter(File::exists).forEach { readable(it) }
        FileOutputStream(next).use { output ->
            output.write(MachineText.json(keys.toJson()).toByteArray(Charsets.UTF_8))
            output.fd.sync()
        }
        if (main.exists() && !main.renameTo(previous)) throw IOException("The keys before couldn't be kept")
        if (!next.renameTo(main)) throw IOException("The new keys couldn't take their place")
        syncFolder(folder)
    }

    /**
     * Every phone key alias `keys.json` and `.previous` name, so a key neither names can go; none while
     * any file of keys here can't be read, set aside or not, since it may name a key still needed.
     */
    fun namedAliases(): Set<String>? {
        if (setAside().isNotEmpty()) return null
        val files = listOf(main, previous).filter(File::exists)
        val keys = files.map { readable(it) }
        return if (keys.any { it == null }) null else keys.mapNotNull { it?.phoneKey?.alias }.toSet()
    }

    private fun setAside(): List<File> =
        folder.listFiles { file -> file.name.startsWith("$NAME.unread-") }?.toList().orEmpty()

    /** The keys [file] holds; a file there that can't be read is set aside, and none is returned. */
    private fun readable(file: File): CodeKeys? {
        if (!file.exists()) return null
        val keys = runCatching { MachineText.parseOrNull(file.readText(Charsets.UTF_8)) }.getOrNull()
            ?.let { CodeKeys.read(it) }
        if (keys == null) setAsideUnread(file)
        return keys
    }

    private fun setAsideUnread(file: File) {
        file.renameTo(File(folder, "$NAME.unread-${UUID.randomUUID()}"))
    }

    companion object {
        const val NAME = "keys.json"
    }
}
