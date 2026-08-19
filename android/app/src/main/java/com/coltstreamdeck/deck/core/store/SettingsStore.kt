package com.coltstreamdeck.deck.core.store

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "coltdeck_settings")

/** Screen orientation the deck locks itself to. */
enum class OrientationMode { AUTO, LANDSCAPE, PORTRAIT }

data class DeckSettings(
    /** Hold the screen on while the deck is showing - it is a control surface, not a phone. */
    val keepScreenOn: Boolean = true,
    val fullscreen: Boolean = true,
    val orientation: OrientationMode = OrientationMode.LANDSCAPE,
    val haptics: Boolean = true,
    val hapticStrength: Int = 2,
    val sound: Boolean = false,
    /** 0f..1f, or -1f to leave the system brightness alone. */
    val brightness: Float = -1f,
    val darkTheme: Boolean = true,
    /** Show the host/session status strip above the grid. */
    val showStatusBar: Boolean = true,
    /** Show the rolling host log drawer. */
    val showLog: Boolean = false,
    /** Keep the socket alive in a foreground service when the app is backgrounded. */
    val backgroundService: Boolean = true,
    /** Confirm destructive buttons even when the button itself does not ask. */
    val confirmAll: Boolean = false,
    val activeProfileId: String = "",
    val activePageId: String = "",
    val deviceName: String = "",
)

class SettingsStore(private val context: Context) {

    val settings: Flow<DeckSettings> = context.dataStore.data
        .catch { e ->
            // A corrupt prefs file should degrade to defaults, not crash the deck.
            if (e is IOException) emit(emptyPreferences()) else throw e
        }
        .map { p ->
            DeckSettings(
                keepScreenOn = p[Keys.KEEP_SCREEN_ON] ?: true,
                fullscreen = p[Keys.FULLSCREEN] ?: true,
                orientation = runCatching { OrientationMode.valueOf(p[Keys.ORIENTATION] ?: "LANDSCAPE") }
                    .getOrDefault(OrientationMode.LANDSCAPE),
                haptics = p[Keys.HAPTICS] ?: true,
                hapticStrength = p[Keys.HAPTIC_STRENGTH] ?: 2,
                sound = p[Keys.SOUND] ?: false,
                brightness = p[Keys.BRIGHTNESS] ?: -1f,
                darkTheme = p[Keys.DARK_THEME] ?: true,
                showStatusBar = p[Keys.SHOW_STATUS_BAR] ?: true,
                showLog = p[Keys.SHOW_LOG] ?: false,
                backgroundService = p[Keys.BACKGROUND_SERVICE] ?: true,
                confirmAll = p[Keys.CONFIRM_ALL] ?: false,
                activeProfileId = p[Keys.ACTIVE_PROFILE] ?: "",
                activePageId = p[Keys.ACTIVE_PAGE] ?: "",
                deviceName = p[Keys.DEVICE_NAME] ?: "",
            )
        }

    suspend fun update(block: (MutablePrefs) -> Unit) {
        context.dataStore.edit { prefs -> block(MutablePrefs(prefs)) }
    }

    /** Thin typed wrapper so callers do not import preference keys everywhere. */
    class MutablePrefs(private val p: androidx.datastore.preferences.core.MutablePreferences) {
        var keepScreenOn: Boolean
            get() = p[Keys.KEEP_SCREEN_ON] ?: true
            set(v) { p[Keys.KEEP_SCREEN_ON] = v }
        var fullscreen: Boolean
            get() = p[Keys.FULLSCREEN] ?: true
            set(v) { p[Keys.FULLSCREEN] = v }
        var orientation: OrientationMode
            get() = runCatching { OrientationMode.valueOf(p[Keys.ORIENTATION] ?: "LANDSCAPE") }
                .getOrDefault(OrientationMode.LANDSCAPE)
            set(v) { p[Keys.ORIENTATION] = v.name }
        var haptics: Boolean
            get() = p[Keys.HAPTICS] ?: true
            set(v) { p[Keys.HAPTICS] = v }
        var hapticStrength: Int
            get() = p[Keys.HAPTIC_STRENGTH] ?: 2
            set(v) { p[Keys.HAPTIC_STRENGTH] = v.coerceIn(0, 3) }
        var sound: Boolean
            get() = p[Keys.SOUND] ?: false
            set(v) { p[Keys.SOUND] = v }
        var brightness: Float
            get() = p[Keys.BRIGHTNESS] ?: -1f
            set(v) { p[Keys.BRIGHTNESS] = v }
        var darkTheme: Boolean
            get() = p[Keys.DARK_THEME] ?: true
            set(v) { p[Keys.DARK_THEME] = v }
        var showStatusBar: Boolean
            get() = p[Keys.SHOW_STATUS_BAR] ?: true
            set(v) { p[Keys.SHOW_STATUS_BAR] = v }
        var showLog: Boolean
            get() = p[Keys.SHOW_LOG] ?: false
            set(v) { p[Keys.SHOW_LOG] = v }
        var backgroundService: Boolean
            get() = p[Keys.BACKGROUND_SERVICE] ?: true
            set(v) { p[Keys.BACKGROUND_SERVICE] = v }
        var confirmAll: Boolean
            get() = p[Keys.CONFIRM_ALL] ?: false
            set(v) { p[Keys.CONFIRM_ALL] = v }
        var activeProfileId: String
            get() = p[Keys.ACTIVE_PROFILE] ?: ""
            set(v) { p[Keys.ACTIVE_PROFILE] = v }
        var activePageId: String
            get() = p[Keys.ACTIVE_PAGE] ?: ""
            set(v) { p[Keys.ACTIVE_PAGE] = v }
        var deviceName: String
            get() = p[Keys.DEVICE_NAME] ?: ""
            set(v) { p[Keys.DEVICE_NAME] = v }
    }

    private object Keys {
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val FULLSCREEN = booleanPreferencesKey("fullscreen")
        val ORIENTATION = stringPreferencesKey("orientation")
        val HAPTICS = booleanPreferencesKey("haptics")
        val HAPTIC_STRENGTH = intPreferencesKey("haptic_strength")
        val SOUND = booleanPreferencesKey("sound")
        val BRIGHTNESS = floatPreferencesKey("brightness")
        val DARK_THEME = booleanPreferencesKey("dark_theme")
        val SHOW_STATUS_BAR = booleanPreferencesKey("show_status_bar")
        val SHOW_LOG = booleanPreferencesKey("show_log")
        val BACKGROUND_SERVICE = booleanPreferencesKey("background_service")
        val CONFIRM_ALL = booleanPreferencesKey("confirm_all")
        val ACTIVE_PROFILE = stringPreferencesKey("active_profile")
        val ACTIVE_PAGE = stringPreferencesKey("active_page")
        val DEVICE_NAME = stringPreferencesKey("device_name")
    }
}
