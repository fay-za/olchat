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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.olchat.app.data.repository.PersonaRepository
import com.olchat.app.ui.components.Avatar
import com.olchat.app.ui.components.CardBox
import com.olchat.app.ui.components.ConfirmDialog
import com.olchat.app.ui.components.EmptyState
import com.olchat.app.ui.components.Pill
import com.olchat.app.ui.screens.discover.DiscoverTabContent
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
class HomeViewModel @Inject constructor(
    characters: CharacterRepository,
    private val chatRepo: ChatRepository,
    private val personaRepo: PersonaRepository,
    private val mirror: MirrorManager,
) : ViewModel() {
    val characters: StateFlow<List<CharacterEntity>> = characters.observeAll().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val chats: StateFlow<List<ChatEntity>> = chatRepo.observeChats().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Starts a fresh one-on-one chat with [character] using the preferred persona and returns its id. */
    fun newChat(character: CharacterEntity, onCreated: (String) -> Unit) {
        viewModelScope.launch {
            val persona = personaRepo.preferred()
            val chat = chatRepo.createChat(listOf(character.id), persona?.id, null, title = "")
            mirror.requestBackup()
            onCreated(chat.id)
        }
    }
}

private data class CharacterChats(val character: CharacterEntity, val chats: List<ChatEntity>)

/**
 * Home with three tabs (Discover is the default page):
 * - Characters: every character in your library; the chats you had with each character are listed under them.
 * - Favorites: characters you hearted on their profile.
 * - Discover: public characters from the connected OLChat server.
 */
@Composable
fun HomeScreen(
    onOpenCharacter: (String) -> Unit, onOpenChat: (String) -> Unit, onCreateCharacter: () -> Unit,
    banner: (@Composable () -> Unit)? = null,
    onOpenDiscoverCharacter: (String) -> Unit = onOpenCharacter,
    onOpenCreator: (String) -> Unit = {},
    onOpenAccount: () -> Unit = {},
    vm: HomeViewModel = hiltViewModel(),
) {
    val characters by vm.characters.collectAsState()
    val chats by vm.chats.collectAsState()
    // Tab order: Characters (0), Favorites (1), Discover (2, default page).
    var tab by rememberSaveable { mutableIntStateOf(2) }
    Column(Modifier.fillMaxSize()) {
        // The top bar (status bar strip, banners and the page-selector tabs) shares one surface colour so it reads as a
        // single header above the page content.
        Surface(color = MaterialTheme.colorScheme.surface) {
            Column {
                if (banner != null) Box(Modifier.padding(horizontal = 16.dp)) { banner() }
                TabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.surface, modifier = Modifier.padding(top = 8.dp)) {
                    listOf("Characters", "Favorites", "Discover").forEachIndexed { i, title ->
                        Tab(
                            selected = tab == i, onClick = { tab = i },
                            text = { Text(title, fontWeight = if (tab == i) FontWeight.SemiBold else FontWeight.Normal) },
                        )
                    }
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                0 -> CharactersTab(characters, chats, onOpenCharacter, onOpenChat, onCreateCharacter) { c, onCreated -> vm.newChat(c, onCreated) }
                1 -> FavoritesTab(characters.filter { it.isFavorite }, onOpenCharacter, onOpenChat) { c, onCreated -> vm.newChat(c, onCreated) }
                else -> DiscoverTabContent(onOpenCharacter = onOpenDiscoverCharacter, onOpenAccount = onOpenAccount, modifier = Modifier.fillMaxSize())
            }
        }
    }
}

@Composable
private fun CharactersTab(
    characters: List<CharacterEntity>, chats: List<ChatEntity>,
    onOpenCharacter: (String) -> Unit, onOpenChat: (String) -> Unit, onCreateCharacter: () -> Unit,
    onNewChat: (CharacterEntity, (String) -> Unit) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val rows = remember(characters, chats, query) {
        val q = query.trim().lowercase()
        characters.map { c -> CharacterChats(c, chats.filter { c.id in it.characterIds }) }
            .filter { row ->
                q.isEmpty() || row.character.name.lowercase().contains(q) || row.character.tagline.lowercase().contains(q) ||
                    row.character.tags.any { it.lowercase().contains(q) } || row.character.category.lowercase().contains(q) ||
                    row.chats.any { it.title.lowercase().contains(q) }
            }
            // Characters with chats first (most recent chat on top), then the rest by name.
            .sortedWith(
                compareByDescending<CharacterChats> { it.chats.isNotEmpty() }
                    .thenByDescending { it.chats.firstOrNull()?.updatedAt ?: Long.MIN_VALUE }
                    .thenBy { it.character.name.lowercase() },
            )
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 28.dp)) {
        if (characters.isEmpty()) {
            item {
                EmptyState(
                    "No characters yet",
                    "Create a character or import a card — or find one in Discover. Characters you create or chat with show up here, with their chats listed under them.",
                )
            }
            item { Button(onClick = onCreateCharacter, modifier = Modifier.fillMaxWidth()) { Text("Create a character") } }
            return@LazyColumn
        }
        item {
            OutlinedTextField(
                value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(24.dp),
                placeholder = { Text("Search your characters and chats") }, leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
            )
            Spacer(Modifier.height(8.dp))
        }
        if (rows.isEmpty()) item { EmptyState("Nothing found", "No characters or chats match “${query.trim()}”.") }
        items(rows, key = { it.character.id }) { row ->
            val c = row.character
            CardBox(Modifier.padding(vertical = 4.dp)) {
                Row(
                    Modifier.fillMaxWidth().clickable { onOpenCharacter(c.id) }.padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(c.avatarPath, c.name, 48.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(c.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            c.tagline.ifBlank { if (row.chats.isEmpty()) "No chats yet" else "${row.chats.size} chat(s)" },
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                row.chats.forEach { chat ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onOpenChat(chat.id) }.padding(start = 60.dp, top = 8.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(chat.title.ifBlank { c.name }, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(chat.updatedAt)),
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().clickable { onNewChat(c) { onOpenChat(it) } }.padding(start = 60.dp, top = 8.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text("New chat", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
private fun FavoritesTab(
    favorites: List<CharacterEntity>, onOpenCharacter: (String) -> Unit, onOpenChat: (String) -> Unit,
    onNewChat: (CharacterEntity, (String) -> Unit) -> Unit,
) {
    if (favorites.isEmpty()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
            item { EmptyState("No favorites yet", "Tap the heart on a character profile to add it here.") }
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 28.dp)) {
        items(favorites, key = { it.id }) { c ->
            CardBox(Modifier.padding(vertical = 4.dp)) {
                Row(Modifier.fillMaxWidth().clickable { onOpenCharacter(c.id) }, verticalAlignment = Alignment.CenterVertically) {
                    Avatar(c.avatarPath, c.name, 48.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(c.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(c.tagline.ifBlank { "Favorite character" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    TextButton(onClick = { onNewChat(c) { onOpenChat(it) } }) { Text("New chat") }
                }
            }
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
