package com.olchat.app.ui.screens.discover

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import com.olchat.app.ui.i18n.Text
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.olchat.app.data.mirror.MirrorManager
import com.olchat.app.data.repository.ChatRepository
import com.olchat.app.data.repository.PersonaRepository
import com.olchat.app.data.repository.ReplyGenerator
import com.olchat.app.data.settings.SettingsRepository
import com.olchat.app.data.server.PublishingRepository
import com.olchat.app.data.server.RemoteCharacter
import com.olchat.app.data.server.ServerApi
import com.olchat.app.data.server.ServerComment
import com.olchat.app.data.server.ServerException
import com.olchat.app.data.server.ServerUser
import com.olchat.app.ui.components.BackTopBar
import com.olchat.app.ui.components.CardBox
import com.olchat.app.ui.components.ConfirmDialog
import com.olchat.app.ui.components.ErrorBanner
import com.olchat.app.ui.components.HelpLine
import com.olchat.app.ui.components.SectionHeader
import com.olchat.app.ui.components.SettingSwitch
import com.olchat.app.domain.character.CharacterTranslation
import com.olchat.app.ui.i18n.resolveLanguage
import com.olchat.app.domain.provider.ProviderError
import com.olchat.app.domain.provider.ProviderErrorKind
import com.olchat.app.domain.provider.ProviderException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject

private fun friendly(e: Throwable): String = (e as? ServerException)?.message ?: e.message ?: "Something went wrong."

// ======================= Browse / search =======================

data class DiscoverUi(
    val query: String = "",
    val sort: String = "new",
    val category: String = "",
    val categories: List<String> = emptyList(),
    val items: List<RemoteCharacter> = emptyList(),
    val page: Int = 1,
    val hasMore: Boolean = false,
    val total: Int = 0,
    val loading: Boolean = false,
    val error: String? = null,
    val signedIn: Boolean = false,
    /** Signed-in user id (used for comment deletion, follow button and the "your published character" hint). */
    val meId: String? = null,
)

@HiltViewModel
class DiscoverViewModel @Inject constructor(private val api: ServerApi) : ViewModel() {
    private val _ui = MutableStateFlow(DiscoverUi())
    val ui: StateFlow<DiscoverUi> = _ui.asStateFlow()

    init {
        _ui.value = _ui.value.copy(signedIn = api.isSignedIn())
        viewModelScope.launch {
            runCatching { api.categories() }.onSuccess { list -> _ui.value = _ui.value.copy(categories = list.map { it.name }.take(16)) }
        }
        if (api.isSignedIn()) viewModelScope.launch {
            runCatching { api.me() }.onSuccess { me -> _ui.value = _ui.value.copy(meId = me.id) }
        }
        search(reset = true)
    }

    fun setQuery(q: String) { _ui.value = _ui.value.copy(query = q) }
    fun setSort(sort: String) { if (_ui.value.sort != sort) { _ui.value = _ui.value.copy(sort = sort); search(reset = true) } }
    fun setCategory(c: String) { if (_ui.value.category != c) { _ui.value = _ui.value.copy(category = c); search(reset = true) } }

    fun search(reset: Boolean = true) {
        val s = _ui.value
        if (s.loading && !reset) return
        val page = if (reset) 1 else s.page + 1
        _ui.value = s.copy(loading = true, error = null, signedIn = api.isSignedIn())
        viewModelScope.launch {
            runCatching { api.searchCharacters(q = s.query.trim(), category = s.category, sort = s.sort, page = page, pageSize = 20) }
                .onSuccess { res ->
                    val cur = _ui.value
                    // Your own published characters are listed too; opening one uses your local copy (no duplicate import).
                    _ui.value = cur.copy(
                        items = if (reset) res.items else cur.items + res.items, page = page, hasMore = res.hasMore, total = res.total, loading = false, error = null,
                    )
                }
                .onFailure { e -> _ui.value = _ui.value.copy(loading = false, error = friendly(e)) }
        }
    }
}

/** Discover feed content, embedded as the default tab of the Home screen. */
@Composable
fun DiscoverTabContent(onOpenCharacter: (String) -> Unit, onOpenAccount: () -> Unit, modifier: Modifier = Modifier, vm: DiscoverViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsState()
    run {
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp), modifier = modifier.fillMaxSize()) {
            if (!ui.signedIn) item {
                HelpLine("Browsing works without an account. Sign in under Settings → Account to like, comment, follow creators or publish your own characters.")
                TextButton(onClick = onOpenAccount) { Text("Open Account settings") }
            }
            item {
                OutlinedTextField(
                    value = ui.query, onValueChange = vm::setQuery, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(24.dp),
                    placeholder = { Text("Search public characters") }, leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    trailingIcon = { TextButton(onClick = { vm.search(reset = true) }) { Text("Search") } },
                )
                Spacer(Modifier.height(6.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val sorts = listOf("new" to "New", "trending" to "Trending", "featured" to "Featured", "recommended" to "For you")
                    items(sorts) { (key, label) -> FilterChip(selected = ui.sort == key, onClick = { vm.setSort(key) }, label = { Text(label) }) }
                }
                if (ui.categories.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 2.dp)) {
                        item { FilterChip(selected = ui.category.isEmpty(), onClick = { vm.setCategory("") }, label = { Text("All") }) }
                        items(ui.categories) { c -> FilterChip(selected = ui.category == c, onClick = { vm.setCategory(c) }, label = { Text(c) }) }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
            ui.error?.let { err -> item { ErrorBanner(err, Modifier.padding(vertical = 6.dp)) } }
            if (ui.loading && ui.items.isEmpty()) item { HelpLine("Loading…") }
            if (!ui.loading && ui.items.isEmpty() && ui.error == null) item { HelpLine("No public characters found. Try a different search, sort or category.") }
            items(ui.items, key = { it.id }) { c ->
                DiscoverCard(c) { onOpenCharacter(c.id) }
            }
            if (ui.items.isNotEmpty()) item {
                Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (ui.hasMore) Button(onClick = { vm.search(reset = false) }, enabled = !ui.loading) { Text(if (ui.loading) "Loading…" else "Load more (${ui.total - ui.items.size} left)") }
                    else Text("That's all ${ui.total} result(s).", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun DiscoverCard(c: RemoteCharacter, onClick: () -> Unit) {
    CardBox(modifier = Modifier.padding(vertical = 4.dp), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            com.olchat.app.ui.components.Avatar(null, c.name, 52.dp, remoteData = c.card?.avatarData)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(c.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (c.tagline.isNotBlank()) Text(c.tagline, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(
                        c.creatorName.takeIf { it.isNotBlank() }?.let { "by $it" },
                        c.category.takeIf { it.isNotBlank() },
                        "♥ ${c.likesCount}", "💬 ${c.commentsCount}",
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                )
            }
        }
    }
}

// ======================= One public character =======================

data class DiscoverCharacterUi(
    val character: RemoteCharacter? = null,
    val comments: List<ServerComment> = emptyList(),
    val meId: String? = null,
    val following: Boolean = false,
    val loading: Boolean = true,
    val busy: Boolean = false,
    val error: String? = null,
    val info: String? = null,
    val signedIn: Boolean = false,
    /** Moderators and administrators can remove public characters from the directory. */
    val canModerate: Boolean = false,
    /** Non-English app language code characters can be translated into on copy (null when the app is in English). */
    val translateTarget: String? = null,
    val translateTargetName: String = "",
    val translateOnCopy: Boolean = false,
    val translating: Boolean = false,
)

@HiltViewModel
class DiscoverCharacterViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val api: ServerApi,
    private val publishing: PublishingRepository,
    private val chats: ChatRepository,
    private val personas: PersonaRepository,
    private val mirror: MirrorManager,
    private val generator: ReplyGenerator,
    private val settingsRepo: SettingsRepository,
) : ViewModel() {
    val characterId: String = checkNotNull(savedStateHandle["characterId"])
    private val _ui = MutableStateFlow(DiscoverCharacterUi(signedIn = api.isSignedIn()))
    val ui: StateFlow<DiscoverCharacterUi> = _ui.asStateFlow()

    init { load() }

    fun load() {
        _ui.value = _ui.value.copy(loading = true, error = null, signedIn = api.isSignedIn())
        viewModelScope.launch {
            runCatching {
                val ch = api.getCharacter(characterId)
                val comments = runCatching { api.comments(characterId) }.getOrNull()?.items.orEmpty()
                val me = if (api.isSignedIn()) runCatching { api.me() }.getOrNull() else null
                Triple(ch, comments, me)
            }.onSuccess { (ch, comments, me) ->
                val target = translateTarget()
                _ui.value = _ui.value.copy(
                    character = ch, comments = comments, meId = me?.id,
                    canModerate = me?.let { it.isAdmin || it.isModerator || it.role == "admin" || it.role == "moderator" } ?: false,
                    translateTarget = target, translateTargetName = target?.let { CharacterTranslation.languageName(it) }.orEmpty(),
                    loading = false,
                )
                if (ch.creatorId != null && api.isSignedIn()) {
                    runCatching { api.creator(ch.creatorId!!) }.onSuccess { u -> _ui.value = _ui.value.copy(following = u.isFollowing) }
                }
            }.onFailure { e -> _ui.value = _ui.value.copy(loading = false, error = friendly(e)) }
        }
    }

    fun setTranslateOnCopy(value: Boolean) { _ui.value = _ui.value.copy(translateOnCopy = value) }

    /** Non-English app language, used to offer translating a copied character into the app's language. */
    private suspend fun translateTarget(): String? {
        val code = resolveLanguage(settingsRepo.current().appearance.language)
        return code.takeIf { it != "en" }
    }

    private fun busy(block: suspend () -> String?) {
        if (_ui.value.busy) return
        _ui.value = _ui.value.copy(busy = true, error = null, info = null)
        viewModelScope.launch {
            runCatching { block() }
                .onSuccess { msg -> _ui.value = _ui.value.copy(busy = false, info = msg) }
                .onFailure { e -> _ui.value = _ui.value.copy(busy = false, error = friendly(e)) }
        }
    }

    fun toggleLike() = busy {
        val ch = _ui.value.character ?: return@busy null
        if (!api.isSignedIn()) throw ServerException(401, "signed_out", "Sign in under Settings → Account to like characters.")
        if (ch.liked) { api.unlike(characterId); _ui.value = _ui.value.copy(character = ch.copy(liked = false, likesCount = (ch.likesCount - 1).coerceAtLeast(0))) }
        else { api.like(characterId); _ui.value = _ui.value.copy(character = ch.copy(liked = true, likesCount = ch.likesCount + 1)) }
        null
    }

    fun toggleFollow() = busy {
        val ch = _ui.value.character ?: return@busy null
        val creatorId = ch.creatorId ?: return@busy null
        if (!api.isSignedIn()) throw ServerException(401, "signed_out", "Sign in under Settings → Account to follow creators.")
        if (_ui.value.following) { api.unfollow(creatorId); _ui.value = _ui.value.copy(following = false); "Unfollowed ${ch.creatorName}." }
        else { api.follow(creatorId); _ui.value = _ui.value.copy(following = true); "Following ${ch.creatorName}." }
    }

    fun addComment(body: String, onDone: () -> Unit) = busy {
        val text = body.trim()
        if (text.isEmpty()) throw ServerException(400, "empty", "Write a comment first.")
        if (!api.isSignedIn()) throw ServerException(401, "signed_out", "Sign in under Settings → Account to comment.")
        val saved = api.postComment(characterId, text)
        val ch = _ui.value.character
        _ui.value = _ui.value.copy(comments = listOf(saved) + _ui.value.comments, character = ch?.copy(commentsCount = (ch.commentsCount + 1)))
        onDone()
        null
    }

    fun deleteComment(id: String) = busy {
        api.deleteComment(id)
        val ch = _ui.value.character
        _ui.value = _ui.value.copy(comments = _ui.value.comments.filter { it.id != id }, character = ch?.copy(commentsCount = (ch.commentsCount - 1).coerceAtLeast(0)))
        null
    }

    /** Moderator/admin action: removes the public character from the server directory, then leaves the page. */
    fun deleteFromServer(onDeleted: () -> Unit) = busy {
        val ch = _ui.value.character ?: return@busy null
        api.adminDeleteCharacter(ch.id)
        onDeleted()
        "Removed ${ch.name} from the server."
    }

    /** Uses the configured AI provider to translate every character text field into [target], before saving locally. */
    private suspend fun translateRemote(ch: RemoteCharacter, target: String): RemoteCharacter {
        val source = CharacterTranslation.Source(
            name = ch.name, tagline = ch.tagline, description = ch.description, personality = ch.personality,
            scenarioText = ch.scenarioText, greeting = ch.greeting, exampleDialogue = ch.exampleDialogue,
            category = ch.category, tags = ch.tags,
        )
        val resolved = generator.resolveForCharacter(null, settingsRepo.current())
            ?: throw ProviderException(ProviderError(ProviderErrorKind.BAD_REQUEST, "No AI provider is set up yet. Add one in Settings → Providers to translate characters."))
        _ui.value = _ui.value.copy(translating = true)
        try {
            val reply = withContext(Dispatchers.Default) {
                generator.generateText(CharacterTranslation.prompt(source, target), resolved, maxTokens = minOf(2400, resolved.settings.maxTokens.coerceAtLeast(600)))
            }
            if (reply.isBlank()) throw ProviderException(ProviderError(ProviderErrorKind.UNKNOWN, "The model returned an empty translation. Try again."))
            val t = CharacterTranslation.parse(reply, source)
            return ch.copy(
                name = t.name, tagline = t.tagline, description = t.description, personality = t.personality,
                scenarioText = t.scenarioText, greeting = t.greeting, exampleDialogue = t.exampleDialogue,
                category = t.category, tags = t.tags, language = target,
            )
        } catch (e: ProviderException) {
            throw e
        } catch (e: Exception) {
            throw ProviderException(ProviderError(ProviderErrorKind.UNKNOWN, e.message?.takeIf { it.isNotBlank() } ?: "Couldn't translate the character. Try again."))
        } finally {
            _ui.value = _ui.value.copy(translating = false)
        }
    }

    private suspend fun ensureLocal(): String? {
        val ch = _ui.value.character ?: return null
        val target = _ui.value.translateTarget
        val remote = if (_ui.value.translateOnCopy && target != null) translateRemote(ch, target) else ch
        return publishing.importToLibrary(remote).id
    }

    fun addToLibrary() = busy {
        val localId = ensureLocal() ?: return@busy null
        mirror.requestBackup()
        if (_ui.value.translateOnCopy && _ui.value.translateTarget != null) "Translated and added to your library as a private copy. You can edit it like any character you created."
        else "Added to your library as a private copy. You can edit it like any character you created."
    }

    fun chatWith(onOpenChat: (String) -> Unit) = busy {
        val localId = ensureLocal() ?: return@busy null
        mirror.requestBackup()
        // Like the profile's Chat button: reuse the latest chat with this character; only start one if there is none.
        chats.latestChatForCharacter(localId)?.let { latest -> onOpenChat(latest.id); return@busy null }
        val persona = personas.preferred()
        val chat = chats.createChat(listOf(localId), persona?.id, null, title = "")
        mirror.requestBackup()
        onOpenChat(chat.id)
        null
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DiscoverCharacterScreen(onBack: () -> Unit, onOpenCreator: (String) -> Unit, onOpenChat: (String) -> Unit, vm: DiscoverCharacterViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsState()
    var commentText by remember { mutableStateOf("") }
    Scaffold(topBar = { BackTopBar(ui.character?.name ?: "Character", onBack) }) { padding ->
        val ch = ui.character
        if (ch == null) {
            Column(Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
                ui.error?.let { ErrorBanner(it) }
                if (ui.loading) HelpLine("Loading…")
            }
            return@Scaffold
        }
        var confirmModDelete by remember(ch.id) { mutableStateOf(false) }
        if (confirmModDelete) {
            ConfirmDialog(
                title = "Remove from server",
                text = "Delete “${ch.name}” from the public directory on the server? The author's copies on their devices are not touched.",
                confirmLabel = "Remove",
                destructive = true,
                onConfirm = { vm.deleteFromServer(onBack) },
                onDismiss = { confirmModDelete = false },
            )
        }
        Column(Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 40.dp)) {
            ui.error?.let { ErrorBanner(it, Modifier.padding(vertical = 6.dp)) }
            ui.info?.let { CardBox(modifier = Modifier.padding(vertical = 6.dp)) { Text(it, style = MaterialTheme.typography.bodyMedium) } }
            Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                com.olchat.app.ui.components.Avatar(null, ch.name, 104.dp, remoteData = ch.card?.avatarData)
                Spacer(Modifier.height(8.dp))
                Text(ch.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                if (ch.tagline.isNotBlank()) Text(ch.tagline, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (ch.creatorName.isNotBlank()) {
                    TextButton(onClick = { ch.creatorId?.let(onOpenCreator) }, enabled = ch.creatorId != null) { Text("by ${ch.creatorName}") }
                }
                if (ch.tags.isNotEmpty() || ch.category.isNotBlank()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        if (ch.category.isNotBlank()) com.olchat.app.ui.components.Pill(ch.category, selected = true) {}
                        ch.tags.forEach { t -> com.olchat.app.ui.components.Pill("#$t") {} }
                    }
                }
            }
            if (ui.translateTarget != null && ch.creatorId != ui.meId) {
                CardBox(modifier = Modifier.padding(top = 8.dp)) {
                    SettingSwitch(
                        "Translate character when copying to my device",
                        "Uses your default AI provider to translate the character into ${ui.translateTargetName} before it is saved. Names, messages and your library are not changed until you copy it.",
                        ui.translateOnCopy,
                        { vm.setTranslateOnCopy(it) },
                    )
                    if (ui.translating) { Text("Translating character…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
                }
            }
            Spacer(Modifier.height(8.dp))
            Button(onClick = { vm.chatWith(onOpenChat) }, enabled = !ui.busy, modifier = Modifier.fillMaxWidth()) { Text(if (ui.translating) "Translating…" else "Chat with ${ch.name}") }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.addToLibrary() }, enabled = !ui.busy, modifier = Modifier.weight(1f)) { Text(if (ui.translating) "Translating…" else "Add to library") }
                OutlinedButton(onClick = { vm.toggleLike() }, enabled = !ui.busy, modifier = Modifier.weight(1f)) {
                    Icon(if (ch.liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, contentDescription = if (ch.liked) "Unlike" else "Like", tint = if (ch.liked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                    Spacer(Modifier.width(6.dp)); Text("${ch.likesCount}")
                }
            }
            if (ch.creatorId != null && ui.meId != ch.creatorId) {
                OutlinedButton(onClick = { vm.toggleFollow() }, enabled = !ui.busy, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    Text(if (ui.following) "Following ${ch.creatorName} — tap to unfollow" else "Follow ${ch.creatorName}")
                }
            }
            if (ui.canModerate) {
                OutlinedButton(onClick = { confirmModDelete = true }, enabled = !ui.busy, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    Text(if (ch.creatorId == ui.meId) "Unpublish from server (your character)" else "Remove from server (moderator)", color = MaterialTheme.colorScheme.error)
                }
                HelpLine("Moderator tools: removing a character deletes its public copy on the server. It disappears from Discover for everyone.")
            }
            HelpLine(
                if (ch.creatorId != null && ch.creatorId == ui.meId) "This is your published character. “Chat with” and “Add to library” use your local copy in your library instead of importing a duplicate."
                else "“Chat with” saves a private copy in your library and opens a chat. “Add to library” only saves it. The original stays linked to its creator on the server.",
            )
            if (ch.description.isNotBlank()) DiscoverSection("About", ch.description)
            if (ch.personality.isNotBlank()) DiscoverSection("Personality", ch.personality)
            if (ch.scenarioText.isNotBlank()) DiscoverSection("Scenario / setting", ch.scenarioText)
            if (ch.greeting.isNotBlank()) DiscoverSection("Greeting", ch.greeting)
            if (ch.exampleDialogue.isNotBlank()) DiscoverSection("Example dialogue", ch.exampleDialogue)

            SectionHeader("Comments (${ch.commentsCount})")
            OutlinedTextField(commentText, { commentText = it }, placeholder = { Text(if (ui.signedIn) "Write a comment…" else "Sign in to comment") }, modifier = Modifier.fillMaxWidth(), maxLines = 4)
            TextButton(onClick = { vm.addComment(commentText) { commentText = "" } }, enabled = !ui.busy && commentText.isNotBlank()) { Text("Post comment") }
            if (ui.comments.isEmpty()) HelpLine("No comments yet.")
            ui.comments.forEach { c ->
                CardBox(modifier = Modifier.padding(vertical = 3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(c.username.ifBlank { "Someone" }, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                            Text(c.body, style = MaterialTheme.typography.bodyMedium)
                            Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(c.createdAt)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (ui.canModerate || (c.userId.isNotBlank() && c.userId == ui.meId)) {
                            IconButton(onClick = { vm.deleteComment(c.id) }, enabled = !ui.busy) { Icon(Icons.Filled.Delete, contentDescription = "Delete comment") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscoverSection(title: String, text: String) {
    CardBox(modifier = Modifier.padding(vertical = 5.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

// ======================= Creator profile =======================

data class CreatorUi(
    val user: ServerUser? = null,
    val characters: List<RemoteCharacter> = emptyList(),
    val loading: Boolean = true,
    val busy: Boolean = false,
    val error: String? = null,
    val signedIn: Boolean = false,
)

@HiltViewModel
class CreatorViewModel @Inject constructor(savedStateHandle: SavedStateHandle, private val api: ServerApi) : ViewModel() {
    val userId: String = checkNotNull(savedStateHandle["userId"])
    private val _ui = MutableStateFlow(CreatorUi(signedIn = api.isSignedIn()))
    val ui: StateFlow<CreatorUi> = _ui.asStateFlow()

    init { load() }

    fun load() {
        _ui.value = _ui.value.copy(loading = true, error = null, signedIn = api.isSignedIn())
        viewModelScope.launch {
            runCatching { api.creator(userId) to api.creatorCharacters(userId, pageSize = 50).items }
                .onSuccess { (u, list) -> _ui.value = _ui.value.copy(user = u, characters = list, loading = false) }
                .onFailure { e -> _ui.value = _ui.value.copy(loading = false, error = friendly(e)) }
        }
    }

    fun toggleFollow() {
        if (_ui.value.busy) return
        _ui.value = _ui.value.copy(busy = true, error = null)
        viewModelScope.launch {
            runCatching {
                if (!api.isSignedIn()) throw ServerException(401, "signed_out", "Sign in under Settings → Account to follow creators.")
                val u = _ui.value.user ?: return@runCatching
                if (u.isFollowing) api.unfollow(userId) else api.follow(userId)
            }.onSuccess {
                val u = _ui.value.user; if (u != null) _ui.value = _ui.value.copy(user = u.copy(isFollowing = !u.isFollowing, followers = (u.followers + if (u.isFollowing) 1 else -1).coerceAtLeast(0)), busy = false)
            }.onFailure { e -> _ui.value = _ui.value.copy(busy = false, error = friendly(e)) }
        }
    }
}

@Composable
fun CreatorScreen(onBack: () -> Unit, onOpenCharacter: (String) -> Unit, vm: CreatorViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsState()
    Scaffold(topBar = { BackTopBar(ui.user?.username?.let { "@$it" } ?: "Creator", onBack) }) { padding ->
        LazyColumn(contentPadding = PaddingValues(16.dp), modifier = Modifier.fillMaxSize().padding(padding)) {
            ui.error?.let { err -> item { ErrorBanner(err, Modifier.padding(bottom = 8.dp)) } }
            item {
                val u = ui.user
                if (u == null) { if (ui.loading) HelpLine("Loading…"); return@item }
                Text(u.username, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text("${u.publicCharacters} public character(s) · ${u.followers} follower(s) · following ${u.following}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!u.isMe && u.id.isNotBlank()) {
                    if (u.isFollowing) OutlinedButton(onClick = { vm.toggleFollow() }, enabled = !ui.busy, modifier = Modifier.padding(top = 8.dp)) { Text("Following — tap to unfollow") }
                    else Button(onClick = { vm.toggleFollow() }, enabled = !ui.busy, modifier = Modifier.padding(top = 8.dp)) { Text("Follow") }
                }
                Spacer(Modifier.height(10.dp))
            }
            if (!ui.loading && ui.user != null && ui.characters.isEmpty()) item { HelpLine("This creator has no public characters yet.") }
            items(ui.characters, key = { it.id }) { c -> DiscoverCard(c) { onOpenCharacter(c.id) } }
        }
    }
}
