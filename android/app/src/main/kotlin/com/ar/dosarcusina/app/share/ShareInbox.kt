package com.ar.dosarcusina.app.share

import com.ar.dosarcusina.app.phone.JsonFileStore
import com.ar.dosarcusina.core.values.MachineText
import com.ar.dosarcusina.store.PersistenceLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.time.Instant
import java.util.UUID

/**
 * File-backed staging inbox under `places.inbox/` shared by [ShareReceiveActivity] and `Adaugă ›
 * De verificat`, matching iOS `ShareInbox.swift`.
 */
@Suppress("TooManyFunctions")
class ShareInbox(
    val directory: File,
    private val log: PersistenceLog,
    private val clock: () -> Instant = Instant::now,
) {
    enum class PayloadKind(val stored: String) {
        IMAGES("images"),
        PDF("pdf"),
        TEXT("text"),
        ;

        companion object {
            fun of(stored: String?): PayloadKind? = entries.firstOrNull { it.stored == stored }
        }
    }

    enum class ItemStatus(val stored: String) {
        WAITING("waiting"),
        UNREADABLE("unreadable"),
        ;

        companion object {
            fun of(stored: String?): ItemStatus = entries.firstOrNull { it.stored == stored } ?: WAITING
        }
    }

    data class InboxPreview(
        val title: String? = null,
        val categoryKey: String? = null,
        val pageCount: Int? = null,
        val hasThumbnail: Boolean = false,
    )

    data class InboxItem(
        val id: UUID,
        val payload: PayloadKind,
        val files: List<String>,
        val originalName: String? = null,
        val receivedAt: Instant,
        val isPractice: Boolean = false,
        val status: ItemStatus = ItemStatus.WAITING,
        val preview: InboxPreview? = null,
    )

    private val lock = Any()
    private val manifestFile = File(directory, MANIFEST_FILE)
    private val itemsState = MutableStateFlow(readAll())
    private val leavingState = MutableStateFlow<Set<UUID>>(emptySet())

    val items: StateFlow<List<InboxItem>> = itemsState.asStateFlow()
    val leaving: StateFlow<Set<UUID>> = leavingState.asStateFlow()

    fun reload() {
        synchronized(lock) {
            itemsState.value = readAll()
        }
    }

    fun waiting(): List<InboxItem> {
        val hidden = leavingState.value
        return itemsState.value.filter { it.status == ItemStatus.WAITING && it.id !in hidden }
    }

    fun itemDir(id: UUID): File = File(directory, id.toString().lowercase())

    fun itemFiles(item: InboxItem): List<File> = item.files.map { name -> File(itemDir(item.id), name) }

    fun thumbnailFile(id: UUID): File = File(itemDir(id), THUMBNAIL_FILE)

    fun enqueue(item: InboxItem) {
        synchronized(lock) {
            val current = readAll().filterNot { it.id == item.id }
            val next = (listOf(item) + current).sortedByDescending { it.receivedAt }
            writeAll(next)
            itemsState.value = next
        }
    }

    fun updatePreview(
        id: UUID,
        preview: InboxPreview?,
        thumbnailJpeg: ByteArray? = null,
        status: ItemStatus = ItemStatus.WAITING,
    ) {
        synchronized(lock) {
            if (thumbnailJpeg != null) {
                log.attempt("Writing inbox thumbnail") {
                    itemDir(id).mkdirs()
                    thumbnailFile(id).writeBytes(thumbnailJpeg)
                }
            }
            val current = readAll()
            val next = current.map { item ->
                if (item.id == id) {
                    item.copy(status = status, preview = preview)
                } else {
                    item
                }
            }
            writeAll(next)
            itemsState.value = next
        }
    }

    fun setAside(id: UUID) {
        leavingState.value = leavingState.value + id
    }

    fun keep(id: UUID) {
        leavingState.value = leavingState.value - id
    }

    fun purge(id: UUID) {
        synchronized(lock) {
            leavingState.value = leavingState.value - id
            val current = readAll()
            val next = current.filterNot { it.id == id }
            writeAll(next)
            itemsState.value = next
            log.attempt("Purging inbox item") { itemDir(id).deleteRecursively() }
        }
    }

    private fun readAll(): List<InboxItem> {
        val array = JsonFileStore.readJson(manifestFile, log, "Reading share inbox") as? JsonArray ?: return emptyList()
        return array.mapNotNull(::decodeItem).sortedByDescending { it.receivedAt }
    }

    private fun writeAll(items: List<InboxItem>) {
        val array = buildJsonArray { items.forEach { add(encodeItem(it)) } }
        JsonFileStore.writeJson(manifestFile, array, log, "Writing share inbox")
    }

    private fun encodeItem(item: InboxItem): JsonObject = buildJsonObject {
        put("id", JsonPrimitive(item.id.toString().lowercase()))
        put("payload", JsonPrimitive(item.payload.stored))
        put("files", buildJsonArray { item.files.forEach { add(JsonPrimitive(it)) } })
        item.originalName?.let { put("originalName", JsonPrimitive(it)) }
        put("receivedAt", JsonPrimitive(MachineText.moment(item.receivedAt)))
        put("isPractice", JsonPrimitive(item.isPractice))
        put("status", JsonPrimitive(item.status.stored))
        item.preview?.let { preview ->
            put(
                "preview",
                buildJsonObject {
                    preview.title?.let { put("title", JsonPrimitive(it)) }
                    preview.categoryKey?.let { put("categoryKey", JsonPrimitive(it)) }
                    preview.pageCount?.let { put("pageCount", JsonPrimitive(it)) }
                    put("hasThumbnail", JsonPrimitive(preview.hasThumbnail))
                },
            )
        }
    }

    private fun decodeItem(element: JsonElement): InboxItem? {
        val obj = element as? JsonObject ?: return null
        val id = parseUuid(obj["id"]?.jsonPrimitive?.content) ?: return null
        val payload = PayloadKind.of(obj["payload"]?.jsonPrimitive?.content) ?: return null
        val files = (obj["files"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            ?: return null
        val receivedAt = obj["receivedAt"]?.jsonPrimitive?.content?.let(MachineText::moment) ?: clock()
        return InboxItem(
            id = id,
            payload = payload,
            files = files,
            originalName = (obj["originalName"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
            receivedAt = receivedAt,
            isPractice = (obj["isPractice"] as? JsonPrimitive)?.booleanOrNull == true,
            status = ItemStatus.of((obj["status"] as? JsonPrimitive)?.content),
            preview = (obj["preview"] as? JsonObject)?.let(::decodePreview),
        )
    }

    private fun decodePreview(obj: JsonObject): InboxPreview = InboxPreview(
        title = (obj["title"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
        categoryKey = (obj["categoryKey"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
        pageCount = (obj["pageCount"] as? JsonPrimitive)?.intOrNull,
        hasThumbnail = (obj["hasThumbnail"] as? JsonPrimitive)?.booleanOrNull == true,
    )

    companion object {
        const val MAX_FILES: Int = 20
        const val MAX_FILE_BYTES: Long = 40L * 1024L * 1024L
        private const val MANIFEST_FILE = "manifest.json"
        private const val THUMBNAIL_FILE = "thumbnail.jpg"

        private fun parseUuid(raw: String?): UUID? = if (raw == null) null else try {
            UUID.fromString(raw)
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
