package com.olchat.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.compose.rememberNavController
import com.olchat.app.ui.FolderReminderBanner
import com.olchat.app.ui.StartupDialogs
import com.olchat.app.ui.StartupViewModel
import com.olchat.app.ui.UpdateBanner
import com.olchat.app.ui.navigation.OLChatBottomBar
import com.olchat.app.ui.navigation.OLChatNavHost
import com.olchat.app.ui.navigation.shouldShowBottomBar
import com.olchat.app.ui.theme.OLChatTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val startup: StartupViewModel = hiltViewModel()
            val settings by startup.settings.collectAsState()
            val themes by startup.customThemes.collectAsState()
            OLChatTheme(settings.appearance, themes) {
                val nav = rememberNavController()
                val showBottom = shouldShowBottomBar(nav)
                Scaffold(
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    containerColor = MaterialTheme.colorScheme.background,
                    bottomBar = { if (showBottom) OLChatBottomBar(nav) },
                ) { padding ->
                    OLChatNavHost(nav, Modifier.padding(padding), homeBanner = { Column { FolderReminderBanner(startup); UpdateBanner(startup) } })
                }
                StartupDialogs(startup)
            }
        }
    }
}
