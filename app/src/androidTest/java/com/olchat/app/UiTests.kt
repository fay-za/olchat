package com.olchat.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.olchat.app.data.db.MessageEntity
import com.olchat.app.data.db.MessageRole
import com.olchat.app.data.providers.AnthropicProvider
import com.olchat.app.data.providers.OpenAiProvider
import com.olchat.app.domain.model.AppearanceSettings
import com.olchat.app.domain.model.GenerationSettings
import com.olchat.app.domain.model.ResponseStyle
import com.olchat.app.domain.theme.ThemeCatalog
import com.olchat.app.ui.components.MessageBubble
import com.olchat.app.ui.screens.settings.GenerationSettingsPanel
import com.olchat.app.ui.theme.LocalOlTheme
import com.olchat.app.ui.theme.PreviewTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose UI tests for the main message and settings flows. These need a device or emulator and were NOT run
 * in the build environment (no emulator available) — run with `./gradlew connectedDebugAndroidTest`.
 */
@RunWith(AndroidJUnit4::class)
class MessageBubbleUiTest {
    @get:Rule val rule = createComposeRule()

    private fun message(text: String) = MessageEntity(id = "m1", chatId = "c", role = MessageRole.CHARACTER, characterId = "ch", sortIndex = 1, alternates = listOf(text), createdAt = 0, updatedAt = 0)

    private fun setBubble(msg: MessageEntity, reveal: MutableStateFlow<Int>? = null, onLongPress: () -> Unit = {}, onSkipReveal: () -> Unit = {}) {
        rule.setContent {
            PreviewTheme(ThemeCatalog.builtInConfig("dark")!!) {
                MessageBubble(
                    message = msg, speakerName = "Mira", speakerAvatar = null, isUser = false, theme = LocalOlTheme.current, appearance = AppearanceSettings(),
                    showAsterisks = false, showQuotes = false, newLinePerSegment = false, revealWords = reveal, onLongPress = onLongPress, onSkipReveal = onSkipReveal,
                )
            }
        }
    }

    @Test fun actionAndDialogueRenderInOneBubbleWithDelimitersHidden() {
        setBubble(message("*Mira tilts her head.* \"I missed you.\" *She smiles.*"))
        rule.onNodeWithText("Mira tilts her head. I missed you. She smiles.", substring = true).assertIsDisplayed()
        rule.onNodeWithText("*Mira tilts her head.*", substring = true).assertDoesNotExist()
        rule.onNodeWithText("\"I missed you.\"", substring = true).assertDoesNotExist()
    }

    @Test fun longPressOpensMessageActions() {
        var longPressed = false
        setBubble(message("*Mira smiles.* \"Hello there.\""), onLongPress = { longPressed = true })
        rule.onAllNodesWithText("Mira smiles.", substring = true)[0].performTouchInput { longClick() }
        rule.runOnIdle { assertTrue(longPressed) }
    }

    @Test fun revealShowsPartialTextAndTapSkipsAnimation() {
        var skipped = false
        val words = MutableStateFlow(1)
        setBubble(message("*Mira smiles.* \"Hello there.\""), reveal = words, onSkipReveal = { skipped = true })
        // only the first word is visible while revealing; the full text is the accessibility description
        rule.onNodeWithText("Hello", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Mira smiles", substring = true).assertDoesNotExist()
        rule.onNodeWithContentDescription("Mira smiles. Hello there.").performClick()
        rule.runOnIdle { assertTrue(skipped) }
    }
}

@RunWith(AndroidJUnit4::class)
class GenerationPanelUiTest {
    @get:Rule val rule = createComposeRule()

    @Test fun beginnerControlsDrivePresetsAndUnsupportedAdvancedControlsAreHidden() {
        var latest = GenerationSettings.RECOMMENDED
        rule.setContent {
            PreviewTheme(ThemeCatalog.builtInConfig("dark")!!) {
                GenerationSettingsPanel(settings = GenerationSettings.RECOMMENDED, caps = OpenAiProvider.capabilitiesFor("gpt-4o"), onChange = { latest = it })
            }
        }
        rule.onNodeWithText("Response style").assertIsDisplayed()
        rule.onNodeWithText("Reply length").assertIsDisplayed()
        rule.onNodeWithText("Creativity").assertIsDisplayed()
        rule.onNodeWithText("Avoid repeating itself").assertIsDisplayed()
        rule.onNodeWithText("Top-k").assertDoesNotExist()

        rule.onNodeWithText("Focused and consistent").performClick()
        rule.runOnIdle {
            assertEquals(ResponseStyle.FOCUSED, latest.style)
            assertEquals(0.5f, latest.temperature, 0.001f)
            assertEquals(0.85f, latest.topP, 0.001f)
        }

        rule.onNodeWithText("Advanced settings ▼").performClick()
        rule.onNodeWithText("Frequency penalty").assertExists()
        rule.onNodeWithText("Presence penalty").assertExists()
        rule.onNodeWithText("Top-k").assertDoesNotExist()
        rule.onNodeWithText("Reset to recommended (Balanced)").assertExists()
    }

    @Test fun anthropicHidesRepetitionAndSeedControls() {
        var latest by mutableStateOf(GenerationSettings.RECOMMENDED)
        rule.setContent {
            PreviewTheme(ThemeCatalog.builtInConfig("dark")!!) {
                GenerationSettingsPanel(settings = latest, caps = AnthropicProvider.CAPS, onChange = { latest = it })
            }
        }
        rule.onNodeWithText("Avoid repeating itself").assertDoesNotExist()
        rule.onNodeWithText("Advanced settings ▼").performClick()
        rule.onNodeWithText("Top-k").assertExists()
        rule.onNodeWithText("Frequency penalty").assertDoesNotExist()
        rule.onNodeWithText("Seed (empty = random)").assertDoesNotExist()
        // choosing a length updates max tokens and keeps the preset label
        rule.onNodeWithText("Long · about 260 words").performClick()
        rule.runOnIdle { assertEquals(600, latest.maxTokens) }
    }
}
