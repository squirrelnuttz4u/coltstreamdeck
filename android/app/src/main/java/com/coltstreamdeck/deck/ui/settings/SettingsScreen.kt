package com.coltstreamdeck.deck.ui.settings

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.coltstreamdeck.deck.BuildConfig
import com.coltstreamdeck.deck.core.DeckRepository
import com.coltstreamdeck.deck.core.store.OrientationMode
import com.coltstreamdeck.deck.ui.deck.DeckViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    viewModel: DeckViewModel = viewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val settings = state.settings
    val context = LocalContext.current
    val repo = DeckRepository.get(context)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Section("Display")
            Toggle("Keep screen on", settings.keepScreenOn) { v ->
                repo.updateSettings { it.keepScreenOn = v }
            }
            Toggle("Fullscreen", settings.fullscreen) { v ->
                repo.updateSettings { it.fullscreen = v }
            }
            Toggle("Dark theme", settings.darkTheme) { v ->
                repo.updateSettings { it.darkTheme = v }
            }
            Toggle("Show status strip", settings.showStatusBar) { v ->
                repo.updateSettings { it.showStatusBar = v }
            }

            Text("Orientation", fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OrientationMode.entries.forEach { mode ->
                    FilterChip(
                        selected = settings.orientation == mode,
                        onClick = { repo.updateSettings { it.orientation = mode } },
                        label = { Text(mode.name.lowercase().replaceFirstChar { it.uppercase() }, fontSize = 11.sp) },
                    )
                }
            }

            Text(
                text = if (settings.brightness < 0f) "Brightness: system" else "Brightness: ${(settings.brightness * 100).toInt()}%",
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 12.dp),
            )
            Slider(
                value = if (settings.brightness < 0f) 0f else settings.brightness,
                onValueChange = { v -> repo.updateSettings { it.brightness = v } },
                valueRange = 0f..1f,
            )
            OutlinedButton(onClick = { repo.updateSettings { it.brightness = -1f } }) {
                Text("Use system brightness", fontSize = 12.sp)
            }

            Section("Feedback")
            Toggle("Haptics", settings.haptics) { v -> repo.updateSettings { it.haptics = v } }
            if (settings.haptics) {
                Text("Strength", fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1 to "Light", 2 to "Medium", 3 to "Firm").forEach { (value, label) ->
                        FilterChip(
                            selected = settings.hapticStrength == value,
                            onClick = { repo.updateSettings { it.hapticStrength = value } },
                            label = { Text(label, fontSize = 11.sp) },
                        )
                    }
                }
            }

            Section("Safety")
            Toggle(
                label = "Confirm risky buttons",
                sub = "Also asks before push, clear, delete and reset, even when the button does not request it",
                checked = settings.confirmAll,
            ) { v -> repo.updateSettings { it.confirmAll = v } }

            Section("Connection")
            Toggle(
                label = "Stay connected in the background",
                sub = "Runs a foreground service so hosts stay reachable when the deck is not on screen",
                checked = settings.backgroundService,
            ) { v -> repo.updateSettings { it.backgroundService = v } }
            OutlinedButton(
                onClick = viewModel::reconnect,
                modifier = Modifier.padding(top = 6.dp),
            ) { Text("Reconnect all hosts") }

            Section("Host log")
            Toggle("Show host log", settings.showLog) { v -> repo.updateSettings { it.showLog = v } }
            if (settings.showLog) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                ) {
                    state.log.takeLast(40).forEach { line ->
                        Text(line, fontSize = 10.sp, fontFamily = FontFamily.Monospace, maxLines = 2)
                    }
                }
                OutlinedButton(onClick = viewModel::clearLog) { Text("Clear log", fontSize = 12.sp) }
            }

            Section("Profile")
            state.profiles.forEach { profile ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("${profile.name}  ·  rev ${profile.rev}", fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = state.profile?.id == profile.id,
                            onClick = { viewModel.selectProfile(profile.id) },
                            label = { Text("Use", fontSize = 11.sp) },
                        )
                        OutlinedButton(onClick = {
                            val json = repo.store.exportProfile(profile)
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "application/json"
                                putExtra(Intent.EXTRA_TEXT, json)
                                putExtra(Intent.EXTRA_SUBJECT, "${profile.name}.coltdeck.json")
                            }
                            context.startActivity(Intent.createChooser(send, "Export profile"))
                        }) { Text("Export", fontSize = 11.sp) }
                    }
                }
            }

            Section("About")
            Text("Colt Deck ${BuildConfig.VERSION_NAME}", fontSize = 12.sp)
            Text(
                "Protocol v${com.coltstreamdeck.deck.core.proto.PROTOCOL_VERSION}",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            state.statuses.values.forEach { status ->
                Text(
                    "${status.host.name}: ${status.hostName ?: "-"} ${status.os ?: ""} ${status.transportReported ?: ""}",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text("", Modifier.padding(bottom = 32.dp))
        }
    }
}

@Composable
private fun Section(title: String) {
    HorizontalDivider(Modifier.padding(top = 18.dp, bottom = 6.dp))
    Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun Toggle(
    label: String,
    checked: Boolean,
    sub: String? = null,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 14.sp)
            sub?.let {
                Text(it, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
