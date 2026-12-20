package eu.kanade.tachiyomi.ui.reader

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import mihon.domain.companion.service.JapaneseLearningPreferences
import mihon.domain.grammar.model.AiProvider
import mihon.domain.grammar.model.GrammarErrorReason
import mihon.domain.grammar.model.GrammarExplanationResult
import mihon.domain.grammar.repository.GrammarExplainerRepository
import mihon.domain.grammar.service.JapaneseGrammarContextBuilder
import mihon.domain.grammar.service.SecretStore
import mihon.domain.ocr.model.OcrBoundingBox
import mihon.domain.ocr.repository.OcrRepository

sealed interface GrammarExplainUiState {
    data object Idle : GrammarExplainUiState
    data object Loading : GrammarExplainUiState
    data class Success(val text: String) : GrammarExplainUiState
    data class Error(
        val message: String,
        val reason: GrammarErrorReason = GrammarErrorReason.HTTP_ERROR,
        val httpCode: Int? = null,
    ) : GrammarExplainUiState
}

class GrammarExplainerController(
    private val preferences: JapaneseLearningPreferences,
    private val secretStore: SecretStore,
    private val ocrRepository: OcrRepository,
    private val grammarExplainerRepository: GrammarExplainerRepository,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val _state = MutableStateFlow<GrammarExplainUiState>(GrammarExplainUiState.Idle)
    val state: StateFlow<GrammarExplainUiState> = _state.asStateFlow()

    private var activeJob: Job? = null

    private data class CacheKey(
        val provider: AiProvider,
        val normalizedEndpointUrl: String,
        val model: String,
        val targetText: String,
        val neighborTexts: List<String>,
    )

    private val cache = object : LinkedHashMap<CacheKey, String>(24, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CacheKey, String>): Boolean {
            return size > MAX_CACHE_ENTRIES
        }
    }

    fun isConfigured(): Boolean {
        return when (preferences.aiProvider().get()) {
            AiProvider.GEMINI -> secretStore.hasApiKey(AiProvider.GEMINI)
            AiProvider.OPENAI_COMPATIBLE -> {
                preferences.aiEndpointUrl().get().isNotBlank() &&
                    preferences.aiOpenAiModelName().get().isNotBlank()
            }
        }
    }

    fun explain(
        chapterId: Long?,
        pageIndex: Int?,
        targetText: String,
        targetRegionOrder: Int?,
        targetBoundingBox: OcrBoundingBox?,
    ) {
        if (targetText.isBlank()) return
        if (!isConfigured()) {
            _state.value = GrammarExplainUiState.Idle
            return
        }

        activeJob?.cancel()
        _state.value = GrammarExplainUiState.Loading

        activeJob = scope.launch {
            try {
                val pageResult = if (chapterId != null && pageIndex != null) {
                    ocrRepository.getCachedPage(chapterId, pageIndex)
                } else {
                    null
                }

                val context = JapaneseGrammarContextBuilder.build(
                    targetText = targetText,
                    pageResult = pageResult,
                    targetRegionOrder = targetRegionOrder,
                    targetBoundingBox = targetBoundingBox,
                )

                val provider = preferences.aiProvider().get()
                val normalizedEndpoint = when (provider) {
                    AiProvider.GEMINI -> ""
                    AiProvider.OPENAI_COMPATIBLE -> preferences.aiEndpointUrl().get().trim().trimEnd('/')
                }
                val model = when (provider) {
                    AiProvider.GEMINI -> preferences.aiGeminiModelName().get().trim()
                        .ifEmpty { JapaneseLearningPreferences.DEFAULT_GEMINI_MODEL }
                    AiProvider.OPENAI_COMPATIBLE -> preferences.aiOpenAiModelName().get().trim()
                }
                val key = CacheKey(
                    provider = provider,
                    normalizedEndpointUrl = normalizedEndpoint,
                    model = model,
                    targetText = context.targetText,
                    neighborTexts = context.neighborTexts,
                )

                val cached = synchronized(cache) { cache[key] }
                if (cached != null) {
                    _state.value = GrammarExplainUiState.Success(cached)
                    return@launch
                }

                when (val result = grammarExplainerRepository.explain(context)) {
                    is GrammarExplanationResult.Success -> {
                        synchronized(cache) { cache[key] = result.text }
                        _state.value = GrammarExplainUiState.Success(result.text)
                    }
                    is GrammarExplanationResult.Error -> {
                        val friendlyMessage = when {
                            result.reason == GrammarErrorReason.NETWORK_ERROR ->
                                "No internet connection or provider unreachable. Check your connection and retry."
                            result.httpCode == 429 ->
                                "Rate limit reached. Wait a few seconds and retry."
                            result.httpCode == 400 || result.httpCode == 401 || result.httpCode == 403 ->
                                "Invalid API key or model. Check your AI settings."
                            else -> result.message ?: "Failed to explain grammar."
                        }
                        _state.value = GrammarExplainUiState.Error(
                            message = friendlyMessage,
                            reason = result.reason,
                            httpCode = result.httpCode,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = GrammarExplainUiState.Error(
                    e.message ?: "Failed to explain grammar.",
                )
            }
        }
    }

    fun reset() {
        activeJob?.cancel()
        activeJob = null
        _state.value = GrammarExplainUiState.Idle
    }

    fun cleanup() {
        reset()
        scope.cancel()
    }

    companion object {
        private const val MAX_CACHE_ENTRIES = 20
    }
}
