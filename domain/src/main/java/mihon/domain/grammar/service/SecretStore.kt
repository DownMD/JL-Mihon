package mihon.domain.grammar.service

import mihon.domain.grammar.model.AiProvider

interface SecretStore {
    fun getApiKey(provider: AiProvider): String
    fun setApiKey(provider: AiProvider, apiKey: String)
    fun hasApiKey(provider: AiProvider): Boolean
    fun consumeInvalidationNotice(provider: AiProvider): Boolean
}
