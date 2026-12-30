package com.olchat.app.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.navArgument
import com.olchat.app.ui.screens.character.CharacterEditorScreen
import com.olchat.app.ui.screens.character.CharacterProfileScreen
import com.olchat.app.ui.screens.chat.ChatScreen
import com.olchat.app.ui.screens.discover.CreatorScreen
import com.olchat.app.ui.screens.discover.DiscoverCharacterScreen
import com.olchat.app.ui.screens.friends.FriendsScreen
import com.olchat.app.ui.screens.group.GroupChatScreen
import com.olchat.app.ui.screens.home.ChatsScreen
import com.olchat.app.ui.screens.home.CreateScreen
import com.olchat.app.ui.screens.home.HomeScreen
import com.olchat.app.ui.screens.importcard.ImportCardScreen
import com.olchat.app.ui.screens.persona.PersonaEditorScreen
import com.olchat.app.ui.screens.scenario.ScenarioEditorScreen
import com.olchat.app.ui.screens.settings.AccountScreen
import com.olchat.app.ui.screens.settings.AppearanceScreen
import com.olchat.app.ui.screens.settings.CharactersSettingsScreen
import com.olchat.app.ui.screens.settings.DataStorageScreen
import com.olchat.app.ui.screens.settings.GeneralSettingsScreen
import com.olchat.app.ui.screens.settings.ProviderFormScreen
import com.olchat.app.ui.screens.settings.ProvidersScreen
import com.olchat.app.ui.screens.settings.ServerSettingsScreen
import com.olchat.app.ui.screens.settings.SettingsScreen
import com.olchat.app.ui.screens.settings.ThemeEditorScreen
import com.olchat.app.ui.screens.settings.VoiceSettingsScreen
import com.olchat.app.ui.screens.settings.WallpaperEditorScreen

object Routes {
    const val HOME = "home"
    const val CREATE = "create"
    const val CHATS = "chats"
    const val SETTINGS = "settings"
    const val CHARACTER = "character/{characterId}"
    fun character(id: String) = "character/$id"
    const val CHARACTER_EDIT = "characterEdit?characterId={characterId}"
    fun characterEdit(id: String? = null) = "characterEdit?characterId=${id ?: "new"}"
    const val PERSONA_EDIT = "personaEdit?personaId={personaId}"
    fun personaEdit(id: String? = null) = "personaEdit?personaId=${id ?: "new"}"
    const val SCENARIO_EDIT = "scenarioEdit?scenarioId={scenarioId}"
    fun scenarioEdit(id: String? = null) = "scenarioEdit?scenarioId=${id ?: "new"}"
    const val IMPORT_CARD = "importCard"
    const val GROUP_NEW = "groupNew"
    const val DISCOVER_CHARACTER = "discover/{characterId}"
    fun discoverCharacter(id: String) = "discover/$id"
    const val CREATOR = "creator/{userId}"
    fun creator(id: String) = "creator/$id"
    const val CHAT = "chat/{chatId}"
    fun chat(id: String) = "chat/$id"
    const val PROVIDERS = "settings/providers"
    const val PROVIDER_FORM = "settings/providers/{configId}"
    fun providerForm(id: String) = "settings/providers/$id"
    const val SETTINGS_CHARACTERS = "settings/characters"
    const val SETTINGS_VOICE = "settings/voice"
    const val SETTINGS_APPEARANCE = "settings/appearance"
    const val SETTINGS_WALLPAPER = "settings/appearance/wallpaper"
    const val THEME_EDIT = "settings/appearance/theme?themeId={themeId}&base={base}"
    fun themeEdit(themeId: String? = null, base: String? = null) = "settings/appearance/theme?themeId=${themeId ?: "new"}&base=${base.orEmpty()}"
    const val SETTINGS_DATA = "settings/data"
    const val SETTINGS_GENERAL = "settings/general"
    const val SETTINGS_ACCOUNT = "settings/account"
    const val SETTINGS_SERVER = "settings/server"
    const val SETTINGS_FRIENDS = "settings/friends"
}

private val bottomRoutes = setOf(Routes.HOME, Routes.CREATE, Routes.CHATS, Routes.SETTINGS)

@Composable
fun OLChatBottomBar(nav: NavHostController) {
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    NavigationBar {
        data class Tab(val route: String, val label: String, val icon: @Composable (Boolean) -> Unit)
        val tabs = listOf(
            Tab(Routes.HOME, "Home") { sel -> Icon(if (sel) Icons.Filled.Home else Icons.Outlined.Home, contentDescription = null) },
            Tab(Routes.CREATE, "Create") { sel -> Icon(if (sel) Icons.Filled.AddCircle else Icons.Outlined.AddCircleOutline, contentDescription = null) },
            Tab(Routes.CHATS, "Chats") { sel -> Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null) },
            Tab(Routes.SETTINGS, "Settings") { sel -> Icon(if (sel) Icons.Filled.Settings else Icons.Outlined.Settings, contentDescription = null) },
        )
        tabs.forEach { tab ->
            val selected = route == tab.route
            NavigationBarItem(
                selected = selected,
                onClick = {
                    if (!selected) nav.navigate(tab.route) {
                        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                },
                icon = { tab.icon(selected) },
                label = { Text(tab.label) },
            )
        }
    }
}

@Composable
fun shouldShowBottomBar(nav: NavHostController): Boolean {
    val backStack by nav.currentBackStackEntryAsState()
    return backStack?.destination?.route in bottomRoutes
}

@Composable
fun OLChatNavHost(nav: NavHostController, modifier: Modifier = Modifier, homeBanner: (@Composable () -> Unit)? = null) {
    NavHost(navController = nav, startDestination = Routes.HOME, modifier = modifier) {
        composable(Routes.HOME) {
            Box(Modifier.fillMaxSize()) {
                // Status-bar strip in the same colour as the Home page selector / top bar surface.
                Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).statusBarsPadding())
                Box(Modifier.fillMaxSize().statusBarsPadding()) {
                    HomeScreen(
                        onOpenCharacter = { nav.navigate(Routes.character(it)) },
                        onOpenChat = { nav.navigate(Routes.chat(it)) },
                        onCreateCharacter = { nav.navigate(Routes.characterEdit()) },
                        banner = homeBanner,
                        onOpenDiscoverCharacter = { nav.navigate(Routes.discoverCharacter(it)) },
                        onOpenCreator = { nav.navigate(Routes.creator(it)) },
                        onOpenAccount = { nav.navigate(Routes.SETTINGS_ACCOUNT) },
                    )
                }
            }
        }
        composable(Routes.CREATE) {
            Box(Modifier.fillMaxSize().statusBarsPadding()) {
                CreateScreen(
                    onNewCharacter = { nav.navigate(Routes.characterEdit()) },
                    onNewPersona = { nav.navigate(Routes.personaEdit()) },
                    onNewScenario = { nav.navigate(Routes.scenarioEdit()) },
                    onImportCard = { nav.navigate(Routes.IMPORT_CARD) },
                    onNewGroup = { nav.navigate(Routes.GROUP_NEW) },
                )
            }
        }
        composable(Routes.CHATS) {
            Box(Modifier.fillMaxSize().statusBarsPadding()) {
                ChatsScreen(onOpenChat = { nav.navigate(Routes.chat(it)) }, onOpenCharacter = { nav.navigate(Routes.character(it)) })
            }
        }
        composable(Routes.SETTINGS) {
            Box(Modifier.fillMaxSize().statusBarsPadding()) {
                SettingsScreen(
                    onOpenProviders = { nav.navigate(Routes.PROVIDERS) },
                    onOpenCharacters = { nav.navigate(Routes.SETTINGS_CHARACTERS) },
                    onOpenVoice = { nav.navigate(Routes.SETTINGS_VOICE) },
                    onOpenAppearance = { nav.navigate(Routes.SETTINGS_APPEARANCE) },
                    onOpenData = { nav.navigate(Routes.SETTINGS_DATA) },
                    onOpenGeneral = { nav.navigate(Routes.SETTINGS_GENERAL) },
                    onOpenAccount = { nav.navigate(Routes.SETTINGS_ACCOUNT) },
                    onOpenServer = { nav.navigate(Routes.SETTINGS_SERVER) },
                    onOpenFriends = { nav.navigate(Routes.SETTINGS_FRIENDS) },
                )
            }
        }
        composable(Routes.CHAT, arguments = listOf(navArgument("chatId") { type = NavType.StringType })) { ChatScreen(nav) }
        composable(Routes.CHARACTER, arguments = listOf(navArgument("characterId") { type = NavType.StringType })) {
            CharacterProfileScreen(
                navBack = { nav.popBackStack() },
                onEdit = { nav.navigate(Routes.characterEdit(it)) },
                onOpenChat = { nav.navigate(Routes.chat(it)) },
            )
        }
        composable(
            Routes.CHARACTER_EDIT,
            arguments = listOf(navArgument("characterId") { type = NavType.StringType; nullable = true; defaultValue = "new" }),
        ) { CharacterEditorScreen(onBack = { nav.popBackStack() }, onDeleted = { nav.popBackStack() }) }
        composable(
            Routes.PERSONA_EDIT,
            arguments = listOf(navArgument("personaId") { type = NavType.StringType; nullable = true; defaultValue = "new" }),
        ) { PersonaEditorScreen(onBack = { nav.popBackStack() }) }
        composable(
            Routes.SCENARIO_EDIT,
            arguments = listOf(navArgument("scenarioId") { type = NavType.StringType; nullable = true; defaultValue = "new" }),
        ) { ScenarioEditorScreen(onBack = { nav.popBackStack() }, onOpenChat = { nav.navigate(Routes.chat(it)) }) }
        composable(Routes.DISCOVER_CHARACTER, arguments = listOf(navArgument("characterId") { type = NavType.StringType })) {
            DiscoverCharacterScreen(
                onBack = { nav.popBackStack() }, onOpenCreator = { nav.navigate(Routes.creator(it)) },
                onOpenChat = { id -> nav.navigate(Routes.chat(id)) },
            )
        }
        composable(Routes.CREATOR, arguments = listOf(navArgument("userId") { type = NavType.StringType })) {
            CreatorScreen(onBack = { nav.popBackStack() }, onOpenCharacter = { nav.navigate(Routes.discoverCharacter(it)) })
        }
        composable(Routes.GROUP_NEW) {
            GroupChatScreen(onBack = { nav.popBackStack() }, onCreated = { id -> nav.popBackStack(); nav.navigate(Routes.chat(id)) })
        }
        composable(Routes.IMPORT_CARD) {
            ImportCardScreen(onBack = { nav.popBackStack() }, onOpenCharacter = { nav.navigate(Routes.character(it)) }, onEditCharacter = { nav.navigate(Routes.characterEdit(it)) })
        }
        composable(Routes.PROVIDERS) {
            ProvidersScreen(onBack = { nav.popBackStack() }, onOpen = { nav.navigate(Routes.providerForm(it)) })
        }
        composable(Routes.PROVIDER_FORM, arguments = listOf(navArgument("configId") { type = NavType.StringType })) {
            ProviderFormScreen(onBack = { nav.popBackStack() })
        }
        composable(Routes.SETTINGS_CHARACTERS) {
            CharactersSettingsScreen(onBack = { nav.popBackStack() }, onNewPersona = { nav.navigate(Routes.personaEdit()) }, onEditPersona = { nav.navigate(Routes.personaEdit(it)) })
        }
        composable(Routes.SETTINGS_VOICE) { VoiceSettingsScreen(onBack = { nav.popBackStack() }) }
        composable(Routes.SETTINGS_APPEARANCE) {
            AppearanceScreen(
                onBack = { nav.popBackStack() },
                onEditTheme = { id, _ -> nav.navigate(Routes.themeEdit(id, null)) },
                onNewTheme = { base -> nav.navigate(Routes.themeEdit(null, base)) },
                onWallpaper = { nav.navigate(Routes.SETTINGS_WALLPAPER) },
            )
        }
        composable(Routes.SETTINGS_WALLPAPER) { WallpaperEditorScreen(onBack = { nav.popBackStack() }) }
        composable(
            Routes.THEME_EDIT,
            arguments = listOf(navArgument("themeId") { type = NavType.StringType; nullable = true; defaultValue = "new" }, navArgument("base") { type = NavType.StringType; nullable = true; defaultValue = "" }),
        ) { ThemeEditorScreen(onBack = { nav.popBackStack() }) }
        composable(Routes.SETTINGS_DATA) { DataStorageScreen(onBack = { nav.popBackStack() }) }
        composable(Routes.SETTINGS_GENERAL) { GeneralSettingsScreen(onBack = { nav.popBackStack() }) }
        composable(Routes.SETTINGS_ACCOUNT) { AccountScreen(onBack = { nav.popBackStack() }) }
        composable(Routes.SETTINGS_FRIENDS) {
            FriendsScreen(
                onBack = { nav.popBackStack() }, onOpenChat = { id -> nav.navigate(Routes.chat(id)) },
                onOpenAccount = { nav.navigate(Routes.SETTINGS_ACCOUNT) },
            )
        }
        composable(Routes.SETTINGS_SERVER) { ServerSettingsScreen(onBack = { nav.popBackStack() }, onOpenAccount = { nav.navigate(Routes.SETTINGS_ACCOUNT) }) }
    }
}
