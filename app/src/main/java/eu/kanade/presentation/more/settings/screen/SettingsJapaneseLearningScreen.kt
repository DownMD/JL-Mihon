package eu.kanade.presentation.more.settings.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.roundedfilled.Visibility
import mihon.icons.materialsymbols.roundedfilled.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.more.settings.Preference
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mihon.domain.ankidroid.repository.AnkiDroidRepository
import mihon.domain.companion.model.BilingualPeekMode
import mihon.domain.companion.model.FuriganaMode
import mihon.domain.companion.service.JapaneseLearningPreferences
import mihon.domain.grammar.model.AiProvider
import mihon.domain.grammar.model.GrammarExplanationContext
import mihon.domain.grammar.model.GrammarExplanationResult
import mihon.domain.grammar.repository.GrammarExplainerRepository
import mihon.domain.grammar.service.SecretStore
import mihon.domain.knownword.interactor.SyncKnownWordsFromAnki
import mihon.domain.knownword.repository.KnownWordRepository
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

object SettingsJapaneseLearningScreen : SearchableSettings {

    @ReadOnlyComposable
    @Composable
    override fun getTitleRes() = MR.strings.pref_category_japanese_learning

    @Composable
    override fun getPreferences(): List<Preference> {
        val navigator = LocalNavigator.currentOrThrow
        val preferences = remember { Injekt.get<JapaneseLearningPreferences>() }
        val secretStore = remember { Injekt.get<SecretStore>() }
        val ankiDroidRepository = remember { Injekt.get<AnkiDroidRepository>() }
        val knownWordRepository = remember { Injekt.get<KnownWordRepository>() }
        val syncKnownWordsFromAnki = remember { Injekt.get<SyncKnownWordsFromAnki>() }
        val grammarExplainerRepository = remember { Injekt.get<GrammarExplainerRepository>() }
        val coroutineScope = rememberCoroutineScope()
        val peekEnabled by preferences.bilingualPeekEnabled().collectAsState()
        val aiProvider by preferences.aiProvider().collectAsState()
        val knownWordHighlightsEnabled by preferences.knownWordHighlightsEnabled().collectAsState()

        var keyRevision by remember { mutableIntStateOf(0) }
        var showApiKeyDialog by remember { mutableStateOf(false) }
        var showKnownWordSyncDialog by remember { mutableStateOf(false) }
        var knownWordCount by remember { mutableLongStateOf(0L) }
        var isTestingAiConnection by remember { mutableStateOf(false) }
        var aiTestStatus by remember(aiProvider, keyRevision) { mutableStateOf<String?>(null) }

        LaunchedEffect(showKnownWordSyncDialog) {
            knownWordCount = withContext(Dispatchers.IO) {
                runCatching { knownWordRepository.countKnownWords() }.getOrDefault(0L)
            }
        }

        if (showKnownWordSyncDialog) {
            KnownWordSyncDialog(
                preferences = preferences,
                ankiDroidRepository = ankiDroidRepository,
                syncKnownWordsFromAnki = syncKnownWordsFromAnki,
                onSynced = { count -> knownWordCount = count.toLong() },
                onOpenAnkiSettings = {
                    showKnownWordSyncDialog = false
                    navigator.push(SettingsAnkiScreen)
                },
                onDismiss = { showKnownWordSyncDialog = false },
            )
        }

        val hasApiKey = remember(aiProvider, keyRevision) { secretStore.hasApiKey(aiProvider) }
        val wasInvalidated = remember(aiProvider, keyRevision) { secretStore.consumeInvalidationNotice(aiProvider) }

        if (showApiKeyDialog) {
            ApiKeyInputDialog(
                title = stringResource(MR.strings.pref_jl_ai_api_key),
                hasExistingKey = hasApiKey,
                onDismiss = { showApiKeyDialog = false },
                onSave = { value ->
                    secretStore.setApiKey(aiProvider, value)
                    keyRevision++
                    showApiKeyDialog = false
                },
                onClear = {
                    secretStore.setApiKey(aiProvider, "")
                    keyRevision++
                    showApiKeyDialog = false
                },
            )
        }

        val apiKeySubtitle = when {
            wasInvalidated -> stringResource(MR.strings.pref_jl_ai_api_key_invalidated)
            hasApiKey -> stringResource(MR.strings.pref_jl_ai_api_key_configured)
            else -> stringResource(MR.strings.pref_jl_ai_api_key_not_set)
        }

        val activeModelPref = when (aiProvider) {
            AiProvider.GEMINI -> preferences.aiGeminiModelName()
            AiProvider.OPENAI_COMPATIBLE -> preferences.aiOpenAiModelName()
        }

        return listOf(
            Preference.PreferenceGroup(
                title = stringResource(MR.strings.pref_jl_bilingual_peek_group),
                preferenceItems = persistentListOf(
                    Preference.PreferenceItem.SwitchPreference(
                        preference = preferences.bilingualPeekEnabled(),
                        title = stringResource(MR.strings.pref_jl_bilingual_peek_enabled),
                        subtitle = stringResource(MR.strings.pref_jl_bilingual_peek_enabled_summary),
                    ),
                    Preference.PreferenceItem.ListPreference(
                        preference = preferences.bilingualPeekMode(),
                        entries = persistentMapOf(
                            BilingualPeekMode.HOLD_TO_PEEK to
                                stringResource(MR.strings.pref_jl_bilingual_peek_mode_hold),
                            BilingualPeekMode.TAP_TO_TOGGLE to
                                stringResource(MR.strings.pref_jl_bilingual_peek_mode_tap),
                        ),
                        title = stringResource(MR.strings.pref_jl_bilingual_peek_mode),
                        visible = peekEnabled,
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = preferences.bilingualPeekVolumeKey(),
                        title = stringResource(MR.strings.pref_jl_bilingual_peek_volume_key),
                        subtitle = stringResource(MR.strings.pref_jl_bilingual_peek_volume_key_summary),
                        visible = peekEnabled,
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = preferences.autoAlignPagesEnabled(),
                        title = stringResource(MR.strings.pref_jl_auto_align_pages_enabled),
                        subtitle = stringResource(MR.strings.pref_jl_auto_align_pages_enabled_summary),
                        visible = peekEnabled,
                    ),
                ),
            ),
            Preference.PreferenceGroup(
                title = stringResource(MR.strings.pref_jl_ocr_mining_group),
                preferenceItems = persistentListOf(
                    Preference.PreferenceItem.SwitchPreference(
                        preference = preferences.backgroundPreOcrEnabled(),
                        title = stringResource(MR.strings.pref_jl_background_pre_ocr_enabled),
                        subtitle = stringResource(MR.strings.pref_jl_background_pre_ocr_enabled_summary),
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = preferences.chapterRecapEnabled(),
                        title = stringResource(MR.strings.pref_jl_chapter_recap_enabled),
                        subtitle = stringResource(MR.strings.pref_jl_chapter_recap_enabled_summary),
                    ),
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(MR.strings.pref_jl_ankidroid_mapping),
                        subtitle = stringResource(MR.strings.pref_jl_ankidroid_mapping_summary),
                        onClick = { navigator.push(SettingsAnkiScreen) },
                    ),
                    Preference.PreferenceItem.TextPreference(
                        title = "OCR Engine & Queue",
                        subtitle = "Choose offline/online OCR models and auto-scan settings",
                        onClick = { navigator.push(eu.kanade.tachiyomi.ui.download.OcrQueueScreen) },
                    ),
                    Preference.PreferenceItem.TextPreference(
                        title = "Dictionaries & Popup Style",
                        subtitle = "Import Yomitan dictionaries and customize popup layout",
                        onClick = { navigator.push(SettingsDictionaryScreen) },
                    ),
                ),
            ),
            Preference.PreferenceGroup(
                title = stringResource(MR.strings.pref_jl_ai_group),
                preferenceItems = persistentListOf(
                    Preference.PreferenceItem.ListPreference(
                        preference = preferences.aiProvider(),
                        entries = persistentMapOf(
                            AiProvider.GEMINI to stringResource(MR.strings.pref_jl_ai_provider_gemini),
                            AiProvider.OPENAI_COMPATIBLE to stringResource(
                                MR.strings.pref_jl_ai_provider_openai_compatible,
                            ),
                        ),
                        title = stringResource(MR.strings.pref_jl_ai_provider),
                    ),
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(MR.strings.pref_jl_ai_api_key),
                        subtitle = apiKeySubtitle,
                        onClick = { showApiKeyDialog = true },
                    ),
                    Preference.PreferenceItem.EditTextPreference(
                        preference = activeModelPref,
                        title = stringResource(MR.strings.pref_jl_ai_model_name),
                        canBeBlank = aiProvider == AiProvider.OPENAI_COMPATIBLE,
                    ),
                    Preference.PreferenceItem.EditTextPreference(
                        preference = preferences.aiEndpointUrl(),
                        title = stringResource(MR.strings.pref_jl_ai_endpoint_url),
                        subtitle = if (aiProvider == AiProvider.OPENAI_COMPATIBLE) {
                            "e.g. https://api.openai.com/v1"
                        } else {
                            null
                        },
                        canBeBlank = true,
                        visible = aiProvider == AiProvider.OPENAI_COMPATIBLE,
                    ),
                    Preference.PreferenceItem.TextPreference(
                        title = "Test Connection",
                        subtitle = when {
                            isTestingAiConnection -> "Testing connection…"
                            aiTestStatus != null -> aiTestStatus
                            else -> "Send a tiny test prompt to verify your API key and model"
                        },
                        visible = !isTestingAiConnection && (
                            (aiProvider == AiProvider.GEMINI && hasApiKey) ||
                                (
                                    aiProvider == AiProvider.OPENAI_COMPATIBLE &&
                                        preferences.aiEndpointUrl().get().isNotBlank() &&
                                        preferences.aiOpenAiModelName().get().isNotBlank()
                                    )
                            ),
                        onClick = {
                            if (isTestingAiConnection) return@TextPreference
                            isTestingAiConnection = true
                            coroutineScope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    grammarExplainerRepository.explain(
                                        GrammarExplanationContext(
                                            targetText = "こんにちは",
                                            neighborTexts = emptyList(),
                                        ),
                                    )
                                }
                                aiTestStatus = when (result) {
                                    is GrammarExplanationResult.Success -> "Connection OK"
                                    is GrammarExplanationResult.Error -> when {
                                        result.httpCode == 400 || result.httpCode == 401 || result.httpCode == 403 ->
                                            "Failed: invalid API key or model (HTTP ${result.httpCode})"
                                        result.httpCode == 429 ->
                                            "Failed: rate limit reached (HTTP 429)"
                                        result.reason == mihon.domain.grammar.model.GrammarErrorReason.NETWORK_ERROR ->
                                            "Failed: no internet or endpoint unreachable"
                                        else -> result.message ?: "Connection failed"
                                    }
                                }
                                isTestingAiConnection = false
                            }
                        },
                    ),
                ),
            ),
            Preference.PreferenceGroup(
                title = stringResource(MR.strings.pref_jl_reading_aids_stats_group),
                preferenceItems = persistentListOf(
                    Preference.PreferenceItem.SwitchPreference(
                        preference = preferences.trackImmersionStatsEnabled(),
                        title = stringResource(MR.strings.pref_jl_track_immersion_stats),
                        subtitle = stringResource(MR.strings.pref_jl_track_immersion_stats_summary),
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = preferences.knownWordHighlightsEnabled(),
                        title = stringResource(MR.strings.pref_jl_known_word_highlights_enabled),
                        subtitle = stringResource(MR.strings.pref_jl_known_word_highlights_enabled_summary),
                    ),
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(MR.strings.pref_jl_known_word_sync),
                        subtitle = if (knownWordHighlightsEnabled && knownWordCount == 0L) {
                            "${stringResource(
                                MR.strings.pref_jl_known_word_sync_summary,
                                knownWordCount,
                            )} — Sync AnkiDroid to avoid underlining every word"
                        } else {
                            stringResource(MR.strings.pref_jl_known_word_sync_summary, knownWordCount)
                        },
                        onClick = { showKnownWordSyncDialog = true },
                    ),
                    Preference.PreferenceItem.ListPreference(
                        preference = preferences.furiganaMode(),
                        entries = persistentMapOf(
                            FuriganaMode.OFF to stringResource(MR.strings.pref_jl_furigana_mode_off),
                            FuriganaMode.OVERLAY_GENERATED to
                                stringResource(MR.strings.pref_jl_furigana_mode_overlay_generated),
                        ),
                        title = stringResource(MR.strings.pref_jl_furigana_mode),
                    ),
                ),
            ),
        )
    }
}

@Composable
private fun ApiKeyInputDialog(
    title: String,
    hasExistingKey: Boolean,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    onClear: () -> Unit,
) {
    var input by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    singleLine = true,
                    label = { Text(text = title) },
                    placeholder = { Text(text = "Paste API key") },
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showKey = !showKey }) {
                            Icon(
                                imageVector = if (showKey) {
                                    MaterialSymbols.RoundedFilled.VisibilityOff
                                } else {
                                    MaterialSymbols.RoundedFilled.Visibility
                                },
                                contentDescription = if (showKey) "Hide API key" else "Show API key",
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = "For Gemini, create an API key in Google AI Studio. " +
                        "For OpenAI-compatible endpoints, paste your provider's key.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (hasExistingKey) {
                    TextButton(onClick = onClear) {
                        Text(text = stringResource(MR.strings.action_reset))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = input.isNotBlank(),
                onClick = { onSave(input) },
            ) {
                Text(text = stringResource(MR.strings.action_ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(MR.strings.action_cancel))
            }
        },
    )
}

private sealed interface AnkiDeckLoadState {
    data object Loading : AnkiDeckLoadState
    data object Unavailable : AnkiDeckLoadState
    data object Empty : AnkiDeckLoadState
    data class Ready(val decks: List<String>) : AnkiDeckLoadState
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KnownWordSyncDialog(
    preferences: JapaneseLearningPreferences,
    ankiDroidRepository: AnkiDroidRepository,
    syncKnownWordsFromAnki: SyncKnownWordsFromAnki,
    onSynced: (Int) -> Unit,
    onOpenAnkiSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var loadState by remember { mutableStateOf<AnkiDeckLoadState>(AnkiDeckLoadState.Loading) }
    var selectedDeck by remember { mutableStateOf(preferences.knownWordAnkiDeckName().get()) }
    var fieldIndexText by remember { mutableStateOf(preferences.knownWordAnkiFieldIndex().get().toString()) }
    var deckMenuExpanded by remember { mutableStateOf(false) }
    var isSyncing by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    val syncDoneFmt = stringResource(MR.strings.pref_jl_known_word_sync_done)
    val syncUnavailableMsg = stringResource(MR.strings.pref_jl_known_word_sync_unavailable)
    val syncErrorMsg = stringResource(MR.strings.pref_jl_known_word_sync_error)

    LaunchedEffect(Unit) {
        loadState = withContext(Dispatchers.IO) {
            val available = runCatching { ankiDroidRepository.isApiAvailable() }.getOrDefault(false)
            val permitted = runCatching { ankiDroidRepository.hasPermission() }.getOrDefault(false)
            if (!available || !permitted) {
                return@withContext AnkiDeckLoadState.Unavailable
            }
            val decks = runCatching { ankiDroidRepository.getDecks().values.sorted() }.getOrNull()
                ?: return@withContext AnkiDeckLoadState.Unavailable
            if (decks.isEmpty()) {
                AnkiDeckLoadState.Empty
            } else {
                AnkiDeckLoadState.Ready(decks)
            }
        }
        val ready = loadState as? AnkiDeckLoadState.Ready
        if (ready != null && (selectedDeck.isBlank() || selectedDeck !in ready.decks)) {
            selectedDeck = ready.decks.first()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(MR.strings.pref_jl_known_word_sync)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (val state = loadState) {
                    AnkiDeckLoadState.Loading -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator()
                            Text(text = stringResource(MR.strings.pref_jl_known_word_sync_loading))
                        }
                    }
                    AnkiDeckLoadState.Unavailable -> {
                        Text(text = syncUnavailableMsg)
                        TextButton(onClick = onOpenAnkiSettings) {
                            Text(text = stringResource(MR.strings.pref_jl_known_word_sync_open_settings))
                        }
                    }
                    AnkiDeckLoadState.Empty -> {
                        Text(text = stringResource(MR.strings.pref_jl_known_word_sync_empty_decks))
                    }
                    is AnkiDeckLoadState.Ready -> {
                        ExposedDropdownMenuBox(
                            expanded = deckMenuExpanded,
                            onExpandedChange = { deckMenuExpanded = !deckMenuExpanded },
                        ) {
                            OutlinedTextField(
                                value = selectedDeck,
                                onValueChange = {},
                                readOnly = true,
                                label = { Text(text = stringResource(MR.strings.pref_jl_known_word_sync_deck_label)) },
                                trailingIcon = {
                                    ExposedDropdownMenuDefaults.TrailingIcon(expanded = deckMenuExpanded)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                            )
                            DropdownMenu(
                                expanded = deckMenuExpanded,
                                onDismissRequest = { deckMenuExpanded = false },
                            ) {
                                state.decks.forEach { deck ->
                                    DropdownMenuItem(
                                        text = { Text(text = deck) },
                                        onClick = {
                                            selectedDeck = deck
                                            deckMenuExpanded = false
                                        },
                                    )
                                }
                            }
                        }

                        OutlinedTextField(
                            value = fieldIndexText,
                            onValueChange = { value -> fieldIndexText = value.filter { it.isDigit() } },
                            singleLine = true,
                            label = {
                                Text(text = stringResource(MR.strings.pref_jl_known_word_sync_field_index_label))
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                if (isSyncing) {
                    Text(text = stringResource(MR.strings.pref_jl_known_word_sync_syncing))
                } else {
                    statusMessage?.let { msg ->
                        Text(text = msg)
                    }
                }
            }
        },
        confirmButton = {
            val ready = loadState is AnkiDeckLoadState.Ready
            TextButton(
                enabled = ready && selectedDeck.isNotBlank() && !isSyncing,
                onClick = {
                    val fieldIndex = fieldIndexText.toIntOrNull()?.coerceAtLeast(0) ?: 0
                    preferences.knownWordAnkiDeckName().set(selectedDeck)
                    preferences.knownWordAnkiFieldIndex().set(fieldIndex)
                    isSyncing = true
                    statusMessage = null
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            syncKnownWordsFromAnki(selectedDeck, fieldIndex)
                        }
                        isSyncing = false
                        statusMessage = when {
                            result.unavailable -> syncUnavailableMsg
                            result.error != null -> {
                                val errorMsg = result.error?.message.orEmpty()
                                when {
                                    errorMsg.contains("field", ignoreCase = true) ||
                                        errorMsg.contains("index", ignoreCase = true) ||
                                        errorMsg.contains("bounds", ignoreCase = true) ->
                                        "Invalid field index for this deck. Try 0 (usually Word/Expression)."
                                    errorMsg.contains("empty", ignoreCase = true) ->
                                        "Selected deck has no cards to sync."
                                    else -> syncErrorMsg
                                }
                            }
                            result.syncedCount == 0 ->
                                "No words found in \"$selectedDeck\" (field $fieldIndex). " +
                                    "Check deck name and field index."
                            else -> {
                                onSynced(result.syncedCount)
                                String.format(syncDoneFmt, result.syncedCount)
                            }
                        }
                    }
                },
            ) {
                Text(text = stringResource(MR.strings.pref_jl_known_word_sync_now))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(MR.strings.action_close))
            }
        },
    )
}
