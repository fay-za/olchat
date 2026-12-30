package com.olchat.app.ui.screens.chat

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import com.olchat.app.ui.i18n.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import coil.compose.AsyncImage
import com.olchat.app.data.db.ChatEntity
import com.olchat.app.data.db.CharacterEntity
import com.olchat.app.data.db.MessageEntity
import com.olchat.app.data.db.MessageRole
import com.olchat.app.data.db.PersonaEntity
import com.olchat.app.data.db.ScenarioEntity
import com.olchat.app.data.repository.RewindResult
import com.olchat.app.data.tts.PlaybackPhase
import com.olchat.app.domain.model.AppearanceSettings
import com.olchat.app.domain.model.WallpaperConfig
import com.olchat.app.domain.model.WallpaperScale
import com.olchat.app.domain.model.WallpaperType
import com.olchat.app.ui.components.Avatar
import com.olchat.app.ui.components.ErrorBanner
import com.olchat.app.ui.components.FadeInText
import com.olchat.app.ui.components.MessageBubble
import com.olchat.app.ui.components.TypingIndicator
import com.olchat.app.ui.components.annotatedColor
import com.olchat.app.ui.components.annotateMessage
import com.olchat.app.ui.theme.LocalAppearance
import com.olchat.app.ui.theme.LocalOlTheme
import com.olchat.app.ui.util.shareText
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs

enum class ChatSheet { MENU, ACTIONS, SETTINGS, QUICK, PINNED, SCENARIO, CONTEXT }

/** Wallpaper layer: solid, gradient or image (shared decoded bitmap via Coil), with dim scrim and optional blur. */
@Composable
fun WallpaperBox(wallpaper: WallpaperConfig, themeDark: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier = modifier) {
        when (wallpaper.type) {
            WallpaperType.NONE -> Unit
            WallpaperType.SOLID -> Box(Modifier.fillMaxSize().background(Color(wallpaper.solidColor)))
            WallpaperType.GRADIENT -> Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(wallpaper.gradientStart), Color(wallpaper.gradientEnd)))))
            WallpaperType.IMAGE -> {
                val path = wallpaper.imagePath
                if (path.isNullOrBlank()) Unit else {
                    Box(Modifier.fillMaxSize().background(Color(0xFF101216)))
                    AsyncImage(
                        model = File(path),
                        contentDescription = null,
                        contentScale = if (wallpaper.scale == WallpaperScale.FILL) ContentScale.Crop else ContentScale.Fit,
                        modifier = Modifier.fillMaxSize().then(if (wallpaper.blur > 0f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Modifier.blur(wallpaper.blur.dp) else Modifier),
                    )
                }
            }
        }
        if (wallpaper.isActive()) {
            // adaptive scrim: the user's dim level, raised automatically when needed for readable text
            val auto = if (themeDark) 0.32f else 0.22f
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = maxOf(wallpaper.dim.coerceIn(0f, 0.8f), auto))))
        }
        content()
    }
}

fun resolveWallpaper(chat: ChatEntity?, character: CharacterEntity?, settings: WallpaperConfig): WallpaperConfig =
    chat?.wallpaperOverride?.takeIf { it.isActive() } ?: character?.wallpaperOverride?.takeIf { it.isActive() } ?: settings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(nav: NavController, vm: ChatViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val chat by vm.chat.collectAsState()
    val messages by vm.messages.collectAsState()
    val characters by vm.characters.collectAsState()
    val settings by vm.settings.collectAsState()
    val generation by vm.generationState.collectAsState()
    val reveal by vm.reveal.collectAsState()
    val revealWords by vm.revealWords.collectAsState()
    val scenario by vm.scenario.collectAsState()
    val scenarioState by vm.scenarioState.collectAsState()
    val pinned by vm.pinned.collectAsState()
    val allCharacters by vm.allCharacters.collectAsState()
    val personas by vm.personas.collectAsState()
    val playback by vm.playback.collectAsState()
    val info by vm.info.collectAsState()
    val contextInfo by vm.contextInfo.collectAsState()
    val providerConfigs by vm.providerConfigs.collectAsState()
    val theme = LocalOlTheme.current
    val appearance = LocalAppearance.current
    val scope = rememberCoroutineScope()
    val swipe = rememberSwipeBubbleState()
    val snackbar = remember { SnackbarHostState() }
    val listState = rememberLazyListState()

    var sheet by remember { mutableStateOf<ChatSheet?>(null) }
    var actionMessage by remember { mutableStateOf<MessageEntity?>(null) }
    var editTarget by remember { mutableStateOf<MessageEntity?>(null) }
    var confirmDeleteMessage by remember { mutableStateOf<MessageEntity?>(null) }
    var confirmDeleteChat by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }

    val speaker = characters.firstOrNull()
    val typingSpeaker by vm.typingSpeaker.collectAsState()
    val typingChar = typingSpeaker ?: speaker
    val typingName = typingChar?.name ?: (speaker?.name ?: "Character")
    val persona = personas.firstOrNull { it.id == chat?.personaId } ?: personas.firstOrNull { it.isDefault } ?: personas.firstOrNull()
    val characterName = speaker?.name ?: "Character"
    val chatTitle = chat?.title?.takeIf { it.isNotBlank() } ?: (characters.joinToString(" & ") { it.name }.ifBlank { "Chat" })
    val lastCharacterId = messages.lastOrNull()?.takeIf { it.role == MessageRole.CHARACTER }?.id

    val lastIsCharacter = messages.lastOrNull()?.role == MessageRole.CHARACTER
    LaunchedEffect(info) {
        val text = info ?: return@LaunchedEffect
        snackbar.showSnackbar(text)
        vm.clearInfo()
    }

    // Always follow new content — new messages, streaming text and instant reveal — even if the user scrolled up.
    // The signal changes when an item is added, when the newest bubble grows taller (a new wrapped line), when its
    // text changes, when reveal advances, or when the viewport resizes; bursts of token updates are coalesced and
    // the list eases down to the bottom (works for replies taller than the screen too).
    LaunchedEffect(listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull { it.index == info.totalItemsCount - 1 }
            val newest = messages.lastOrNull()
            ChatScrollSignal(
                totalItems = info.totalItemsCount,
                lastItemSize = last?.size ?: 0,
                viewportEnd = info.viewportEndOffset,
                newestId = newest?.id.orEmpty(),
                newestLength = newest?.selectedText?.length ?: 0,
                revealId = reveal?.messageId.orEmpty(),
                revealWords = revealWords,
            )
        }.distinctUntilChanged().collectLatest { signal ->
            if (signal.totalItems == 0) return@collectLatest
            delay(50)
            listState.animateToBottomSmooth()
        }
    }

    // system back during generation should not lose the partial reply silently: Stop keeps it
    Scaffold(
        containerColor = if (resolveWallpaper(chat, speaker, settings.wallpaper).isActive()) Color.Transparent else Color(theme.background),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = if (resolveWallpaper(chat, speaker, settings.wallpaper).isActive()) Color(theme.surface).copy(alpha = 0.92f) else Color(theme.background)),
                navigationIcon = {
                    IconButton(onClick = {
                        if (generation.isGenerating) vm.stop()
                        nav.popBackStack()
                    }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back") }
                },
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Avatar(speaker?.avatarPath, characterName, 34.dp)
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(chatTitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                            val active = scenarioState?.progress?.firstOrNull { it.status == com.olchat.app.domain.model.MilestoneStatus.ACTIVE }
                            val done = scenarioState?.progress?.count { it.status == com.olchat.app.domain.model.MilestoneStatus.COMPLETED } ?: 0
                            val total = scenario?.milestones?.size ?: 0
                            if (scenario != null && settings.scenarioProgressIndicator && total > 0) {
                                val current = done + if (active != null) 1 else 0
                                Text("Milestone ${current.coerceIn(1, total)} of $total", style = androidx.compose.material3.MaterialTheme.typography.labelSmall, color = androidx.compose.material3.MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { vm.startCall() }) { Icon(Icons.Filled.Call, contentDescription = "Start voice call") }
                    IconButton(onClick = { sheet = ChatSheet.QUICK }) { Icon(Icons.Outlined.GraphicEq, contentDescription = "Reply style and length") }
                    IconButton(onClick = { sheet = ChatSheet.MENU }) { Icon(Icons.Filled.MoreVert, contentDescription = "Chat menu") }
                },
            )
        },
        bottomBar = {
            ChatInputBar(
                initialDraft = remember { vm.currentDraft() },
                characterName = characterName,
                lastIsCharacter = lastIsCharacter,
                isGenerating = generation.isGenerating,
                appearance = appearance,
                theme = theme,
                onDraftChange = vm::onDraftChange,
                onSend = { text -> vm.send(text) },
                onStop = vm::stop,
            )
        },
    ) { padding ->
        val wallpaper = resolveWallpaper(chat, speaker, settings.wallpaper)
        WallpaperBox(wallpaper, theme.isDark, Modifier.fillMaxSize().padding(padding)) {
            Column(Modifier.fillMaxSize()) {
                generation.error?.let { err ->
                    ErrorBanner(err.message, Modifier.padding(horizontal = 12.dp, vertical = 4.dp), details = err.details, onDismiss = vm::clearError)
                }
                if (chat == null) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Loading…") }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        items(messages, key = { it.id }) { m ->
                            // In shared group chats a friend's text message has senderName set: render it as an incoming bubble
                            // under their name (own messages keep senderName == null).
                            val isUser = m.role == MessageRole.USER && m.senderName == null
                            val ch = if (m.role != MessageRole.CHARACTER) null else characters.firstOrNull { it.id == m.characterId } ?: characters.firstOrNull()
                            val name = if (m.role == MessageRole.USER) (m.senderName ?: persona?.name?.takeIf { it.isNotBlank() } ?: "You") else (ch?.name ?: "Character")
                            val isLatestCharacter = !isUser && m.id == lastCharacterId && m.role == MessageRole.CHARACTER
                            val isRevealing = reveal?.messageId == m.id
                            val isSpeaking = playback.messageId == m.id && playback.phase != PlaybackPhase.IDLE
                            if (isLatestCharacter) {
                                // Detects the moment the new alternate / regenerated reply replaces the text and slides it in.
                                LaunchedEffect(m.id, m.selectedText, generation.isGenerating) { swipe.onContentMaybeChanged(m.id, m.selectedText, generation.isGenerating) }
                            }
                            Column(
                                Modifier.fillMaxWidth().then(
                                    if (isLatestCharacter) Modifier.graphicsLayer {
                                        translationX = if (swipe.animId == m.id) swipe.offsetPx else 0f
                                        alpha = if (swipe.animId == m.id) swipe.alpha else 1f
                                    } else Modifier,
                                ),
                            ) {
                                MessageBubble(
                                    message = m, speakerName = name, speakerAvatar = if (isUser) persona?.avatarPath else ch?.avatarPath, isUser = isUser,
                                    theme = theme, appearance = appearance, showAsterisks = settings.showAsterisks, showQuotes = settings.showQuotes,
                                    newLinePerSegment = settings.startSegmentsOnNewLine, revealWords = if (isRevealing) vm.revealWords else null,
                                    onLongPress = { actionMessage = m; sheet = ChatSheet.ACTIONS }, onSkipReveal = { vm.skipReveal() },
                                    modifier = if (isLatestCharacter) {
                                        // Swipe left: next alternate (or generate a new one); swipe right: previous alternate.
                                        // The bubble follows the finger, then slides out while the new message slides in.
                                        Modifier.pointerInput(m.id, m.selectedAlternateIndex, m.alternates.size, generation.isGenerating) {
                                            detectHorizontalDragGestures(
                                                onDragStart = { swipe.onDragStart(m.id) },
                                                onHorizontalDrag = { change, dragAmount -> change.consume(); swipe.onDrag(m.id, dragAmount) },
                                                onDragEnd = {
                                                    scope.launch {
                                                        swipe.onDragEnd(
                                                            id = m.id, textNow = m.selectedText, generating = generation.isGenerating,
                                                            hasNext = m.selectedAlternateIndex + 1 <= m.alternates.lastIndex,
                                                            hasPrev = m.selectedAlternateIndex > 0,
                                                            onNext = { vm.nextAlternate(m) }, onPrev = { vm.prevAlternate(m) },
                                                        )
                                                    }
                                                },
                                                onDragCancel = { swipe.onDragCancel() },
                                            )
                                        }
                                    } else Modifier,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(start = if (isUser) 0.dp else 42.dp, end = if (isUser) 42.dp else 0.dp),
                                    horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (m.selectedMeta.partial) {
                                        Text("Stopped early · partial reply", style = androidx.compose.material3.MaterialTheme.typography.labelSmall, color = androidx.compose.material3.MaterialTheme.colorScheme.error)
                                        Spacer(Modifier.width(6.dp))
                                    }
                                    IconButton(onClick = { vm.speakMessage(m) }, modifier = Modifier.size(30.dp)) {
                                        if (isSpeaking) Icon(Icons.Filled.Stop, contentDescription = "Stop reading aloud", modifier = Modifier.size(17.dp), tint = androidx.compose.material3.MaterialTheme.colorScheme.primary)
                                        else Icon(Icons.AutoMirrored.Outlined.VolumeUp, contentDescription = "Read aloud", modifier = Modifier.size(17.dp), tint = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    if (isLatestCharacter && !isRevealing) {
                                        IconButton(onClick = { vm.prevAlternate(m) }, enabled = m.selectedAlternateIndex > 0, modifier = Modifier.size(30.dp)) {
                                            Icon(Icons.Outlined.ChevronLeft, contentDescription = "Previous reply version", modifier = Modifier.size(20.dp))
                                        }
                                        Text(
                                            "${m.selectedAlternateIndex + 1} / ${m.alternates.size}${if (m.alternates.size == 1) " · swipe or tap › to regenerate" else ""}",
                                            style = androidx.compose.material3.MaterialTheme.typography.labelSmall, color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        IconButton(onClick = { vm.nextAlternate(m) }, enabled = !generation.isGenerating, modifier = Modifier.size(30.dp)) {
                                            Icon(if (m.selectedAlternateIndex == m.alternates.lastIndex) Icons.Outlined.Refresh else Icons.Outlined.ChevronRight, contentDescription = if (m.selectedAlternateIndex == m.alternates.lastIndex) "Generate another reply" else "Next reply version", modifier = Modifier.size(20.dp))
                                        }
                                    }
                                }
                            }
                        }
                        if (generation.isGenerating) {
                            item(key = "live") {
                                if (settings.instantReplies) {
                                    TypingIndicator(typingName, typingChar?.avatarPath, showAvatar = appearance.showAvatars)
                                } else {
                                    val liveText = generation.streamingText.orEmpty()
                                    if (liveText.isEmpty()) {
                                        TypingIndicator(typingName, typingChar?.avatarPath, showAvatar = appearance.showAvatars)
                                    } else {
                                        Row(Modifier.fillMaxWidth().padding(vertical = appearance.messageSpacingDp.dp / 2)) {
                                            if (appearance.showAvatars) Avatar(typingChar?.avatarPath, typingName, 34.dp, Modifier.padding(end = 8.dp))
                                            Column(Modifier.weight(1f, fill = false)) {
                                                Text(typingName, style = androidx.compose.material3.MaterialTheme.typography.labelSmall, color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 6.dp, bottom = 3.dp))
                                                Box(Modifier.clip(RoundedCornerShape(appearance.bubbleCornerRadiusDp.dp)).background(annotatedColor(theme.characterBubble, appearance.bubbleOpacity)).padding(horizontal = 14.dp, vertical = 10.dp)) {
                                                    // live tokens fade in as they arrive
                                                    FadeInText(liveText, false, theme, appearance.fontSizeSp, settings.showAsterisks, settings.showQuotes, settings.startSegmentsOnNewLine, revealedWords = null)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        item(key = "bottom-spacer") { Spacer(Modifier.height(6.dp)) }
                    }
                }
            }
        }
    }

    // ----- sheets & dialogs -----
    val open = sheet
    when (open) {
        ChatSheet.MENU -> ChatMenuSheet(
            onDismiss = { sheet = null },
            showInviteFriends = characters.size > 1,
            onSelect = { target ->
                sheet = null
                when (target) {
                    MenuTarget.INVITE_FRIENDS -> vm.openInviteSheet()
                    MenuTarget.SETTINGS -> sheet = ChatSheet.SETTINGS
                    MenuTarget.PINNED -> sheet = ChatSheet.PINNED
                    MenuTarget.SCENARIO -> sheet = ChatSheet.SCENARIO
                    MenuTarget.CONTEXT -> { vm.refreshContextInfo(); sheet = ChatSheet.CONTEXT }
                    MenuTarget.QUICK -> sheet = ChatSheet.QUICK
                    MenuTarget.RENAME -> showRenameDialog = true
                    MenuTarget.SHARE_TEXT -> context.shareText(chatTitle, vm.exportTranscriptText())
                    MenuTarget.SHARE_JSON -> context.shareText("$chatTitle (JSON)", vm.exportTranscriptJson())
                    MenuTarget.DELETE -> confirmDeleteChat = true
                }
            },
        )
        ChatSheet.ACTIONS -> actionMessage?.let { m ->
            MessageActionsSheet(
                message = m, onDismiss = { sheet = null; actionMessage = null },
                onAction = { act ->
                    sheet = null
                    when (act) {
                        MessageAction.EDIT -> editTarget = m
                        MessageAction.COPY -> copyToClipboard(context, "Message", m.selectedText)
                        MessageAction.COPY_DIALOGUE -> copyToClipboard(context, "Dialogue", com.olchat.app.domain.format.MessageParser.dialogueOnly(m.selectedText))
                        MessageAction.SPEAK -> vm.speakMessage(m)
                        MessageAction.REGENERATE -> if (m.role == MessageRole.CHARACTER) vm.regenerate(m.id)
                        MessageAction.REWIND -> scope.launch {
                            val result = vm.rewindTo(m.id)
                            if (result != null && result.removed.isNotEmpty()) {
                                val res = snackbar.showSnackbar("Removed ${result.removed.size} later message(s)", actionLabel = "Undo", withDismissAction = true)
                                if (res == SnackbarResult.ActionPerformed) vm.undoRewind(result)
                            }
                        }
                        MessageAction.BRANCH -> scope.launch { vm.branchFrom(m.id)?.let { newId -> nav.navigate(com.olchat.app.ui.navigation.Routes.chat(newId)) } }
                        MessageAction.PIN -> vm.pinMessage(m)
                        MessageAction.DELETE -> confirmDeleteMessage = m
                    }
                    actionMessage = null
                },
            )
        }
        ChatSheet.QUICK -> QuickSettingsSheet(vm, onDismiss = { sheet = null })
        ChatSheet.PINNED -> PinnedSheet(vm, pinned, onDismiss = { sheet = null })
        ChatSheet.SCENARIO -> ScenarioSheet(vm, scenario, scenarioState, settings, onDismiss = { sheet = null }, onManage = { sheet = null; nav.navigate(com.olchat.app.ui.navigation.Routes.scenarioEdit(it.id)) })
        ChatSheet.CONTEXT -> ContextMeterSheet(contextInfo, onDismiss = { sheet = null; vm.refreshContextInfo() })
        ChatSheet.SETTINGS -> ChatSettingsSheet(vm, chat, characters, personas, providerConfigs, scenario, settings, onDismiss = { sheet = null }, onEditScenario = { sheet = null; nav.navigate(com.olchat.app.ui.navigation.Routes.scenarioEdit(it)) })
        null -> Unit
    }

    editTarget?.let { m ->
        EditMessageDialog(initial = m.selectedText, onDismiss = { editTarget = null }, onSave = { text -> vm.editMessage(m.id, text); editTarget = null })
    }
    if (showRenameDialog) {
        RenameDialog(initial = chatTitle, onDismiss = { showRenameDialog = false }, onSave = { vm.rename(it); showRenameDialog = false })
    }
    confirmDeleteMessage?.let { m ->
        com.olchat.app.ui.components.ConfirmDialog("Delete message", "Remove this message from the chat?", "Delete", destructive = true, onConfirm = { vm.deleteMessage(m.id) }, onDismiss = { confirmDeleteMessage = null })
    }
    if (confirmDeleteChat) {
        com.olchat.app.ui.components.ConfirmDialog("Delete chat", "Delete “$chatTitle” and all of its messages? This cannot be undone from the app.", "Delete chat", destructive = true, onConfirm = { vm.deleteChat { nav.popBackStack() } }, onDismiss = { confirmDeleteChat = false })
    }
    VoiceCallOverlay(vm, characters, messages, persona?.name)
    InviteFriendsDialog(vm, onOpenFriends = { vm.closeInviteSheet(); nav.navigate(com.olchat.app.ui.navigation.Routes.SETTINGS_FRIENDS) })
}

private fun copyToClipboard(context: android.content.Context, label: String, text: String) {
    val cm = context.getSystemService(android.content.ClipboardManager::class.java)
    cm?.setPrimaryClip(android.content.ClipData.newPlainText(label, text))
}


/**
 * Message composer. Owns its TextFieldValue locally so typing only recomposes the input bar (not the message list),
 * and sends the live field text directly instead of relying on a separately synced draft state.
 */
@Composable
private fun ChatInputBar(
    initialDraft: String,
    characterName: String,
    lastIsCharacter: Boolean,
    isGenerating: Boolean,
    appearance: com.olchat.app.domain.model.AppearanceSettings,
    theme: com.olchat.app.domain.theme.ResolvedTheme,
    onDraftChange: (String) -> Unit,
    onSend: (String) -> Unit,
    onStop: () -> Unit,
) {
    var fieldValue by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(initialDraft)) }
    var showPlus by remember { mutableStateOf(false) }
    Surface(color = Color(theme.surface).copy(alpha = 0.96f), tonalElevation = 3.dp) {
        Row(
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Box {
                IconButton(onClick = { showPlus = true }) { Icon(Icons.Filled.Add, contentDescription = "Insert formatting") }
                DropdownMenu(expanded = showPlus, onDismissRequest = { showPlus = false }) {
                    Text("Insert at cursor", style = androidx.compose.material3.MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                    Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                        OutlinedButton(onClick = {
                            val sel = fieldValue.selection
                            val text = fieldValue.text.replaceRange(sel.start, sel.end, "**")
                            fieldValue = TextFieldValue(text, TextRange(sel.start + 1))
                            onDraftChange(text)
                            showPlus = false
                        }) { Text("*  action  *") }
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(onClick = {
                            val sel = fieldValue.selection
                            val text = fieldValue.text.replaceRange(sel.start, sel.end, "\"\"")
                            fieldValue = TextFieldValue(text, TextRange(sel.start + 1))
                            onDraftChange(text)
                            showPlus = false
                        }) { Text("\" dialogue \"") }
                    }
                    Text(
                        "Actions go in *asterisks*, spoken words in \"quotes\". You can also just type normally.",
                        style = androidx.compose.material3.MaterialTheme.typography.bodySmall, color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp).width(280.dp),
                    )
                }
            }
            OutlinedTextField(
                value = fieldValue,
                onValueChange = { v -> fieldValue = v; onDraftChange(v.text) },
                modifier = Modifier.weight(1f).heightIn(max = 140.dp),
                placeholder = {
                    Text(
                        if (fieldValue.text.isEmpty() && lastIsCharacter && !isGenerating) "Tap ➤ to let $characterName continue…"
                        else "Message $characterName…",
                    )
                },
                maxLines = 5,
                shape = RoundedCornerShape(22.dp),
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = appearance.fontSizeSp.sp, color = Color(theme.textPrimary)),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                keyboardActions = KeyboardActions(),
            )
            IconButton(
                onClick = {
                    if (isGenerating) onStop()
                    else {
                        val text = fieldValue.text
                        if (text.isNotBlank()) fieldValue = TextFieldValue("")
                        onSend(text)
                    }
                },
                modifier = Modifier.padding(start = 2.dp, bottom = 4.dp),
            ) {
                if (isGenerating) Icon(Icons.Filled.Stop, contentDescription = "Stop generating", tint = androidx.compose.material3.MaterialTheme.colorScheme.error)
                else Icon(
                    Icons.AutoMirrored.Filled.Send,
                    contentDescription = if (fieldValue.text.isBlank() && lastIsCharacter) "Continue: let $characterName send another message" else "Send",
                    tint = if (fieldValue.text.isBlank() && lastIsCharacter) androidx.compose.material3.MaterialTheme.colorScheme.primary.copy(alpha = 0.75f) else androidx.compose.material3.MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}
