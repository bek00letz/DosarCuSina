package com.ar.dosarcusina.app.ai

import android.content.Context
import com.ar.dosarcusina.app.phone.PhonePreferences
import com.ar.dosarcusina.core.capture.CaptureResult
import com.ar.dosarcusina.core.capture.IdentitySignals
import com.ar.dosarcusina.core.capture.PhoneOnlyReading
import com.ar.dosarcusina.core.capture.ReadingArbiter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.net.URI
import java.util.WeakHashMap

/**
 * The one place optional BYOK AI reading is configured: provider, per-provider model,
 * custom OpenAI-compatible base URL, reading mode (`off` / `onDemand` / `automaticWhenWeak`),
 * and per-provider encrypted keys via [AIKeyStoring].
 */
class AISettingsStore(
    private val preferences: PhonePreferences,
    private val keys: AIKeyStoring,
) {
    private val _revision = MutableStateFlow(0)

    /** Bumps whenever a key, provider, model, base URL, or reading mode changes so UI stays reactive. */
    val revision: StateFlow<Int> = _revision.asStateFlow()

    enum class AutomaticReading {
        NONE,
        READ,
        ASK_FIRST,
    }

    /** The chosen provider; Gemini until the person chooses another. */
    var provider: AIProvider
        get() = AIProvider.ofRaw((preferences[PROVIDER_KEY] as? JsonPrimitive)?.contentOrNull) ?: AIProvider.GEMINI
        set(value) {
            preferences[PROVIDER_KEY] = JsonPrimitive(value.raw)
            bump()
        }

    fun customModel(forProvider: AIProvider): String =
        (preferences[modelKey(forProvider)] as? JsonPrimitive)?.contentOrNull.orEmpty()

    fun setCustomModel(model: String, forProvider: AIProvider) {
        val trimmed = model.trim()
        preferences[modelKey(forProvider)] = if (trimmed.isEmpty()) null else JsonPrimitive(trimmed)
        bump()
    }

    fun model(forProvider: AIProvider): String =
        customModel(forProvider).ifEmpty { forProvider.defaultModel }

    var baseURLText: String
        get() = (preferences[BASE_URL_KEY] as? JsonPrimitive)?.contentOrNull.orEmpty()
        set(value) {
            val trimmed = value.trim()
            preferences[BASE_URL_KEY] = if (trimmed.isEmpty()) null else JsonPrimitive(trimmed)
            bump()
        }

    /**
     * Explicit reading mode (`off`, `onDemand`, `automaticWhenWeak`).
     * When unset, defaults to `AUTOMATIC_WHEN_WEAK` if `readsAutomaticallyWhenUnsure` is true,
     * `ON_DEMAND` if a provider is configured, or `OFF` otherwise.
     */
    var readingMode: AIReadingMode
        get() {
            val raw = (preferences[READING_MODE_KEY] as? JsonPrimitive)?.contentOrNull
            val stored = AIReadingMode.ofRaw(raw)
            if (stored != null) {
                return if (!isProviderConfigured(provider) && stored != AIReadingMode.OFF) {
                    AIReadingMode.OFF
                } else {
                    stored
                }
            }
            if (!isProviderConfigured(provider)) return AIReadingMode.OFF
            return if (readsAutomaticallyWhenUnsure) {
                AIReadingMode.AUTOMATIC_WHEN_WEAK
            } else {
                AIReadingMode.ON_DEMAND
            }
        }
        set(value) {
            preferences[READING_MODE_KEY] = JsonPrimitive(value.raw)
            preferences[READS_AUTOMATICALLY_KEY] = JsonPrimitive(value == AIReadingMode.AUTOMATIC_WHEN_WEAK)
            bump()
        }

    var readsAutomaticallyWhenUnsure: Boolean
        get() = (preferences[READS_AUTOMATICALLY_KEY] as? JsonPrimitive)?.booleanOrNull == true
        set(value) {
            preferences[READS_AUTOMATICALLY_KEY] = JsonPrimitive(value)
            preferences[READING_MODE_KEY] = JsonPrimitive(
                if (value) AIReadingMode.AUTOMATIC_WHEN_WEAK.raw else AIReadingMode.ON_DEMAND.raw,
            )
            bump()
        }

    fun key(forProvider: AIProvider): String? = keys.key(forProvider)

    fun saveKey(key: String, forProvider: AIProvider): Boolean {
        val ok = keys.save(key, forProvider)
        if (ok) {
            val currentMode = AIReadingMode.ofRaw(
                (preferences[READING_MODE_KEY] as? JsonPrimitive)?.contentOrNull,
            )
            if (currentMode == null || currentMode == AIReadingMode.OFF) {
                preferences[READING_MODE_KEY] = JsonPrimitive(
                    if (readsAutomaticallyWhenUnsure) {
                        AIReadingMode.AUTOMATIC_WHEN_WEAK.raw
                    } else {
                        AIReadingMode.ON_DEMAND.raw
                    },
                )
            }
            bump()
        }
        return ok
    }

    fun deleteKey(forProvider: AIProvider) {
        keys.delete(forProvider)
        if (forProvider == provider && forProvider.requiresKey) {
            preferences[READING_MODE_KEY] = null
        }
        bump()
    }

    fun config(forProvider: AIProvider): AIProviderConfig? {
        val reachable = connection(forProvider) ?: return null
        if (reachable.model.isEmpty()) return null
        return reachable
    }

    fun connection(forProvider: AIProvider): AIProviderConfig? {
        val savedKey = key(forProvider)
        if (forProvider.requiresKey && savedKey == null) return null
        if (forProvider == AIProvider.OPEN_AI_COMPATIBLE) {
            val url = validatedBaseURL(baseURLText) ?: return null
            return AIProviderConfig(forProvider, model(forProvider), savedKey, url)
        }
        return AIProviderConfig(forProvider, model(forProvider), savedKey)
    }

    val current: AIProviderConfig?
        get() = if (readingMode == AIReadingMode.OFF) null else config(provider)

    val isReady: Boolean
        get() = current != null

    /**
     * What happens automatically after a weak phone reading (`ReadingArbiter.isWeak`).
     * Never sends a bank card / phone-only document (`PhoneOnlyReading`), and asks before
     * sending an identity document (`IdentitySignals`) or anything headed to a protected place.
     */
    fun automaticReading(
        after: CaptureResult,
        headedForProtectedPlace: Boolean = false,
        staysOnPhone: Boolean = false,
    ): AutomaticReading {
        if (readingMode != AIReadingMode.AUTOMATIC_WHEN_WEAK) return AutomaticReading.NONE
        if (!isReady || after.readWithCloudModel || !ReadingArbiter.isWeak(after)) return AutomaticReading.NONE
        if (staysOnPhone || PhoneOnlyReading.mayBeOne(after)) return AutomaticReading.NONE
        return if (headedForProtectedPlace || IdentitySignals.mayBeIdentity(after)) {
            AutomaticReading.ASK_FIRST
        } else {
            AutomaticReading.READ
        }
    }

    private fun isProviderConfigured(target: AIProvider): Boolean = config(target) != null

    private fun bump() {
        _revision.value = _revision.value + 1
    }

    companion object {
        private const val PROVIDER_KEY = "ai.provider"
        private const val BASE_URL_KEY = "ai.openAICompatible.baseURL"
        private const val READS_AUTOMATICALLY_KEY = "ai.readsAutomaticallyWhenUnsure"
        private const val READING_MODE_KEY = "ai.readingMode"
        private const val OCTET_MIN = 0
        private const val OCTET_MAX = 255
        private const val RFC1918_172_MIN = 16
        private const val RFC1918_172_MAX = 31
        private const val IPV4_PARTS = 4
        private const val CLASS_A = 10
        private const val CLASS_C_FIRST = 192
        private const val CLASS_C_SECOND = 168
        private const val CLASS_B_FIRST = 172

        private val stores = WeakHashMap<PhonePreferences, AISettingsStore>()

        /** Returns the shared [AISettingsStore] for [preferences] backed by Android Keystore. */
        fun forGraph(context: Context, preferences: PhonePreferences): AISettingsStore =
            synchronized(stores) {
                stores.getOrPut(preferences) {
                    AISettingsStore(preferences, EncryptedAIKeyStore.android(context))
                }
            }

        private fun modelKey(provider: AIProvider): String = "ai.model.${provider.raw}"

        /**
         * An address keys may be sent to: `https`, or `http` only to a local server
         * (LM Studio, Ollama), never to the internet in the clear.
         */
        fun validatedBaseURL(text: String): String? {
            val trimmed = text.trim().trimEnd('/')
            val uri = trimmed.takeIf { it.isNotEmpty() }?.let { runCatching { URI(it) }.getOrNull() }
            val scheme = uri?.scheme?.lowercase()
            val host = uri?.host?.lowercase()?.takeIf { it.isNotEmpty() }
            val validShape = uri != null && scheme != null && host != null &&
                uri.query == null && uri.userInfo == null
            val allowedScheme = validShape && (scheme == "https" || (scheme == "http" && isLocal(host)))
            return if (allowedScheme) trimmed else null
        }

        internal fun isLocal(host: String): Boolean {
            if (host == "localhost" || host.endsWith(".local") || host == "127.0.0.1") return true
            val parts = host.split('.').mapNotNull { it.toIntOrNull() }
            if (parts.size != IPV4_PARTS || parts.any { it !in OCTET_MIN..OCTET_MAX }) return false
            return when (parts[0]) {
                CLASS_A -> true
                CLASS_C_FIRST -> parts[1] == CLASS_C_SECOND
                CLASS_B_FIRST -> parts[1] in RFC1918_172_MIN..RFC1918_172_MAX
                else -> false
            }
        }
    }
}
