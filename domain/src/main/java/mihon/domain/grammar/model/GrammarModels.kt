package mihon.domain.grammar.model

enum class AiProvider {
    GEMINI,
    OPENAI_COMPATIBLE,
}

data class GrammarExplanationContext(
    val targetText: String,
    val neighborTexts: List<String> = emptyList(),
)

enum class GrammarErrorReason {
    MISSING_API_KEY,
    MISSING_ENDPOINT,
    INVALID_ENDPOINT,
    INSECURE_ENDPOINT,
    MISSING_MODEL,
    HTTP_ERROR,
    NETWORK_ERROR,
    EMPTY_RESPONSE,
    PARSE_ERROR,
}

sealed interface GrammarExplanationResult {
    data class Success(val text: String) : GrammarExplanationResult

    data class Error(
        val reason: GrammarErrorReason,
        val httpCode: Int? = null,
        val message: String? = null,
    ) : GrammarExplanationResult
}
