package mihon.domain.companion.service

import mihon.domain.companion.model.BilingualPeekMode
import mihon.domain.companion.model.FuriganaMode
import mihon.domain.grammar.model.AiProvider
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getEnum

class JapaneseLearningPreferences(
    private val preferenceStore: PreferenceStore,
) {
    fun bilingualPeekEnabled() = preferenceStore.getBoolean("pref_jl_bilingual_peek_enabled", true)

    fun bilingualPeekMode() = preferenceStore.getEnum(
        key = "pref_jl_bilingual_peek_mode",
        defaultValue = BilingualPeekMode.HOLD_TO_PEEK,
    )

    fun bilingualPeekVolumeKey() = preferenceStore.getBoolean("pref_jl_bilingual_peek_volume_key", false)

    fun autoAlignPagesEnabled() = preferenceStore.getBoolean("pref_jl_auto_align_pages_enabled", false)

    fun backgroundPreOcrEnabled() = preferenceStore.getBoolean("pref_jl_background_pre_ocr_enabled", false)

    fun chapterRecapEnabled() = preferenceStore.getBoolean("pref_jl_chapter_recap_enabled", true)

    fun aiProvider() = preferenceStore.getEnum(
        key = "pref_jl_ai_provider",
        defaultValue = AiProvider.GEMINI,
    )

    fun aiGeminiModelName() = preferenceStore.getString(
        key = "pref_jl_ai_gemini_model_name",
        defaultValue = DEFAULT_GEMINI_MODEL,
    )

    fun aiOpenAiModelName() = preferenceStore.getString(
        key = "pref_jl_ai_openai_model_name",
        defaultValue = "",
    )

    fun aiEndpointUrl() = preferenceStore.getString(
        key = "pref_jl_ai_endpoint_url",
        defaultValue = "",
    )

    fun trackImmersionStatsEnabled() = preferenceStore.getBoolean("pref_jl_track_immersion_stats", true)

    fun knownWordHighlightsEnabled() = preferenceStore.getBoolean("pref_jl_known_word_highlights_enabled", false)

    fun knownWordAnkiDeckName() = preferenceStore.getString("pref_jl_known_word_anki_deck_name", "")

    fun knownWordAnkiFieldIndex() = preferenceStore.getInt("pref_jl_known_word_anki_field_index", 0)

    fun furiganaMode() = preferenceStore.getEnum(
        key = "pref_jl_furigana_mode",
        defaultValue = FuriganaMode.OFF,
    )

    companion object {
        const val DEFAULT_GEMINI_MODEL = "gemini-3.5-flash-lite"
    }
}
