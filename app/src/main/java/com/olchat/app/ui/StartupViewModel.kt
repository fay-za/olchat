package com.olchat.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.olchat.app.data.db.ThemeEntity
import com.olchat.app.data.mirror.FolderState
import com.olchat.app.data.mirror.MirrorManager
import com.olchat.app.data.mirror.MirrorScan
import com.olchat.app.data.mirror.RestoreMode
import com.olchat.app.data.mirror.RestoreOffer
import com.olchat.app.data.repository.ThemeRepository
import com.olchat.app.data.server.SyncRepository
import com.olchat.app.data.update.UpdateRepository
import com.olchat.app.domain.update.UpdateInfo
import com.olchat.app.data.settings.AppSettings
import com.olchat.app.data.settings.SettingsRepository
import com.olchat.app.ui.components.CardBox
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * App-level state: theme inputs, the gentle first-launch folder reminder, and the restore offer shown when
 * the database is empty but a connected OLChat folder already contains data.
 */
@HiltViewModel
class StartupViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepo: SettingsRepository,
    themeRepo: ThemeRepository,
    private val mirror: MirrorManager,
    private val sync: SyncRepository,
    private val updateRepo: UpdateRepository,
) : ViewModel() {
    val settings: StateFlow<AppSettings> = settingsRepo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())
    val customThemes: StateFlow<List<ThemeEntity>> = themeRepo.observeAll().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _offer = MutableStateFlow<RestoreOffer?>(null)
    val offer: StateFlow<RestoreOffer?> = _offer.asStateFlow()
    private val _offerScan = MutableStateFlow<MirrorScan?>(null)
    val offerScan: StateFlow<MirrorScan?> = _offerScan.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()
    private val _update = MutableStateFlow<UpdateInfo?>(null)
    val update: StateFlow<UpdateInfo?> = _update.asStateFlow()

    init {
        viewModelScope.launch { checkLaunchRestore() }
        // Quiet cloud sync at start when signed in with automatic sync enabled (does nothing otherwise).
        viewModelScope.launch { sync.syncSilently() }
        viewModelScope.launch { checkForUpdate() }
    }

    /** Checks GitHub for a newer release; shows the notice unless the user already dismissed this exact version. */
    private suspend fun checkForUpdate() {
        val info = runCatching { updateRepo.check() }.getOrNull() ?: return
        if (info.latestTag != settingsRepo.current().updateNoticeDismissedVersion) _update.value = info
    }

    fun dismissUpdate() {
        val tag = _update.value?.latestTag ?: return
        _update.value = null
        viewModelScope.launch { settingsRepo.setUpdateNoticeDismissedVersion(tag) }
    }

    private suspend fun checkLaunchRestore() {
        val s = settingsRepo.current()
        val uri = s.mirrorFolderUri ?: return
        if (mirror.folderState(s) != FolderState.READY) return
        val (decision, scan) = mirror.restoreOffer(uri)
        if (decision == RestoreOffer.RESTORE && scan != null) {
            _offer.value = RestoreOffer.RESTORE
            _offerScan.value = scan
        }
    }

    fun onFolderChosen(uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        viewModelScope.launch {
            settingsRepo.setMirrorFolder(uri.toString())
            val (decision, scan) = mirror.restoreOffer(uri.toString())
            if (decision != RestoreOffer.NONE && scan != null) {
                _offer.value = decision
                _offerScan.value = scan
            } else if (decision == RestoreOffer.NONE) {
                val report = runCatching { mirror.backupNow() }.getOrNull()
                _message.value = if (report != null) "Folder connected. OLChat now keeps a copy of your characters, chats and settings there, so they survive uninstalling." else "Folder connected, but OLChat couldn't write to it yet."
            }
        }
    }

    fun restore(mode: RestoreMode) {
        val scan = _offerScan.value ?: return
        _offer.value = null
        _offerScan.value = null
        viewModelScope.launch {
            val report = runCatching { mirror.restore(scan, mode) }.getOrNull()
            _message.value = if (report != null) "Restored ${scan.itemCount} item(s) from your folder. API keys are never stored in the folder, so re-enter them under Settings → Providers if needed." else "Restore failed. You can try again from Settings → Data and storage."
        }
    }

    fun dismissOffer() { _offer.value = null; _offerScan.value = null }
    fun clearMessage() { _message.value = null }
    fun dismissReminder() { viewModelScope.launch { settingsRepo.setFolderPromptDismissed(true) } }
}

/** Gentle first-launch (or lost-permission) reminder shown at the top of Home. */
@Composable
fun FolderReminderBanner(vm: StartupViewModel) {
    val settings by vm.settings.collectAsState()
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) vm.onFolderChosen(uri) }
    val uri = settings.mirrorFolderUri
    val lost = uri != null && remember(uri) {
        context.contentResolver.persistedUriPermissions.none { it.uri.toString() == uri && it.isReadPermission && it.isWritePermission }
    }
    when {
        uri == null && !settings.folderPromptDismissed -> CardBox(modifier = Modifier.padding(bottom = 8.dp)) {
            Text("Keep your data if you uninstall", style = MaterialTheme.typography.titleSmall, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
            Text("Right now your characters and chats live only inside the app, and Android deletes them when you uninstall it. Choose an “OLChat” folder in Documents to keep a readable copy that survives reinstalling. You can skip this — the app works without it, and you can set it up later in Settings → Data and storage.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.Button(onClick = { picker.launch(null) }) { Text("Choose folder") }
                TextButton(onClick = vm::dismissReminder) { Text("Skip for now") }
            }
        }
        lost -> CardBox(modifier = Modifier.padding(bottom = 8.dp)) {
            Text("Folder access was lost", style = MaterialTheme.typography.titleSmall, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
            Text("OLChat can no longer write to your backup folder (this happens after reinstalling or if the folder was moved). Your saved files are still there — choose the folder again to reconnect it and restore your data.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            androidx.compose.material3.Button(onClick = { picker.launch(null) }) { Text("Choose folder again") }
        }
    }
}

/** Opens an http(s) link in the browser (used for the release page). */
fun openRelease(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}

/**
 * Home banner shown when a newer OLChat release exists on GitHub: names the version and links to the release
 * page. "Not now" hides it for that version; the next release shows it again.
 */
@Composable
fun UpdateBanner(vm: StartupViewModel) {
    val info by vm.update.collectAsState()
    val current = info ?: return
    val context = LocalContext.current
    CardBox(modifier = Modifier.padding(bottom = 8.dp)) {
        Text("Update available: OLChat ${current.latestVersion}", style = MaterialTheme.typography.titleSmall, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
        Text(
            "You have ${current.currentVersion}. Download the new APK from its GitHub release page." + if (current.notes.isNotBlank()) " ${current.notes}" else "",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            androidx.compose.material3.Button(onClick = { openRelease(context, current.url) }) { Text("View release") }
            TextButton(onClick = vm::dismissUpdate) { Text("Not now") }
        }
    }
}

@Composable
fun StartupDialogs(vm: StartupViewModel) {
    val offer by vm.offer.collectAsState()
    val scan by vm.offerScan.collectAsState()
    val message by vm.message.collectAsState()
    offer?.let { o ->
        AlertDialog(
            onDismissRequest = vm::dismissOffer,
            title = { Text(if (o == RestoreOffer.RESTORE) "Restore my data?" else "Merge or replace?") },
            text = {
                Column {
                    Text(
                        if (o == RestoreOffer.RESTORE) "OLChat found saved data in your folder while the app's own database is empty. Restore it now?"
                        else "Both this phone and your OLChat folder contain data. Merge keeps the newest version of every item from both sides; Replace uses the folder's data and discards what is only on this phone.",
                    )
                    scan?.let { s ->
                        Text(
                            "Folder: ${s.characters.size} characters, ${s.chats.size} chats, ${s.personas.size} personas, ${s.scenarios.size} scenarios, ${s.themes.size} themes, ${s.providers.size} provider configs." + if (s.skipped.isNotEmpty()) " ${s.skipped.size} file(s) will be skipped (corrupt or from a newer version)." else "",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    Text("The folder never contains API keys, so you may need to re-enter them.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                }
            },
            confirmButton = {
                Row {
                    if (o == RestoreOffer.MERGE_OR_REPLACE) TextButton(onClick = { vm.restore(RestoreMode.MERGE) }) { Text("Merge") }
                    TextButton(onClick = { vm.restore(RestoreMode.REPLACE) }) { Text(if (o == RestoreOffer.RESTORE) "Restore" else "Replace") }
                }
            },
            dismissButton = { TextButton(onClick = vm::dismissOffer) { Text("Cancel") } },
        )
    }
    message?.let { text ->
        AlertDialog(
            onDismissRequest = vm::clearMessage,
            title = { Text("OLChat folder") },
            text = { Text(text) },
            confirmButton = { TextButton(onClick = vm::clearMessage) { Text("OK") } },
        )
    }
}
