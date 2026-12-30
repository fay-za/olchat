package com.olchat.app

import com.olchat.app.domain.character.CharacterTranslation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CharacterTranslationTest {
    private val source = CharacterTranslation.Source(
        name = "Mira", tagline = "Lighthouse keeper", description = "A keeper.", personality = "Warm.",
        scenarioText = "Stormy night.", greeting = "*Mira looks up.* \"You are late.\"", exampleDialogue = "{{user}}: Hi",
        category = "Drama", tags = listOf("slow burn", "mystery"),
    )

    @Test fun promptAsksForJsonInTargetLanguageAndKeepsFields() {
        assertEquals("Russian", CharacterTranslation.languageName("ru"))
        val messages = CharacterTranslation.prompt(source, "fr")
        assertEquals(2, messages.size)
        assertTrue(messages[0].content.contains("French"))
        assertTrue(messages[0].content.contains("{{char}}"))
        assertTrue(messages[1].content.contains("\"name\":\"Mira\""))
        assertTrue(messages[1].content.contains("\"tags\":[\"slow burn\",\"mystery\"]"))
    }

    @Test fun parseAcceptsFencedJsonAndFallsBackToOriginalFields() {
        val reply = "```json\n{\"name\":\"Мира\",\"tagline\":\"Смотритель маяка\",\"description\":\"Смотрительница.\",\"personality\":\"\",\"greeting\":\"*Мира поднимает взгляд.* «Ты опоздал.»\",\"category\":\"Драма\",\"tags\":[\"медленное развитие\"]}\n```"
        val out = CharacterTranslation.parse(reply, source)
        assertEquals("Мира", out.name)
        assertEquals("Смотритель маяка", out.tagline)
        assertEquals("Warm.", out.personality) // blank translation keeps the original
        assertEquals("Stormy night.", out.scenarioText) // missing key keeps the original
        assertEquals(listOf("медленное развитие"), out.tags)
    }

    @Test fun parseRejectsAnswersWithoutJson() {
        assertThrows(IllegalArgumentException::class.java) { CharacterTranslation.parse("Sorry, I cannot do that.", source) }
        assertThrows(IllegalArgumentException::class.java) { CharacterTranslation.parse("", source) }
    }
}
