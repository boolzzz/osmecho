package com.boolzzz.osmecho.data.prefs

import android.content.Context
import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(
    name = "osmecho_settings",
    produceMigrations = { listOf(AppPreferences.Upgrade) }
)

enum class SubtitleMode { BILINGUAL, ENGLISH_ONLY, BLIND }

enum class LlmProvider(
    val displayName: String,
    val defaultBaseUrl: String,
    val defaultModel: String,
    val suggestedModels: List<String>
) {
    GEMINI(
        displayName = "Gemini (Google AI Studio)",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
        defaultModel = "gemini-3.5-flash-lite",
        suggestedModels = listOf(
            "gemini-3.5-flash-lite",
            "gemini-3.6-flash",
            "gemini-4-hydrogen",
            "gemini-4-neon"
        )
    ),
    OPENAI(
        displayName = "OpenAI (GPT)",
        defaultBaseUrl = "https://api.openai.com/v1",
        defaultModel = "gpt-4o-mini",
        suggestedModels = listOf("gpt-4o-mini", "gpt-4o", "gpt-4.1-mini", "gpt-4.1")
    ),
    GROK(
        displayName = "xAI (Grok)",
        defaultBaseUrl = "https://api.x.ai/v1",
        defaultModel = "grok-3-mini",
        suggestedModels = listOf("grok-3-mini", "grok-3", "grok-2-latest")
    ),
    DEEPSEEK(
        displayName = "DeepSeek",
        defaultBaseUrl = "https://api.deepseek.com/v1",
        defaultModel = "deepseek-chat",
        suggestedModels = listOf("deepseek-chat", "deepseek-flash", "deepseek-v4-pro", "deepseek-reasoner")
    ),
    CUSTOM(
        displayName = "自定义 OpenAI 兼容接口",
        defaultBaseUrl = "https://api.openai.com/v1",
        defaultModel = "gpt-4o-mini",
        suggestedModels = emptyList()
    )
}

enum class AsrProvider(val displayName: String) {
    GEMINI_AUDIO("Gemini 原生音频转写 (推荐)"),
    OPENAI_WHISPER("OpenAI Whisper"),
    GROQ_WHISPER("Groq Whisper (免费极速)")
}

data class EdgeVoiceOption(val id: String, val label: String)

val EDGE_VOICE_OPTIONS = listOf(
    EdgeVoiceOption("en-US-AndrewMultilingualNeural", "美音 Andrew (自然沉稳)"),
    EdgeVoiceOption("en-US-AvaMultilingualNeural", "美音 Ava (清晰温和)"),
    EdgeVoiceOption("en-US-AriaNeural", "美音 Aria (地道活泼)"),
    EdgeVoiceOption("en-US-GuyNeural", "美音 Guy (播客男声)"),
    EdgeVoiceOption("en-GB-RyanNeural", "英音 Ryan (纯正英式男声)"),
    EdgeVoiceOption("en-GB-SoniaNeural", "英音 Sonia (纯正英式女声)")
)

data class AppSettings(
    val activeProvider: LlmProvider = LlmProvider.GEMINI,
    val geminiApiKey: String = "",
    val geminiModel: String = LlmProvider.GEMINI.defaultModel,
    val openaiApiKey: String = "",
    val openaiModel: String = LlmProvider.OPENAI.defaultModel,
    val grokApiKey: String = "",
    val grokModel: String = LlmProvider.GROK.defaultModel,
    val deepseekApiKey: String = "",
    val deepseekModel: String = LlmProvider.DEEPSEEK.defaultModel,
    val customBaseUrl: String = LlmProvider.CUSTOM.defaultBaseUrl,
    val customApiKey: String = "",
    val customModel: String = LlmProvider.CUSTOM.defaultModel,
    val asrProvider: AsrProvider = AsrProvider.GEMINI_AUDIO,
    val groqApiKey: String = "",
    val edgeVoice: String = EDGE_VOICE_OPTIONS.first().id,
    val edgeRate: String = "+0%",
    val defaultSaveVideo: Boolean = true,
    val autoTranslateOnImport: Boolean = true,
    val pauseOnWordTap: Boolean = true,
    val resumeAfterWordSheet: Boolean = true,
    val defaultSubtitleMode: SubtitleMode = SubtitleMode.BILINGUAL,
    val cachedModels: Map<LlmProvider, List<String>> = emptyMap()
) {
    override fun toString() = "AppSettings(provider=$activeProvider, asr=$asrProvider)"

    fun availableModels(provider: LlmProvider = activeProvider): List<String> =
        cachedModels[provider].orEmpty().ifEmpty { provider.suggestedModels }

    fun currentApiKey(): String = when (activeProvider) {
        LlmProvider.GEMINI -> geminiApiKey.trim()
        LlmProvider.OPENAI -> openaiApiKey.trim()
        LlmProvider.GROK -> grokApiKey.trim()
        LlmProvider.DEEPSEEK -> deepseekApiKey.trim()
        LlmProvider.CUSTOM -> customApiKey.trim()
    }

    fun currentModel(): String = when (activeProvider) {
        LlmProvider.GEMINI -> geminiModel.ifBlank { LlmProvider.GEMINI.defaultModel }
        LlmProvider.OPENAI -> openaiModel.ifBlank { LlmProvider.OPENAI.defaultModel }
        LlmProvider.GROK -> grokModel.ifBlank { LlmProvider.GROK.defaultModel }
        LlmProvider.DEEPSEEK -> deepseekModel.ifBlank { LlmProvider.DEEPSEEK.defaultModel }
        LlmProvider.CUSTOM -> customModel.ifBlank { LlmProvider.CUSTOM.defaultModel }
    }

    fun currentBaseUrl(): String = when (activeProvider) {
        LlmProvider.CUSTOM -> customBaseUrl.trim().trimEnd('/')
        else -> activeProvider.defaultBaseUrl
    }
}

class AppPreferences(private val context: Context) {
    private object Keys {
        val ACTIVE_PROVIDER = stringPreferencesKey("active_provider")
        val GEMINI_KEY = stringPreferencesKey("gemini_api_key")
        val GEMINI_MODEL = stringPreferencesKey("gemini_model")
        val OPENAI_KEY = stringPreferencesKey("openai_api_key")
        val OPENAI_MODEL = stringPreferencesKey("openai_model")
        val GROK_KEY = stringPreferencesKey("grok_api_key")
        val GROK_MODEL = stringPreferencesKey("grok_model")
        val DEEPSEEK_KEY = stringPreferencesKey("deepseek_api_key")
        val DEEPSEEK_MODEL = stringPreferencesKey("deepseek_model")
        val CUSTOM_BASE_URL = stringPreferencesKey("custom_base_url")
        val CUSTOM_KEY = stringPreferencesKey("custom_api_key")
        val CUSTOM_MODEL = stringPreferencesKey("custom_model")
        val ASR_PROVIDER = stringPreferencesKey("asr_provider")
        val GROQ_KEY = stringPreferencesKey("groq_api_key")
        val EDGE_VOICE = stringPreferencesKey("edge_voice")
        val EDGE_RATE = stringPreferencesKey("edge_rate")
        val DEFAULT_SAVE_VIDEO = booleanPreferencesKey("default_save_video")
        val AUTO_TRANSLATE = booleanPreferencesKey("auto_translate")
        val PAUSE = booleanPreferencesKey("pause_on_word_tap")
        val RESUME = booleanPreferencesKey("resume_after_word_sheet")
        val MODE = stringPreferencesKey("default_subtitle_mode")
        val secrets = listOf(GEMINI_KEY, OPENAI_KEY, GROK_KEY, DEEPSEEK_KEY, CUSTOM_KEY, GROQ_KEY)
        fun models(provider: LlmProvider) = stringSetPreferencesKey("models_$provider")
    }

    internal object Upgrade : DataMigration<Preferences> {
        override suspend fun shouldMigrate(currentData: Preferences): Boolean =
            currentData[Keys.GEMINI_MODEL] == "gemini-2.5-flash" || Keys.secrets.any { key ->
                currentData[key]?.let { it.isNotEmpty() && !SecretCipher.isEncrypted(it) } == true
            }

        override suspend fun migrate(currentData: Preferences): Preferences =
            currentData.toMutablePreferences().apply {
                for (key in Keys.secrets) {
                    val raw = this[key] ?: continue
                    if (!SecretCipher.isEncrypted(raw)) this[key] = SecretCipher.encrypt(key.name, raw)
                }
                if (this[Keys.GEMINI_MODEL] == "gemini-2.5-flash") {
                    this[Keys.GEMINI_MODEL] = LlmProvider.GEMINI.defaultModel
                }
            }

        override suspend fun cleanUp() = Unit
    }

    // An invalidated key must not make other settings inaccessible. Preserve unreadable
    // ciphertext on unrelated edits so that a temporary Keystore failure is recoverable.
    private fun Preferences.secret(key: Preferences.Key<String>) =
        runCatching { SecretCipher.decrypt(key.name, this[key].orEmpty()) }.getOrDefault("")

    private fun decode(p: Preferences) = AppSettings(
            activeProvider = p[Keys.ACTIVE_PROVIDER]?.let {
                runCatching { LlmProvider.valueOf(it) }.getOrNull()
            } ?: LlmProvider.GEMINI,
            geminiApiKey = p.secret(Keys.GEMINI_KEY),
            geminiModel = p[Keys.GEMINI_MODEL] ?: LlmProvider.GEMINI.defaultModel,
            openaiApiKey = p.secret(Keys.OPENAI_KEY),
            openaiModel = p[Keys.OPENAI_MODEL] ?: LlmProvider.OPENAI.defaultModel,
            grokApiKey = p.secret(Keys.GROK_KEY),
            grokModel = p[Keys.GROK_MODEL] ?: LlmProvider.GROK.defaultModel,
            deepseekApiKey = p.secret(Keys.DEEPSEEK_KEY),
            deepseekModel = p[Keys.DEEPSEEK_MODEL] ?: LlmProvider.DEEPSEEK.defaultModel,
            customBaseUrl = p[Keys.CUSTOM_BASE_URL] ?: LlmProvider.CUSTOM.defaultBaseUrl,
            customApiKey = p.secret(Keys.CUSTOM_KEY),
            customModel = p[Keys.CUSTOM_MODEL] ?: LlmProvider.CUSTOM.defaultModel,
            asrProvider = p[Keys.ASR_PROVIDER]?.let {
                runCatching { AsrProvider.valueOf(it) }.getOrNull()
            } ?: AsrProvider.GEMINI_AUDIO,
            groqApiKey = p.secret(Keys.GROQ_KEY),
            edgeVoice = p[Keys.EDGE_VOICE] ?: EDGE_VOICE_OPTIONS.first().id,
            edgeRate = p[Keys.EDGE_RATE] ?: "+0%",
            defaultSaveVideo = p[Keys.DEFAULT_SAVE_VIDEO] ?: true,
            autoTranslateOnImport = p[Keys.AUTO_TRANSLATE] ?: true,
            pauseOnWordTap = p[Keys.PAUSE] ?: true,
            resumeAfterWordSheet = p[Keys.RESUME] ?: true,
            defaultSubtitleMode = SubtitleMode.entries.find { it.name == p[Keys.MODE] } ?: SubtitleMode.BILINGUAL,
            cachedModels = LlmProvider.entries.associateWith { p[Keys.models(it)].orEmpty().sorted() }
        )

    val settingsFlow: Flow<AppSettings> = context.dataStore.data.map(::decode).flowOn(Dispatchers.IO)

    suspend fun cacheModels(settings: AppSettings, ids: List<String>) {
        context.dataStore.edit { p ->
            val provider = settings.activeProvider
            if (provider != LlmProvider.CUSTOM || decode(p).currentCustomUrl() == settings.currentCustomUrl()) {
                p[Keys.models(provider)] = ids.filter { it.isNotBlank() }.toSet()
            }
        }
    }

    private fun AppSettings.currentCustomUrl() = customBaseUrl.trim().trimEnd('/')

    private val recentVideo = androidx.datastore.preferences.core.longPreferencesKey("last_video")
    val recentVideoId = context.dataStore.data.map { it[recentVideo] }
    suspend fun recordVideo(id: Long) {
        context.dataStore.edit { it[recentVideo] = id }
    }

    suspend fun getSettings(): AppSettings = settingsFlow.first()

    suspend fun updateSettings(transform: (AppSettings) -> AppSettings) {
        context.dataStore.edit { p ->
            val current = decode(p)
            val updated = transform(current)
            if (current.currentCustomUrl() != updated.currentCustomUrl()) p.remove(Keys.models(LlmProvider.CUSTOM))
            p[Keys.PAUSE] = updated.pauseOnWordTap
            p[Keys.RESUME] = updated.resumeAfterWordSheet
            p[Keys.MODE] = updated.defaultSubtitleMode.name
            p[Keys.ACTIVE_PROVIDER] = updated.activeProvider.name
            if (current.geminiApiKey != updated.geminiApiKey) {
                p[Keys.GEMINI_KEY] = SecretCipher.encrypt(Keys.GEMINI_KEY.name, updated.geminiApiKey)
            }
            p[Keys.GEMINI_MODEL] = updated.geminiModel
            if (current.openaiApiKey != updated.openaiApiKey) {
                p[Keys.OPENAI_KEY] = SecretCipher.encrypt(Keys.OPENAI_KEY.name, updated.openaiApiKey)
            }
            p[Keys.OPENAI_MODEL] = updated.openaiModel
            if (current.grokApiKey != updated.grokApiKey) {
                p[Keys.GROK_KEY] = SecretCipher.encrypt(Keys.GROK_KEY.name, updated.grokApiKey)
            }
            p[Keys.GROK_MODEL] = updated.grokModel
            if (current.deepseekApiKey != updated.deepseekApiKey) {
                p[Keys.DEEPSEEK_KEY] = SecretCipher.encrypt(Keys.DEEPSEEK_KEY.name, updated.deepseekApiKey)
            }
            p[Keys.DEEPSEEK_MODEL] = updated.deepseekModel
            p[Keys.CUSTOM_BASE_URL] = updated.customBaseUrl
            if (current.customApiKey != updated.customApiKey) {
                p[Keys.CUSTOM_KEY] = SecretCipher.encrypt(Keys.CUSTOM_KEY.name, updated.customApiKey)
            }
            p[Keys.CUSTOM_MODEL] = updated.customModel
            p[Keys.ASR_PROVIDER] = updated.asrProvider.name
            if (current.groqApiKey != updated.groqApiKey) {
                p[Keys.GROQ_KEY] = SecretCipher.encrypt(Keys.GROQ_KEY.name, updated.groqApiKey)
            }
            p[Keys.EDGE_VOICE] = updated.edgeVoice
            p[Keys.EDGE_RATE] = updated.edgeRate
            p[Keys.DEFAULT_SAVE_VIDEO] = updated.defaultSaveVideo
            p[Keys.AUTO_TRANSLATE] = updated.autoTranslateOnImport
        }
    }
}