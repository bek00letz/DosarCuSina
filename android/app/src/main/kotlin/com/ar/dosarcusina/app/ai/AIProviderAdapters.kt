@file:Suppress("MagicNumber") // HTTP status codes and provider token/timeout constants mirror iOS AIProviderAdapters.

package com.ar.dosarcusina.app.ai

import com.ar.dosarcusina.core.values.MachineText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.util.Base64
import javax.net.ssl.HttpsURLConnection

/** What every provider is asked: instructions, JSON Schema, and page JPEG bytes. */
data class CloudReadingRequest(
    val instructions: String,
    val schema: JsonObject,
    val schemaName: String = "document_fields",
    val jpeg: ByteArray,
) {
    override fun equals(other: Any?): Boolean =
        other is CloudReadingRequest &&
            instructions == other.instructions &&
            schema == other.schema &&
            schemaName == other.schemaName &&
            jpeg.contentEquals(other.jpeg)

    override fun hashCode(): Int {
        var result = instructions.hashCode()
        result = 31 * result + schema.hashCode()
        result = 31 * result + schemaName.hashCode()
        result = 31 * result + jpeg.contentHashCode()
        return result
    }
}

/** Provider-agnostic HTTP request built by an [AIProviderAdapter]. */
data class HttpRequestSpec(
    val url: String,
    val method: String = "POST",
    val headers: Map<String, String> = emptyMap(),
    val body: JsonObject? = null,
    val timeoutMillis: Int = AIHttp.READING_TIMEOUT_MS,
)

/** Raw HTTP response delivered by [HttpTransport]. */
data class HttpResponse(val statusCode: Int, val body: ByteArray) {
    override fun equals(other: Any?): Boolean =
        other is HttpResponse && statusCode == other.statusCode && body.contentEquals(other.body)

    override fun hashCode(): Int = 31 * statusCode + body.contentHashCode()
}

/** Injectable HTTP transport; production uses [UrlConnectionHttpTransport] directly. */
fun interface HttpTransport {
    suspend fun send(request: HttpRequestSpec): HttpResponse
}

/** Direct [HttpsURLConnection] / [HttpURLConnection] REST transport with zero third-party AI SDKs. */
object UrlConnectionHttpTransport : HttpTransport {
    override suspend fun send(request: HttpRequestSpec): HttpResponse = withContext(Dispatchers.IO) {
        val parsedUrl = URL(request.url)
        val connection = (parsedUrl.openConnection() as HttpURLConnection).apply {
            if (parsedUrl.protocol.equals("https", ignoreCase = true) && this !is HttpsURLConnection) {
                throw AIProviderException(AIProviderError.BAD_RESPONSE)
            }
            requestMethod = request.method
            connectTimeout = request.timeoutMillis
            readTimeout = request.timeoutMillis
            useCaches = false
            for ((name, value) in request.headers) {
                setRequestProperty(name, value)
            }
            if (request.body != null) {
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                doOutput = true
                val encoded = MachineText.reader.encodeToString(JsonObject.serializer(), request.body)
                    .toByteArray(Charsets.UTF_8)
                outputStream.use { it.write(encoded) }
            }
        }
        try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
            HttpResponse(code, bytes)
        } finally {
            connection.disconnect()
        }
    }
}

/** One provider's request and response shapes; keys travel only in headers, never in URLs. */
interface AIProviderAdapter {
    fun readingRequest(request: CloudReadingRequest, config: AIProviderConfig): HttpRequestSpec
    fun answer(data: ByteArray): JsonObject
    fun keyTestRequest(config: AIProviderConfig): HttpRequestSpec
    fun modelsRequest(config: AIProviderConfig): HttpRequestSpec
    fun models(data: ByteArray): List<AIModel>
    fun error(status: Int, body: ByteArray): AIProviderError
}

/** Sends a provider's requests and turns every failure into an [AIProviderException]. */
class AIClient(private val transport: HttpTransport = UrlConnectionHttpTransport) {
    suspend fun read(request: CloudReadingRequest, config: AIProviderConfig): JsonObject {
        val adapter = config.provider.adapter
        val data = perform(adapter.readingRequest(request, config), adapter)
        return adapter.answer(data)
    }

    suspend fun testKey(config: AIProviderConfig): AIKeyStatus {
        if (config.provider.requiresKey && config.key.isNullOrEmpty()) return AIKeyStatus.Empty
        val adapter = config.provider.adapter
        return try {
            perform(adapter.keyTestRequest(config), adapter)
            AIKeyStatus.Valid
        } catch (err: AIProviderException) {
            AIKeyStatus.Failed(err.error)
        } catch (err: IOException) {
            AIKeyStatus.Failed(AIProviderError.fromTransport(err))
        } catch (err: SecurityException) {
            AIKeyStatus.Failed(AIProviderError.fromTransport(err))
        } catch (err: IllegalArgumentException) {
            AIKeyStatus.Failed(AIProviderError.fromTransport(err))
        } catch (err: IllegalStateException) {
            AIKeyStatus.Failed(AIProviderError.fromTransport(err))
        } catch (err: SerializationException) {
            AIKeyStatus.Failed(AIProviderError.fromTransport(err))
        }
    }

    suspend fun listModels(config: AIProviderConfig): List<AIModel> {
        if (config.provider.requiresKey && config.key.isNullOrEmpty()) {
            throw AIProviderException(AIProviderError.NOT_CONFIGURED)
        }
        val adapter = config.provider.adapter
        val data = perform(adapter.modelsRequest(config), adapter)
        return AIModel.forReading(adapter.models(data))
    }

    private suspend fun perform(request: HttpRequestSpec, adapter: AIProviderAdapter): ByteArray {
        val response = sendSafely(request)
        if (response.statusCode !in 200..299) {
            AIHttp.fail(adapter.error(response.statusCode, response.body))
        }
        return response.body
    }

    private suspend fun sendSafely(request: HttpRequestSpec): HttpResponse =
        try {
            transport.send(request)
        } catch (err: AIProviderException) {
            throw err
        } catch (err: IOException) {
            AIHttp.fail(AIProviderError.fromTransport(err))
        } catch (err: SecurityException) {
            AIHttp.fail(AIProviderError.fromTransport(err))
        } catch (err: IllegalArgumentException) {
            AIHttp.fail(AIProviderError.fromTransport(err))
        } catch (err: IllegalStateException) {
            AIHttp.fail(AIProviderError.fromTransport(err))
        } catch (err: SerializationException) {
            AIHttp.fail(AIProviderError.fromTransport(err))
        }
}

internal object AIHttp {
    const val READING_TIMEOUT_MS = 120_000
    const val TEST_TIMEOUT_MS = 10_000

    fun fail(error: AIProviderError): Nothing = throw AIProviderException(error)

    fun encodePathSegment(raw: String): String =
        URLEncoder.encode(raw, "UTF-8").replace("+", "%20")

    fun base64(data: ByteArray): String = Base64.getEncoder().encodeToString(data)

    fun decode(data: ByteArray): JsonObject =
        MachineText.parseOrNull(data.toString(Charsets.UTF_8)) as? JsonObject
            ?: throw AIProviderException(AIProviderError.BAD_RESPONSE)

    fun objectInText(text: String): JsonObject {
        var trimmed = text.trim()
        if (trimmed.startsWith("```")) {
            trimmed = trimmed.substringAfter('\n', "").trim()
            if (trimmed.endsWith("```")) trimmed = trimmed.dropLast(3).trim()
        }
        return MachineText.parseOrNull(trimmed) as? JsonObject
            ?: throw AIProviderException(AIProviderError.BAD_RESPONSE)
    }

    fun commonError(status: Int): AIProviderError = when (status) {
        401, 403 -> AIProviderError.INVALID_KEY
        402, 429 -> AIProviderError.QUOTA
        404 -> AIProviderError.MODEL_UNAVAILABLE
        408 -> AIProviderError.OFFLINE
        in 500..599 -> AIProviderError.BUSY
        else -> AIProviderError.BAD_RESPONSE
    }
}

object GeminiAdapter : AIProviderAdapter {
    private const val BASE = "https://generativelanguage.googleapis.com/v1beta/models/"
    private val REFUSAL_REASONS = setOf("SAFETY", "PROHIBITED_CONTENT", "SPII", "RECITATION")

    private fun modelURL(config: AIProviderConfig, suffix: String = ""): String {
        val model = AIHttp.encodePathSegment(config.model)
        if (model.isEmpty()) throw AIProviderException(AIProviderError.MODEL_UNAVAILABLE)
        return "$BASE$model$suffix"
    }

    override fun readingRequest(request: CloudReadingRequest, config: AIProviderConfig): HttpRequestSpec {
        val body = buildJsonObject {
            put(
                "contents",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put(
                                "parts",
                                buildJsonArray {
                                    add(buildJsonObject { put("text", request.instructions) })
                                    add(
                                        buildJsonObject {
                                            put(
                                                "inlineData",
                                                buildJsonObject {
                                                    put("mimeType", "image/jpeg")
                                                    put("data", AIHttp.base64(request.jpeg))
                                                },
                                            )
                                        },
                                    )
                                },
                            )
                        },
                    )
                },
            )
            put(
                "generationConfig",
                buildJsonObject {
                    put(
                        "responseFormat",
                        buildJsonObject {
                            put(
                                "text",
                                buildJsonObject {
                                    put("mimeType", "APPLICATION_JSON")
                                    put("schema", request.schema)
                                },
                            )
                        },
                    )
                    put(
                        "thinkingConfig",
                        buildJsonObject {
                            put("thinkingLevel", "LOW")
                        },
                    )
                },
            )
        }
        return HttpRequestSpec(
            url = modelURL(config, ":generateContent"),
            headers = mapOf("x-goog-api-key" to config.key.orEmpty()),
            body = body,
            timeoutMillis = AIHttp.READING_TIMEOUT_MS,
        )
    }

    override fun answer(data: ByteArray): JsonObject {
        val response = AIHttp.decode(data)
        val blockReason = (response["promptFeedback"] as? JsonObject)
            ?.get("blockReason")?.let { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
        if (blockReason != null) AIHttp.fail(AIProviderError.REFUSED)
        val candidate = (response["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject
            ?: AIHttp.fail(AIProviderError.BAD_RESPONSE)
        val finishReason = (candidate["finishReason"] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
        if (finishReason in REFUSAL_REASONS) AIHttp.fail(AIProviderError.REFUSED)
        val parts = (candidate["content"] as? JsonObject)?.get("parts") as? JsonArray
            ?: AIHttp.fail(AIProviderError.BAD_RESPONSE)
        val text = parts
            .mapNotNull { it as? JsonObject }
            .lastOrNull { part ->
                val isThought = (part["thought"] as? JsonPrimitive)?.booleanOrNull == true
                val hasText = (part["text"] as? JsonPrimitive)?.isString == true
                !isThought && hasText
            }
            ?.get("text")
            ?.let { (it as? JsonPrimitive)?.content }
            ?: AIHttp.fail(AIProviderError.BAD_RESPONSE)
        return AIHttp.objectInText(text)
    }

    override fun keyTestRequest(config: AIProviderConfig): HttpRequestSpec = HttpRequestSpec(
        url = modelURL(config),
        method = "GET",
        headers = mapOf("x-goog-api-key" to config.key.orEmpty()),
        timeoutMillis = AIHttp.TEST_TIMEOUT_MS,
    )

    override fun modelsRequest(config: AIProviderConfig): HttpRequestSpec = HttpRequestSpec(
        url = "${BASE.dropLast(1)}?pageSize=1000",
        method = "GET",
        headers = mapOf("x-goog-api-key" to config.key.orEmpty()),
        timeoutMillis = AIHttp.TEST_TIMEOUT_MS,
    )

    override fun models(data: ByteArray): List<AIModel> {
        val list = AIHttp.decode(data)["models"] as? JsonArray
            ?: throw AIProviderException(AIProviderError.BAD_RESPONSE)
        return list.mapNotNull { el ->
            val entry = el as? JsonObject ?: return@mapNotNull null
            val name = (entry["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?: return@mapNotNull null
            val methods = (entry["supportedGenerationMethods"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
                .orEmpty()
            if ("generateContent" !in methods) return@mapNotNull null
            val id = if (name.startsWith("models/")) name.removePrefix("models/") else name
            val displayName = (entry["displayName"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            AIModel(id = id, displayName = displayName)
        }
    }

    override fun error(status: Int, body: ByteArray): AIProviderError {
        val err = (runCatching { AIHttp.decode(body) }.getOrNull()?.get("error") as? JsonObject)
        val reasons = (err?.get("details") as? JsonArray)
            ?.mapNotNull { (it as? JsonObject)?.get("reason")?.let { r -> (r as? JsonPrimitive)?.content } }
            .orEmpty()
        if ("API_KEY_INVALID" in reasons || "API_KEY_EXPIRED" in reasons) return AIProviderError.INVALID_KEY
        val errStatus = (err?.get("status") as? JsonPrimitive)?.takeIf { it.isString }?.content
        return when (errStatus) {
            "RESOURCE_EXHAUSTED" -> AIProviderError.QUOTA
            "NOT_FOUND" -> AIProviderError.MODEL_UNAVAILABLE
            else -> AIHttp.commonError(status)
        }
    }
}

object OpenAIAdapter : AIProviderAdapter {
    private const val BASE = "https://api.openai.com/v1"

    private fun headers(config: AIProviderConfig): Map<String, String> =
        mapOf("Authorization" to "Bearer ${config.key.orEmpty()}")

    override fun readingRequest(request: CloudReadingRequest, config: AIProviderConfig): HttpRequestSpec {
        val body = buildJsonObject {
            put("model", config.model)
            put(
                "input",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put(
                                "content",
                                buildJsonArray {
                                    add(
                                        buildJsonObject {
                                            put("type", "input_text")
                                            put("text", request.instructions)
                                        },
                                    )
                                    add(
                                        buildJsonObject {
                                            put("type", "input_image")
                                            put("image_url", "data:image/jpeg;base64,${AIHttp.base64(request.jpeg)}")
                                            put("detail", "high")
                                        },
                                    )
                                },
                            )
                        },
                    )
                },
            )
            put(
                "text",
                buildJsonObject {
                    put(
                        "format",
                        buildJsonObject {
                            put("type", "json_schema")
                            put("name", request.schemaName)
                            put("schema", request.schema)
                            put("strict", true)
                        },
                    )
                },
            )
            put("store", false)
        }
        return HttpRequestSpec(
            url = "$BASE/responses",
            headers = headers(config),
            body = body,
            timeoutMillis = AIHttp.READING_TIMEOUT_MS,
        )
    }

    override fun answer(data: ByteArray): JsonObject {
        val response = AIHttp.decode(data)
        val output = response["output"] as? JsonArray ?: AIHttp.fail(AIProviderError.BAD_RESPONSE)
        val parts = output
            .mapNotNull { it as? JsonObject }
            .filter { (it["type"] as? JsonPrimitive)?.content == "message" }
            .flatMap { (it["content"] as? JsonArray)?.mapNotNull { c -> c as? JsonObject }.orEmpty() }
        if (parts.any { (it["type"] as? JsonPrimitive)?.content == "refusal" }) {
            AIHttp.fail(AIProviderError.REFUSED)
        }
        val text = parts
            .firstOrNull { (it["type"] as? JsonPrimitive)?.content == "output_text" }
            ?.get("text")
            ?.let { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            ?: AIHttp.fail(AIProviderError.BAD_RESPONSE)
        return AIHttp.objectInText(text)
    }

    override fun keyTestRequest(config: AIProviderConfig): HttpRequestSpec = HttpRequestSpec(
        url = "$BASE/models/${AIHttp.encodePathSegment(config.model)}",
        method = "GET",
        headers = headers(config),
        timeoutMillis = AIHttp.TEST_TIMEOUT_MS,
    )

    override fun modelsRequest(config: AIProviderConfig): HttpRequestSpec = HttpRequestSpec(
        url = "$BASE/models",
        method = "GET",
        headers = headers(config),
        timeoutMillis = AIHttp.TEST_TIMEOUT_MS,
    )

    override fun models(data: ByteArray): List<AIModel> = modelList(data)

    fun modelList(data: ByteArray): List<AIModel> {
        val list = AIHttp.decode(data)["data"] as? JsonArray
            ?: throw AIProviderException(AIProviderError.BAD_RESPONSE)
        return list.mapNotNull { el ->
            val entry = el as? JsonObject ?: return@mapNotNull null
            val id = (entry["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return@mapNotNull null
            val created = (entry["created"] as? JsonPrimitive)?.doubleOrNull?.toLong()
            AIModel(id = id, createdEpochSeconds = created)
        }
    }

    override fun error(status: Int, body: ByteArray): AIProviderError = chatError(status, body)

    fun chatError(status: Int, body: ByteArray): AIProviderError {
        val code = (runCatching { AIHttp.decode(body) }.getOrNull()?.get("error") as? JsonObject)
            ?.get("code")?.let { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
        return when (code) {
            "invalid_api_key" -> AIProviderError.INVALID_KEY
            "insufficient_quota", "rate_limit_exceeded" -> AIProviderError.QUOTA
            "model_not_found" -> AIProviderError.MODEL_UNAVAILABLE
            else -> AIHttp.commonError(status)
        }
    }
}

object AnthropicAdapter : AIProviderAdapter {
    private const val BASE = "https://api.anthropic.com/v1"
    private const val VERSION = "2026-10-21"
    private const val FALLBACK_BETA = "server-side-fallback-2026-07-01"
    private const val MAX_TOKENS = 16_000

    private fun headers(config: AIProviderConfig, fallback: Boolean = false): Map<String, String> = buildMap {
        put("x-api-key", config.key.orEmpty())
        put("anthropic-version", VERSION)
        if (fallback) put("anthropic-beta", FALLBACK_BETA)
    }

    internal fun acceptsFallback(model: String): Boolean =
        model.startsWith("claude-opus-5") || model.startsWith("claude-fable-5") || model == "claude-sonnet-5-5"

    override fun readingRequest(request: CloudReadingRequest, config: AIProviderConfig): HttpRequestSpec {
        val fallback = acceptsFallback(config.model)
        val body = buildJsonObject {
            put("model", config.model)
            put("max_tokens", MAX_TOKENS)
            put(
                "messages",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put(
                                "content",
                                buildJsonArray {
                                    add(
                                        buildJsonObject {
                                            put("type", "image")
                                            put(
                                                "source",
                                                buildJsonObject {
                                                    put("type", "base64")
                                                    put("media_type", "image/jpeg")
                                                    put("data", AIHttp.base64(request.jpeg))
                                                },
                                            )
                                        },
                                    )
                                    add(
                                        buildJsonObject {
                                            put("type", "text")
                                            put("text", request.instructions)
                                        },
                                    )
                                },
                            )
                        },
                    )
                },
            )
            put(
                "output_config",
                buildJsonObject {
                    put(
                        "format",
                        buildJsonObject {
                            put("type", "json_schema")
                            put("schema", request.schema)
                        },
                    )
                },
            )
            if (fallback) put("fallbacks", "default")
        }
        return HttpRequestSpec(
            url = "$BASE/messages",
            headers = headers(config, fallback),
            body = body,
            timeoutMillis = AIHttp.READING_TIMEOUT_MS,
        )
    }

    override fun answer(data: ByteArray): JsonObject {
        val response = AIHttp.decode(data)
        val stopReason = (response["stop_reason"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (stopReason == "refusal") AIHttp.fail(AIProviderError.REFUSED)
        val content = response["content"] as? JsonArray ?: AIHttp.fail(AIProviderError.BAD_RESPONSE)
        val text = content
            .mapNotNull { it as? JsonObject }
            .filter { (it["type"] as? JsonPrimitive)?.content == "text" }
            .mapNotNull { (it["text"] as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            .lastOrNull()
            ?: AIHttp.fail(AIProviderError.BAD_RESPONSE)
        return AIHttp.objectInText(text)
    }

    override fun keyTestRequest(config: AIProviderConfig): HttpRequestSpec = HttpRequestSpec(
        url = "$BASE/models/${AIHttp.encodePathSegment(config.model)}",
        method = "GET",
        headers = headers(config),
        timeoutMillis = AIHttp.TEST_TIMEOUT_MS,
    )

    override fun modelsRequest(config: AIProviderConfig): HttpRequestSpec = HttpRequestSpec(
        url = "$BASE/models?limit=1000",
        method = "GET",
        headers = headers(config),
        timeoutMillis = AIHttp.TEST_TIMEOUT_MS,
    )

    override fun models(data: ByteArray): List<AIModel> {
        val list = AIHttp.decode(data)["data"] as? JsonArray
            ?: throw AIProviderException(AIProviderError.BAD_RESPONSE)
        return list.mapNotNull { el ->
            val entry = el as? JsonObject ?: return@mapNotNull null
            val id = (entry["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return@mapNotNull null
            val display = (entry["display_name"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val createdStr = (entry["created_at"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val created = createdStr?.let { runCatching { Instant.parse(it).epochSecond }.getOrNull() }
            AIModel(id = id, displayName = display, createdEpochSeconds = created)
        }
    }

    override fun error(status: Int, body: ByteArray): AIProviderError {
        val type = (runCatching { AIHttp.decode(body) }.getOrNull()?.get("error") as? JsonObject)
            ?.get("type")?.let { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
        return when (type) {
            "authentication_error", "permission_error" -> AIProviderError.INVALID_KEY
            "billing_error", "rate_limit_error" -> AIProviderError.QUOTA
            "not_found_error" -> AIProviderError.MODEL_UNAVAILABLE
            "overloaded_error", "api_error" -> AIProviderError.BUSY
            else -> AIHttp.commonError(status)
        }
    }
}

object OpenAICompatibleAdapter : AIProviderAdapter {
    private fun url(config: AIProviderConfig, path: String): String {
        val base = config.baseURL?.takeIf { it.isNotEmpty() }
            ?: throw AIProviderException(AIProviderError.NOT_CONFIGURED)
        return "$base$path"
    }

    private fun headers(config: AIProviderConfig): Map<String, String> =
        if (config.key.isNullOrEmpty()) emptyMap() else mapOf("Authorization" to "Bearer ${config.key}")

    override fun readingRequest(request: CloudReadingRequest, config: AIProviderConfig): HttpRequestSpec {
        val schemaText = MachineText.reader.encodeToString(JsonObject.serializer(), request.schema)
        val prompt = "${request.instructions}\n\nAnswer with one JSON object matching this JSON Schema:\n$schemaText"
        val body = buildJsonObject {
            put("model", config.model)
            put(
                "messages",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put(
                                "content",
                                buildJsonArray {
                                    add(buildJsonObject { put("type", "text"); put("text", prompt) })
                                    add(
                                        buildJsonObject {
                                            put("type", "image_url")
                                            put(
                                                "image_url",
                                                buildJsonObject {
                                                    put("url", "data:image/jpeg;base64,${AIHttp.base64(request.jpeg)}")
                                                },
                                            )
                                        },
                                    )
                                },
                            )
                        },
                    )
                },
            )
            put(
                "response_format",
                buildJsonObject {
                    put("type", "json_schema")
                    put(
                        "json_schema",
                        buildJsonObject {
                            put("name", request.schemaName)
                            put("schema", request.schema)
                            put("strict", true)
                        },
                    )
                },
            )
        }
        return HttpRequestSpec(
            url = url(config, "/chat/completions"),
            headers = headers(config),
            body = body,
            timeoutMillis = AIHttp.READING_TIMEOUT_MS,
        )
    }

    override fun answer(data: ByteArray): JsonObject {
        val choices = AIHttp.decode(data)["choices"] as? JsonArray
            ?: AIHttp.fail(AIProviderError.BAD_RESPONSE)
        val message = (choices.firstOrNull() as? JsonObject)?.get("message")?.jsonObject
            ?: AIHttp.fail(AIProviderError.BAD_RESPONSE)
        val refusal = (message["refusal"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (!refusal.isNullOrEmpty()) AIHttp.fail(AIProviderError.REFUSED)
        val text = (message["content"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: AIHttp.fail(AIProviderError.BAD_RESPONSE)
        return AIHttp.objectInText(text)
    }

    override fun keyTestRequest(config: AIProviderConfig): HttpRequestSpec = HttpRequestSpec(
        url = url(config, "/models"),
        method = "GET",
        headers = headers(config),
        timeoutMillis = AIHttp.TEST_TIMEOUT_MS,
    )

    override fun modelsRequest(config: AIProviderConfig): HttpRequestSpec = HttpRequestSpec(
        url = url(config, "/models"),
        method = "GET",
        headers = headers(config),
        timeoutMillis = AIHttp.TEST_TIMEOUT_MS,
    )

    override fun models(data: ByteArray): List<AIModel> = OpenAIAdapter.modelList(data)

    override fun error(status: Int, body: ByteArray): AIProviderError = OpenAIAdapter.chatError(status, body)
}
