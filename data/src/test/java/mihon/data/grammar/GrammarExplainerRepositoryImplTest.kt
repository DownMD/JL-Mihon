package mihon.data.grammar

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import mihon.domain.companion.service.JapaneseLearningPreferences
import mihon.domain.grammar.model.AiProvider
import mihon.domain.grammar.model.GrammarErrorReason
import mihon.domain.grammar.model.GrammarExplanationContext
import mihon.domain.grammar.model.GrammarExplanationResult
import mihon.domain.grammar.service.SecretStore
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore

class GrammarExplainerRepositoryImplTest {

    private lateinit var server: MockWebServer
    private lateinit var prefStore: InMemoryPreferenceStore
    private lateinit var prefs: JapaneseLearningPreferences
    private lateinit var secrets: FakeSecretStore
    private lateinit var repo: GrammarExplainerRepositoryImpl

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
        prefStore = InMemoryPreferenceStore()
        prefs = JapaneseLearningPreferences(prefStore)
        secrets = FakeSecretStore()
        repo = GrammarExplainerRepositoryImpl(
            preferences = prefs,
            secretStore = secrets,
            geminiBaseUrl = server.url("/").toString().trimEnd('/'),
        )
    }

    @AfterEach
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `gemini sends x-goog-api-key header and parses candidate text`() = runTest {
        secrets.setApiKey(AiProvider.GEMINI, "test-gemini-key")
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "candidates": [
                        { "content": { "parts": [{ "text": "- Bullet 1\n- Bullet 2" }] } }
                      ]
                    }
                    """.trimIndent(),
                ),
        )

        val result = repo.explain(GrammarExplanationContext("行っちゃった", listOf("もう帰った？")))
        assertTrue(result is GrammarExplanationResult.Success)
        assertEquals("- Bullet 1\n- Bullet 2", (result as GrammarExplanationResult.Success).text)

        val req = server.takeRequest()
        assertEquals("/v1beta/models/${JapaneseLearningPreferences.DEFAULT_GEMINI_MODEL}:generateContent", req.path)
        assertEquals("test-gemini-key", req.getHeader("x-goog-api-key"))
        assertNull(req.getHeader("Authorization"))
    }

    @Test
    fun `gemini returns MISSING_API_KEY when unconfigured`() = runTest {
        val result = repo.explain(GrammarExplanationContext("テスト"))
        assertEquals(GrammarErrorReason.MISSING_API_KEY, (result as GrammarExplanationResult.Error).reason)
    }

    @Test
    fun `openai compatible normalizes url allows blank key and does not leak gemini key`() = runTest {
        secrets.setApiKey(AiProvider.GEMINI, "secret-gemini-key")
        prefs.aiProvider().set(AiProvider.OPENAI_COMPATIBLE)
        prefs.aiEndpointUrl().set(server.url("/").toString().trimEnd('/'))
        prefs.aiOpenAiModelName().set("qwen2.5:7b")

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{ "choices": [{ "message": { "content": "- Local bullet" } }] }"""),
        )

        val result = repo.explain(GrammarExplanationContext("やばい"))
        assertEquals("- Local bullet", (result as GrammarExplanationResult.Success).text)

        val req = server.takeRequest()
        assertEquals("/v1/chat/completions", req.path)
        assertNull(req.getHeader("Authorization"))
        assertTrue(req.body.readUtf8().contains("\"model\":\"qwen2.5:7b\""))
    }

    @Test
    fun `openai compatible refuses to send api key over non-local http`() = runTest {
        prefs.aiProvider().set(AiProvider.OPENAI_COMPATIBLE)
        prefs.aiEndpointUrl().set("http://example.com:8080")
        prefs.aiOpenAiModelName().set("llama3")
        secrets.setApiKey(AiProvider.OPENAI_COMPATIBLE, "sk-test")

        val result = repo.explain(GrammarExplanationContext("やばい"))
        assertEquals(GrammarErrorReason.INSECURE_ENDPOINT, (result as GrammarExplanationResult.Error).reason)
    }

    @Test
    fun `openai compatible maps http error cleanly`() = runTest {
        prefs.aiProvider().set(AiProvider.OPENAI_COMPATIBLE)
        prefs.aiEndpointUrl().set(server.url("/v1").toString())
        prefs.aiOpenAiModelName().set("llama3")
        server.enqueue(MockResponse().setResponseCode(401).setBody("unauthorized"))

        val result = repo.explain(GrammarExplanationContext("やばい")) as GrammarExplanationResult.Error
        assertEquals(GrammarErrorReason.HTTP_ERROR, result.reason)
        assertEquals(401, result.httpCode)
    }

    @Test
    fun `normalizeOpenAiEndpoint handles base v1 and full paths`() {
        assertEquals(
            "http://localhost:11434/v1/chat/completions",
            GrammarExplainerRepositoryImpl.normalizeOpenAiEndpoint("http://localhost:11434/"),
        )
        assertEquals(
            "http://localhost:1234/v1/chat/completions",
            GrammarExplainerRepositoryImpl.normalizeOpenAiEndpoint("http://localhost:1234/v1"),
        )
        assertEquals(
            "https://api.example.com/v1/chat/completions",
            GrammarExplainerRepositoryImpl.normalizeOpenAiEndpoint("https://api.example.com/v1/chat/completions"),
        )
        assertNull(GrammarExplainerRepositoryImpl.normalizeOpenAiEndpoint("ftp://localhost:11434"))
    }

    private class FakeSecretStore : SecretStore {
        private val keys = mutableMapOf<AiProvider, String>()
        override fun getApiKey(provider: AiProvider): String = keys[provider].orEmpty()
        override fun setApiKey(provider: AiProvider, apiKey: String) {
            if (apiKey.isBlank()) keys.remove(provider) else keys[provider] = apiKey
        }
        override fun hasApiKey(provider: AiProvider): Boolean = !keys[provider].isNullOrBlank()
        override fun consumeInvalidationNotice(provider: AiProvider): Boolean = false
    }

    private class InMemoryPreferenceStore : PreferenceStore {
        private val values = mutableMapOf<String, Any>()
        override fun getString(key: String, defaultValue: String): Preference<String> = pref(key, defaultValue)
        override fun getLong(key: String, defaultValue: Long): Preference<Long> = pref(key, defaultValue)
        override fun getInt(key: String, defaultValue: Int): Preference<Int> = pref(key, defaultValue)
        override fun getFloat(key: String, defaultValue: Float): Preference<Float> = pref(key, defaultValue)
        override fun getBoolean(key: String, defaultValue: Boolean): Preference<Boolean> = pref(key, defaultValue)
        override fun getStringSet(key: String, defaultValue: Set<String>): Preference<Set<String>> =
            pref(key, defaultValue)
        override fun <T> getObjectFromString(
            key: String,
            defaultValue: T,
            serializer: (T) -> String,
            deserializer: (String) -> T,
        ): Preference<T> = pref(key, defaultValue)
        override fun <T> getObjectFromInt(
            key: String,
            defaultValue: T,
            serializer: (T) -> Int,
            deserializer: (Int) -> T,
        ): Preference<T> = pref(key, defaultValue)
        override fun <T> getObjectSetFromStringSet(
            key: String,
            defaultValue: Set<T>,
            serializer: (T) -> String,
            deserializer: (String) -> T?,
        ): Preference<Set<T>> = pref(key, defaultValue)
        override fun getAll(): Map<String, *> = values.toMap()

        @Suppress("UNCHECKED_CAST")
        private fun <T> pref(key: String, defaultValue: T): Preference<T> {
            val flow = MutableStateFlow((values[key] as? T) ?: defaultValue)
            return object : Preference<T> {
                override fun key(): String = key
                override fun get(): T = flow.value
                override fun set(value: T) {
                    if (value != null) values[key] = value
                    flow.value = value
                }
                override fun isSet(): Boolean = key in values
                override fun delete() {
                    values.remove(key)
                    flow.value = defaultValue
                }
                override fun defaultValue(): T = defaultValue
                override fun changes(): Flow<T> = flow
                override fun stateIn(scope: kotlinx.coroutines.CoroutineScope): kotlinx.coroutines.flow.StateFlow<T> =
                    flow
            }
        }
    }
}
