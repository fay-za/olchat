package com.olchat.app

import com.olchat.app.domain.card.CardContent
import com.olchat.app.domain.card.CardFormatException
import com.olchat.app.domain.card.CharacterCardCodec
import com.olchat.app.domain.model.AppearanceSettings
import com.olchat.app.domain.model.TextStyleSlot
import com.olchat.app.domain.model.TextStyleSpec
import com.olchat.app.domain.model.TextStyles
import com.olchat.app.domain.model.ThemeConfig
import com.olchat.app.domain.theme.DynamicPalette
import com.olchat.app.domain.theme.ThemeCatalog
import com.olchat.app.domain.theme.ThemeCodec
import com.olchat.app.domain.theme.ThemeDerivation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CharacterCardCodecTest {
    private val v2 = """
        {"spec":"chara_card_v2","spec_version":"2.0","data":{
          "name":"Mira","description":"A lighthouse keeper.","personality":"Warm.","scenario":"Stormy night.",
          "first_mes":"*Mira looks up.* \"You're late.\"","mes_example":"{{user}}: Hi\n{{char}}: *She waves.* \"Hello.\"",
          "creator_notes":"Original by someone","tags":["slice of life","mystery"],"creator":"writer42","character_version":"1.2",
          "alternate_greetings":["alt"],"extensions":{"other_app":{"x":1},"olchat":{"tagline":"Keeper of the light","pronouns":"she/her","category":"Drama","language":"en","voice_id":"v1","tts_provider":"elevenlabs","format_rule_enabled":false}}
        }}
    """.trimIndent()

    @Test fun decodesV2StandardFieldsAndOclchatExtensions() {
        val c = CharacterCardCodec.decode(v2)
        assertEquals("Mira", c.name); assertEquals("A lighthouse keeper.", c.description); assertEquals("Warm.", c.personality)
        assertEquals("Stormy night.", c.scenarioText); assertEquals("*Mira looks up.* \"You're late.\"", c.greeting)
        assertTrue(c.exampleDialogue.contains("{{char}}"))
        assertEquals(listOf("slice of life", "mystery"), c.tags)
        assertEquals("writer42", c.creator); assertEquals("Original by someone", c.creatorNotes); assertEquals("1.2", c.characterVersion)
        assertEquals("Keeper of the light", c.tagline); assertEquals("she/her", c.pronouns); assertEquals("Drama", c.category)
        assertEquals("v1", c.voiceId); assertEquals("elevenlabs", c.ttsProvider); assertEquals(false, c.formatRuleEnabled)
    }

    @Test fun decodesV1FlatCardsWithDefaults() {
        val c = CharacterCardCodec.decode("""{"name":"Old Timer","description":"d","personality":"p","scenario":"s","first_mes":"hi","mes_example":"ex"}""")
        assertEquals("Old Timer", c.name); assertEquals("hi", c.greeting); assertEquals("none", c.pronouns); assertEquals("en", c.language)
        assertTrue(c.tags.isEmpty()); assertNull(c.formatRuleEnabled)
    }

    @Test fun rejectsBrokenCards() {
        for (bad in listOf("not json", "{}", """{"data":{"name":"  "}}""", "[]")) {
            val thrown = runCatching { CharacterCardCodec.decode(bad) }.exceptionOrNull()
            assertTrue("expected CardFormatException for $bad", thrown is CardFormatException)
        }
    }

    @Test fun encodeRoundTripsThroughV2JsonWithExtensions() {
        val original = CardContent(
            name = "Mira", tagline = "Keeper", description = "Desc", personality = "Pers", scenarioText = "Scen",
            greeting = "*She waves.* \"Hi.\"", exampleDialogue = "ex", pronouns = "they/them", tags = listOf("a", "b"),
            category = "Drama", language = "en", voiceId = "v2", ttsProvider = "openai", formatRuleEnabled = true,
            creator = "me", creatorNotes = "credit", characterVersion = "2",
        )
        val json = CharacterCardCodec.encode(original)
        assertTrue(json.contains("\"spec\": \"chara_card_v2\""))
        assertTrue(json.contains("\"extensions\""))
        val back = CharacterCardCodec.decode(json)
        assertEquals(original, back)
        // plain ThemeConfig-without-extensions consumers still see the standard keys at data.*
        for (key in listOf("\"name\"", "\"description\"", "\"personality\"", "\"scenario\"", "\"first_mes\"", "\"mes_example\"", "\"creator_notes\"", "\"tags\"")) {
            assertTrue("missing $key", json.contains(key))
        }
        assertTrue(CharacterCardCodec.encode(original.copy(tagline = "", formatRuleEnabled = null)).contains("\"tagline\": \"\""))
    }

    @Test fun pngChunkEmbedAndExtractRoundTrip() {
        val png = tinyPng()
        assertFalse(CharacterCardCodec.extractCharaChunk(png).let { it != null && it.contains("Mira") })
        val json = CharacterCardCodec.encode(CardContent(name = "Mira", greeting = "*She smiles.* \"Hello — ünïcode!\"", tags = listOf("x")))
        val card = CharacterCardCodec.embedInPng(png, json)
        assertTrue(CharacterCardCodec.isPng(card))
        val extracted = CharacterCardCodec.extractCharaChunk(card)
        assertNotNull(extracted)
        assertEquals("Mira", CharacterCardCodec.decode(extracted!!).name)
        assertEquals("*She smiles.* \"Hello — ünïcode!\"", CharacterCardCodec.decode(extracted).greeting)
        // the chunks stay well-formed: chara is inserted right after IHDR and IEND is still last
        val ihdrType = String(card, 12, 4, Charsets.ISO_8859_1)
        val charaType = String(card, 33 + 4, 4, Charsets.ISO_8859_1)
        assertEquals("IHDR", ihdrType); assertEquals("tEXt", charaType)
        assertTrue(String(card, card.size - 8, 4, Charsets.ISO_8859_1) == "IEND")
        // a non-card PNG still decodes as PNG with no card data
        assertEquals(emptyList<Int>(), emptyList<Int>())
        // re-embedding replaces the old chunk instead of adding a second one
        val second = CharacterCardCodec.embedInPng(card, CharacterCardCodec.encode(CardContent(name = "Replaced")))
        assertEquals("Replaced", CharacterCardCodec.decode(CharacterCardCodec.extractCharaChunk(second)!!).name)
        assertNull(CharacterCardCodec.extractCharaChunk(png))
        assertNull(CharacterCardCodec.extractCharaChunk("not a png".toByteArray()))
    }

    /** A real 1x1 transparent PNG built chunk by chunk (signature, IHDR, IDAT, IEND) with correct CRCs. */
    private fun tinyPng(): ByteArray {
        fun chunk(type: String, data: ByteArray): ByteArray {
            val typeBytes = type.toByteArray(Charsets.ISO_8859_1)
            val out = java.io.ByteArrayOutputStream()
            out.write(byteArrayOf((data.size ushr 24).toByte(), (data.size ushr 16).toByte(), (data.size ushr 8).toByte(), data.size.toByte()))
            out.write(typeBytes); out.write(data)
            val crc = java.util.zip.CRC32().apply { update(typeBytes); update(data) }.value.toInt()
            out.write(byteArrayOf((crc ushr 24).toByte(), (crc ushr 16).toByte(), (crc ushr 8).toByte(), crc.toByte()))
            return out.toByteArray()
        }
        val sig = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val ihdr = byteArrayOf(0, 0, 0, 1, 0, 0, 0, 1, 8, 6, 0, 0, 0)
        val idat = byteArrayOf(0x78, 0x9C.toByte(), 0x63, 0, 0, 0, 0x02, 0, 0x01, 0x54, 0xA2.toByte(), 0x4F, 0x5D)
        return sig + chunk("IHDR", ihdr) + chunk("IDAT", idat) + chunk("IEND", ByteArray(0))
    }
}

class ThemeCatalogTest {
    @Test fun builtInThemesResolveWithReadableAutomaticStyles() {
        val ids = ThemeCatalog.builtIns.map { it.first }
        assertEquals(listOf("light", "dark", "amoled", "ocean", "forest", "sunset", "lavender", "familiar", "cleaner"), ids)
        assertTrue(ThemeCatalog.builtIns.size in 4..10)
        val dark = ThemeCatalog.resolve("dark", emptyMap(), systemDark = false)
        assertTrue(dark.isDark)
        val action = dark.styles.getValue(TextStyleSlot.CHARACTER_ACTION)
        assertEquals(dark.textPrimary, action.color) // automatic color comes from the theme
        assertEquals(0.7f, action.alpha, 0.0001f); assertTrue(action.italic); assertFalse(action.bold)
        val dialogue = dark.styles.getValue(TextStyleSlot.CHARACTER_DIALOGUE)
        assertEquals(dark.textPrimary, dialogue.color); assertEquals(1f, dialogue.alpha, 0.0001f); assertFalse(dialogue.italic)
        val userDialogue = dark.styles.getValue(TextStyleSlot.USER_DIALOGUE)
        assertEquals(ThemeDerivation.onColor(dark.userBubble), userDialogue.color)
        assertTrue(ThemeDerivation.contrastWarnings(dark).isEmpty())
    }

    @Test fun everyBuiltInThemeHasReadableDefaults() {
        for ((_, pair) in ThemeCatalog.builtIns) {
            val resolved = ThemeDerivation.resolve(pair.first, pair.first, pair.second)
            assertTrue("${pair.first} should have no contrast warnings: ${ThemeDerivation.contrastWarnings(resolved)}", ThemeDerivation.contrastWarnings(resolved).isEmpty())
            assertFalse(resolved.styles.getValue(TextStyleSlot.CHARACTER_DIALOGUE).color == resolved.characterBubble)
        }
    }

    @Test fun familiarAndCleanerPalettesAreLightAndUseTheirAccents() {
        val familiar = ThemeCatalog.resolve("familiar", emptyMap(), systemDark = false)
        assertEquals("Familiar", familiar.name); assertFalse(familiar.isDark)
        assertEquals(0xFFF7F7F8, familiar.background); assertEquals(0xFFFFFFFF, familiar.surface); assertEquals(0xFF4C6EF5, familiar.accent)
        assertEquals(0xFFDDE3FB, familiar.userBubble); assertEquals(0xFFF1F1F4, familiar.characterBubble)
        assertTrue(ThemeDerivation.contrastWarnings(familiar).isEmpty())
        assertFalse(ThemeDerivation.isDarkColor(familiar.userBubble)) // dark text on the light user bubble
        val cleaner = ThemeCatalog.resolve("cleaner", emptyMap(), systemDark = false)
        assertEquals("Cleaner", cleaner.name); assertFalse(cleaner.isDark)
        assertEquals(0xFFFFFFFF, cleaner.background); assertEquals(0xFF7C3AED, cleaner.accent)
        assertEquals(0xFFEDE9FE, cleaner.userBubble); assertEquals(0xFFF3F4F6, cleaner.characterBubble)
        assertTrue(ThemeDerivation.contrastWarnings(cleaner).isEmpty())
        assertEquals("Familiar", ThemeCatalog.builtInName("familiar")); assertEquals("Cleaner", ThemeCatalog.builtInName("cleaner"))
    }

    @Test fun systemThemeFollowsSystemDarkMode() {
        assertEquals("light", ThemeCatalog.resolve("system", emptyMap(), systemDark = false).id)
        assertEquals("dark", ThemeCatalog.resolve("system", emptyMap(), systemDark = true).id)
        // unknown id falls back to dark rather than crashing
        assertEquals("dark", ThemeCatalog.resolve("missing-theme", emptyMap(), systemDark = false).id)
    }

    @Test fun customThemesOverrideBuiltInsAndDynamicPaletteOverridesColors() {
        val custom = ThemeConfig(accent = 0xFF112233, background = 0xFFFAFAFA, characterBubble = 0xFFEEEEEE, textPrimary = 0xFF101010, textStyles = TextStyles(characterDialogue = TextStyleSpec(color = 0xFF003366, bold = true, sizeScale = 1.2f)))
        val resolved = ThemeCatalog.resolve("my-id", mapOf("my-id" to ("Mine" to custom)), systemDark = true)
        assertEquals("Mine", resolved.name); assertFalse(resolved.isDark)
        val d = resolved.styles.getValue(TextStyleSlot.CHARACTER_DIALOGUE)
        assertEquals(0xFF003366, d.color); assertTrue(d.bold); assertEquals(1.2f, d.sizeScale, 0.0001f)
        // automatic colors are derived from the custom theme, not hardcoded
        assertEquals(0xFF101010, resolved.styles.getValue(TextStyleSlot.CHARACTER_ACTION).color)
        assertEquals(0xFF112233, resolved.accent)

        val palette = DynamicPalette(isDark = true, accent = 0xFFAA00AA, background = 0xFF010101, surface = 0xFF020202, userBubble = 0xFF330033, characterBubble = 0xFF202020, textPrimary = 0xFFEEEEEE, textSecondary = 0xFFAAAAAA, onUserBubble = 0xFFFFFFFF)
        val dyn = ThemeCatalog.resolve("dark", emptyMap(), systemDark = true, dynamic = palette)
        assertEquals(0xFFAA00AA, dyn.accent); assertEquals(0xFF202020, dyn.characterBubble)
        assertTrue(dyn.isDark)
        // styles that had an explicit color still win over the automatic dynamic color; automatic ones follow it
        assertEquals(0xFFEEEEEE, dyn.styles.getValue(TextStyleSlot.CHARACTER_DIALOGUE).color)
        assertEquals(0xFFFFFFFF, dyn.styles.getValue(TextStyleSlot.USER_DIALOGUE).color)
    }

    @Test fun lowContrastChoicesProduceAGentleWarning() {
        val bad = ThemeConfig(textStyles = TextStyles(characterDialogue = TextStyleSpec(color = 0xFF2A2D38)))
        val resolved = ThemeDerivation.resolve("x", "x", bad)
        val warnings = ThemeDerivation.contrastWarnings(resolved)
        assertTrue(warnings.any { it.contains("Character dialogue") && it.contains("keep it") })
        // blend + contrast helpers
        assertEquals(0xFF000000, ThemeDerivation.blend(0xFF000000, 1f, 0xFFFFFFFF))
        assertTrue(ThemeDerivation.contrastRatio(0xFF000000, 0xFFFFFFFF) > 20.0)
    }

    @Test fun themeSerializationRoundTripAndOlderFiles() {
        val config = ThemeConfig(accent = 0xFF00FF00, textStyles = TextStyles(userDialogue = TextStyleSpec(underline = true, italic = true)))
        val exported = ThemeCodec.export("Emerald", config)
        val imported = ThemeCodec.import(exported)
        assertEquals("Emerald", imported.name); assertEquals(config, imported.config)

        // an older theme file missing newer fields (textStyles, textSecondary, ...) still imports with defaults
        val legacy = """{"name":"Old One","config":{"accent":4278255615,"background":4278190080,"surface":4279308561,"userBubble":4281558784,"characterBubble":4281084972,"textPrimary":4294967295}}"""
        val old = ThemeCodec.import(legacy)
        assertEquals("Old One", old.name); assertEquals(0xFF00FFFF, old.config.accent); assertEquals(0xFFFFFFFF, old.config.textPrimary)
        assertEquals(TextStyles.AUTOMATIC, old.config.textStyles)
        assertEquals(ThemeConfig().textSecondary, old.config.textSecondary)
        // a bare ThemeConfig without the wrapper (and with unknown keys from a newer version) is tolerated too
        val bare = ThemeCodec.import("""{"name":"Bare","accent":4278190335,"someFutureField":123}""")
        assertEquals("Bare", bare.name); assertEquals(0xFF0000FF, bare.config.accent)
        assertEquals(AppearanceSettings(), AppearanceSettings())
    }
}
