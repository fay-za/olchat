package com.olchat.app.ui.screens.friends

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.olchat.app.data.mirror.MirrorManager
import com.olchat.app.data.server.FriendRequest
import com.olchat.app.data.server.FriendUser
import com.olchat.app.data.server.GroupInviteDto
import com.olchat.app.data.server.ServerApi
import com.olchat.app.data.server.ServerException
import com.olchat.app.data.server.SocialRepository
import com.olchat.app.data.server.UserSearchItem
import com.olchat.app.ui.components.BackTopBar
import com.olchat.app.ui.components.CardBox
import com.olchat.app.ui.components.ErrorBanner
import com.olchat.app.ui.components.HelpLine
import com.olchat.app.ui.components.SectionHeader
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject

data class FriendsUi(
    val signedIn: Boolean = false,
    val loading: Boolean = false,
    val busy: Boolean = false,
    val friends: List<FriendUser> = emptyList(),
    val incoming: List<FriendRequest> = emptyList(),
    val outgoing: List<FriendRequest> = emptyList(),
    val invites: List<GroupInviteDto> = emptyList(),
    val query: String = "",
    val searchResults: List<UserSearchItem> = emptyList(),
    val searched: Boolean = false,
    val searching: Boolean = false,
    val error: String? = null,
    val info: String? = null,
)

@HiltViewModel
class FriendsViewModel @Inject constructor(
    private val api: ServerApi,
    private val social: SocialRepository,
    private val mirror: MirrorManager,
) : ViewModel() {
    private val _ui = MutableStateFlow(FriendsUi(signedIn = api.isSignedIn()))
    val ui: StateFlow<FriendsUi> = _ui.asStateFlow()

    init { refresh() }

    private fun friendly(e: Throwable): String = (e as? ServerException)?.message ?: e.message ?: "Something went wrong."

    fun refresh() {
        if (!api.isSignedIn()) { _ui.value = _ui.value.copy(signedIn = false, loading = false); return }
        _ui.value = _ui.value.copy(signedIn = true, loading = true)
        viewModelScope.launch {
            runCatching {
                val me = api.me()
                val res = social.friends()
                val inv = social.pendingInvites()
                Triple(me, res, inv)
            }.onSuccess { (_, res, inv) ->
                _ui.value = _ui.value.copy(
                    signedIn = true, loading = false, error = null, friends = res.friends, incoming = res.incoming, outgoing = res.outgoing, invites = inv,
                )
            }.onFailure { e ->
                if ((e as? ServerException)?.status == 401) _ui.value = _ui.value.copy(signedIn = false, loading = false)
                else _ui.value = _ui.value.copy(loading = false, error = friendly(e))
            }
        }
    }

    fun setQuery(q: String) { _ui.value = _ui.value.copy(query = q) }

    private fun run(info: String? = null, block: suspend () -> String?) {
        if (_ui.value.busy) return
        _ui.value = _ui.value.copy(busy = true, error = null, info = null)
        viewModelScope.launch {
            runCatching { block() }
                .onSuccess { msg -> _ui.value = _ui.value.copy(busy = false, info = msg ?: info, error = null); refresh() }
                .onFailure { e -> _ui.value = _ui.value.copy(busy = false, error = friendly(e)) }
        }
    }

    fun search() {
        val q = _ui.value.query.trim()
        if (q.length < 2) { _ui.value = _ui.value.copy(searchResults = emptyList(), searched = false, error = "Type at least 2 characters of a username."); return }
        _ui.value = _ui.value.copy(searching = true, error = null)
        viewModelScope.launch {
            runCatching { api.searchUsers(q) }
                .onSuccess { list -> _ui.value = _ui.value.copy(searching = false, searchResults = list, searched = true) }
                .onFailure { e -> _ui.value = _ui.value.copy(searching = false, error = friendly(e)) }
        }
    }

    fun sendRequest(username: String) = run {
        val name = username.trim()
        val res = api.sendFriendRequest(name)
        val q = _ui.value.query
        _ui.value = _ui.value.copy(query = "", searchResults = emptyList(), searched = false)
        if (res.status == "accepted") "You and $name are now friends." else "Friend request sent to $name." + if (q.isNotBlank()) "" else ""
    }

    fun acceptRequest(id: String) = run {
        val res = api.acceptFriendRequest(id)
        "You and ${res.friend?.username ?: "they"} are now friends."
    }

    fun declineRequest(request: FriendRequest, outgoing: Boolean) = run {
        api.declineFriendRequest(request.id)
        if (outgoing) "Request cancelled." else "Request declined."
    }

    fun removeFriend(friend: FriendUser) = run {
        api.removeFriend(friend.id)
        "Removed ${friend.username} from your friends."
    }

    fun acceptInvite(invite: GroupInviteDto, onOpenChat: (String) -> Unit) = run {
        val chatId = social.acceptInvite(invite.id)
        mirror.requestBackup()
        onOpenChat(chatId)
        "Joined “${invite.groupName}”. The group and its characters were added to your chats."
    }

    fun declineInvite(invite: GroupInviteDto) = run {
        social.declineInvite(invite.id)
        "Invitation to “${invite.groupName}” declined."
    }

    fun dismissMessage() { _ui.value = _ui.value.copy(error = null, info = null) }
}

@Composable
fun FriendsScreen(onBack: () -> Unit, onOpenChat: (String) -> Unit, onOpenAccount: () -> Unit, vm: FriendsViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsState()
    Scaffold(topBar = { BackTopBar("Friends", onBack) }) { padding ->
        if (!ui.signedIn) {
            Column(Modifier.fillMaxSize().padding(padding).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Friends need an OLChat account", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                HelpLine("Sign in under Settings → Account to add mutual friends, accept friend requests and invite friends to your group chats.")
                Spacer(Modifier.height(12.dp))
                Button(onClick = onOpenAccount) { Text("Open Account") }
            }
            return@Scaffold
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 36.dp)) {
            ui.error?.let { err -> item { ErrorBanner(err, Modifier.padding(vertical = 6.dp), onDismiss = vm::dismissMessage) } }
            ui.info?.let { msg -> item { CardBox(Modifier.padding(vertical = 6.dp)) { Text(msg, style = MaterialTheme.typography.bodyMedium) } } }

            if (ui.invites.isNotEmpty()) {
                item { SectionHeader("Group chat invitations") }
                items(ui.invites, key = { "inv-${it.id}" }) { inv ->
                    CardBox(Modifier.padding(vertical = 3.dp)) {
                        Text(inv.groupName.ifBlank { "Group chat" }, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            "From ${inv.inviterName.ifBlank { "a friend" }} · ${inv.memberCount} member(s)" +
                                if (inv.characterNames.isNotEmpty()) " · characters: ${inv.characterNames.joinToString(", ")}" else "",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                            Button(onClick = { vm.acceptInvite(inv, onOpenChat) }, enabled = !ui.busy) { Text("Accept & join") }
                            OutlinedButton(onClick = { vm.declineInvite(inv) }, enabled = !ui.busy) { Text("Decline") }
                        }
                    }
                }
            }

            if (ui.incoming.isNotEmpty()) {
                item { SectionHeader("Friend requests") }
                items(ui.incoming, key = { "in-${it.id}" }) { r ->
                    CardBox(Modifier.padding(vertical = 3.dp)) {
                        Text(r.fromUsername, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text("wants to be friends", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                            Button(onClick = { vm.acceptRequest(r.id) }, enabled = !ui.busy) { Text("Accept") }
                            OutlinedButton(onClick = { vm.declineRequest(r, outgoing = false) }, enabled = !ui.busy) { Text("Decline") }
                        }
                    }
                }
            }

            item { SectionHeader("Add a friend") }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = ui.query, onValueChange = vm::setQuery, modifier = Modifier.weight(1f), singleLine = true, shape = RoundedCornerShape(24.dp),
                        placeholder = { Text("Search by username") }, leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    )
                    TextButton(onClick = vm::search, enabled = !ui.searching && ui.query.isNotBlank()) { Text(if (ui.searching) "…" else "Search") }
                }
                HelpLine("Friendships are mutual: both people have to agree. Only mutual friends can be invited to group chats.")
                Spacer(Modifier.height(4.dp))
            }
            if (ui.searched) {
                if (ui.searchResults.isEmpty()) item {
                    CardBox(Modifier.padding(vertical = 3.dp)) {
                        Text("No account matches “${ui.query.trim()}” on this server.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                items(ui.searchResults, key = { "sr-${it.id}" }) { u ->
                    CardBox(Modifier.padding(vertical = 3.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(u.username, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            when {
                                u.isFriend -> Text("Friends", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                                u.hasIncomingRequest -> Button(onClick = {
                                    val req = ui.incoming.firstOrNull { it.fromUserId == u.id }
                                    if (req != null) vm.acceptRequest(req.id) else vm.sendRequest(u.username)
                                }, enabled = !ui.busy) { Text("Accept") }
                                u.hasOutgoingRequest -> Text("Request sent", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                else -> Button(onClick = { vm.sendRequest(u.username) }, enabled = !ui.busy) { Text("Add friend") }
                            }
                        }
                    }
                }
            }

            if (ui.outgoing.isNotEmpty()) {
                item { SectionHeader("Sent requests") }
                items(ui.outgoing, key = { "out-${it.id}" }) { r ->
                    CardBox(Modifier.padding(vertical = 3.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(r.toUsername, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                            TextButton(onClick = { vm.declineRequest(r, outgoing = true) }, enabled = !ui.busy) { Text("Cancel") }
                        }
                    }
                }
            }

            item { SectionHeader("My friends (${ui.friends.size})") }
            if (ui.friends.isEmpty() && !ui.loading) item { HelpLine("No friends yet. Search for someone's username above and send a request.") }
            items(ui.friends, key = { "fr-${it.id}" }) { f ->
                CardBox(Modifier.padding(vertical = 3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(f.username, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                            if (f.since > 0) Text(
                                "Friends since ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(f.since))}",
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = { vm.removeFriend(f) }, enabled = !ui.busy) { Text("Remove") }
                    }
                }
            }
            item { HelpLine("To invite a friend to a group chat: open the group chat → menu (⋮) → “Invite friends to this group”. Invitations arrive here.") }
        }
    }
}
