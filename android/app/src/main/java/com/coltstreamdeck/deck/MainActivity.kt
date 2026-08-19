package com.coltstreamdeck.deck

import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import com.coltstreamdeck.deck.core.DeckRepository
import com.coltstreamdeck.deck.core.store.DeckSettings
import com.coltstreamdeck.deck.core.store.OrientationMode
import com.coltstreamdeck.deck.service.DeckService
import com.coltstreamdeck.deck.ui.deck.DeckScreen
import com.coltstreamdeck.deck.ui.editor.ButtonEditorScreen
import com.coltstreamdeck.deck.ui.hosts.HostsScreen
import com.coltstreamdeck.deck.ui.settings.SettingsScreen
import com.coltstreamdeck.deck.ui.theme.ColtDeckTheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

private object Routes {
    const val DECK = "deck"
    const val HOSTS = "hosts"
    const val SETTINGS = "settings"
    const val EDITOR = "editor/{pageId}/{slot}"
    fun editor(pageId: String, slot: Int) = "editor/$pageId/$slot"
}

class MainActivity : ComponentActivity() {

    private lateinit var repo: DeckRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repo = DeckRepository.get(this)
        enableEdgeToEdge()

        // Apply window-level settings outside Compose: orientation, keep-awake
        // and brightness are activity concerns, and reapplying them on every
        // recomposition would fight the system.
        lifecycleScope.launch {
            repo.settingsStore.settings.distinctUntilChanged().collect(::applyWindowSettings)
        }

        setContent {
            val settings by repo.settings.collectAsState()
            ColtDeckTheme(darkTheme = settings.darkTheme) {
                DeckNavHost()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        repo.onAppForeground()
    }

    private fun applyWindowSettings(settings: DeckSettings) {
        requestedOrientation = when (settings.orientation) {
            OrientationMode.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            OrientationMode.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            OrientationMode.AUTO -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }

        if (settings.keepScreenOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        window.attributes = window.attributes.apply {
            screenBrightness = if (settings.brightness < 0f) {
                WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            } else {
                settings.brightness.coerceIn(0.01f, 1f)
            }
        }

        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (settings.fullscreen) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }

        if (settings.backgroundService) DeckService.start(this) else DeckService.stop(this)
    }
}

@Composable
private fun DeckNavHost() {
    val nav = rememberNavController()
    NavHost(navController = nav, startDestination = Routes.DECK) {
        composable(Routes.DECK) {
            DeckScreen(
                onOpenSettings = { nav.navigate(Routes.SETTINGS) },
                onOpenHosts = { nav.navigate(Routes.HOSTS) },
                onEditButton = { pageId, slot -> nav.navigate(Routes.editor(pageId, slot)) },
            )
        }
        composable(Routes.HOSTS) {
            HostsScreen(onBack = { nav.popBackStack() })
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(onBack = { nav.popBackStack() })
        }
        composable(
            route = Routes.EDITOR,
            arguments = listOf(
                navArgument("pageId") { type = NavType.StringType },
                navArgument("slot") { type = NavType.IntType },
            ),
        ) { entry ->
            ButtonEditorScreen(
                pageId = entry.arguments?.getString("pageId").orEmpty(),
                slotIndex = entry.arguments?.getInt("slot") ?: 0,
                onDone = { nav.popBackStack() },
            )
        }
    }
}
