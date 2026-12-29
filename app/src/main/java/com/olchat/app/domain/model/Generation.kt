package com.olchat.app.domain.model

import kotlinx.serialization.Serializable

@Serializable
data class FloatRange(val min: Float, val max: Float) {
    fun clamp(v: Float): Float = v.coerceIn(min, max)
}

@Serializable
data class IntRangeSpec(val min: Int, val max: Int) {
    fun clamp(v: Int): Int = v.coerceIn(min, max)
}

@Serializable
enum class ProviderType(val label: String) {
    OLLAMA("Ollama"), OPENAI("OpenAI"), ANTHROPIC("Anthropic (Claude)"), OPENAI_COMPATIBLE("OpenAI-compatible endpoint"),
}

@Serializable
enum class RepetitionMode { NONE, REPEAT_PENALTY, FREQUENCY_PRESENCE }

/**
 * What a provider (and optionally a specific model) supports. The generation UI is driven entirely
 * by this object, so it never shows a control that the provider would ignore.
 */
@Serializable
data class ProviderCapabilities(
    val temperature: FloatRange = FloatRange(0f, 2f),
    val topP: FloatRange = FloatRange(0f, 1f),
    val topK: IntRangeSpec? = null,
    val repetition: RepetitionMode = RepetitionMode.NONE,
    val repeatPenalty: FloatRange = FloatRange(0.5f, 2f),
    val frequencyPenalty: FloatRange = FloatRange(-2f, 2f),
    val presencePenalty: FloatRange = FloatRange(-2f, 2f),
    val maxTokens: IntRangeSpec = IntRangeSpec(1, 16384),
    val supportsStopSequences: Boolean = true,
    val supportsSeed: Boolean = true,
    val supportsTemperature: Boolean = true,
    val supportsTopP: Boolean = true,
    val contextLength: Int = 8192,
)

@Serializable
enum class ResponseStyle(
    val label: String,
    val description: String,
    val temperature: Float,
    val topP: Float,
) {
    FOCUSED("Focused and consistent", "Stays steady and on-track, with fewer surprises.", 0.5f, 0.85f),
    BALANCED("Balanced (recommended)", "A natural mix of consistency and variety for roleplay and character chat.", 0.8f, 0.9f),
    CREATIVE("Creative", "More variety in wording and ideas.", 1.0f, 0.95f),
    WILD("Very creative / wild", "Lots of variety; replies may wander or get silly.", 1.2f, 0.98f),
    CUSTOM("Custom", "You changed the advanced settings yourself.", 0.8f, 0.9f);

    companion object {
        val presets = listOf(FOCUSED, BALANCED, CREATIVE, WILD)
    }
}

@Serializable
enum class ReplyLength(val label: String, val description: String, val maxTokens: Int, val approxWords: String) {
    SHORT("Short", "A few sentences.", 150, "about 60 words"),
    MEDIUM("Medium", "A solid paragraph, good for most replies.", 300, "about 130 words"),
    LONG("Long", "A long paragraph with room to breathe.", 600, "about 260 words"),
    VERY_LONG("Very long", "A detailed, multi-paragraph reply.", 1000, "about 450 words"),
}

@Serializable
enum class AvoidRepetition(val label: String, val repeatPenalty: Float, val frequencyPenalty: Float, val presencePenalty: Float) {
    OFF("Off", 1.0f, 0.0f, 0.0f),
    LOW("Low", 1.1f, 0.3f, 0.2f),
    MEDIUM("Medium", 1.2f, 0.6f, 0.4f),
    HIGH("High", 1.35f, 1.0f, 0.7f),
}

@Serializable
data class GenerationSettings(
    val style: ResponseStyle = ResponseStyle.BALANCED,
    val temperature: Float = 0.8f,
    val topP: Float = 0.9f,
    val topK: Int? = null,
    val repetitionPenalty: Float? = null,
    val frequencyPenalty: Float? = null,
    val presencePenalty: Float? = null,
    val avoidRepetition: AvoidRepetition = AvoidRepetition.OFF,
    val length: ReplyLength = ReplyLength.MEDIUM,
    val maxTokens: Int = 300,
    val stopSequences: List<String> = emptyList(),
    val seed: Int? = null,
) {
    fun withStyle(newStyle: ResponseStyle): GenerationSettings =
        copy(style = newStyle, temperature = newStyle.temperature, topP = newStyle.topP)

    /** Creativity slider: 0 = predictable, 1 = surprising. */
    fun withCreativity(fraction: Float, caps: ProviderCapabilities): GenerationSettings =
        copy(temperature = caps.temperature.min + fraction.coerceIn(0f, 1f) * (caps.temperature.max - caps.temperature.min), style = ResponseStyle.CUSTOM)

    fun withTemperature(v: Float) = copy(temperature = v, style = ResponseStyle.CUSTOM)
    fun withTopP(v: Float) = copy(topP = v, style = ResponseStyle.CUSTOM)
    fun withTopK(v: Int?) = copy(topK = v, style = ResponseStyle.CUSTOM)
    fun withMaxTokens(v: Int) = copy(maxTokens = v, style = ResponseStyle.CUSTOM)
    fun withStopSequences(v: List<String>) = copy(stopSequences = v, style = ResponseStyle.CUSTOM)
    fun withSeed(v: Int?) = copy(seed = v, style = ResponseStyle.CUSTOM)

    fun withAvoidRepetition(mode: AvoidRepetition, caps: ProviderCapabilities): GenerationSettings = when (caps.repetition) {
        RepetitionMode.REPEAT_PENALTY -> copy(avoidRepetition = mode, repetitionPenalty = mode.repeatPenalty.takeIf { it != 1.0f }, frequencyPenalty = null, presencePenalty = null)
        RepetitionMode.FREQUENCY_PRESENCE -> copy(
            avoidRepetition = mode,
            frequencyPenalty = mode.frequencyPenalty.takeIf { it != 0f },
            presencePenalty = mode.presencePenalty.takeIf { it != 0f },
            repetitionPenalty = null,
        )
        RepetitionMode.NONE -> copy(avoidRepetition = mode, repetitionPenalty = null, frequencyPenalty = null, presencePenalty = null)
    }

    fun withLength(length: ReplyLength, caps: ProviderCapabilities): GenerationSettings =
        copy(length = length, maxTokens = caps.maxTokens.clamp(length.maxTokens))

    fun withRepetitionPenalty(v: Float?) = copy(repetitionPenalty = v, style = ResponseStyle.CUSTOM)
    fun withFrequencyPenalty(v: Float?) = copy(frequencyPenalty = v, style = ResponseStyle.CUSTOM)
    fun withPresencePenalty(v: Float?) = copy(presencePenalty = v, style = ResponseStyle.CUSTOM)

    companion object {
        val RECOMMENDED = GenerationSettings()
    }
}

/** Nullable snapshot used for character and chat overrides; null fields inherit from the layer below. */
@Serializable
data class GenerationOverrides(
    val style: ResponseStyle? = null,
    val temperature: Float? = null,
    val topP: Float? = null,
    val topK: Int? = null,
    val repetitionPenalty: Float? = null,
    val frequencyPenalty: Float? = null,
    val presencePenalty: Float? = null,
    val avoidRepetition: AvoidRepetition? = null,
    val length: ReplyLength? = null,
    val maxTokens: Int? = null,
    val stopSequences: List<String>? = null,
    val seed: Int? = null,
) {
    fun isEmpty(): Boolean = this == EMPTY

    fun applyTo(base: GenerationSettings): GenerationSettings = GenerationSettings(
        style = style ?: base.style,
        temperature = temperature ?: base.temperature,
        topP = topP ?: base.topP,
        topK = topK ?: base.topK,
        repetitionPenalty = repetitionPenalty ?: base.repetitionPenalty,
        frequencyPenalty = frequencyPenalty ?: base.frequencyPenalty,
        presencePenalty = presencePenalty ?: base.presencePenalty,
        avoidRepetition = avoidRepetition ?: base.avoidRepetition,
        length = length ?: base.length,
        maxTokens = maxTokens ?: base.maxTokens,
        stopSequences = stopSequences ?: base.stopSequences,
        seed = seed ?: base.seed,
    )

    companion object {
        val EMPTY = GenerationOverrides()

        /** Full override snapshot (character editor "override generation settings"). */
        fun of(s: GenerationSettings) = GenerationOverrides(
            style = s.style, temperature = s.temperature, topP = s.topP, topK = s.topK,
            repetitionPenalty = s.repetitionPenalty, frequencyPenalty = s.frequencyPenalty, presencePenalty = s.presencePenalty,
            avoidRepetition = s.avoidRepetition, length = s.length, maxTokens = s.maxTokens,
            stopSequences = s.stopSequences, seed = s.seed,
        )

        /** In-chat quick sheet: only response style and reply length are overridden. */
        fun quick(style: ResponseStyle?, length: ReplyLength?): GenerationOverrides = GenerationOverrides(
            style = style,
            temperature = style?.temperature,
            topP = style?.topP,
            length = length,
            maxTokens = length?.maxTokens,
        )
    }
}

/** Resolution order: Balanced defaults, provider config, character override, chat override; then clamp to capabilities. */
object GenerationResolver {
    fun resolve(
        caps: ProviderCapabilities,
        provider: GenerationSettings? = null,
        character: GenerationOverrides? = null,
        chat: GenerationOverrides? = null,
    ): GenerationSettings {
        var s = provider ?: GenerationSettings.RECOMMENDED
        if (character != null && !character.isEmpty()) s = character.applyTo(s)
        if (chat != null && !chat.isEmpty()) s = chat.applyTo(s)
        return s.clamped(caps)
    }

    fun clamp(s: GenerationSettings, caps: ProviderCapabilities): GenerationSettings = s.clamped(caps)

    private fun GenerationSettings.clamped(caps: ProviderCapabilities): GenerationSettings {
        val t = if (caps.supportsTemperature) caps.temperature.clamp(temperature) else temperature
        val p = if (caps.supportsTopP) caps.topP.clamp(topP) else topP
        val k = if (caps.topK != null) caps.topK.clamp(topK ?: 40) else null
        val (rep, freq, pres) = when (caps.repetition) {
            RepetitionMode.REPEAT_PENALTY -> Triple(repetitionPenalty?.let { caps.repeatPenalty.clamp(it) }, null, null)
            RepetitionMode.FREQUENCY_PRESENCE -> Triple(
                null,
                frequencyPenalty?.let { caps.frequencyPenalty.clamp(it) },
                presencePenalty?.let { caps.presencePenalty.clamp(it) },
            )
            RepetitionMode.NONE -> Triple(null, null, null)
        }
        val tokens = caps.maxTokens.clamp(maxTokens)
        // A preset label must stay truthful: if clamping or overrides moved temp/top-p away from the preset, it is Custom.
        val presetMoved = style != ResponseStyle.CUSTOM &&
            (kotlin.math.abs(t - style.temperature) > 0.001f || kotlin.math.abs(p - style.topP) > 0.001f || tokens != length.maxTokens.coerceIn(caps.maxTokens.min, caps.maxTokens.max))
        return copy(
            style = if (presetMoved) ResponseStyle.CUSTOM else style,
            temperature = t, topP = p, topK = k,
            repetitionPenalty = rep, frequencyPenalty = freq, presencePenalty = pres,
            maxTokens = tokens,
        )
    }
}
