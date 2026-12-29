package com.olchat.app.data.repository

import com.olchat.app.data.db.AppDatabase
import com.olchat.app.data.db.ChatEntity
import com.olchat.app.data.db.CharacterEntity
import com.olchat.app.data.db.ProviderConfigEntity
import com.olchat.app.data.providers.CleartextPolicy
import com.olchat.app.data.providers.ProviderFactory
import com.olchat.app.data.providers.ProviderUrls
import com.olchat.app.data.security.KeystoreSecretStore
import com.olchat.app.data.security.SecretStore
import com.olchat.app.data.settings.AppSettings
import com.olchat.app.data.settings.SettingsRepository
import com.olchat.app.domain.model.GenerationOverrides
import com.olchat.app.domain.model.GenerationResolver
import com.olchat.app.domain.model.GenerationSettings
import com.olchat.app.domain.model.ProviderCapabilities
import com.olchat.app.domain.model.ProviderType
import com.olchat.app.domain.provider.ProviderError
import com.olchat.app.domain.provider.ProviderException
import com.olchat.app.domain.util.AppClock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** Everything the chat engine needs to call a provider, after applying the chat > character > global priority. */
data class ResolvedProvider(
    val config: ProviderConfigEntity,
    val model: String,
    val apiKey: String?,
    val capabilities: ProviderCapabilities,
    val settings: GenerationSettings,
    val contextLength: Int,
) {
    val baseUrl: String get() = defaultBaseFor(config.type, config.baseUrl)
}

fun defaultBaseFor(type: ProviderType, entered: String): String = when (type) {
    ProviderType.OLLAMA -> ProviderUrls.normalize(entered, "http://localhost:11434")
    ProviderType.OPENAI -> ProviderUrls.normalize(entered, "https://api.openai.com/v1", "https://")
    ProviderType.ANTHROPIC -> ProviderUrls.normalize(entered, "https://api.anthropic.com", "https://")
    ProviderType.OPENAI_COMPATIBLE -> ProviderUrls.normalize(entered, "")
}

object ProviderHints {
    /** Where to get a key, shown in the Add-provider flow. */
    fun keyHint(type: ProviderType): String? = when (type) {
        ProviderType.OPENAI -> "Create a secret key at platform.openai.com → API keys, then paste it here. Usage is billed by OpenAI."
        ProviderType.ANTHROPIC -> "Create a key at console.anthropic.com → API keys, then paste it here. Usage is billed by Anthropic."
        ProviderType.OLLAMA -> null
        ProviderType.OPENAI_COMPATIBLE -> "Paste the key from your provider's dashboard if it needs one (OpenRouter, Groq and Together call it an API key; LM Studio and llama.cpp usually need none)."
    }

    fun baseUrlHint(type: ProviderType): String? = when (type) {
        ProviderType.OLLAMA -> "Enter the address of the computer or server running Ollama. A phone can't use \"localhost\" — use your computer's LAN address, e.g. http://192.168.1.20:11434 (emulator: http://10.0.2.2:11434)."
        ProviderType.OPENAI_COMPATIBLE -> "Base URL of your endpoint, usually ending in /v1 — e.g. https://openrouter.ai/api/v1, http://192.168.1.20:1234/v1 (LM Studio) or http://192.168.1.20:8080/v1 (llama.cpp)."
        else -> null
    }

    fun showBaseUrl(type: ProviderType): Boolean = type == ProviderType.OLLAMA || type == ProviderType.OPENAI_COMPATIBLE

    /** Visible warning when the entered address would travel unencrypted over the local network. */
    fun cleartextWarning(type: ProviderType, baseUrl: String): String? {
        val url = defaultBaseFor(type, baseUrl)
        if (!url.startsWith("http://", true)) return null
        return if (CleartextPolicy.isAllowed(url)) "This address uses plain http:// without encryption. That is only allowed on your own local network — anyone on the same network could see the traffic. Use https:// if your server supports it."
        else "Plain http:// is only allowed for local network addresses (like 192.168.x.x or 10.x.x.x). Use https:// for public servers."
    }

    fun isCleartextLocal(type: ProviderType, baseUrl: String): Boolean {
        val url = defaultBaseFor(type, baseUrl)
        return url.startsWith("http://", true) && CleartextPolicy.isAllowed(url)
    }
}

@Singleton
class ProviderConfigRepository @Inject constructor(
    private val db: AppDatabase,
    private val secretStore: SecretStore,
    private val factory: ProviderFactory,
    private val settings: SettingsRepository,
    private val clock: AppClock,
) {
    fun observeAll(): Flow<List<ProviderConfigEntity>> = db.providerConfigs().observeAll()
    fun observe(id: String): Flow<ProviderConfigEntity?> = db.providerConfigs().observe(id)
    suspend fun get(id: String?): ProviderConfigEntity? = id?.let { db.providerConfigs().get(it) }
    suspend fun allActive(): List<ProviderConfigEntity> = db.providerConfigs().getAll().filter { !it.deleted }
    fun newId(): String = UUID.randomUUID().toString()

    fun apiKey(configId: String): String? = secretStore.get(KeystoreSecretStore.providerKey(configId))
    fun hasApiKey(configId: String): Boolean = !apiKey(configId).isNullOrBlank()

    suspend fun save(config: ProviderConfigEntity): ProviderConfigEntity {
        val now = clock.now()
        val existing = db.providerConfigs().get(config.id)
        val saved = config.copy(
            displayName = config.displayName.trim().ifEmpty { config.type.label },
            baseUrl = if (ProviderHints.showBaseUrl(config.type)) config.baseUrl.trim() else "",
            model = config.model.trim(),
            createdAt = existing?.createdAt ?: now, updatedAt = now, deleted = false,
        )
        db.providerConfigs().upsert(saved)
        return saved
    }

    suspend fun setApiKey(configId: String, key: String?) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        if (key.isNullOrBlank()) secretStore.remove(KeystoreSecretStore.providerKey(configId))
        else secretStore.put(KeystoreSecretStore.providerKey(configId), key.trim())
    }

    suspend fun delete(configId: String) {
        val config = db.providerConfigs().get(configId) ?: return
        db.providerConfigs().softDelete(configId, clock.now())
        secretStore.remove(KeystoreSecretStore.providerKey(configId))
        // Clear references so no character/chat/global default points at a deleted config.
        val now = clock.now()
        db.characters().getAll().filter { it.defaultProviderConfigId == configId && !it.deleted }.forEach { db.characters().upsert(it.copy(defaultProviderConfigId = null, updatedAt = now)) }
        db.chats().getAll().filter { it.providerConfigId == configId && !it.deleted }.forEach { db.chats().upsert(it.copy(providerConfigId = null, updatedAt = now)) }
        val s = settings.current()
        if (s.defaultProviderConfigId == configId) {
            val next = allActive().firstOrNull()?.id
            settings.setDefaultProviderConfigId(next)
        }
    }

    suspend fun setDefault(configId: String?) = settings.setDefaultProviderConfigId(configId)

    /** Test connection / list models never log the key and map every failure to a plain-language error. */
    suspend fun testConnection(type: ProviderType, baseUrl: String, apiKey: String?): Result<Unit> =
        runCatching {
            if (ProviderHints.showBaseUrl(type) && baseUrl.isBlank()) {
                throw ProviderException(ProviderError(com.olchat.app.domain.provider.ProviderErrorKind.BAD_REQUEST, "Enter the server address first."))
            }
            factory.get(type).testConnection(defaultBaseFor(type, baseUrl), apiKey)
        }.recoverCatching { throw it.asProviderException() }

    suspend fun listModels(type: ProviderType, baseUrl: String, apiKey: String?): Result<List<String>> =
        runCatching { factory.get(type).listModels(defaultBaseFor(type, baseUrl), apiKey) }.recoverCatching { throw it.asProviderException() }

    private fun Throwable.asProviderException(): Throwable = if (this is ProviderException) this else ProviderException(com.olchat.app.data.providers.ProviderErrors.fromThrowable(this))

    suspend fun capabilities(config: ProviderConfigEntity, model: String? = null): ProviderCapabilities = factory.get(config.type).capabilities(model ?: config.model)

    /** Effective generation settings for a provider config with no character/chat overrides. */
    suspend fun resolvedSettings(config: ProviderConfigEntity, model: String? = null, character: GenerationOverrides? = null, chat: GenerationOverrides? = null): GenerationSettings =
        GenerationResolver.resolve(capabilities(config, model), config.generationSettings, character, chat)

    /**
     * Priority: chat override, then character override, then global default. Model-only overrides still apply
     * on top of the config chosen by the layer below.
     */
    suspend fun resolveFor(chat: ChatEntity?, character: CharacterEntity?, appSettings: AppSettings): ResolvedProvider? {
        val configs = allActive().associateBy { it.id }
        val chatConfig = chat?.providerConfigId?.let { configs[it] }
        val charConfig = character?.defaultProviderConfigId?.let { configs[it] }
        val globalConfig = appSettings.defaultProviderConfigId?.let { configs[it] } ?: configs.values.firstOrNull { c -> c.model.isNotBlank() }
        val chosen: ProviderConfigEntity
        val model: String
        when {
            chatConfig != null -> {
                chosen = chatConfig
                model = chat?.model?.takeIf { it.isNotBlank() } ?: chosen.model
            }
            charConfig != null -> {
                chosen = charConfig
                model = chat?.model?.takeIf { it.isNotBlank() } ?: character?.model?.takeIf { it.isNotBlank() } ?: chosen.model
            }
            else -> {
                chosen = globalConfig ?: return null
                model = chat?.model?.takeIf { it.isNotBlank() } ?: character?.model?.takeIf { it.isNotBlank() } ?: chosen.model
            }
        }
        if (model.isBlank()) return null
        val caps = factory.get(chosen.type).capabilities(model)
        return ResolvedProvider(
            config = chosen, model = model, apiKey = apiKey(chosen.id), capabilities = caps,
            settings = GenerationResolver.resolve(caps, chosen.generationSettings, character?.generationOverrides, chat?.generationOverrides),
            contextLength = chosen.contextLength ?: caps.contextLength,
        )
    }

    suspend fun currentSettings(): AppSettings = settings.settings.first()
}
