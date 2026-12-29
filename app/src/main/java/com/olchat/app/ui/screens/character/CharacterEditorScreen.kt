package com.olchat.app.ui.screens.character

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.olchat.app.data.db.CharacterVisibility
import com.olchat.app.data.db.PRONOUN_OPTIONS
import com.olchat.app.domain.model.WallpaperType
import com.olchat.app.domain.prompt.PromptTemplates
import com.olchat.app.ui.components.Avatar
import com.olchat.app.ui.components.BackTopBar
import com.olchat.app.ui.components.CardBox
import com.olchat.app.ui.components.ConfirmDialog
import com.olchat.app.ui.components.ErrorBanner
import com.olchat.app.ui.components.HelpLine
import com.olchat.app.ui.components.InfoButton
import com.olchat.app.ui.components.Pill
import com.olchat.app.ui.components.SectionHeader
import com.olchat.app.ui.components.SettingSwitch
import com.olchat.app.ui.components.annotateMessage
import com.olchat.app.ui.screens.settings.GenerationSettingsPanel
import com.olchat.app.ui.theme.LocalOlTheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CharacterEditorScreen(onBack: () -> Unit, onDeleted: () -> Unit, vm: CharacterEditorViewModel = hiltViewModel()) {
    val s by vm.state.collectAsState()
    val theme = LocalOlTheme.current
    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) vm.pickAvatar(uri) }
    val wallpaperPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) vm.pickWallpaper(uri) }
    var showTest by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var testInput by remember { mutableStateOf("") }
    var showProviders by remember { mutableStateOf(false) }
    LaunchedEffect(s.saved) { if (s.saved) onBack() }

    Scaffold(
        topBar = {
            BackTopBar(if (s.isNew) "New character" else "Edit character", onBack) {
                TextButton(onClick = vm::save) { Text("Save", fontWeight = FontWeight.Bold) }
            }
        },
    ) { padding ->
        if (s.loading) return@Scaffold
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 16.dp).padding(bottom = 40.dp)) {
            s.error?.let { ErrorBanner(it, modifier = Modifier.padding(vertical = 6.dp), onDismiss = vm::clearError) }

            // ----- avatar + test chat -----
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
                Avatar(s.avatarPath, s.name.ifBlank { "?" }, 72.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    OutlinedButton(onClick = { avatarPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Text(if (s.avatarPath == null) "Choose avatar" else "Change avatar") }
                    HelpLine("Uses the system Photo Picker — no storage permission needed. The image is copied into the app and downscaled.")
                }
            }
            OutlinedButton(onClick = { showTest = !showTest }, modifier = Modifier.fillMaxWidth()) { Text(if (showTest) "Hide test chat ▲" else "Test chat with this character ▼") }
            if (showTest) TestChatCard(s, theme, testInput, onInput = { testInput = it }, onSend = { vm.testSend(testInput); testInput = "" }, onStop = vm::testStop, onClear = vm::clearTestChat, onDismissError = vm::clearTestError)

            SectionHeader("Profile")
            OutlinedTextField(s.name, { v -> vm.update { it.copy(name = v) } }, label = { Text("Name *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(s.tagline, { v -> vm.update { it.copy(tagline = v) } }, label = { Text("Tagline") }, singleLine = true, modifier = Modifier.fillMaxWidth(), supportingText = { Text("One short line shown on cards, e.g. “Keeper of the last lighthouse”.") })
            Spacer(Modifier.height(6.dp))
            AssistField("Description", s.description, { v -> vm.update { it.copy(description = v) } }, PromptTemplates.AssistKind.DESCRIPTION, vm, minLines = 3)
            Spacer(Modifier.height(6.dp))
            AssistField("Personality", s.personality, { v -> vm.update { it.copy(personality = v) } }, PromptTemplates.AssistKind.PERSONALITY, vm, minLines = 2)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(s.scenarioText, { v -> vm.update { it.copy(scenarioText = v) } }, label = { Text("Scenario / setting") }, modifier = Modifier.fillMaxWidth(), minLines = 2, supportingText = { Text("Where and when the story takes place. Separate from Scenario mode (story beats) in chats.") })

            SectionHeader("Greeting and example dialogue")
            AssistField("Greeting", s.greeting, { v -> vm.update { it.copy(greeting = v) } }, PromptTemplates.AssistKind.GREETING, vm, minLines = 3, supporting = "The character's first message when a new chat starts.")
            Spacer(Modifier.height(6.dp))
            AssistField("Example dialogue", s.exampleDialogue, { v -> vm.update { it.copy(exampleDialogue = v) } }, PromptTemplates.AssistKind.EXAMPLE_DIALOGUE, vm, minLines = 3, supporting = "Shown to the model as a style reference. The message-format rule always wins over conflicting style here.")
            if (s.styleHints.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                CardBox {
                    Text("Style hints (gentle suggestions — nothing is changed automatically)", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    s.styleHints.forEach { h ->
                        Text("• ${h.title}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                        h.excerpt?.let { Text("   “$it”", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }

            SectionHeader("Details")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Pronouns", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                InfoButton("Pronouns", "Used by the message-format rule so the narrator refers to the character correctly. \"None\" makes the model always use the character's name instead of pronouns.")
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PRONOUN_OPTIONS.forEach { p -> Pill(p, selected = s.pronouns == p) { vm.update { it.copy(pronouns = p) } } }
            }
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(s.tagsText, { v -> vm.update { it.copy(tagsText = v) } }, label = { Text("Tags (comma separated)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(s.category, { v -> vm.update { it.copy(category = v) } }, label = { Text("Category") }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(s.language, { v -> vm.update { it.copy(language = v) } }, label = { Text("Language") }, singleLine = true, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Text("Visibility", style = MaterialTheme.typography.bodyLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CharacterVisibility.entries.forEach { v ->
                    Pill(v.name.lowercase().replaceFirstChar { it.uppercase() }, selected = s.visibility == v) { vm.update { it.copy(visibility = v) } }
                }
            }
            HelpLine("Private: only you. Unlisted: only people with the link (once servers are connected). Public: listed on a connected server. Everything stays local on this phone until you sign in and choose to share.")

            SectionHeader("Message format rule")
            Text("Actions in *asterisks* (third person), dialogue in \"quotes\" (first person). The rule is added to every chat and overrides conflicting style in the card.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("Follow global default", selected = s.formatRuleMode == -1) { vm.update { it.copy(formatRuleMode = -1) } }
                Pill("Off for this character", selected = s.formatRuleMode == 0) { vm.update { it.copy(formatRuleMode = 0) } }
                Pill("On for this character", selected = s.formatRuleMode == 1) { vm.update { it.copy(formatRuleMode = 1) } }
            }
            HelpLine("Turn the rule off for characters that should narrate in first person, for example a diary-style narrator.")

            SectionHeader("Provider and model override")
            SettingSwitch("Use a different provider or model for this character", "Otherwise the chat and global defaults apply.", s.useProviderOverride, vm::setProviderOverride)
            if (s.useProviderOverride) {
                OutlinedButton(onClick = { showProviders = true }) { Text("Choose provider") }
                if (showProviders) ProviderChooser(vm)
                OutlinedTextField(s.model, { vm.setModel(it) }, label = { Text("Model override (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth(), supportingText = { Text("Leave empty to use the provider's default model.") })
            }

            SectionHeader("Generation override")
            SettingSwitch("Override generation settings for this character", "Otherwise the provider's settings (and the in-chat quick controls) apply.", s.overrideGeneration, vm::setOverrideGeneration)
            if (s.overrideGeneration) {
                GenerationSettingsPanel(s.generationSettings, s.capabilities, vm::setGenerationSettings)
            }

            SectionHeader("Voice")
            Text("Voice used for read-aloud and auto-speak. The speech service itself (Android built-in, ElevenLabs or OpenAI) is chosen in Settings → Voice.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("Use default service", selected = s.ttsProvider == null) { vm.update { it.copy(ttsProvider = null) } }
                listOf("android" to "Android built-in", "elevenlabs" to "ElevenLabs", "openai" to "OpenAI TTS").forEach { (id, label) ->
                    Pill(label, selected = s.ttsProvider == id) { vm.update { it.copy(ttsProvider = id) }; vm.loadVoices() }
                }
            }
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(s.voiceId, { v -> vm.update { it.copy(voiceId = v) } }, label = { Text("Voice id or name") }, singleLine = true, modifier = Modifier.fillMaxWidth(), supportingText = { Text("ElevenLabs: voice id (empty = default voice). OpenAI: alloy, nova, … Android: a system voice name (empty = system default).") })
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = vm::loadVoices, enabled = !s.voicesLoading) { Text(if (s.voicesLoading) "Loading…" else "Load voices") }
                OutlinedButton(onClick = vm::previewVoice) { Text("Preview voice") }
                TextButton(onClick = vm::stopVoice) { Text("Stop") }
            }
            s.voicesError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            if (s.voices.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    s.voices.forEach { v -> Pill(v.name, selected = s.voiceId == v.id) { vm.update { it.copy(voiceId = v.id) } } }
                }
            }

            SectionHeader("Wallpaper override for this character's chats")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("Use default", selected = s.wallpaperOverride == null) { vm.update { it.copy(wallpaperOverride = null) } }
                Pill("Solid", selected = s.wallpaperOverride?.type == WallpaperType.SOLID) { vm.update { it.copy(wallpaperOverride = (it.wallpaperOverride ?: com.olchat.app.domain.model.WallpaperConfig()).copy(type = WallpaperType.SOLID)) } }
                Pill("Gradient", selected = s.wallpaperOverride?.type == WallpaperType.GRADIENT) { vm.update { it.copy(wallpaperOverride = (it.wallpaperOverride ?: com.olchat.app.domain.model.WallpaperConfig()).copy(type = WallpaperType.GRADIENT)) } }
                Pill("Image", selected = s.wallpaperOverride?.type == WallpaperType.IMAGE) { wallpaperPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
            }
            val wo = s.wallpaperOverride
            if (wo != null && wo.isActive()) {
                Text("Dim: ${(wo.dim * 100).toInt()}% (colours, blur and scaling come from Settings → Appearance → Wallpaper)", style = MaterialTheme.typography.bodySmall)
                Slider(value = wo.dim, onValueChange = { v -> vm.update { st -> st.copy(wallpaperOverride = st.wallpaperOverride?.copy(dim = v)) } }, valueRange = 0f..0.8f)
            }

            Spacer(Modifier.height(18.dp))
            Button(onClick = vm::save, modifier = Modifier.fillMaxWidth()) { Text(if (s.isNew) "Create character" else "Save changes") }
            if (!s.isNew) TextButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) { Text("Delete character", color = MaterialTheme.colorScheme.error) }
        }
    }

    // ----- AI assist dialog -----
    s.assistKind?.let { kind ->
        AlertDialog(
            onDismissRequest = { if (!s.assistLoading) vm.cancelAssist() },
            title = { Text("Write ${kind.label.lowercase()} with AI") },
            text = {
                Column {
                    Text("Describe the character or the mood in a few words. The result follows the message-format rule; you can edit it afterwards.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(value = s.assistBrief, onValueChange = vm::setAssistBrief, modifier = Modifier.fillMaxWidth(), label = { Text("Short brief") }, minLines = 2)
                    s.assistError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp)) }
                    if (s.assistLoading) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)); Text("Writing…", style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = { TextButton(onClick = vm::runAssist, enabled = !s.assistLoading) { Text(if (s.assistLoading) "Please wait…" else "Generate") } },
            dismissButton = { TextButton(onClick = vm::cancelAssist, enabled = !s.assistLoading) { Text("Cancel") } },
        )
    }
    if (confirmDelete) {
        ConfirmDialog("Delete character", "Delete “${s.name}” and its avatar? Chats that use this character stay in your chat list but can't get new replies.", "Delete", destructive = true, onConfirm = { vm.delete(onDeleted) }, onDismiss = { confirmDelete = false })
    }
}

@Composable
private fun AssistField(label: String, value: String, onChange: (String) -> Unit, kind: PromptTemplates.AssistKind, vm: CharacterEditorViewModel, minLines: Int = 2, supporting: String? = null) {
    Column {
        OutlinedTextField(value, onChange, label = { Text(label) }, modifier = Modifier.fillMaxWidth(), minLines = minLines)
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (supporting != null) HelpLine(supporting, Modifier.weight(1f))
            TextButton(onClick = { vm.startAssist(kind) }) {
                Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Write with AI")
            }
        }
    }
}

@Composable
private fun ProviderChooser(vm: CharacterEditorViewModel) {
    LaunchedEffect(Unit) { vm.loadProviderOptions() }
    val options by vm.providerOptions.collectAsState()
    Column {
        options.forEach { option ->
            com.olchat.app.ui.components.SettingClick(option.name, option.type.label) { vm.setProviderConfig(option.id) }
        }
        if (options.isEmpty()) Text("No providers yet — add one in Settings → Providers.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun TestChatCard(
    s: CharacterEditorState, theme: com.olchat.app.domain.theme.ResolvedTheme, input: String, onInput: (String) -> Unit,
    onSend: () -> Unit, onStop: () -> Unit, onClear: () -> Unit, onDismissError: () -> Unit,
) {
    CardBox(modifier = Modifier.padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Test chat", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            TextButton(onClick = onClear) { Text("Clear") }
        }
        Text("A private playground to try the greeting, format and style hints. These messages are not saved to any chat.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        val previewTheme = theme
        s.testTurns.forEach { turn ->
            val bubbleColor = if (turn.isUser) previewTheme.userBubble else previewTheme.characterBubble
            val annotated = remember(turn.text, turn.isUser, previewTheme, s) { annotateMessage(turn.text, turn.isUser, previewTheme, 15f, showAsterisks = false, showQuotes = false, newLinePerSegment = false) }
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = if (turn.isUser) Arrangement.End else Arrangement.Start) {
                Column(Modifier.padding(horizontal = 4.dp).then(Modifier), horizontalAlignment = if (turn.isUser) Alignment.End else Alignment.Start) {
                    Text(if (turn.isUser) "You" else s.name.ifBlank { "Character" }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    androidx.compose.foundation.layout.Box(Modifier.padding(top = 2.dp).then(Modifier)) {
                        androidx.compose.material3.Surface(color = androidx.compose.ui.graphics.Color(bubbleColor), shape = RoundedCornerShape(14.dp)) {
                            Text(annotated, color = androidx.compose.ui.graphics.Color(previewTheme.textPrimary), modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp))
                        }
                    }
                }
            }
        }
        if (s.testGenerating) {
            val live = s.testStreaming.orEmpty()
            Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                if (live.isEmpty()) { CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp); Spacer(Modifier.width(6.dp)); Text("Typing…", style = MaterialTheme.typography.bodySmall) }
                else {
                    val annotated = remember(live, previewTheme, s) { annotateMessage(live, false, previewTheme, 15f, false, false, false) }
                    Text(annotated, color = androidx.compose.ui.graphics.Color(previewTheme.textPrimary))
                }
            }
        }
        s.testError?.let { ErrorBanner(it.message, modifier = Modifier.padding(vertical = 4.dp), details = it.details, onDismiss = onDismissError) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(input, onInput, modifier = Modifier.weight(1f), placeholder = { Text("Say something…") }, maxLines = 3)
            TextButton(onClick = { if (s.testGenerating) onStop() else onSend() }) { Text(if (s.testGenerating) "Stop" else "Send") }
        }
    }
}
