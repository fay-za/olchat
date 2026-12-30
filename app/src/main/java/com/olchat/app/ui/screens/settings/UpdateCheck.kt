package com.olchat.app.ui.screens.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import android.content.Context
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.olchat.app.data.update.InstallOutcome
import com.olchat.app.data.update.UpdateDownloadState
import com.olchat.app.data.update.UpdateRepository
import com.olchat.app.domain.update.UpdateChecker
import com.olchat.app.domain.update.UpdateInfo
import com.olchat.app.ui.components.CardBox
import com.olchat.app.ui.openRelease
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class UpdateViewModel @Inject constructor(private val repo: UpdateRepository) : ViewModel() {
    data class Ui(
        val current: String = "", val checking: Boolean = false, val checked: Boolean = false,
        val info: UpdateInfo? = null, val error: String? = null,
    )

    private val _ui = MutableStateFlow(Ui(current = repo.currentVersion()))
    val ui: StateFlow<Ui> = _ui.asStateFlow()
    val download: StateFlow<UpdateDownloadState> = repo.download

    fun check() {
        if (_ui.value.checking) return
        _ui.value = _ui.value.copy(checking = true, error = null)
        repo.resetDownload()
        viewModelScope.launch {
            runCatching { repo.check() }
                .onSuccess { info -> _ui.value = _ui.value.copy(checking = false, checked = true, info = info, error = null) }
                .onFailure { _ui.value = _ui.value.copy(checking = false, checked = true, info = null, error = "Couldn't check for updates right now. Check your connection and try again.") }
        }
    }

    fun downloadUpdate() {
        val info = _ui.value.info ?: return
        viewModelScope.launch { repo.downloadApk(info) }
    }

    fun installUpdate(context: Context): InstallOutcome {
        val ready = repo.download.value as? UpdateDownloadState.Ready ?: return InstallOutcome.Failed
        return repo.installApk(context, ready.file)
    }
}

/** Settings → General → Updates: manual check against the latest GitHub release. */
@Composable
fun UpdateCheckRow(vm: UpdateViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsState()
    val download by vm.download.collectAsState()
    val context = LocalContext.current
    var permissionHint by remember { mutableStateOf(false) }
    CardBox(Modifier.padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text("Check for updates", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    "Installed version ${ui.current}. New versions are published on GitHub (${UpdateChecker.GITHUB_REPO}).",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = vm::check, enabled = !ui.checking) { Text(if (ui.checking) "Checking…" else "Check") }
        }
        if (ui.checked && ui.info == null && ui.error == null) {
            Text("You're on the latest version.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp))
        }
        ui.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 6.dp)) }
        ui.info?.let { info ->
            Text(
                "Update available: OLChat ${info.latestVersion} (you have ${info.currentVersion})" + if (info.notes.isNotBlank()) " — ${info.notes}" else "",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp),
            )
            val downloading = download as? UpdateDownloadState.Downloading
            val ready = (download as? UpdateDownloadState.Ready)?.takeIf { it.version == info.latestVersion }
            val failed = download as? UpdateDownloadState.Failed
            if (info.apkUrl == null) {
                Text("This release has no APK attached — open the release page to download it.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                Button(onClick = { openRelease(context, info.url) }, modifier = Modifier.padding(top = 4.dp)) { Text("View release on GitHub") }
            } else {
                when {
                    downloading != null -> {
                        Text("Downloading update…" + (downloading.progress?.let { " ${(it * 100).toInt()}%" } ?: ""), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                        Spacer(Modifier.height(4.dp))
                        if (downloading.progress != null) LinearProgressIndicator(progress = { downloading.progress }, modifier = Modifier.fillMaxWidth())
                        else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    ready != null -> {
                        Text(
                            if (permissionHint) "Allow installs from OLChat in the settings screen that just opened, then tap “Install update” again."
                            else "Downloaded and verified. Tap “Install update” to open the Android package installer.",
                            style = MaterialTheme.typography.bodySmall, color = if (permissionHint) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                        Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                            Button(onClick = { permissionHint = vm.installUpdate(context) == InstallOutcome.NeedsPermission }) { Text("Install update") }
                            TextButton(onClick = { openRelease(context, info.url) }) { Text("Release page") }
                        }
                    }
                    failed != null -> {
                        Text(failed.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 6.dp))
                        Button(onClick = { permissionHint = false; vm.downloadUpdate() }, modifier = Modifier.padding(top = 4.dp)) { Text("Retry download") }
                    }
                    else -> {
                        Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                            Button(onClick = { permissionHint = false; vm.downloadUpdate() }) { Text("Download & install") }
                            TextButton(onClick = { openRelease(context, info.url) }) { Text("Release page") }
                        }
                    }
                }
            }
        }
    }
}
