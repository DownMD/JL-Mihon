package mihon.domain.grammar.repository

import mihon.domain.grammar.model.GrammarExplanationContext
import mihon.domain.grammar.model.GrammarExplanationResult

interface GrammarExplainerRepository {
    suspend fun explain(context: GrammarExplanationContext): GrammarExplanationResult
}
