package com.olchat.app.ui.screens.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Dialog for inviting mutual friends into the current group chat (creates the shared group on first use). */
@Composable
fun InviteFriendsDialog(vm: ChatViewModel, onOpenFriends: () -> Unit) {
    val invite by vm.invite.collectAsState()
    if (!invite.open) return
    AlertDialog(
        onDismissRequest = vm::closeInviteSheet,
        title = { Text("Invite friends to this group") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                invite.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                invite.info?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (invite.loading) {
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.height(18.dp).padding(end = 8.dp), strokeWidth = 2.dp)
                        Text("Preparing the shared group…", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (invite.groupReady) {
                    Spacer(Modifier.height(8.dp))
                    when {
                        invite.friends.isEmpty() -> Text(
                            "You have no friends yet. Add mutual friends under Settings → Friends, then come back here to invite them.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        else -> invite.friends.forEach { f ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(f.username, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(vertical = 6.dp))
                                val invited = f.id in invite.invited
                                val sending = invite.inviting == f.id
                                TextButton(onClick = { vm.inviteFriend(f.id) }, enabled = !invited && invite.inviting == null) {
                                    Text(if (invited) "Invited" else if (sending) "Inviting…" else "Invite")
                                }
                            }
                        }
                    }
                    HelpNote()
                }
            }
        },
        confirmButton = { TextButton(onClick = vm::closeInviteSheet) { Text("Done") } },
        dismissButton = { TextButton(onClick = onOpenFriends) { Text("Friends & invitations") } },
    )
}

@Composable
private fun HelpNote() {
    Text(
        "Each invited friend gets their own copy of the group and its characters on accept; new messages and AI replies are shared while the chat is open on either device.",
        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp),
    )
}
