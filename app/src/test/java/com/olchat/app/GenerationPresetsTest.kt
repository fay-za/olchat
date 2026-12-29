package com.olchat.app

import com.olchat.app.data.providers.AnthropicProvider
import com.olchat.app.data.providers.OllamaProvider
import com.olchat.app.data.providers.OpenAiProvider
import com.olchat.app.domain.model.AvoidRepetition
import com.olchat.app.domain.model.GenerationOverrides
import com.olchat.app.domain.model.GenerationResolver
import com.olchat.app.domain.model.GenerationSettings
import com.olchat.app.domain.model.ProviderCapabilities
import com.olchat.app.domain.model.RepetitionMode
import com.olchat.app.domain.model.ReplyLength
import com.olchat.app.domain.model.ResponseStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerationPresetsTest {

    @Test fun recommendedDefaultsMatchBalanced() {
        val s = GenerationSettings.RECOMMENDED
        assertEquals(ResponseStyle.BALANCED, s.style)
        assertEquals(0.8f, s.temperature, 0.0001f)
        assertEquals(0.9f, s.topP, 0.0001f)
        assertEquals(300, s.maxTokens)
        assertEquals(ReplyLength.MEDIUM, s.length)
        assertEquals(AvoidRepetition.OFF, s.avoidRepetition)
    }

    @Test fun stylePresetsHaveDocumentedValues() {
        assertEquals(0.5f, ResponseStyle.FOCUSED.temperature, 0.0001f)
        assertEquals(0.85f, ResponseStyle.FOCUSED.topP, 0.0001f)
        assertEquals(0.8f, ResponseStyle.BALANCED.temperature, 0.0001f)
        assertEquals(0.9f, ResponseStyle.BALANCED.topP, 0.0001f)
        assertEquals(1.0f, ResponseStyle.CREATIVE.temperature, 0.0001f)
        assertEquals(0.95f, ResponseStyle.CREATIVE.topP, 0.0001f)
        assertEquals(1.2f, ResponseStyle.WILD.temperature, 0.0001f)
        assertEquals(0.98f, ResponseStyle.WILD.topP, 0.0001f)
        assertEquals(listOf(ResponseStyle.FOCUSED, ResponseStyle.BALANCED, ResponseStyle.CREATIVE, ResponseStyle.WILD), ResponseStyle.presets)
        assertEquals(4, ResponseStyle.presets.size)
    }

    @Test fun replyLengthsMapToTokenBudgets() {
        assertEquals(150, ReplyLength.SHORT.maxTokens)
        assertEquals(300, ReplyLength.MEDIUM.maxTokens)
        assertEquals(600, ReplyLength.LONG.maxTokens)
        assertEquals(1000, ReplyLength.VERY_LONG.maxTokens)
    }

    @Test fun stylePresetsClampPerProvider() {
        // Anthropic has a smaller temperature range (0..1) and no repetition penalty.
        val anthropic = GenerationResolver.resolve(AnthropicProvider.CAPS, GenerationSettings.RECOMMENDED.withStyle(ResponseStyle.WILD))
        assertEquals(1.0f, anthropic.temperature, 0.0001f)
        assertEquals(ResponseStyle.CUSTOM, anthropic.style)
        assertNull(anthropic.repetitionPenalty)
        assertNull(anthropic.frequencyPenalty)
        assertNull(anthropic.presencePenalty)
        assertEquals(40, anthropic.topK)
        // Balanced fits inside 0..1 but its top-p stays, so the label stays Balanced.
        val balanced = GenerationResolver.resolve(AnthropicProvider.CAPS, GenerationSettings.RECOMMENDED)
        assertEquals(ResponseStyle.BALANCED, balanced.style)
        // OpenAI allows up to 2.0, so the wild preset fits and keeps its label.
        val openai = GenerationResolver.resolve(OpenAiProvider.capabilitiesFor("gpt-4o-mini"), GenerationSettings.RECOMMENDED.withStyle(ResponseStyle.WILD))
        assertEquals(1.2f, openai.temperature, 0.0001f)
        assertEquals(ResponseStyle.WILD, openai.style)
    }

    @Test fun avoidRepetitionMapsToEachProvidersRealMechanism() {
        val ollama = OllamaProvider.CAPS
        val high = GenerationSettings.RECOMMENDED.withAvoidRepetition(AvoidRepetition.HIGH, ollama)
        assertEquals(1.35f, high.repetitionPenalty!!, 0.0001f)
        assertNull(high.frequencyPenalty)
        assertNull(high.presencePenalty)
        val off = GenerationSettings.RECOMMENDED.withAvoidRepetition(AvoidRepetition.OFF, ollama)
        assertNull(off.repetitionPenalty)

        val gpt = OpenAiProvider.capabilitiesFor("gpt-4o")
        val medium = GenerationSettings.RECOMMENDED.withAvoidRepetition(AvoidRepetition.MEDIUM, gpt)
        assertEquals(0.6f, medium.frequencyPenalty!!, 0.0001f)
        assertEquals(0.4f, medium.presencePenalty!!, 0.0001f)
        assertNull(medium.repetitionPenalty)

        val claude = GenerationSettings.RECOMMENDED.withAvoidRepetition(AvoidRepetition.HIGH, AnthropicProvider.CAPS)
        assertNull(claude.repetitionPenalty); assertNull(claude.frequencyPenalty); assertNull(claude.presencePenalty)
        assertEquals(RepetitionMode.NONE, AnthropicProvider.CAPS.repetition)
    }

    @Test fun editingRawValueSwitchesPresetToCustom() {
        val s = GenerationSettings.RECOMMENDED.withStyle(ResponseStyle.CREATIVE)
        assertEquals(ResponseStyle.CUSTOM, s.withTemperature(0.7f).style)
        assertEquals(ResponseStyle.CUSTOM, s.withAvoidRepetition(AvoidRepetition.LOW, OllamaProvider.CAPS).withTemperature(0.3f).style)
        assertEquals(ResponseStyle.CUSTOM, s.withTopP(0.5f).style)
        assertEquals(ResponseStyle.CUSTOM, s.withMaxTokens(200).style)
        assertEquals(ResponseStyle.CUSTOM, s.withSeed(42).style)
        assertEquals(ResponseStyle.CUSTOM, s.withStopSequences(listOf("END")).style)
    }

    @Test fun beginnerLengthAndRepetitionKeepStyleLabel() {
        val caps = OllamaProvider.CAPS
        val s = GenerationSettings.RECOMMENDED.withStyle(ResponseStyle.CREATIVE)
            .withLength(ReplyLength.LONG, caps).withAvoidRepetition(AvoidRepetition.LOW, caps)
        assertEquals(ResponseStyle.CREATIVE, s.style)
        assertEquals(600, s.maxTokens)
        assertEquals(1.1f, s.repetitionPenalty!!, 0.0001f)
    }

    @Test fun creativitySliderMapsAcrossProviderRange() {
        val anth = GenerationSettings.RECOMMENDED.withCreativity(0.25f, AnthropicProvider.CAPS)
        assertEquals(0.25f, anth.temperature, 0.0001f)
        assertEquals(ResponseStyle.CUSTOM, anth.style)
        val gpt = GenerationSettings.RECOMMENDED.withCreativity(0.1f, OpenAiProvider.capabilitiesFor("gpt-4o"))
        assertEquals(0.2f, gpt.temperature, 0.0001f)
    }

    @Test fun reasoningModelsHideUnsupportedControls() {
        val o3 = OpenAiProvider.capabilitiesFor("o3-mini")
        assertFalse(o3.supportsTemperature); assertFalse(o3.supportsTopP)
        assertEquals(RepetitionMode.NONE, o3.repetition)
        val resolved = GenerationResolver.resolve(o3, GenerationSettings.RECOMMENDED.withAvoidRepetition(AvoidRepetition.HIGH, o3))
        assertNull(resolved.frequencyPenalty); assertNull(resolved.presencePenalty)
        assertTrue(OpenAiProvider.capabilitiesFor("gpt-4o").supportsTemperature)
        assertTrue(OpenAiProvider.capabilitiesFor("llama-3.3-70b").supportsTemperature)
    }

    @Test fun resolutionOrderIsProviderThenCharacterThenChat() {
        val caps = OpenAiProvider.capabilitiesFor("gpt-4o")
        val provider = GenerationSettings.RECOMMENDED.withStyle(ResponseStyle.CREATIVE)
        val character = GenerationOverrides(temperature = 0.4f, length = ReplyLength.SHORT, maxTokens = 150)
        val chat = GenerationOverrides.quick(ResponseStyle.FOCUSED, null)
        val resolved = GenerationResolver.resolve(caps, provider, character, chat)
        // chat overrides style and the values it carries
        assertEquals(ResponseStyle.FOCUSED, resolved.style)
        assertEquals(0.5f, resolved.temperature, 0.0001f)
        // character still supplies reply length and max tokens (chat did not override them)
        assertEquals(150, resolved.maxTokens)
        assertEquals(ReplyLength.SHORT, resolved.length)
    }

    @Test fun chatQuickOverrideCanBeEmptyAndInherit() {
        val caps = OpenAiProvider.capabilitiesFor("gpt-4o")
        val provider = GenerationSettings.RECOMMENDED.withStyle(ResponseStyle.CREATIVE)
        val resolved = GenerationResolver.resolve(caps, provider, null, GenerationOverrides.EMPTY)
        assertEquals(ResponseStyle.CREATIVE, resolved.style)
        assertEquals(1.0f, resolved.temperature, 0.0001f)
        val quick = GenerationOverrides.quick(null, ReplyLength.LONG)
        val resolved2 = GenerationResolver.resolve(caps, provider, null, quick)
        assertEquals(ResponseStyle.CREATIVE, resolved2.style)
        assertEquals(600, resolved2.maxTokens)
        assertEquals(ReplyLength.LONG, resolved2.length)
    }

    @Test fun maxTokensAreClampedAndPresetTruthful() {
        val tiny = ProviderCapabilities(maxTokens = com.olchat.app.domain.model.IntRangeSpec(1, 200))
        val resolved = GenerationResolver.resolve(tiny, GenerationSettings.RECOMMENDED.withLength(ReplyLength.LONG, tiny))
        assertEquals(200, resolved.maxTokens)
        val full = GenerationOverrides.of(GenerationSettings.RECOMMENDED.copy(style = ResponseStyle.CUSTOM))
        assertNotNull(GenerationResolver.resolve(OllamaProvider.CAPS, null, full, null).style)
    }
}
