package com.olchat.app.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.olchat.app.data.server.ServerApi
import com.olchat.app.data.server.ServerException
import com.olchat.app.data.server.ServerUser
import com.olchat.app.data.server.SyncRepository
import com.olchat.app.data.settings.AppSettings
import com.olchat.app.data.settings.SettingsRepository
import com.olchat.app.ui.components.BackTopBar
import com.olchat.app.ui.components.CardBox
import com.olchat.app.ui.components.ConfirmDialog
import com.olchat.app.ui.components.ErrorBanner
import com.olchat.app.ui.components.HelpLine
import com.olchat.app.ui.components.SectionHeader
import com.olchat.app.ui.components.SettingSwitch
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject

data class AccountUiState(
    val signedIn: Boolean = false,
    val user: ServerUser? = null,
    val busy: Boolean = false,
    val syncing: Boolean = false,
    val error: String? = null,
    val info: String? = null,
)

@HiltViewModel
class AccountViewModel @Inject constructor(
    private val settingsRepo: SettingsRepository,
    private val api: ServerApi,
    private val sync: SyncRepository,
) : ViewModel() {
    val settings: StateFlow<AppSettings> = settingsRepo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())
    private val _ui = MutableStateFlow(AccountUiState(signedIn = api.isSignedIn()))
    val ui: StateFlow<AccountUiState> = _ui.asStateFlow()

    init { refreshMe() }

    fun refreshMe() {
        if (!api.isSignedIn()) { _ui.value = _ui.value.copy(signedIn = false, user = null); return }
        viewModelScope.launch {
            runCatching { api.me() }
                .onSuccess { _ui.value = _ui.value.copy(signedIn = true, user = it, error = null) }
                .onFailure { e ->
                    if ((e as? ServerException)?.status == 401) _ui.value = _ui.value.copy(signedIn = false, user = null)
                    else _ui.value = _ui.value.copy(error = friendly(e))
                }
        }
    }

    private fun friendly(e: Throwable): String = when (e) {
        is ServerException -> e.message ?: "Something went wrong."
        else -> e.message ?: "Something went wrong."
    }

    private fun run(busy: Boolean = true, block: suspend () -> String?) {
        if (_ui.value.busy || _ui.value.syncing) return
        _ui.value = _ui.value.copy(busy = busy, error = null, info = null)
        viewModelScope.launch {
            runCatching { block() }
                .onSuccess { msg -> _ui.value = _ui.value.copy(signedIn = api.isSignedIn(), busy = false, info = msg, error = null); refreshMe() }
                .onFailure { e -> _ui.value = _ui.value.copy(busy = false, syncing = false, error = friendly(e)) }
        }
    }

    fun login(username: String, password: String) = run {
        if (username.isBlank() || password.isEmpty()) throw ServerException(400, "missing", "Enter your username and password.")
        val user = api.login(username, password)
        val res = runCatching { sync.syncNow() }.getOrNull()
        "Signed in as ${user.username}." + (res?.let { " Synced ${it.pushed} upload(s), ${it.applied} update(s)." } ?: "")
    }

    fun register(username: String, password: String, email: String, inviteCode: String) = run {
        if (username.isBlank() || password.isEmpty()) throw ServerException(400, "missing", "Choose a username and password.")
        val user = api.register(username, password, email.trim().ifBlank { null }, inviteCode.trim().ifBlank { null })
        val res = runCatching { sync.syncNow() }.getOrNull()
        "Account created. Welcome, ${user.username}!" + (res?.let { " Synced ${it.pushed} upload(s), ${it.applied} update(s)." } ?: "")
    }

    fun logout() = run {
        api.logout(); settingsRepo.setLastSyncAt(0); "Signed out. Your data stays on this device."
    }

    fun syncNow() {
        if (_ui.value.busy || _ui.value.syncing) return
        if (!api.isSignedIn()) { _ui.value = _ui.value.copy(error = "Sign in first.", info = null); return }
        _ui.value = _ui.value.copy(syncing = true, error = null, info = null)
        viewModelScope.launch {
            runCatching { sync.syncNow() }
                .onSuccess { s ->
                    val extra = listOfNotNull(
                        s.conflicts.takeIf { it > 0 }?.let { "$it conflict(s) are being re-synced" },
                        s.rejected.takeIf { it > 0 }?.let { "$it item(s) refused by the server" },
                    ).joinToString(", ")
                    _ui.value = _ui.value.copy(syncing = false, info = "Synced: ${s.pushed} uploaded, ${s.applied} updated from the server." + if (extra.isNotEmpty()) " ($extra)" else "")
                    refreshMe()
                }
                .onFailure { e -> _ui.value = _ui.value.copy(syncing = false, error = friendly(e)) }
        }
    }

    fun updateEmail(email: String) = run {
        val u = api.updateEmail(email.trim().ifBlank { null }); "Email saved for ${u.username}."
    }

    fun changePassword(current: String, next: String) = run {
        api.changePassword(current, next); "Password changed. Other devices were signed out."
    }

    fun deleteAccount(password: String) = run {
        api.deleteAccount(password); settingsRepo.setLastSyncAt(0); "Your account and its cloud data were deleted. Data on this device is kept."
    }

    fun dismissMessage() { _ui.value = _ui.value.copy(error = null, info = null) }

    // ---- server settings ----
    fun saveServerUrl(url: String) = run {
        val normalized = api.normalizeBase(url)
        val old = settingsRepo.current().serverUrl.trimEnd('/')
        if (normalized != old) {
            if (api.isSignedIn()) api.clearLocalSession()
            settingsRepo.setServerUrl(normalized)
            settingsRepo.setLastSyncAt(0)
            _ui.value = _ui.value.copy(signedIn = false, user = null)
            "Server address saved. Sign in again; the next sync uploads this device's data to the new server."
        } else "Server address unchanged."
    }

    fun testConnection(url: String, onResult: (Boolean, String) -> Unit) {
        viewModelScope.launch {
            runCatching { api.testConnection(url.ifBlank { null }) }
                .onSuccess { ok -> onResult(ok, if (ok) "Connected. The server is healthy." else "The server answered, but not like an OLChat server.") }
                .onFailure { e -> onResult(false, friendly(e)) }
        }
    }

    fun setAutoSync(v: Boolean) { viewModelScope.launch { settingsRepo.setAutoSync(v) } }
}

@Composable
fun AccountScreen(onBack: () -> Unit, vm: AccountViewModel = hiltViewModel()) {
    val s by vm.settings.collectAsState()
    val ui by vm.ui.collectAsState()
    var mode by remember { mutableStateOf("signin") } // signin | register
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var invite by remember { mutableStateOf("") }
    var currentPw by remember { mutableStateOf("") }
    var newPw by remember { mutableStateOf("") }
    var newEmail by remember { mutableStateOf("") }
    var deletePw by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }
    var loadedEmail by remember { mutableStateOf(false) }
    LaunchedEffect(ui.user?.email) { if (!loadedEmail && ui.user != null) { newEmail = ui.user?.email.orEmpty(); loadedEmail = true } }

    Scaffold(topBar = { BackTopBar("Account", onBack) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp)) {
            ui.error?.let { ErrorBanner(it) }
            ui.info?.let { CardBox { Text(it, style = MaterialTheme.typography.bodyMedium) } }
            if (!ui.signedIn) {
                SectionHeader("Sign in or create an account")
                HelpLine("Accounts are optional: OLChat works fully offline. Signing in lets you back up your characters and chats to your server and publish characters. The server: ${s.serverUrl}")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (mode == "signin") Button(onClick = { mode = "register" }, enabled = !ui.busy) { Text("Create account") }
                    else OutlinedButton(onClick = { mode = "signin" }, enabled = !ui.busy) { Text("I already have an account") }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(username, { username = it }, label = { Text("Username") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(password, { password = it }, label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth())
                if (mode == "register") {
                    OutlinedTextField(email, { email = it }, label = { Text("Email (optional)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(invite, { invite = it }, label = { Text("Invite code (only if your server requires one)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { if (mode == "signin") vm.login(username, password) else vm.register(username, password, email, invite) },
                    enabled = !ui.busy && username.isNotBlank() && password.isNotEmpty(), modifier = Modifier.fillMaxWidth(),
                ) { if (ui.busy) CircularProgressIndicator(Modifier.height(18.dp).padding(end = 8.dp), strokeWidth = 2.dp) ; Text(if (mode == "signin") "Sign in" else "Create account") }
                HelpLine("Passwords must be at least 8 characters with a letter and a number. Tokens are kept in the Android Keystore.")
            } else {
                SectionHeader("Signed in")
                CardBox {
                    Text(ui.user?.username ?: s.serverUsername, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(s.serverUrl, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    ui.user?.email?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    val role = ui.user?.role.orEmpty()
                    if (role == "admin" || role == "moderator") {
                        Text(if (role == "admin") "Administrator" else "Moderator", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = vm::syncNow, enabled = !ui.syncing && !ui.busy) { Text(if (ui.syncing) "Syncing…" else "Sync now") }
                    OutlinedButton(onClick = vm::logout, enabled = !ui.syncing && !ui.busy) { Text("Sign out") }
                }
                HelpLine("Last sync: ${if (s.lastSyncAt == 0L) "never" else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(s.lastSyncAt))}. Sync uploads changes from this device and downloads changes from your other devices; the newest edit wins. Provider API keys, themes and settings are never uploaded.")

                SectionHeader("Email")
                OutlinedTextField(newEmail, { newEmail = it }, label = { Text("Email (optional)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth())
                TextButton(onClick = { vm.updateEmail(newEmail) }, enabled = !ui.busy) { Text("Save email") }

                SectionHeader("Change password")
                OutlinedTextField(currentPw, { currentPw = it }, label = { Text("Current password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(newPw, { newPw = it }, label = { Text("New password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                TextButton(onClick = { vm.changePassword(currentPw, newPw); currentPw = ""; newPw = "" }, enabled = !ui.busy && currentPw.isNotEmpty() && newPw.isNotEmpty()) { Text("Change password") }

                SectionHeader("Delete account")
                HelpLine("Deletes your account and its cloud data (characters you published, likes, comments, follows). Your local chats on this device are kept.")
                OutlinedTextField(deletePw, { deletePw = it }, label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                TextButton(onClick = { confirmDelete = true }, enabled = !ui.busy && deletePw.isNotEmpty()) { Text("Delete my account", color = MaterialTheme.colorScheme.error) }
                if (confirmDelete) ConfirmDialog(
                    title = "Delete your OLChat account?",
                    text = "This cannot be undone. Published characters, comments, likes and follows on the server are removed. Local data on this device stays.",
                    confirmLabel = "Delete account",
                    onConfirm = { confirmDelete = false; vm.deleteAccount(deletePw); deletePw = "" },
                    onDismiss = { confirmDelete = false },
                )
            }
        }
    }
}

@Composable
fun ServerSettingsScreen(onBack: () -> Unit, vm: AccountViewModel = hiltViewModel(), onOpenAccount: () -> Unit) {
    val s by vm.settings.collectAsState()
    val ui by vm.ui.collectAsState()
    var url by remember { mutableStateOf(s.serverUrl) }
    LaunchedEffect(s.serverUrl) { url = s.serverUrl }
    var testResult by remember { mutableStateOf<String?>(null) }
    Scaffold(topBar = { BackTopBar("Server and sync", onBack) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp)) {
            ui.error?.let { ErrorBanner(it) }
            ui.info?.let { CardBox { Text(it, style = MaterialTheme.typography.bodyMedium) } }
            SectionHeader("Server")
            HelpLine("OLChat can sync your own characters and chats between your devices and publish characters to the community server. The default server is ${AppSettings.DEFAULT_SERVER_URL}. You can also run your own (see the server/ folder in the project).")
            OutlinedTextField(url, { url = it; testResult = null }, label = { Text("Server address (with the /olchat-api prefix)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.saveServerUrl(url) }, enabled = !ui.busy) { Text("Save") }
                OutlinedButton(onClick = { vm.testConnection(url) { _, msg -> testResult = msg } }, enabled = !ui.busy) { Text("Test connection") }
            }
            testResult?.let { HelpLine(it) }
            HelpLine("Public servers must use https:// (plain http:// is only accepted for local/LAN addresses). Changing the server signs you out of the old one.")

            SectionHeader("Sync")
            CardBox(onClick = onOpenAccount) {
                Text(if (ui.signedIn) "Signed in as ${ui.user?.username ?: s.serverUsername}" else "Not signed in", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(if (ui.signedIn) "Tap to manage account, sync now, change password or delete account" else "Tap to sign in or create an account", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            SettingSwitch(
                "Automatic sync", "Sync quietly when the app starts and after replies arrive. Manual: Account → Sync now.", s.autoSync, vm::setAutoSync,
            )
            HelpLine("Last sync: ${if (s.lastSyncAt == 0L) "never" else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(s.lastSyncAt))}")
            HelpLine("Synced: characters, personas, scenarios, chats, messages, pinned memories and scenario progress. Never synced: provider API keys, voice/API secrets, themes, app settings and your folder backup path.")
        }
    }
}
