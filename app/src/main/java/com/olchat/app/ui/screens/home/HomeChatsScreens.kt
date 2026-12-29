package com.olchat.app.ui.screens.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.olchat.app.data.db.CharacterEntity
import com.olchat.app.data.db.ChatEntity
import com.olchat.app.data.db.MessageEntity
import com.olchat.app.data.db.MessageRole
import com.olchat.app.data.mirror.MirrorManager
import com.olchat.app.data.repository.CharacterRepository
import com.olchat.app.data.repository.ChatRepository
import com.olchat.app.ui.components.Avatar
import com.olchat.app.ui.components.CardBox
import com.olchat.app.ui.components.ConfirmDialog
import com.olchat.app.ui.components.EmptyState
import com.olchat.app.ui.components.Pill
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject

@HiltViewModel
class HomeViewModel @Inject constructor(characters: CharacterRepository, chats: ChatRepository) : ViewModel() {
    val characters: StateFlow<List<CharacterEntity>> = characters.observeAll().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val chats: StateFlow<List<ChatEntity>> = chats.observeChats().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
}

@Composable
fun HomeScreen(onOpenCharacter: (String) -> Unit, onOpenChat: (String) -> Unit, onCreateCharacter: () -> Unit, banner: (@Composable () -> Unit)? = null, onOpenDiscover: () -> Unit = {}, vm: HomeViewModel = hiltViewModel()) {
    val characters by vm.characters.collectAsState()
    val chats by vm.chats.collectAsState()
    var query by remember { mutableStateOf("") }
    val results = remember(characters, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) emptyList() else characters.filter { c ->
            c.name.lowercase().contains(q) || c.tagline.lowercase().contains(q) || c.description.lowercase().contains(q) || c.tags.any { it.lowercase().contains(q) } || c.category.lowercase().contains(q)
        }
    }
    val byId = remember(characters) { characters.associateBy { it.id } }

    LazyColumn(contentPadding = PaddingValues(16.dp), modifier = Modifier.fillMaxSize()) {
        if (banner != null) item(key = "banner") { banner() }
        item {
            Text("OLChat", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("Free character chat — no limits, no subscriptions.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(24.dp),
                placeholder = { Text("Search your characters") }, leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
            )
            Spacer(Modifier.height(4.dp))
            CardBox(modifier = Modifier.padding(vertical = 4.dp), onClick = onOpenDiscover) {
                Text("Discover characters", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("Browse public characters shared on the OLChat server — like, comment, follow creators and chat with any of them.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (query.isNotBlank()) {
            item { Text("${results.size} result(s) for “${query.trim()}”", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 6.dp)) }
            if (results.isEmpty()) item { EmptyState("Nothing found", "No characters match your search. Try a name, tag or category — or create a new character.") }
            items(results, key = { "search-${it.id}" }) { c ->
                CardBox(modifier = Modifier.padding(vertical = 4.dp), onClick = { onOpenCharacter(c.id) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Avatar(c.avatarPath, c.name, 52.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(c.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(c.tagline.ifBlank { c.description }.take(120), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            return@LazyColumn
        }
        item {
            CharacterRow(
                title = "Recent", subtitle = if (chats.isEmpty()) "Chats you start show up here." else null, characters = emptyList(), chats = chats.take(12), byId = byId,
                onOpenCharacter = onOpenCharacter, onOpenChat = onOpenChat,
            )
        }
        item {
            val favs = characters.filter { it.isFavorite }
            CharacterRow(title = "Favorites", subtitle = if (favs.isEmpty()) "Tap the heart on a character profile to add it here." else null, characters = favs, onOpenCharacter = onOpenCharacter, onOpenChat = onOpenChat)
        }
        item {
            CharacterRow(
                title = "My characters", subtitle = if (characters.isEmpty()) "No characters yet." else null, characters = characters, onOpenCharacter = onOpenCharacter, onOpenChat = onOpenChat,
                footer = { TextButton(onClick = onCreateCharacter) { Text("Create a character") } },
            )
        }
        item {
            CardBox(modifier = Modifier.padding(top = 12.dp)) {
                Text("Discovery", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text("Featured, trending and new characters from the OLChat community appear here once you connect the character server (Settings → Server, available in the accounts & sync update). Local characters and chats always work offline.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun CharacterRow(
    title: String, subtitle: String? = null, characters: List<CharacterEntity>, chats: List<ChatEntity> = emptyList(), byId: Map<String, CharacterEntity> = emptyMap(),
    onOpenCharacter: (String) -> Unit, onOpenChat: (String) -> Unit, footer: (@Composable () -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (chats.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                items(chats, key = { "chat-${it.id}" }) { chat ->
                    val ch = chat.characterIds.firstOrNull()?.let { byId[it] }
                    CharacterCard(name = chat.title.ifBlank { ch?.name ?: "Chat" }, tagline = "Continue chatting", avatarPath = ch?.avatarPath, onClick = { onOpenChat(chat.id) })
                }
            }
        }
        if (characters.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                items(characters, key = { "char-${it.id}" }) { c ->
                    CharacterCard(name = c.name, tagline = c.tagline, avatarPath = c.avatarPath, onClick = { onOpenCharacter(c.id) })
                }
            }
        }
        footer?.invoke()
    }
}

@Composable
fun CharacterCard(name: String, tagline: String, avatarPath: String?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    CardBox(modifier = modifier.width(132.dp), onClick = onClick) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Avatar(avatarPath, name, 72.dp)
            Spacer(Modifier.height(8.dp))
            Text(name, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(tagline.ifBlank { " " }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis, minLines = 2)
        }
    }
}

// ----- Chats list -----

data class ChatListItem(val chat: ChatEntity, val characters: List<CharacterEntity>, val lastMessage: MessageEntity?)

@HiltViewModel
class ChatsViewModel @Inject constructor(private val chats: ChatRepository, characters: CharacterRepository, private val mirror: MirrorManager) : ViewModel() {
    private val characterMap: StateFlow<Map<String, CharacterEntity>> = characters.observeAll().map { list -> list.associateBy { it.id } }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())
    val items: StateFlow<List<ChatListItem>> = combine(chats.observeChats(), characterMap) { list, map -> list to map }
        .flatMapLatest { (list, map) ->
            if (list.isEmpty()) flowOf(emptyList()) else combine(list.map { chat -> chats.observeLastMessage(chat.id).map { msg -> ChatListItem(chat, chat.characterIds.mapNotNull { map[it] }, msg) } }) { it.toList() }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun rename(chatId: String, title: String) { viewModelScope.launch { chats.renameChat(chatId, title) } }
    fun delete(chatId: String) { viewModelScope.launch { chats.deleteChat(chatId); mirror.requestBackup() } }
}

@Composable
fun ChatsScreen(onOpenChat: (String) -> Unit, onOpenCharacter: (String) -> Unit, vm: ChatsViewModel = hiltViewModel()) {
    val items by vm.items.collectAsState()
    var renameTarget by remember { mutableStateOf<ChatListItem?>(null) }
    var deleteTarget by remember { mutableStateOf<ChatListItem?>(null) }
    LazyColumn(contentPadding = PaddingValues(16.dp), modifier = Modifier.fillMaxSize()) {
        item {
            Text("Chats", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
        }
        if (items.isEmpty()) item { EmptyState("No chats yet", "Open a character from Home and tap “Chat” — or create your own character from the Create tab.") }
        items(items, key = { it.chat.id }) { item ->
            val chat = item.chat
            val title = chat.title.ifBlank { item.characters.joinToString(" & ") { it.name }.ifBlank { "Chat" } }
            val preview = item.lastMessage?.let { m ->
                (if (m.role == MessageRole.USER) "You: " else "") + com.olchat.app.domain.format.ScenarioMarkers.strip(m.selectedText).replace(Regex("\\s+"), " ").take(110)
            } ?: "No messages yet"
            var menu by remember { mutableStateOf(false) }
            CardBox(modifier = Modifier.padding(vertical = 4.dp), onClick = { onOpenChat(chat.id) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.clickable { item.characters.firstOrNull()?.let { onOpenCharacter(it.id) } }) {
                        Avatar(item.characters.firstOrNull()?.avatarPath, item.characters.firstOrNull()?.name ?: title, 52.dp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(chat.updatedAt)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(preview, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (chat.scenarioId != null) Text("Scenario attached", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "Chat options") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; renameTarget = item })
                            DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; deleteTarget = item })
                        }
                    }
                }
            }
        }
    }
    renameTarget?.let { item ->
        var text by remember(item.chat.id) { mutableStateOf(item.chat.title) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename chat") },
            text = { OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, placeholder = { Text("Leave empty to use the character's name") }, modifier = Modifier.fillMaxWidth()) },
            confirmButton = { TextButton(onClick = { vm.rename(item.chat.id, text); renameTarget = null }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Cancel") } },
        )
    }
    deleteTarget?.let { item ->
        ConfirmDialog("Delete chat", "Delete this chat and all its messages? This cannot be undone from the app.", "Delete", destructive = true, onConfirm = { vm.delete(item.chat.id) }, onDismiss = { deleteTarget = null })
    }
}

// ----- Create hub -----

@Composable
fun CreateScreen(onNewCharacter: () -> Unit, onNewPersona: () -> Unit, onNewScenario: () -> Unit, onImportCard: () -> Unit, onNewGroup: () -> Unit = {}) {
    LazyColumn(contentPadding = PaddingValues(16.dp), modifier = Modifier.fillMaxSize()) {
        item {
            Text("Create", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
        }
        item { CreateCard("Character", "Design a personality with a greeting, example dialogue, voice and more.", onNewCharacter) }
        item { CreateCard("Persona", "Who you are in the story — a name, description and avatar that the character knows.", onNewPersona) }
        item { CreateCard("Scenario", "An ordered list of story beats the character gently steers toward, without ever spoiling them.", onNewScenario) }
        item { CreateCard("Group chat", "Put two or more characters in one conversation — they take turns speaking, or answer @mentions.", onNewGroup) }
        item { CreateCard("Import card", "Bring in a Character Card V2 as JSON or PNG (the card data is in the PNG's “chara” chunk).", onImportCard) }
    }
}

@Composable
private fun CreateCard(title: String, text: String, onClick: () -> Unit) {
    CardBox(modifier = Modifier.padding(vertical = 5.dp), onClick = onClick) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
