package com.olchat.app.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.olchat.app.data.providers.OLChatJson
import com.olchat.app.domain.model.AppearanceSettings
import com.olchat.app.domain.model.WallpaperConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "olchat_settings")

/** All app settings with safe defaults (section 11.7). Missing keys fall back to defaults; unknown keys are ignored. */
@kotlinx.serialization.Serializable
data class AppSettings(
    val instantReplies: Boolean = true,
    val startSegmentsOnNewLine: Boolean = false,
    val showAsterisks: Boolean = false,
    val showQuotes: Boolean = false,
    val formatRuleEnabled: Boolean = true,
    val autoSpeak: Boolean = false,
    val alsoReadActions: Boolean = false,
    val ttsProvider: String = "android",
    val elevenLabsModel: String = "eleven_multilingual_v2",
    val elevenLabsStability: Float = 0.5f,
    val elevenLabsSimilarity: Float = 0.75f,
    /** Default ElevenLabs voice id; empty means the provider's built-in default, otherwise a picked or cloned voice. */
    val elevenLabsVoiceId: String = "",
    val openAiTtsModel: String = "gpt-4o-mini-tts",
    val openAiTtsVoice: String = "alloy",
    /** Base URL of an OpenAI-compatible TTS endpoint, usually ending in /v1 (for example http://192.168.1.20:8880/v1). */
    val openAiCompatTtsBaseUrl: String = "",
    val openAiCompatTtsModel: String = "tts-1",
    val openAiCompatTtsVoice: String = "alloy",
    val ttsCacheLimitMb: Int = 100,
    val appearance: AppearanceSettings = AppearanceSettings(),
    val wallpaper: WallpaperConfig = WallpaperConfig(),
    val scenarioSpoilerSafe: Boolean = true,
    val scenarioProgressIndicator: Boolean = true,
    val scenarioJudgeEnabled: Boolean = false,
    val scenarioJudgeEveryN: Int = 4,
    val mirrorFolderUri: String? = null,
    val folderAutoSave: Boolean = true,
    val folderPromptDismissed: Boolean = false,
    val defaultProviderConfigId: String? = null,
    val ttsCacheVersion: Int = 0,
    /** Character server base URL (includes the API path prefix, e.g. https://spacegd.online/olchat-api). */
    val serverUrl: String = DEFAULT_SERVER_URL,
    /** Username of the signed-in server account (display only; tokens live in the Keystore secret store). */
    val serverUsername: String = "",
    /** Server timestamp (epoch ms) of the last successful sync pull. */
    val lastSyncAt: Long = 0,
    val autoSync: Boolean = true,
    /** Release tag ("v0.12.1") of an update the user chose "Not now" for; a newer release shows the notice again. */
    val updateNoticeDismissedVersion: String = "",
) {
    companion object { const val DEFAULT_SERVER_URL = "https://spacegd.online/olchat-api" }
}

@Singleton
class SettingsRepository @Inject constructor(@ApplicationContext context: Context) {
    private val store = context.dataStore

    val settings: Flow<AppSettings> = store.data.map { p -> read(p) }

    private fun read(p: Preferences): AppSettings {
        val d = AppSettings()
        return AppSettings(
            instantReplies = p[INSTANT_REPLIES] ?: d.instantReplies,
            startSegmentsOnNewLine = p[START_NEW_LINE] ?: d.startSegmentsOnNewLine,
            showAsterisks = p[SHOW_ASTERISKS] ?: d.showAsterisks,
            showQuotes = p[SHOW_QUOTES] ?: d.showQuotes,
            formatRuleEnabled = p[FORMAT_RULE] ?: d.formatRuleEnabled,
            autoSpeak = p[AUTO_SPEAK] ?: d.autoSpeak,
            alsoReadActions = p[ALSO_READ_ACTIONS] ?: d.alsoReadActions,
            ttsProvider = p[TTS_PROVIDER] ?: d.ttsProvider,
            elevenLabsModel = p[ELEVEN_MODEL] ?: d.elevenLabsModel,
            elevenLabsStability = p[ELEVEN_STABILITY] ?: d.elevenLabsStability,
            elevenLabsSimilarity = p[ELEVEN_SIMILARITY] ?: d.elevenLabsSimilarity,
            elevenLabsVoiceId = p[ELEVEN_VOICE] ?: d.elevenLabsVoiceId,
            openAiTtsModel = p[OPENAI_TTS_MODEL] ?: d.openAiTtsModel,
            openAiTtsVoice = p[OPENAI_TTS_VOICE] ?: d.openAiTtsVoice,
            openAiCompatTtsBaseUrl = p[COMPAT_TTS_BASE_URL] ?: d.openAiCompatTtsBaseUrl,
            openAiCompatTtsModel = p[COMPAT_TTS_MODEL] ?: d.openAiCompatTtsModel,
            openAiCompatTtsVoice = p[COMPAT_TTS_VOICE] ?: d.openAiCompatTtsVoice,
            ttsCacheLimitMb = p[TTS_CACHE_MB] ?: d.ttsCacheLimitMb,
            appearance = p[APPEARANCE]?.let { runCatching { OLChatJson.decodeFromString(AppearanceSettings.serializer(), it) }.getOrNull() } ?: d.appearance,
            wallpaper = p[WALLPAPER]?.let { runCatching { OLChatJson.decodeFromString(WallpaperConfig.serializer(), it) }.getOrNull() } ?: d.wallpaper,
            scenarioSpoilerSafe = p[SPOILER_SAFE] ?: d.scenarioSpoilerSafe,
            scenarioProgressIndicator = p[PROGRESS_INDICATOR] ?: d.scenarioProgressIndicator,
            scenarioJudgeEnabled = p[JUDGE_ENABLED] ?: d.scenarioJudgeEnabled,
            scenarioJudgeEveryN = p[JUDGE_EVERY_N] ?: d.scenarioJudgeEveryN,
            mirrorFolderUri = p[MIRROR_URI],
            folderAutoSave = p[FOLDER_AUTOSAVE] ?: d.folderAutoSave,
            folderPromptDismissed = p[FOLDER_PROMPT_DISMISSED] ?: d.folderPromptDismissed,
            defaultProviderConfigId = p[DEFAULT_PROVIDER],
            ttsCacheVersion = p[TTS_CACHE_VERSION] ?: 0,
            serverUrl = p[SERVER_URL] ?: d.serverUrl,
            serverUsername = p[SERVER_USERNAME] ?: d.serverUsername,
            lastSyncAt = p[LAST_SYNC_AT] ?: d.lastSyncAt,
            autoSync = p[AUTO_SYNC] ?: d.autoSync,
            updateNoticeDismissedVersion = p[UPDATE_DISMISSED] ?: d.updateNoticeDismissedVersion,
        )
    }

    private suspend fun edit(block: suspend (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        store.edit { block(it) }
    }

    suspend fun setInstantReplies(v: Boolean) = edit { it[INSTANT_REPLIES] = v }
    suspend fun setStartSegmentsOnNewLine(v: Boolean) = edit { it[START_NEW_LINE] = v }
    suspend fun setShowAsterisks(v: Boolean) = edit { it[SHOW_ASTERISKS] = v }
    suspend fun setShowQuotes(v: Boolean) = edit { it[SHOW_QUOTES] = v }
    suspend fun setFormatRuleEnabled(v: Boolean) = edit { it[FORMAT_RULE] = v }
    suspend fun setAutoSpeak(v: Boolean) = edit { it[AUTO_SPEAK] = v }
    suspend fun setAlsoReadActions(v: Boolean) = edit { it[ALSO_READ_ACTIONS] = v }
    suspend fun setTtsProvider(v: String) = edit { it[TTS_PROVIDER] = v }
    suspend fun setElevenLabs(model: String, stability: Float, similarity: Float) = edit {
        it[ELEVEN_MODEL] = model; it[ELEVEN_STABILITY] = stability; it[ELEVEN_SIMILARITY] = similarity
    }
    suspend fun setElevenLabsVoice(id: String) = edit { if (id.isBlank()) it.remove(ELEVEN_VOICE) else it[ELEVEN_VOICE] = id.trim() }
    suspend fun setOpenAiTts(model: String, voice: String) = edit { it[OPENAI_TTS_MODEL] = model; it[OPENAI_TTS_VOICE] = voice }
    suspend fun setOpenAiCompatTts(baseUrl: String, model: String, voice: String) = edit {
        it[COMPAT_TTS_BASE_URL] = baseUrl.trim(); it[COMPAT_TTS_MODEL] = model.trim(); it[COMPAT_TTS_VOICE] = voice.trim()
    }
    suspend fun setTtsCacheLimitMb(v: Int) = edit { it[TTS_CACHE_MB] = v.coerceIn(10, 2000) }
    suspend fun bumpTtsCacheVersion() = edit { it[TTS_CACHE_VERSION] = (it[TTS_CACHE_VERSION] ?: 0) + 1 }

    suspend fun updateAppearance(block: (AppearanceSettings) -> AppearanceSettings) = edit { p ->
        val current = p[APPEARANCE]?.let { runCatching { OLChatJson.decodeFromString(AppearanceSettings.serializer(), it) }.getOrNull() } ?: AppearanceSettings()
        p[APPEARANCE] = OLChatJson.encodeToString(AppearanceSettings.serializer(), block(current))
    }

    suspend fun setWallpaper(v: WallpaperConfig) = edit { it[WALLPAPER] = OLChatJson.encodeToString(WallpaperConfig.serializer(), v) }
    suspend fun setScenarioSpoilerSafe(v: Boolean) = edit { it[SPOILER_SAFE] = v }
    suspend fun setScenarioProgressIndicator(v: Boolean) = edit { it[PROGRESS_INDICATOR] = v }
    suspend fun setScenarioJudge(enabled: Boolean, everyN: Int) = edit { it[JUDGE_ENABLED] = enabled; it[JUDGE_EVERY_N] = everyN.coerceIn(1, 50) }
    suspend fun setMirrorFolder(uri: String?) = edit { p -> if (uri == null) p.remove(MIRROR_URI) else p[MIRROR_URI] = uri }
    suspend fun setFolderAutoSave(v: Boolean) = edit { it[FOLDER_AUTOSAVE] = v }
    suspend fun setFolderPromptDismissed(v: Boolean) = edit { it[FOLDER_PROMPT_DISMISSED] = v }
    suspend fun setDefaultProviderConfigId(id: String?) = edit { p -> if (id == null) p.remove(DEFAULT_PROVIDER) else p[DEFAULT_PROVIDER] = id }
    suspend fun setServerUrl(url: String) = edit { it[SERVER_URL] = url.trim() }
    suspend fun setServerUsername(name: String) = edit { p -> if (name.isBlank()) p.remove(SERVER_USERNAME) else p[SERVER_USERNAME] = name }
    suspend fun setLastSyncAt(ts: Long) = edit { it[LAST_SYNC_AT] = ts }
    suspend fun setAutoSync(v: Boolean) = edit { it[AUTO_SYNC] = v }
    suspend fun setUpdateNoticeDismissedVersion(tag: String) = edit { it[UPDATE_DISMISSED] = tag }

    /** Used by full restore from the persistent folder (appearance + behavior settings, never secrets). */
    suspend fun current(): AppSettings = settings.first()
    suspend fun restoreSettings(s: AppSettings) = edit { p ->
        p[INSTANT_REPLIES] = s.instantReplies; p[START_NEW_LINE] = s.startSegmentsOnNewLine; p[SHOW_ASTERISKS] = s.showAsterisks
        p[SHOW_QUOTES] = s.showQuotes; p[FORMAT_RULE] = s.formatRuleEnabled; p[AUTO_SPEAK] = s.autoSpeak; p[ALSO_READ_ACTIONS] = s.alsoReadActions
        p[TTS_PROVIDER] = s.ttsProvider; p[ELEVEN_MODEL] = s.elevenLabsModel; p[ELEVEN_STABILITY] = s.elevenLabsStability
        p[ELEVEN_SIMILARITY] = s.elevenLabsSimilarity; p[OPENAI_TTS_MODEL] = s.openAiTtsModel; p[OPENAI_TTS_VOICE] = s.openAiTtsVoice
        if (s.elevenLabsVoiceId.isBlank()) p.remove(ELEVEN_VOICE) else p[ELEVEN_VOICE] = s.elevenLabsVoiceId
        p[COMPAT_TTS_BASE_URL] = s.openAiCompatTtsBaseUrl; p[COMPAT_TTS_MODEL] = s.openAiCompatTtsModel; p[COMPAT_TTS_VOICE] = s.openAiCompatTtsVoice
        p[TTS_CACHE_MB] = s.ttsCacheLimitMb
        p[APPEARANCE] = OLChatJson.encodeToString(AppearanceSettings.serializer(), s.appearance)
        p[WALLPAPER] = OLChatJson.encodeToString(WallpaperConfig.serializer(), s.wallpaper)
        p[SPOILER_SAFE] = s.scenarioSpoilerSafe; p[PROGRESS_INDICATOR] = s.scenarioProgressIndicator
        p[JUDGE_ENABLED] = s.scenarioJudgeEnabled; p[JUDGE_EVERY_N] = s.scenarioJudgeEveryN
        if (s.defaultProviderConfigId == null) p.remove(DEFAULT_PROVIDER) else p[DEFAULT_PROVIDER] = s.defaultProviderConfigId
    }

    private companion object {
        val INSTANT_REPLIES = booleanPreferencesKey("instant_replies")
        val START_NEW_LINE = booleanPreferencesKey("start_segments_new_line")
        val SHOW_ASTERISKS = booleanPreferencesKey("show_asterisks")
        val SHOW_QUOTES = booleanPreferencesKey("show_quotes")
        val FORMAT_RULE = booleanPreferencesKey("format_rule_enabled")
        val AUTO_SPEAK = booleanPreferencesKey("auto_speak")
        val ALSO_READ_ACTIONS = booleanPreferencesKey("also_read_actions")
        val TTS_PROVIDER = stringPreferencesKey("tts_provider")
        val ELEVEN_MODEL = stringPreferencesKey("elevenlabs_model")
        val ELEVEN_STABILITY = floatPreferencesKey("elevenlabs_stability")
        val ELEVEN_SIMILARITY = floatPreferencesKey("elevenlabs_similarity")
        val ELEVEN_VOICE = stringPreferencesKey("elevenlabs_voice_id")
        val OPENAI_TTS_MODEL = stringPreferencesKey("openai_tts_model")
        val OPENAI_TTS_VOICE = stringPreferencesKey("openai_tts_voice")
        val COMPAT_TTS_BASE_URL = stringPreferencesKey("openai_compat_tts_base_url")
        val COMPAT_TTS_MODEL = stringPreferencesKey("openai_compat_tts_model")
        val COMPAT_TTS_VOICE = stringPreferencesKey("openai_compat_tts_voice")
        val TTS_CACHE_MB = intPreferencesKey("tts_cache_limit_mb")
        val TTS_CACHE_VERSION = intPreferencesKey("tts_cache_version")
        val APPEARANCE = stringPreferencesKey("appearance_json")
        val WALLPAPER = stringPreferencesKey("wallpaper_json")
        val SPOILER_SAFE = booleanPreferencesKey("scenario_spoiler_safe")
        val PROGRESS_INDICATOR = booleanPreferencesKey("scenario_progress_indicator")
        val JUDGE_ENABLED = booleanPreferencesKey("scenario_judge_enabled")
        val JUDGE_EVERY_N = intPreferencesKey("scenario_judge_every_n")
        val MIRROR_URI = stringPreferencesKey("mirror_folder_uri")
        val FOLDER_AUTOSAVE = booleanPreferencesKey("folder_auto_save")
        val FOLDER_PROMPT_DISMISSED = booleanPreferencesKey("folder_prompt_dismissed")
        val DEFAULT_PROVIDER = stringPreferencesKey("default_provider_config_id")
        val SERVER_URL = stringPreferencesKey("server_url")
        val SERVER_USERNAME = stringPreferencesKey("server_username")
        val LAST_SYNC_AT = longPreferencesKey("last_sync_at")
        val AUTO_SYNC = booleanPreferencesKey("auto_sync")
        val UPDATE_DISMISSED = stringPreferencesKey("update_notice_dismissed_version")
    }
}
