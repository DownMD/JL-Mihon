package mihon.data.grammar

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import mihon.domain.companion.service.JapaneseLearningPreferences
import mihon.domain.grammar.model.AiProvider
import mihon.domain.grammar.model.GrammarErrorReason
import mihon.domain.grammar.model.GrammarExplanationContext
import mihon.domain.grammar.model.GrammarExplanationResult
import mihon.domain.grammar.repository.GrammarExplainerRepository
import mihon.domain.grammar.service.SecretStore
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

class GrammarExplainerRepositoryImpl(
    private val preferences: JapaneseLearningPreferences,
    private val secretStore: SecretStore,
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val geminiBaseUrl: String = DEFAULT_GEMINI_BASE_URL,
) : GrammarExplainerRepository {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override suspend fun explain(context: GrammarExplanationContext): GrammarExplanationResult =
        withContext(Dispatchers.IO) {
            when (preferences.aiProvider().get()) {
                AiProvider.GEMINI -> explainWithGemini(context)
                AiProvider.OPENAI_COMPATIBLE -> explainWithOpenAiCompatible(context)
            }
        }

    private fun explainWithGemini(context: GrammarExplanationContext): GrammarExplanationResult {
        val apiKey = secretStore.getApiKey(AiProvider.GEMINI).trim()
        if (apiKey.isEmpty()) {
            return GrammarExplanationResult.Error(
                reason = GrammarErrorReason.MISSING_API_KEY,
                message = "Gemini API key is not configured.",
            )
        }

        val model = preferences.aiGeminiModelName().get().trim()
            .ifEmpty { JapaneseLearningPreferences.DEFAULT_GEMINI_MODEL }
        val base = geminiBaseUrl.trimEnd('/')
        val url = "$base/v1beta/models/$model:generateContent"
        val userPrompt = buildUserPrompt(context)

        val bodyJson = json.encodeToString(
            GeminiGenerateRequest.serializer(),
            GeminiGenerateRequest(
                systemInstruction = GeminiContent(
                    parts = listOf(GeminiPart(text = SYSTEM_PROMPT)),
                ),
                contents = listOf(
                    GeminiContent(
                        role = "user",
                        parts = listOf(GeminiPart(text = userPrompt)),
                    ),
                ),
                generationConfig = GeminiGenerationConfig(temperature = 0.2),
            ),
        )

        val request = Request.Builder()
            .url(url)
            .header("x-goog-api-key", apiKey)
            .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        return executeAndParse(request) { responseBody ->
            val parsed = json.decodeFromString(GeminiGenerateResponse.serializer(), responseBody)
            parsed.candidates
                .firstOrNull()
                ?.content
                ?.parts
                ?.joinToString("") { it.text.orEmpty() }
                ?.trim()
        }
    }

    private fun explainWithOpenAiCompatible(context: GrammarExplanationContext): GrammarExplanationResult {
        val rawEndpoint = preferences.aiEndpointUrl().get().trim()
        if (rawEndpoint.isEmpty()) {
            return GrammarExplanationResult.Error(
                reason = GrammarErrorReason.MISSING_ENDPOINT,
                message = "Custom endpoint URL is not configured.",
            )
        }

        val endpointUrl = normalizeOpenAiEndpoint(rawEndpoint)
            ?: return GrammarExplanationResult.Error(
                reason = GrammarErrorReason.INVALID_ENDPOINT,
                message = "Endpoint URL must use http:// or https://.",
            )

        val parsedHttpUrl = endpointUrl.toHttpUrlOrNull()
            ?: return GrammarExplanationResult.Error(
                reason = GrammarErrorReason.INVALID_ENDPOINT,
                message = "Endpoint URL is invalid.",
            )

        val apiKey = secretStore.getApiKey(AiProvider.OPENAI_COMPATIBLE).trim()
        if (apiKey.isNotEmpty() && parsedHttpUrl.scheme == "http" && !isLoopbackOrLanHost(parsedHttpUrl.host)) {
            return GrammarExplanationResult.Error(
                reason = GrammarErrorReason.INSECURE_ENDPOINT,
                message = "Refusing to send an API key over non-local http://. Use https:// instead.",
            )
        }

        val model = preferences.aiOpenAiModelName().get().trim()
        if (model.isEmpty()) {
            return GrammarExplanationResult.Error(
                reason = GrammarErrorReason.MISSING_MODEL,
                message = "Model name is not configured for the custom endpoint.",
            )
        }

        val userPrompt = buildUserPrompt(context)
        val bodyJson = json.encodeToString(
            OpenAiChatRequest.serializer(),
            OpenAiChatRequest(
                model = model,
                messages = listOf(
                    OpenAiMessage(role = "system", content = SYSTEM_PROMPT),
                    OpenAiMessage(role = "user", content = userPrompt),
                ),
                temperature = 0.2,
            ),
        )

        val requestBuilder = Request.Builder()
            .url(parsedHttpUrl)
            .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
        if (apiKey.isNotEmpty()) {
            requestBuilder.header("Authorization", "Bearer $apiKey")
        }

        return executeAndParse(requestBuilder.build()) { responseBody ->
            val parsed = json.decodeFromString(OpenAiChatResponse.serializer(), responseBody)
            parsed.choices
                .firstOrNull()
                ?.message
                ?.content
                ?.trim()
        }
    }

    private fun executeAndParse(
        request: Request,
        extractText: (String) -> String?,
    ): GrammarExplanationResult {
        return try {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return GrammarExplanationResult.Error(
                        reason = GrammarErrorReason.HTTP_ERROR,
                        httpCode = response.code,
                        message = "Request failed with HTTP ${response.code}.",
                    )
                }
                val body = response.body.string()
                if (body.isBlank()) {
                    return GrammarExplanationResult.Error(
                        reason = GrammarErrorReason.EMPTY_RESPONSE,
                        message = "Empty response from AI provider.",
                    )
                }
                val text = extractText(body)
                if (text.isNullOrBlank()) {
                    GrammarExplanationResult.Error(
                        reason = GrammarErrorReason.EMPTY_RESPONSE,
                        message = "No explanation text returned.",
                    )
                } else {
                    GrammarExplanationResult.Success(text)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            GrammarExplanationResult.Error(
                reason = GrammarErrorReason.NETWORK_ERROR,
                message = e.message ?: "Network error while contacting AI provider.",
            )
        } catch (e: Exception) {
            GrammarExplanationResult.Error(
                reason = GrammarErrorReason.PARSE_ERROR,
                message = e.message ?: "Failed to parse AI provider response.",
            )
        }
    }

    internal fun buildUserPrompt(context: GrammarExplanationContext): String = buildString {
        if (context.neighborTexts.isNotEmpty()) {
            appendLine("Context bubbles (same page):")
            for (neighbor in context.neighborTexts) {
                append("- ")
                appendLine(neighbor)
            }
            appendLine()
        }
        appendLine("Target bubble:")
        append(context.targetText)
    }

    companion object {
        const val DEFAULT_GEMINI_BASE_URL = "https://generativelanguage.googleapis.com"
        const val SYSTEM_PROMPT =
            "Explain the grammar, contractions, slang, and implied subject of the target Japanese manga bubble " +
                "in 2–4 concise bullet points. Keep it brief and practical for a Japanese learner."

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            .dns(Dns.SYSTEM)
            .cache(null)
            .build()

        fun normalizeOpenAiEndpoint(raw: String): String? {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.isEmpty()) return null
            val parsed = trimmed.toHttpUrlOrNull() ?: return null
            if (parsed.scheme != "http" && parsed.scheme != "https") return null
            val path = parsed.encodedPath.trimEnd('/')
            return when {
                path.endsWith("/chat/completions") -> trimmed
                path.endsWith("/v1") -> "$trimmed/chat/completions"
                else -> "$trimmed/v1/chat/completions"
            }
        }

        internal fun isLoopbackOrLanHost(host: String): Boolean {
            val lower = host.lowercase()
            if (lower == "localhost" || lower == "127.0.0.1" || lower == "::1" || lower.endsWith(".local")) {
                return true
            }
            val octets = lower.split('.').mapNotNull { it.toIntOrNull() }
            if (octets.size == 4 && octets.all { it in 0..255 }) {
                val (a, b) = octets
                return a == 10 ||
                    a == 127 ||
                    (a == 172 && b in 16..31) ||
                    (a == 192 && b == 168) ||
                    (a == 169 && b == 254)
            }
            return false
        }
    }

    @Serializable
    private data class GeminiGenerateRequest(
        @SerialName("system_instruction") val systemInstruction: GeminiContent,
        val contents: List<GeminiContent>,
        val generationConfig: GeminiGenerationConfig? = null,
    )

    @Serializable
    private data class GeminiGenerationConfig(
        val temperature: Double,
    )

    @Serializable
    private data class GeminiContent(
        val role: String? = null,
        val parts: List<GeminiPart> = emptyList(),
    )

    @Serializable
    private data class GeminiPart(
        val text: String? = null,
    )

    @Serializable
    private data class GeminiGenerateResponse(
        val candidates: List<GeminiCandidate> = emptyList(),
    )

    @Serializable
    private data class GeminiCandidate(
        val content: GeminiContent? = null,
    )

    @Serializable
    private data class OpenAiChatRequest(
        val model: String,
        val messages: List<OpenAiMessage>,
        val temperature: Double,
    )

    @Serializable
    private data class OpenAiMessage(
        val role: String = "",
        val content: String? = null,
    )

    @Serializable
    private data class OpenAiChatResponse(
        val choices: List<OpenAiChoice> = emptyList(),
    )

    @Serializable
    private data class OpenAiChoice(
        val message: OpenAiMessage? = null,
    )
}
