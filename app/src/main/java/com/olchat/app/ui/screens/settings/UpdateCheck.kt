package com.olchat.app.ui.screens.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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

    fun check() {
        if (_ui.value.checking) return
        _ui.value = _ui.value.copy(checking = true, error = null)
        viewModelScope.launch {
            runCatching { repo.check() }
                .onSuccess { info -> _ui.value = _ui.value.copy(checking = false, checked = true, info = info, error = null) }
                .onFailure { _ui.value = _ui.value.copy(checking = false, checked = true, info = null, error = "Couldn't check for updates right now. Check your connection and try again.") }
        }
    }
}

/** Settings → General → Updates: manual check against the latest GitHub release. */
@Composable
fun UpdateCheckRow(vm: UpdateViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsState()
    val context = LocalContext.current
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
            Button(onClick = { openRelease(context, info.url) }, modifier = Modifier.padding(top = 4.dp)) { Text("View release on GitHub") }
        }
    }
}
