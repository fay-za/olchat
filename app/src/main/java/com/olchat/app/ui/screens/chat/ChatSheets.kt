package com.olchat.app.ui.screens.chat

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.olchat.app.data.db.CharacterEntity
import com.olchat.app.data.db.ChatEntity
import com.olchat.app.data.db.ChatScenarioStateEntity
import com.olchat.app.data.db.MessageEntity
import com.olchat.app.data.db.MessageRole
import com.olchat.app.data.db.PersonaEntity
import com.olchat.app.data.db.PinnedMemoryEntity
import com.olchat.app.data.db.ScenarioEntity
import com.olchat.app.data.repository.ResolvedProvider
import com.olchat.app.data.settings.AppSettings
import com.olchat.app.domain.format.MessageParser
import com.olchat.app.domain.model.MilestoneStatus
import com.olchat.app.domain.model.ReplyLength
import com.olchat.app.domain.model.ResponseStyle
import com.olchat.app.domain.model.WallpaperType
import com.olchat.app.ui.components.Pill
import com.olchat.app.ui.components.SectionHeader
import com.olchat.app.ui.components.SettingClick
import kotlinx.coroutines.launch

enum class MenuTarget { SETTINGS, QUICK, PINNED, SCENARIO, CONTEXT, INVITE_FRIENDS, RENAME, SHARE_TEXT, SHARE_JSON, DELETE }
enum class MessageAction { EDIT, COPY, COPY_DIALOGUE, SPEAK, REGENERATE, REWIND, BRANCH, PIN, DELETE }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sheet(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 18.dp).navigationBarsPadding().imePadding().verticalScroll(rememberScrollState())) {
            content()
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
fun ChatMenuSheet(onDismiss: () -> Unit, onSelect: (MenuTarget) -> Unit, showInviteFriends: Boolean = false) {
    Sheet(onDismiss) {
        Text("Chat menu", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 6.dp))
        SettingClick("Chat settings", "Persona, provider, model, wallpaper, overrides") { onSelect(MenuTarget.SETTINGS) }
        SettingClick("Reply style & length", "Quick change for this chat") { onSelect(MenuTarget.QUICK) }
        SettingClick("Pinned memories", "Facts that are always sent to the model") { onSelect(MenuTarget.PINNED) }
        SettingClick("Scenario", "Story progress, attach or detach a scenario") { onSelect(MenuTarget.SCENARIO) }
        SettingClick("Context meter", "How full the model's memory is") { onSelect(MenuTarget.CONTEXT) }
        if (showInviteFriends) SettingClick("Invite friends to this group", "Share this group chat with your mutual friends on the server") { onSelect(MenuTarget.INVITE_FRIENDS) }
        SettingClick("Rename chat") { onSelect(MenuTarget.RENAME) }
        SettingClick("Share transcript (text)", "Never includes scenario instructions or API keys") { onSelect(MenuTarget.SHARE_TEXT) }
        SettingClick("Share transcript (JSON)") { onSelect(MenuTarget.SHARE_JSON) }
        SettingClick("Delete chat", onClick = { onSelect(MenuTarget.DELETE) })
    }
}

@Composable
fun MessageActionsSheet(message: MessageEntity, onDismiss: () -> Unit, onAction: (MessageAction) -> Unit) {
    Sheet(onDismiss) {
        Text("Message", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 6.dp))
        SettingClick("Edit", "Change the raw text (asterisks and quotes shown)") { onAction(MessageAction.EDIT) }
        SettingClick("Copy message", "Copies the raw text exactly as stored") { onAction(MessageAction.COPY) }
        if (message.role != MessageRole.USER) SettingClick("Copy dialogue only", "Only the spoken lines, without quote marks") { onAction(MessageAction.COPY_DIALOGUE) }
        SettingClick("Read aloud") { onAction(MessageAction.SPEAK) }
        if (message.role == MessageRole.CHARACTER) SettingClick("Regenerate", "Adds a new reply version") { onAction(MessageAction.REGENERATE) }
        SettingClick("Pin as memory", "Always remembered in this chat") { onAction(MessageAction.PIN) }
        SettingClick("Rewind to here", "Removes everything after this message (you can undo)") { onAction(MessageAction.REWIND) }
        SettingClick("Branch from here", "Starts a new chat with the history up to this message") { onAction(MessageAction.BRANCH) }
        SettingClick("Delete") { onAction(MessageAction.DELETE) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuickSettingsSheet(vm: ChatViewModel, onDismiss: () -> Unit) {
    val chat by vm.chat.collectAsState()
    var resolved by remember { mutableStateOf<ResolvedProvider?>(null) }
    LaunchedEffect(chat?.providerConfigId, chat?.model, chat?.generationOverrides) { resolved = vm.resolvedForCurrent() }
    val current = resolved?.settings
    Sheet(onDismiss) {
        Text("Reply style & length", style = MaterialTheme.typography.titleMedium)
        Text("Only for this chat. Provider: ${resolved?.config?.displayName ?: "none"} · ${resolved?.model ?: ""}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SectionHeader("Response style")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ResponseStyle.presets.forEach { style ->
                Pill(style.label, selected = current?.style == style) { vm.applyQuickSettings(style, null) }
            }
        }
        current?.style?.description?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp)) }
        if (current?.style == ResponseStyle.CUSTOM) Text("Custom settings from the advanced panel are active.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SectionHeader("Reply length")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ReplyLength.entries.forEach { len -> Pill("${len.label} (${len.approxWords})", selected = current?.length == len) { vm.applyQuickSettings(null, len) } }
        }
        if (chat?.generationOverrides != null) {
            Spacer(Modifier.height(10.dp))
            OutlinedButton(onClick = { vm.clearGenerationOverrides() }, modifier = Modifier.fillMaxWidth()) { Text("Reset chat overrides to the character/provider settings") }
        }
    }
}

@Composable
fun PinnedSheet(vm: ChatViewModel, pinned: List<PinnedMemoryEntity>, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    Sheet(onDismiss) {
        Text("Pinned memories", style = MaterialTheme.typography.titleMedium)
        Text("Always included in the prompt for this chat. Pin a message from its long-press menu, or type a fact.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        pinned.forEach { p ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(p.text, modifier = Modifier.weight(1f).padding(vertical = 6.dp), maxLines = 4)
                IconButton(onClick = { vm.unpin(p.id) }) { Icon(Icons.Outlined.Delete, contentDescription = "Remove pinned memory") }
            }
        }
        if (pinned.isEmpty()) Text("Nothing pinned yet.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = text, onValueChange = { text = it }, modifier = Modifier.weight(1f), placeholder = { Text("e.g. Mira is allergic to cats") }, maxLines = 3)
            TextButton(onClick = { if (text.isNotBlank()) { vm.pinFact(text); text = "" } }) { Text("Pin") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScenarioSheet(vm: ChatViewModel, scenario: ScenarioEntity?, state: ChatScenarioStateEntity?, settings: AppSettings, onDismiss: () -> Unit, onManage: (ScenarioEntity) -> Unit) {
    val all by vm.allScenarios.collectAsState()
    var revealSpoilers by remember { mutableStateOf(!settings.scenarioSpoilerSafe) }
    Sheet(onDismiss) {
        Text("Scenario", style = MaterialTheme.typography.titleMedium)
        if (scenario == null) {
            Text("Attach a story scenario. The character gently steers toward one story beat at a time, without ever mentioning the scenario.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            if (all.isEmpty()) Text("No scenarios yet. Create one from the Create tab.", modifier = Modifier.padding(vertical = 10.dp))
            all.forEach { s ->
                SettingClick("Attach “${s.title}”", "${s.milestones.size} story beats") { vm.setScenario(s.id) }
            }
            return@Sheet
        }
        val progress = state?.progress.orEmpty()
        val byId = progress.associateBy { it.milestoneId }
        Text("${scenario.title} · ${scenario.milestones.size} beats", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        scenario.milestones.forEachIndexed { index, m ->
            val p = byId[m.id]
            val status = p?.status ?: MilestoneStatus.PENDING
            val hideUpcoming = !revealSpoilers && (status == MilestoneStatus.PENDING || status == MilestoneStatus.SKIPPED)
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${index + 1}. ", fontWeight = FontWeight.Bold)
                    Text(
                        when {
                            status == MilestoneStatus.COMPLETED -> m.title
                            status == MilestoneStatus.ACTIVE -> m.title
                            hideUpcoming -> "Upcoming beat (hidden)"
                            else -> m.title
                        },
                        fontWeight = if (status == MilestoneStatus.ACTIVE) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        when (status) { MilestoneStatus.COMPLETED -> "Done"; MilestoneStatus.ACTIVE -> "Now"; MilestoneStatus.SKIPPED -> "Skipped"; MilestoneStatus.PENDING -> "Later" },
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (status == MilestoneStatus.COMPLETED || status == MilestoneStatus.ACTIVE || !hideUpcoming) {
                    if (m.whatMustHappen.isNotBlank()) Text(m.whatMustHappen, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (status == MilestoneStatus.ACTIVE) {
                    Row {
                        TextButton(onClick = { vm.completeMilestone(m.id) }) { Text("Mark completed") }
                        TextButton(onClick = { vm.skipMilestone(m.id) }) { Text("Skip") }
                    }
                }
            }
        }
        if (settings.scenarioSpoilerSafe) {
            SettingClick(if (revealSpoilers) "Hide upcoming beats (spoiler-safe)" else "Reveal upcoming beats", "Spoiler-safe mode is on in Settings → Characters") { revealSpoilers = !revealSpoilers }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.resetScenario() }, modifier = Modifier.weight(1f)) { Text("Reset progress") }
            OutlinedButton(onClick = { onManage(scenario) }, modifier = Modifier.weight(1f)) { Text("Edit scenario") }
        }
        TextButton(onClick = { vm.setScenario(null) }, modifier = Modifier.fillMaxWidth()) { Text("Detach scenario", color = MaterialTheme.colorScheme.error) }
        SettingClick("Switch to a different scenario") { vm.setScenario(null) }
    }
}

@Composable
fun ContextMeterSheet(info: ContextInfo?, onDismiss: () -> Unit) {
    Sheet(onDismiss) {
        Text("Context meter", style = MaterialTheme.typography.titleMedium)
        if (info == null) { Text("Calculating…", modifier = Modifier.padding(vertical = 12.dp)); return@Sheet }
        Spacer(Modifier.height(8.dp))
        LinearProgressIndicator(progress = { info.fraction }, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        Text("About ${info.usedTokens} of ${info.limit} tokens used (${(info.fraction * 100).toInt()}%)", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
        if (info.nearLimit) Text("Close to the limit — older messages are summarized automatically so the character keeps its memory of them.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        Text(info.providerLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        Text("Character, persona, memories and rules: ~${info.systemTokens} tokens", style = MaterialTheme.typography.bodySmall)
        Text("Conversation history: ~${info.historyTokens} tokens in ${info.messageCount - info.summarizedCount} messages", style = MaterialTheme.typography.bodySmall)
        Text("Room kept for the next reply: ~${info.replyReserve} tokens", style = MaterialTheme.typography.bodySmall)
        Text("Already folded into the rolling summary: ${info.summarizedCount} messages", style = MaterialTheme.typography.bodySmall)
        if (info.willSummarize > 0) Text("Next time it's needed, the oldest ${info.willSummarize} messages will be summarized.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        Text("Summarization starts above ${(100 * info.threshold / info.limit.coerceAtLeast(1))}% of the context limit. The limit is a per-provider setting and the token count is an estimate.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChatSettingsSheet(
    vm: ChatViewModel,
    chat: ChatEntity?,
    characters: List<CharacterEntity>,
    personas: List<PersonaEntity>,
    providers: List<com.olchat.app.data.db.ProviderConfigEntity>,
    scenario: ScenarioEntity?,
    settings: AppSettings,
    onDismiss: () -> Unit,
    onEditScenario: (String) -> Unit,
) {
    if (chat == null) return
    val scope = rememberCoroutineScope()
    var resolved by remember { mutableStateOf<ResolvedProvider?>(null) }
    LaunchedEffect(chat.providerConfigId, chat.model, chat.personaId, chat.generationOverrides, chat.scenarioId) { resolved = vm.resolvedForCurrent() }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) vm.importChatWallpaper(uri) }
    val override = chat.wallpaperOverride

    Sheet(onDismiss) {
        Text("Chat settings", style = MaterialTheme.typography.titleMedium)

        SectionHeader("Persona (who you are in this chat)")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Default (${personas.firstOrNull { it.isDefault }?.name ?: "none"})", selected = chat.personaId == null) { vm.setPersona(null) }
            personas.forEach { p -> Pill(p.name, selected = chat.personaId == p.id) { vm.setPersona(p.id) } }
        }

        SectionHeader("Provider and model")
        Text("Priority: chat override → character override → global default.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 6.dp)) {
            Pill("Use character / global", selected = chat.providerConfigId == null) { vm.updateChat { it.copy(providerConfigId = null) } }
            providers.forEach { p -> Pill(p.displayName, selected = chat.providerConfigId == p.id) { vm.updateChat { it.copy(providerConfigId = p.id, model = null) } } }
        }
        if (providers.isEmpty()) Text("No providers yet — add one in Settings → Providers.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        var modelText by remember(chat.model, resolved?.config?.id) { mutableStateOf(chat.model.orEmpty()) }
        OutlinedTextField(
            value = modelText, onValueChange = { modelText = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("Model override (empty = ${resolved?.config?.model ?: "inherit"})") },
            trailingIcon = { TextButton(onClick = { vm.updateChat { it.copy(model = modelText.trim().ifBlank { null }) } }) { Text("Apply") } },
        )
        resolved?.let { r ->
            Text("Now using: ${r.config.displayName} · ${r.model}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            Text("Style: ${r.settings.style.label} · temperature ${"%.2f".format(r.settings.temperature)} · max ${r.settings.maxTokens} tokens", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        SectionHeader("Generation overrides")
        if (chat.generationOverrides != null) {
            SettingClick("Reset this chat's generation overrides", "Currently overridden: ${chat.generationOverrides?.style?.label ?: ""} ${chat.generationOverrides?.length?.label ?: ""}".trim()) { vm.clearGenerationOverrides() }
        } else Text("This chat uses the character and provider settings. Change style and length quickly from the reply settings button, or here:", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        SectionHeader("Chat wallpaper")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Use default", selected = override == null) { vm.updateChat { it.copy(wallpaperOverride = null) } }
            Pill("Solid", selected = override?.type == WallpaperType.SOLID) { vm.updateChat { it.copy(wallpaperOverride = (it.wallpaperOverride ?: com.olchat.app.domain.model.WallpaperConfig()).copy(type = WallpaperType.SOLID)) } }
            Pill("Gradient", selected = override?.type == WallpaperType.GRADIENT) { vm.updateChat { it.copy(wallpaperOverride = (it.wallpaperOverride ?: com.olchat.app.domain.model.WallpaperConfig()).copy(type = WallpaperType.GRADIENT)) } }
            Pill("Image", selected = override?.type == WallpaperType.IMAGE) { imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
        }
        if (override?.isActive() == true) {
            Text("Dim: ${(override.dim * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
            Slider(value = override.dim, onValueChange = { v -> vm.updateChat { it.copy(wallpaperOverride = it.wallpaperOverride?.copy(dim = v)) } }, valueRange = 0f..0.8f)
            Text("Gradient colours, blur and scaling for overrides use the current values from Settings → Appearance → Wallpaper.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        SectionHeader("Scenario")
        if (scenario != null) {
            SettingClick("“${scenario.title}”", "Open the scenario sheet from the chat menu to see progress, reset or detach.") { onDismiss() }
            SettingClick("Edit scenario") { onEditScenario(scenario.id) }
        } else {
            SettingClick("Attach a scenario", "Open the scenario sheet from the chat menu.") { onDismiss() }
        }
    }
}

@Composable
fun EditMessageDialog(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit message") },
        text = {
            Column {
                Text("Raw text, exactly as the model sees it (asterisks and quotes included).", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = text, onValueChange = { text = it }, modifier = Modifier.fillMaxWidth().height(180.dp), maxLines = 12)
            }
        },
        confirmButton = { TextButton(onClick = { onSave(text) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun RenameDialog(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename chat") },
        text = { OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(onClick = { onSave(text) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
