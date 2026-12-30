package com.olchat.app.ui.screens.settings

import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.olchat.app.data.db.ThemeEntity
import com.olchat.app.data.mirror.MirrorManager
import com.olchat.app.data.repository.ThemeRepository
import com.olchat.app.data.settings.AppSettings
import com.olchat.app.data.settings.SettingsRepository
import com.olchat.app.data.storage.FileStore
import com.olchat.app.domain.model.AppearanceSettings
import com.olchat.app.domain.model.TextStyleSlot
import com.olchat.app.domain.model.TextStyleSpec
import com.olchat.app.domain.model.TextStyles
import com.olchat.app.domain.model.ThemeConfig
import com.olchat.app.domain.model.WallpaperConfig
import com.olchat.app.domain.model.WallpaperScale
import com.olchat.app.domain.model.WallpaperType
import com.olchat.app.domain.theme.ThemeCatalog
import com.olchat.app.domain.theme.ThemeDerivation
import com.olchat.app.ui.components.BackTopBar
import com.olchat.app.ui.components.CardBox
import com.olchat.app.ui.components.ConfirmDialog
import com.olchat.app.ui.components.ErrorBanner
import com.olchat.app.ui.components.HelpLine
import com.olchat.app.ui.components.Pill
import com.olchat.app.ui.components.SectionHeader
import com.olchat.app.ui.components.SettingSwitch
import com.olchat.app.ui.components.SliderRow
import com.olchat.app.ui.components.annotatedColor
import com.olchat.app.ui.components.annotateMessage
import com.olchat.app.ui.screens.chat.WallpaperBox
import com.olchat.app.ui.theme.LocalAppearance
import com.olchat.app.ui.theme.LocalOlTheme
import com.olchat.app.ui.theme.PreviewTheme
import com.olchat.app.ui.util.shareText
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltViewModel
class AppearanceViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepo: SettingsRepository,
    private val themes: ThemeRepository,
    private val mirror: MirrorManager,
    private val files: FileStore,
) : ViewModel() {
    val settings: StateFlow<AppSettings> = settingsRepo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())
    val customThemes: StateFlow<List<ThemeEntity>> = themes.observeAll().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()
    fun clearMessage() { _message.value = null }

    fun updateAppearance(transform: (AppearanceSettings) -> AppearanceSettings) {
        viewModelScope.launch { settingsRepo.updateAppearance(transform); mirror.requestBackup() }
    }
    fun applyTheme(id: String) = updateAppearance { it.copy(themeId = id) }
    fun applyLanguage(id: String) = updateAppearance { it.copy(language = id) }
    fun deleteTheme(id: String) {
        viewModelScope.launch {
            themes.delete(id)
            if (settingsRepo.current().appearance.themeId == id) settingsRepo.updateAppearance { it.copy(themeId = "dark") }
            mirror.requestBackup()
        }
    }
    fun setWallpaper(w: WallpaperConfig) { viewModelScope.launch { settingsRepo.setWallpaper(w); mirror.requestBackup() } }

    fun importWallpaperImage(uri: Uri, onDone: (String) -> Unit) {
        viewModelScope.launch { files.importImageFromUri(uri, FileStore.Kind.WALLPAPER)?.let(onDone) }
    }

    fun pickThemeFile(uri: Uri) {
        viewModelScope.launch {
            val text = withContext(Dispatchers.IO) { runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull() }
            if (text == null) _message.value = "Couldn't read that file." else importThemeText(text)
        }
    }

    fun importThemeText(text: String) {
        runCatching { themes.import(text) }.fold(
            onSuccess = { (name, config) ->
                viewModelScope.launch {
                    val saved = themes.save(null, name, config)
                    _message.value = "Imported theme “${saved.name}”. Tap it to apply, or edit it to fine-tune."
                    mirror.requestBackup()
                }
            },
            onFailure = { _message.value = "That file isn't a readable OLChat theme. Nothing was changed." },
        )
    }

    fun deleteWallpaperFile(path: String?) { files.deleteFile(path) }

    fun exportTheme(entity: ThemeEntity) {
        context.shareText("OLChat theme: ${entity.name}", themes.export(entity))
    }
}

@Composable
private fun ColorRow(label: String, color: Long, onChange: (Long) -> Unit) {
    var pick by remember { mutableStateOf(false) }
    Row(modifier = Modifier.fillMaxWidth().clickable { pick = true }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(30.dp).clip(CircleShape).background(Color(color)).border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape))
        Spacer(Modifier.width(12.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text("#%06X".format(color and 0xFFFFFF), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (pick) ColorPickerDialog(label, color, onPick = { onChange(it); pick = false }, onDismiss = { pick = false })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColorPickerDialog(title: String, initial: Long, onPick: (Long) -> Unit, onDismiss: () -> Unit) {
    var hex by remember { mutableStateOf("#%06X".format(initial and 0xFFFFFF)) }
    val parsed = remember(hex) { Regex("^#?([0-9a-fA-F]{6})$").find(hex.trim())?.groupValues?.get(1)?.toLongOrNull(16)?.let { 0xFF000000L or it } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(Color(parsed ?: initial)))
                    Spacer(Modifier.width(12.dp))
                    OutlinedTextField(value = hex, onValueChange = { hex = it.take(7) }, label = { Text("Hex colour (#RRGGBB)") }, singleLine = true, isError = parsed == null, modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
                Text("Quick picks", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                    listOf(0xFFFFFFFF, 0xFFF2F3F7, 0xFFA4A8B8, 0xFF5C5F6E, 0xFF232733, 0xFF101216, 0xFF000000, 0xFF8C8CFF, 0xFF5B5BD6, 0xFF4F4FBF, 0xFF38BDF8, 0xFF4ADE80, 0xFFFACC15, 0xFFFB923C, 0xFFEF4444, 0xFFEC4899, 0xFF7C5CDB, 0xFF14B8A6).forEach { c ->
                        Box(Modifier.size(30.dp).clip(CircleShape).background(Color(c)).border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape).clickable { hex = "#%06X".format(c and 0xFFFFFF) })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { parsed?.let(onPick) }, enabled = parsed != null) { Text("Use colour") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun SampleBubble(isUser: Boolean, text: String, theme: com.olchat.app.domain.theme.ResolvedTheme, appearance: AppearanceSettings) {
    val annotated = remember(text, isUser, theme, appearance) {
        annotateMessage(text, isUser, theme, appearance.fontSizeSp, showAsterisks = false, showQuotes = false, newLinePerSegment = false)
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start) {
        Column(horizontalAlignment = if (isUser) Alignment.End else Alignment.Start, modifier = Modifier.weight(1f, fill = false)) {
            Text(if (isUser) "You" else "Mira", style = MaterialTheme.typography.labelSmall, color = Color(theme.textSecondary), modifier = Modifier.padding(start = 6.dp, bottom = 2.dp))
            Box(Modifier.clip(RoundedCornerShape(appearance.bubbleCornerRadiusDp.dp)).background(annotatedColor(if (isUser) theme.userBubble else theme.characterBubble, appearance.bubbleOpacity)).padding(horizontal = 14.dp, vertical = 10.dp)) {
                Text(annotated, color = Color(theme.textPrimary))
            }
        }
    }
}

/** Live preview of a draft theme config: one character bubble with action + dialogue, and one user bubble. */
@Composable
fun ThemePreviewCard(config: ThemeConfig, modifier: Modifier = Modifier, appearance: AppearanceSettings = AppearanceSettings()) {
    PreviewTheme(config) {
        val theme = LocalOlTheme.current
        Column(modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(theme.background)).padding(14.dp)) {
            SampleBubble(false, "*Mira tilts her head and smiles softly.* \"I missed you more than I expected.\" *She steps closer.*", theme, appearance.copy(showAvatars = false))
            SampleBubble(true, "*You smile.* \"I'm glad to be here.\"", theme, appearance)
        }
    }
}

// ======================= Appearance screen =======================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppearanceScreen(
    onBack: () -> Unit, onEditTheme: (themeId: String, base: String?) -> Unit, onNewTheme: (base: String?) -> Unit, onWallpaper: () -> Unit,
    vm: AppearanceViewModel = hiltViewModel(),
) {
    val s by vm.settings.collectAsState()
    val custom by vm.customThemes.collectAsState()
    val message by vm.message.collectAsState()
    val appearance = s.appearance
    val theme = LocalOlTheme.current
    val context = androidx.compose.ui.platform.LocalContext.current
    var showImport by remember { mutableStateOf(false) }
    var importText by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<ThemeEntity?>(null) }
    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.pickThemeFile(uri) }

    Scaffold(topBar = { BackTopBar("Appearance", onBack) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp)) {
            SectionHeader("Live preview")
            val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
            val previewConfig = remember(appearance.themeId, custom, systemDark) {
                val id = if (appearance.themeId == ThemeCatalog.SYSTEM) (if (systemDark) "dark" else "light") else appearance.themeId
                ThemeCatalog.builtInConfig(id) ?: custom.firstOrNull { it.id == id }?.config ?: ThemeConfig()
            }
            ThemePreviewCard(previewConfig, appearance = appearance)
            HelpLine("The preview updates as soon as you change a setting. Every appearance change is saved and applied immediately — no restart.")

            SectionHeader("Theme")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("Follow system", selected = appearance.themeId == ThemeCatalog.SYSTEM) { vm.applyTheme(ThemeCatalog.SYSTEM) }
                ThemeCatalog.builtIns.forEach { (id, pair) -> Pill(pair.first, selected = appearance.themeId == id) { vm.applyTheme(id) } }
            }
            SettingSwitch(
                "Material You dynamic colour", if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) "Derive accent, surfaces and bubbles from your wallpaper (Android 12+)." else "Needs Android 12 or newer — not available on this device.",
                appearance.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S, { v -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) vm.updateAppearance { it.copy(dynamicColor = v) } },
            )

            SectionHeader("Language")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                com.olchat.app.ui.i18n.LANGUAGE_OPTIONS.forEach { (id, label) ->
                    Pill(label, selected = appearance.language == id) { vm.applyLanguage(id) }
                }
            }
            HelpLine("Changes the app language immediately. Names, chat messages and character content are not translated.")

            SectionHeader("Custom themes")
            if (custom.isEmpty()) HelpLine("No custom themes yet. Create one to change colours beyond the presets, or import a theme JSON file.")
            custom.forEach { t ->
                CardBox(modifier = Modifier.padding(vertical = 4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(36.dp).clip(CircleShape).background(Color(t.config.accent)).border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(t.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            if (appearance.themeId == t.id) Text("Applied", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                        if (appearance.themeId != t.id) TextButton(onClick = { vm.applyTheme(t.id) }) { Text("Apply") }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { onEditTheme(t.id, null) }) { Text("Edit") }
                        TextButton(onClick = { vm.exportTheme(t) }) { Text("Export") }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { deleteTarget = t }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                Button(onClick = { onNewTheme(appearance.themeId) }, modifier = Modifier.weight(1f)) { Text("New custom theme") }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { showImport = true }) { Text("Paste theme JSON") }
                OutlinedButton(onClick = { importPicker.launch(arrayOf("application/json", "text/plain", "*/*")) }) { Text("Import theme file") }
                ThemeCatalog.builtIns.forEach { (id, pair) -> if (appearance.themeId != id) TextButton(onClick = { onNewTheme(id) }) { Text("Customize “${pair.first}”") } }
            }
            message?.let { ErrorBanner(it, modifier = Modifier.padding(top = 6.dp), onDismiss = vm::clearMessage) }

            SectionHeader("Bubbles and text")
            SliderRow("Bubble corner radius", "${appearance.bubbleCornerRadiusDp.toInt()} dp", appearance.bubbleCornerRadiusDp, 0f..28f, { v -> vm.updateAppearance { it.copy(bubbleCornerRadiusDp = v) } })
            SliderRow("Bubble opacity", "${(appearance.bubbleOpacity * 100).toInt()}%", appearance.bubbleOpacity, 0.3f..1f, { v -> vm.updateAppearance { it.copy(bubbleOpacity = v) } }, description = "Lower values let wallpapers show through the bubbles. Text contrast warnings are only a guide.")
            SliderRow("Font size", "${appearance.fontSizeSp.toInt()} sp", appearance.fontSizeSp, 12f..24f, { v -> vm.updateAppearance { it.copy(fontSizeSp = v) } }, description = "Base text size for messages and chat input. Action/dialogue relative sizes from the theme still apply.")
            SliderRow("Message spacing", "${appearance.messageSpacingDp.toInt()} dp", appearance.messageSpacingDp, 0f..24f, { v -> vm.updateAppearance { it.copy(messageSpacingDp = v) } })
            SettingSwitch("Show avatars in chat", "Show the character and persona avatar next to each message.", appearance.showAvatars, { v -> vm.updateAppearance { it.copy(showAvatars = v) } })

            SectionHeader("Wallpaper")
            CardBox(modifier = Modifier.padding(vertical = 4.dp), onClick = onWallpaper) {
                Text("Chat wallpapers", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text("Current: ${wallpaperLabel(s.wallpaper)} · solid, gradient or your own image, with dim, blur and scaling. Can be overridden per character and per chat.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    deleteTarget?.let { t -> ConfirmDialog("Delete theme", "Delete “${t.name}”?", "Delete", destructive = true, onConfirm = { vm.deleteTheme(t.id) }, onDismiss = { deleteTarget = null }) }
    if (showImport) {
        AlertDialog(
            onDismissRequest = { showImport = false },
            title = { Text("Import theme JSON") },
            text = { OutlinedTextField(value = importText, onValueChange = { importText = it }, modifier = Modifier.fillMaxWidth().height(180.dp), placeholder = { Text("Paste theme JSON exported from OLChat here") }, maxLines = 10) },
            confirmButton = { TextButton(onClick = { showImport = false; vm.importThemeText(importText); importText = "" }) { Text("Import") } },
            dismissButton = { TextButton(onClick = { showImport = false }) { Text("Cancel") } },
        )
    }
}

private fun wallpaperLabel(w: WallpaperConfig): String = when (w.type) {
    WallpaperType.NONE -> "none"
    WallpaperType.SOLID -> "solid colour"
    WallpaperType.GRADIENT -> "gradient"
    WallpaperType.IMAGE -> if (w.imagePath != null) "image" else "image (not chosen yet)"
}

// ======================= Theme editor =======================

data class ThemeEditorState(
    val loading: Boolean = true, val isNew: Boolean = true, val id: String = "", val name: String = "", val config: ThemeConfig = ThemeConfig(),
    val warnings: List<String> = emptyList(), val savedId: String? = null, val deleted: Boolean = false,
)

@HiltViewModel
class ThemeEditorViewModel @Inject constructor(savedStateHandle: SavedStateHandle, private val repo: ThemeRepository, private val settingsRepo: SettingsRepository, private val mirror: MirrorManager) : ViewModel() {
    private val themeId: String? = savedStateHandle.get<String>("themeId")?.takeIf { it.isNotBlank() && it != "new" }
    private val baseId: String? = savedStateHandle.get<String>("base")?.takeIf { it.isNotBlank() }
    private var existing: ThemeEntity? = null
    private val _state = MutableStateFlow(ThemeEditorState())
    val state: StateFlow<ThemeEditorState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val e = themeId?.let { repo.get(it) }
            if (e != null) {
                existing = e
                _state.value = ThemeEditorState(loading = false, isNew = false, id = e.id, name = e.name, config = e.config, warnings = ThemeDerivation.contrastWarnings(ThemeCatalog.resolve(e.id, mapOf(e.id to (e.name to e.config)), false)))
                return@launch
            }
            val current = settingsRepo.current().appearance.themeId
            val source = baseId ?: current
            val builtInName = ThemeCatalog.builtInName(source)
            val custom = repo.get(source)
            val config = ThemeCatalog.builtInConfig(source) ?: custom?.config ?: ThemeConfig()
            val baseName = if (custom != null && ThemeCatalog.builtInConfig(source) == null) custom.name else builtInName
            _state.value = ThemeEditorState(loading = false, isNew = true, name = "$baseName (copy)", config = config, warnings = ThemeDerivation.contrastWarnings(ThemeDerivation.resolve("new", "$baseName (copy)", config)))
        }
    }

    fun setName(v: String) = _state.update { it.copy(name = v) }
    fun updateConfig(transform: (ThemeConfig) -> ThemeConfig) = _state.update { s ->
        val c = transform(s.config)
        s.copy(config = c, warnings = ThemeDerivation.contrastWarnings(ThemeDerivation.resolve(s.id, s.name, c)))
    }
    fun updateStyle(slot: TextStyleSlot, transform: (TextStyleSpec) -> TextStyleSpec) = updateConfig { it.copy(textStyles = it.textStyles.with(slot, transform(it.textStyles.get(slot)))) }
    fun resetStyle(slot: TextStyleSlot) = updateConfig { it.copy(textStyles = it.textStyles.with(slot, TextStyles.AUTOMATIC.get(slot))) }
    fun resetAllStyles() = updateConfig { it.copy(textStyles = TextStyles.AUTOMATIC) }

    fun save(apply: Boolean) {
        val s = _state.value
        viewModelScope.launch {
            val saved = repo.save(existing, s.name, s.config)
            existing = saved
            if (apply) settingsRepo.updateAppearance { it.copy(themeId = saved.id) }
            mirror.requestBackup()
            _state.value = _state.value.copy(isNew = false, id = saved.id, name = saved.name, savedId = saved.id)
        }
    }

    fun delete() {
        viewModelScope.launch {
            val id = _state.value.id.takeIf { !_state.value.isNew } ?: return@launch
            repo.delete(id)
            if (settingsRepo.current().appearance.themeId == id) settingsRepo.updateAppearance { it.copy(themeId = "dark") }
            mirror.requestBackup()
            _state.value = _state.value.copy(deleted = true)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ThemeEditorScreen(onBack: () -> Unit, vm: ThemeEditorViewModel = hiltViewModel()) {
    val s by vm.state.collectAsState()
    var confirmDelete by remember { mutableStateOf(false) }
    LaunchedEffect(s.savedId, s.deleted) { if (s.deleted || s.savedId != null) onBack() }
    Scaffold(topBar = { BackTopBar(if (s.isNew) "New theme" else "Edit theme", onBack) { TextButton(onClick = { vm.save(false) }) { Text("Save", fontWeight = FontWeight.Bold) } } }) { padding ->
        if (s.loading) return@Scaffold
        val c = s.config
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 40.dp)) {
            SectionHeader("Live preview")
            ThemePreviewCard(c)
            OutlinedTextField(s.name, vm::setName, label = { Text("Theme name") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))

            SectionHeader("Colours")
            HelpLine("Colours are used everywhere in the app. Automatic text styles follow these colours, so they stay readable on light, dark, AMOLED and custom themes.")
            ColorRow("Accent (buttons, highlights)", c.accent) { v -> vm.updateConfig { it.copy(accent = v) } }
            ColorRow("Background", c.background) { v -> vm.updateConfig { it.copy(background = v) } }
            ColorRow("Surface (bars, cards, menus)", c.surface) { v -> vm.updateConfig { it.copy(surface = v) } }
            ColorRow("Your bubble", c.userBubble) { v -> vm.updateConfig { it.copy(userBubble = v) } }
            ColorRow("Character bubble", c.characterBubble) { v -> vm.updateConfig { it.copy(characterBubble = v) } }
            ColorRow("Main text", c.textPrimary) { v -> vm.updateConfig { it.copy(textPrimary = v) } }
            ColorRow("Secondary text", c.textSecondary) { v -> vm.updateConfig { it.copy(textSecondary = v) } }

            if (s.warnings.isNotEmpty()) {
                SectionHeader("Contrast check (gentle warning)")
                CardBox {
                    s.warnings.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                    Text("You can keep these colours — this is only a readability hint.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                }
            }

            SectionHeader("Text styles")
            HelpLine("Four styles: character action, character dialogue, your action, your dialogue. “Automatic” derives the colour from the theme (character text = main text, your text = contrast colour on your bubble) and follows theme changes; picking a colour overrides it until you reset to automatic.")
            TextStyleSlot.entries.forEach { slot -> TextStyleEditor(slot, c.textStyles.get(slot), vm) }
            OutlinedButton(onClick = vm::resetAllStyles, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text("Reset all four styles to automatic") }

            Spacer(Modifier.height(16.dp))
            Button(onClick = { vm.save(true) }, modifier = Modifier.fillMaxWidth()) { Text("Save and apply") }
            OutlinedButton(onClick = { vm.save(false) }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) { Text("Save without applying") }
            if (!s.isNew) TextButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) { Text("Delete theme", color = MaterialTheme.colorScheme.error) }
        }
    }
    if (confirmDelete) ConfirmDialog("Delete theme", "Delete “${s.name}”? If it is applied, the app switches back to the Dark theme.", "Delete", destructive = true, onConfirm = vm::delete, onDismiss = { confirmDelete = false })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TextStyleEditor(slot: TextStyleSlot, spec: TextStyleSpec, vm: ThemeEditorViewModel) {
    CardBox(modifier = Modifier.padding(vertical = 5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(slot.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            TextButton(onClick = { vm.resetStyle(slot) }) { Text("Reset to automatic") }
        }
        var pick by remember(slot) { mutableStateOf(false) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Automatic colour", selected = spec.color == null) { vm.updateStyle(slot) { it.copy(color = null) } }
            Pill(if (spec.color == null) "Pick a colour…" else "Colour #%06X".format(spec.color and 0xFFFFFF), selected = spec.color != null) { pick = true }
        }
        if (pick) {
            ColorPickerDialog("${slot.label} colour", spec.color ?: 0xFFFFFFFF, onPick = { v -> vm.updateStyle(slot) { it.copy(color = v) }; pick = false }, onDismiss = { pick = false })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Bold", selected = spec.bold) { vm.updateStyle(slot) { it.copy(bold = !it.bold) } }
            Pill("Italic", selected = spec.italic) { vm.updateStyle(slot) { it.copy(italic = !it.italic) } }
            Pill("Underline", selected = spec.underline) { vm.updateStyle(slot) { it.copy(underline = !it.underline) } }
        }
        SliderRow("Opacity", "${(spec.alpha * 100).toInt()}%", spec.alpha, 0.1f..1f, { v -> vm.updateStyle(slot) { it.copy(alpha = v) } })
        SliderRow("Relative size", "${"%.2f".format(spec.sizeScale)}×", spec.sizeScale, 0.7f..1.5f, { v -> vm.updateStyle(slot) { it.copy(sizeScale = v) } })
    }
}

// ======================= Wallpaper editor (global) =======================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WallpaperEditorScreen(onBack: () -> Unit, vm: AppearanceViewModel = hiltViewModel()) {
    val s by vm.settings.collectAsState()
    val wp = s.wallpaper
    val theme = LocalOlTheme.current
    val appearance = LocalAppearance.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.importWallpaperImage(uri) { path ->
            val old = wp.imagePath
            vm.setWallpaper(wp.copy(type = WallpaperType.IMAGE, imagePath = path))
            vm.deleteWallpaperFile(old)
        }
    }
    Scaffold(topBar = { BackTopBar("Chat wallpaper", onBack) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp)) {
            SectionHeader("Preview")
            Box(Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(16.dp)).background(Color(theme.background))) {
                WallpaperBox(wp, theme.isDark, Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.Center) {
                        SampleBubble(false, "*Mira tilts her head.* \"Do you like the view?\"", theme, appearance)
                        SampleBubble(true, "\"It's beautiful.\"", theme, appearance)
                    }
                }
            }
            HelpLine("Text stays readable over any wallpaper: an automatic dim layer is added on top of your dim setting, and bubbles keep their own colour and opacity.")

            SectionHeader("Wallpaper type (applies to every chat unless overridden)")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("None", selected = wp.type == WallpaperType.NONE) { vm.setWallpaper(wp.copy(type = WallpaperType.NONE)) }
                Pill("Solid colour", selected = wp.type == WallpaperType.SOLID) { vm.setWallpaper(wp.copy(type = WallpaperType.SOLID)) }
                Pill("Gradient", selected = wp.type == WallpaperType.GRADIENT) { vm.setWallpaper(wp.copy(type = WallpaperType.GRADIENT)) }
                Pill("Image", selected = wp.type == WallpaperType.IMAGE) { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
            }
            when (wp.type) {
                WallpaperType.SOLID -> ColorRow("Colour", wp.solidColor) { v -> vm.setWallpaper(wp.copy(solidColor = v)) }
                WallpaperType.GRADIENT -> {
                    Text("Presets", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        WallpaperConfig.GRADIENT_PRESETS.forEach { (name, colors) ->
                            Pill(name, selected = wp.gradientStart == colors.first && wp.gradientEnd == colors.second) { vm.setWallpaper(wp.copy(gradientStart = colors.first, gradientEnd = colors.second)) }
                        }
                    }
                    ColorRow("Gradient start", wp.gradientStart) { v -> vm.setWallpaper(wp.copy(gradientStart = v)) }
                    ColorRow("Gradient end", wp.gradientEnd) { v -> vm.setWallpaper(wp.copy(gradientEnd = v)) }
                }
                WallpaperType.IMAGE -> {
                    if (wp.imagePath.isNullOrBlank()) HelpLine("No image chosen yet. Tap “Image” to pick one with the system Photo Picker — it is copied into the app and downscaled, and no storage permission is needed.")
                    else {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Text("Choose another image") }
                            TextButton(onClick = { val old = wp.imagePath; vm.setWallpaper(wp.copy(type = WallpaperType.NONE, imagePath = null)); vm.deleteWallpaperFile(old) }) { Text("Remove image", color = MaterialTheme.colorScheme.error) }
                        }
                        Text("Scaling", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Pill("Fill (crop to screen)", selected = wp.scale == WallpaperScale.FILL) { vm.setWallpaper(wp.copy(scale = WallpaperScale.FILL)) }
                            Pill("Fit (show all)", selected = wp.scale == WallpaperScale.FIT) { vm.setWallpaper(wp.copy(scale = WallpaperScale.FIT)) }
                        }
                        if (wp.blur > 0f && Build.VERSION.SDK_INT < Build.VERSION_CODES.S) HelpLine("Blur needs Android 12 or newer; on this device the image is shown sharp.")
                    }
                }
                WallpaperType.NONE -> HelpLine("No wallpaper — chats use the theme's background colour.")
            }
            if (wp.type != WallpaperType.NONE) {
                SliderRow("Dim", "${(wp.dim * 100).toInt()}%", wp.dim, 0f..0.8f, { v -> vm.setWallpaper(wp.copy(dim = v)) }, description = "Darkens the wallpaper behind the messages. An automatic minimum is added when needed for readability.")
                SliderRow("Blur", "${wp.blur.toInt()} dp", wp.blur, 0f..25f, { v -> vm.setWallpaper(wp.copy(blur = v)) }, description = "Softens the image so text is easier to read. Applied once per wallpaper (never re-blurred every frame).")
            }
        }
    }
}
