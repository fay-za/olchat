package com.olchat.app.ui.screens.chat

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import com.olchat.app.ui.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.olchat.app.data.db.CharacterEntity
import com.olchat.app.data.db.MessageEntity
import com.olchat.app.data.db.MessageRole
import com.olchat.app.domain.format.ScenarioMarkers
import com.olchat.app.ui.components.Avatar

/** Full-screen hands-free call: the character speaks, the mic listens, repeat. Typing is always available as a fallback. */
@Composable
fun VoiceCallOverlay(vm: ChatViewModel, characters: List<CharacterEntity>, messages: List<MessageEntity>, personaName: String?) {
    val call by vm.call.collectAsState()
    val context = LocalContext.current
    var hasMic by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasMic = granted
        if (granted && call.muted) vm.toggleCallMute()
    }
    LaunchedEffect(call.active) { if (call.active && !hasMic) permission.launch(Manifest.permission.RECORD_AUDIO) }

    if (!call.active) return
    val lastCharacter = messages.lastOrNull { it.role == MessageRole.CHARACTER }
    val speaker = characters.firstOrNull { it.id == (call.speakingCharacterId ?: lastCharacter?.characterId) } ?: characters.firstOrNull()
    val lastText = lastCharacter?.selectedText?.let { ScenarioMarkers.strip(it).replace(Regex("\\s+"), " ").trim() }.orEmpty()
    val status = when {
        call.speaking -> "Speaking…"
        call.listening -> "Listening…"
        call.muted || !call.speechAvailable -> "Microphone off — type below or tap the mic"
        else -> "Get ready…"
    }
    var typed by remember { mutableStateOf("") }

    Dialog(onDismissRequest = {}, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(
                modifier = Modifier.fillMaxSize().imePadding().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(28.dp))
                    Text("Voice call", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        characters.joinToString(" & ") { it.name }.ifBlank { "Character" },
                        style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                    )
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Avatar(speaker?.avatarPath, speaker?.name ?: "Character", 120.dp)
                    Spacer(Modifier.height(12.dp))
                    Text(speaker?.name ?: "Character", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(status, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(16.dp))
                    if (call.heard != null) {
                        Text("You: ${call.heard}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(6.dp))
                    }
                    if (lastText.isNotBlank()) {
                        Text(
                            "${lastCharacter?.let { m -> characters.firstOrNull { it.id == m.characterId }?.name } ?: speaker?.name ?: "Character"}: $lastText",
                            style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center, maxLines = 5,
                        )
                    }
                    call.error?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    if (call.muted || !call.speechAvailable || call.error != null) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                value = typed, onValueChange = { typed = it }, modifier = Modifier.weight(1f),
                                placeholder = { Text("Type instead…") }, maxLines = 3, shape = RoundedCornerShape(22.dp),
                            )
                            IconButton(onClick = { vm.sendCallMessage(typed); typed = "" }, enabled = typed.isNotBlank()) {
                                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send typed message", tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                        FilledTonalIconButton(
                            onClick = {
                                if (!call.muted) { vm.toggleCallMute() }
                                else if (!hasMic) permission.launch(Manifest.permission.RECORD_AUDIO)
                                else vm.toggleCallMute()
                            },
                            modifier = Modifier.size(62.dp),
                        ) { Icon(if (call.muted) Icons.Filled.MicOff else Icons.Filled.Mic, contentDescription = if (call.muted) "Unmute microphone" else "Mute microphone") }
                        FilledIconButton(
                            onClick = { vm.endCall() },
                            colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color(0xFFD33A3A), contentColor = Color.White),
                            modifier = Modifier.size(62.dp),
                        ) { Icon(Icons.Filled.CallEnd, contentDescription = "End call") }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Tap the mic to ${if (call.muted) "talk" else "mute"}. Voice input ${if (call.speechAvailable) "on" else "unavailable — type instead"}. Replies are always read aloud.",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(10.dp))
                }
            }
        }
    }
}
