package com.ar.dosarcusina.app.ai

import com.ar.dosarcusina.core.wording.Word
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * A service that can read a document photo with the person's own key, matching iOS `AIProvider`.
 */
enum class AIProvider(val raw: String) {
    GEMINI("gemini"),
    OPEN_AI("openAI"),
    ANTHROPIC("anthropic"),
    OPEN_AI_COMPATIBLE("openAICompatible"),
    ;

    /** The name people know the service by, for sentences ("…se trimite la Google Gemini"). */
    val displayName: String
        get() = when (this) {
            GEMINI -> "Google Gemini"
            OPEN_AI -> "OpenAI"
            ANTHROPIC -> "Anthropic Claude"
            OPEN_AI_COMPATIBLE -> Word.app("serviciul ales").written()
        }

    /** The name in a picker. */
    val pickerName: String
        get() = when (this) {
            OPEN_AI_COMPATIBLE -> Word.app("Compatibil OpenAI").written()
            else -> displayName
        }

    /** The short name for a button ("Citește mai bine cu Gemini"). */
    val shortName: String
        get() = when (this) {
            GEMINI -> "Gemini"
            OPEN_AI -> "OpenAI"
            ANTHROPIC -> "Claude"
            OPEN_AI_COMPATIBLE -> Word.app("modelul tău").written()
        }

    /** The model used unless the person picks another. */
    val defaultModel: String
        get() = when (this) {
            GEMINI -> "gemini-3.8-flash"
            OPEN_AI -> "gpt-6-astra"
            ANTHROPIC -> "claude-opus-5-5"
            OPEN_AI_COMPATIBLE -> ""
        }

    /** Where the person gets a key. */
    val keyPageURL: String?
        get() = when (this) {
            GEMINI -> "https://aistudio.google.com/app/apikey"
            OPEN_AI -> "https://platform.openai.com/api-keys"
            ANTHROPIC -> "https://platform.claude.com/settings/keys"
            OPEN_AI_COMPATIBLE -> null
        }

    /** The provider's own words on how it uses what is sent with an API key. */
    val dataPolicyURL: String?
        get() = when (this) {
            GEMINI -> "https://ai.google.dev/gemini-api/terms"
            OPEN_AI -> "https://developers.openai.com/api/docs/guides/your-data"
            ANTHROPIC -> "https://www.anthropic.com/legal/commercial-terms"
            OPEN_AI_COMPATIBLE -> null
        }

    /** Local servers (LM Studio, Ollama) often need no key. */
    val requiresKey: Boolean
        get() = this != OPEN_AI_COMPATIBLE

    /** Keystore/storage account key per provider. */
    val accountKey: String
        get() = when (this) {
            GEMINI -> "gemini_api_key"
            OPEN_AI -> "openai_api_key"
            ANTHROPIC -> "anthropic_api_key"
            OPEN_AI_COMPATIBLE -> "openai_compatible_api_key"
        }

    val adapter: AIProviderAdapter
        get() = when (this) {
            GEMINI -> GeminiAdapter
            OPEN_AI -> OpenAIAdapter
            ANTHROPIC -> AnthropicAdapter
            OPEN_AI_COMPATIBLE -> OpenAICompatibleAdapter
        }

    companion object {
        fun ofRaw(raw: String?): AIProvider? = entries.firstOrNull { it.raw == raw }

        /** „Google Gemini, OpenAI, Anthropic Claude sau unul compatibil”. */
        fun everyServiceInASentence(): String {
            val named = entries.filter { it != OPEN_AI_COMPATIBLE }.map { it.displayName }
            val compatible = Word.app("unul compatibil").written()
            val all = named + compatible
            return when {
                all.isEmpty() -> ""
                all.size == 1 -> all.first()
                else -> "${all.dropLast(1).joinToString(", ")} sau ${all.last()}"
            }
        }
    }
}

/** Everything one request needs: who, which model, with which key, and where. */
data class AIProviderConfig(
    val provider: AIProvider,
    val model: String,
    val key: String?,
    val baseURL: String? = null,
)

/** Reading mode for optional BYOK cloud reading. */
enum class AIReadingMode(val raw: String) {
    /** Cloud reading paused or not configured: everything stays on the phone. */
    OFF("off"),

    /** Cloud reading runs only when the person taps "Citește mai bine". */
    ON_DEMAND("onDemand"),

    /** Cloud reading runs automatically after a weak phone reading (`ReadingArbiter.isWeak`). */
    AUTOMATIC_WHEN_WEAK("automaticWhenWeak"),
    ;

    companion object {
        fun ofRaw(raw: String?): AIReadingMode? = entries.firstOrNull { it.raw == raw }
    }
}

/** Why a cloud reading or a key test didn't work, told apart so the person knows what to do. */
enum class AIProviderError(val code: String) {
    NOT_CONFIGURED("noKey"),
    OFFLINE("offline"),
    INVALID_KEY("invalidKey"),
    QUOTA("quota"),
    MODEL_UNAVAILABLE("modelUnavailable"),
    BUSY("busy"),
    REFUSED("refused"),
    BAD_RESPONSE("badResponse"),
    ;

    fun message(provider: AIProvider): String = when (this) {
        NOT_CONFIGURED -> Word.app("Nu ai adăugat o cheie. Citirea de pe telefon merge oricum.").written()
        OFFLINE -> Word.app("Nu ești conectat la internet. Citirea de pe telefon merge în continuare.").written()
        INVALID_KEY -> Word.app(
            "%@ nu a acceptat cheia. Verifică în Setări dacă ai copiat-o întreagă.",
            Word.text(provider.displayName),
        ).written()
        QUOTA -> Word.app(
            "Cheia și-a terminat cererile pentru acum. Încearcă mai târziu sau verifică planul la %@.",
            Word.text(provider.displayName),
        ).written()
        MODEL_UNAVAILABLE -> Word.app(
            "Modelul ales nu e disponibil pentru cheia ta. Alege altul în Setări.",
        ).written()
        BUSY -> Word.app(
            "%@ e ocupat acum. Încearcă din nou peste câteva minute.",
            Word.text(provider.displayName),
        ).written()
        REFUSED -> Word.app(
            "%@ nu a citit actul. Valorile citite pe telefon rămân.",
            Word.text(provider.displayName),
        ).written()
        BAD_RESPONSE -> Word.app(
            "%@ nu a răspuns cum trebuie. Încearcă din nou peste câteva minute.",
            Word.text(provider.displayName),
        ).written()
    }

    companion object {
        fun ofCode(code: String): AIProviderError = entries.firstOrNull { it.code == code } ?: BAD_RESPONSE

        fun fromTransport(error: Throwable): AIProviderError = when (error) {
            is AIProviderException -> error.error
            is UnknownHostException,
            is ConnectException,
            is SocketTimeoutException,
            is NoRouteToHostException,
            -> OFFLINE
            is IOException -> OFFLINE
            else -> BAD_RESPONSE
        }
    }
}

/** Exception carrying a typed [AIProviderError]. */
class AIProviderException(val error: AIProviderError) : Exception(error.code)

/** The outcome of testing a key. */
sealed interface AIKeyStatus {
    data object Valid : AIKeyStatus
    data object Empty : AIKeyStatus
    data class Failed(val error: AIProviderError) : AIKeyStatus
}
