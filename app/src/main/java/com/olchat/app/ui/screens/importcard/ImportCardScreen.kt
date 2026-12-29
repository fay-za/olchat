package com.olchat.app.ui.screens.importcard

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.olchat.app.data.db.CharacterEntity
import com.olchat.app.data.mirror.MirrorManager
import com.olchat.app.data.repository.CharacterRepository
import com.olchat.app.domain.card.CardFormatException
import com.olchat.app.domain.format.StyleHint
import com.olchat.app.ui.components.Avatar
import com.olchat.app.ui.components.BackTopBar
import com.olchat.app.ui.components.CardBox
import com.olchat.app.ui.components.ErrorBanner
import com.olchat.app.ui.components.HelpLine
import com.olchat.app.ui.components.SectionHeader
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject

data class ImportState(
    val importing: Boolean = false,
    val error: String? = null,
    val errorDetails: String? = null,
    val imported: CharacterEntity? = null,
    val hints: List<StyleHint> = emptyList(),
)

@HiltViewModel
class ImportCardViewModel @Inject constructor(private val repo: CharacterRepository, private val mirror: MirrorManager) : ViewModel() {
    private val _state = MutableStateFlow(ImportState())
    val state: StateFlow<ImportState> = _state.asStateFlow()

    fun import(uri: Uri, readBytes: suspend (Uri) -> ByteArray) {
        viewModelScope.launch {
            _state.value = ImportState(importing = true)
            try {
                val bytes = readBytes(uri)
                if (bytes.isEmpty()) throw CardFormatException("That file is empty.")
                val result = withContext(Dispatchers.IO) { repo.importCard(bytes, sourceUrl = uri.toString()) }
                mirror.requestBackup()
                _state.value = ImportState(imported = result.character, hints = result.hints)
            } catch (e: CardFormatException) {
                _state.value = ImportState(error = e.message ?: "This file isn't a readable character card.")
            } catch (e: Exception) {
                _state.value = ImportState(error = "Couldn't read that file. Pick a Character Card V2 as a .json or .png file.", errorDetails = "${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }

    fun reset() { _state.value = ImportState() }
}

@Composable
fun ImportCardScreen(onBack: () -> Unit, onOpenCharacter: (String) -> Unit, onEditCharacter: (String) -> Unit, vm: ImportCardViewModel = hiltViewModel()) {
    val s by vm.state.collectAsState()
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.import(uri) { u -> context.contentResolver.openInputStream(u)?.use { it.readBytes() } ?: throw IOException("Cannot open the file") }
    }
    Scaffold(topBar = { BackTopBar("Import card", onBack) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp)) {
            HelpLine("Import a Character Card V2 as JSON or PNG. PNG cards store their data in a “chara” text chunk. Standard fields (name, description, personality, scenario, greeting, example dialogue, creator notes, tags) are mapped; OLChat extras such as pronouns, tagline, voice and the format-rule toggle are read from the card's extensions.")
            Spacer(Modifier.height(10.dp))
            Button(onClick = { picker.launch(arrayOf("application/json", "image/png", "text/plain", "application/octet-stream")) }, enabled = !s.importing, modifier = Modifier.fillMaxWidth()) { Text(if (s.importing) "Importing…" else "Choose a card file") }
            s.error?.let { ErrorBanner(it, modifier = Modifier.padding(top = 10.dp), details = s.errorDetails) }
            s.imported?.let { c ->
                SectionHeader("Imported")
                CardBox {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Avatar(c.avatarPath, c.name, 56.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(c.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(c.tagline.ifBlank { "Imported character card" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            val credit = listOfNotNull(c.creatorName?.takeIf { it.isNotBlank() }?.let { "by $it" }, c.attribution?.takeIf { it.isNotBlank() }).joinToString(" · ")
                            if (credit.isNotBlank()) Text(credit, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Text("Source and attribution are kept with the character.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                }
                SectionHeader("Style hints")
                CardBox {
                    if (s.hints.isEmpty()) {
                        Text("No hints — the greeting and example dialogue already follow the message format.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        Text("Nothing was changed — these are gentle suggestions.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        s.hints.forEach { h ->
                            Text("• ${h.title}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                            h.excerpt?.let { Text("   “$it”", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row {
                    Button(onClick = { onOpenCharacter(c.id) }, modifier = Modifier.weight(1f)) { Text("Open character") }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = { onEditCharacter(c.id) }, modifier = Modifier.weight(1f)) { Text("Edit") }
                }
                OutlinedButton(onClick = vm::reset, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text("Import another card") }
            }
        }
    }
}
