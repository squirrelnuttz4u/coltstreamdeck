package com.coltstreamdeck.deck.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.coltstreamdeck.deck.core.model.ButtonDef
import com.coltstreamdeck.deck.core.model.describe
import com.coltstreamdeck.deck.ui.components.DeckIcon
import com.coltstreamdeck.deck.ui.components.contrastingText
import com.coltstreamdeck.deck.ui.components.parseHexColor
import com.coltstreamdeck.deck.ui.components.DefaultButtonColor
import com.coltstreamdeck.deck.ui.deck.DeckViewModel
import com.coltstreamdeck.deck.ui.icons.IconCatalog

private val SWATCHES = listOf(
    "#B3261E", "#1B5E20", "#0B5394", "#4A3F8F", "#37474F",
    "#263238", "#5D4037", "#33691E", "#455A64", "#8E24AA",
    "#F9A825", "#00838F",
)

private val EMOJI = listOf(
    "⛔", "✅", "▶", "⏸", "🔁", "📜", "🧪", "🔍", "🧹", "🗜", "☑", "🌿",
    "📋", "📊", "🕘", "⬇", "⬆", "✍", "💾", "🚀", "🧠", "↩", "🖥", "📄",
    "🔉", "🔊", "🔇", "⏯", "🤖", "💡", "🐛", "✂", "🧾", "⏩", "🤫", "📝",
    "👍", "👎", "🎛", "💬", "🔥", "⚡", "⚙", "🛠",
)

/**
 * Edits one slot of one page.
 *
 * Everything is edited against a local copy and written back on Save, so
 * backing out never half-applies a change. Deleting clears the slot rather than
 * shifting neighbours - a deck's muscle memory depends on positions staying put.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ButtonEditorScreen(
    pageId: String,
    slotIndex: Int,
    onDone: () -> Unit,
    viewModel: DeckViewModel = viewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val profile = state.profile
    val page = profile?.pages?.firstOrNull { it.id == pageId }

    if (profile == null || page == null) {
        LaunchedDone(onDone)
        return
    }

    val existing = page.buttonAt(slotIndex)
    var draft by remember(pageId, slotIndex) {
        mutableStateOf(existing ?: ButtonDef(index = slotIndex, label = "New"))
    }

    val pageOptions = profile.pages.map { it.id to it.name }
    val profileOptions = state.profiles.map { it.id to it.name }
    val hostOptions = state.hosts.map { it.id to it.name }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Slot ${slotIndex + 1} · ${page.name}", fontSize = 16.sp) },
                navigationIcon = {
                    IconButton(onClick = onDone) { Icon(Icons.Filled.ArrowBack, "Back") }
                },
                actions = {
                    if (existing != null) {
                        IconButton(onClick = {
                            viewModel.saveProfile(profile.withPage(page.withoutButtonAt(slotIndex)))
                            onDone()
                        }) {
                            Icon(Icons.Filled.Delete, "Clear slot", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 12.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Preview(draft)

            OutlinedTextField(
                value = draft.label.orEmpty(),
                onValueChange = { draft = draft.copy(label = it.ifBlank { null }) },
                label = { Text("Label") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
            )
            OutlinedTextField(
                value = draft.sublabel.orEmpty(),
                onValueChange = { draft = draft.copy(sublabel = it.ifBlank { null }) },
                label = { Text("Sub-label") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
            )

            SectionLabel("Icon")
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(EMOJI.size) { i ->
                    val glyph = EMOJI[i]
                    SelectableChipBox(
                        selected = draft.icon == "emoji:$glyph",
                        onClick = { draft = draft.copy(icon = "emoji:$glyph") },
                    ) { Text(glyph, fontSize = 18.sp) }
                }
                items(IconCatalog.size) { i ->
                    val name = IconCatalog[i]
                    SelectableChipBox(
                        selected = draft.icon == "mi:$name",
                        onClick = { draft = draft.copy(icon = "mi:$name") },
                    ) {
                        DeckIcon("mi:$name", MaterialTheme.colorScheme.onSurface, 20.dp)
                    }
                }
            }

            SectionLabel("Colour")
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(SWATCHES.size) { i ->
                    val hex = SWATCHES[i]
                    val colour = parseHexColor(hex) ?: DefaultButtonColor
                    SelectableChipBox(
                        selected = draft.color == hex,
                        onClick = { draft = draft.copy(color = hex) },
                        background = colour,
                    ) {}
                }
            }

            SectionLabel("Actions")
            ActionEditor(
                title = "Tap",
                action = draft.tap,
                pageIds = pageOptions,
                profileIds = profileOptions,
                hostIds = hostOptions,
                onChange = { draft = draft.copy(tap = it) },
            )
            ActionEditor(
                title = "Long press",
                action = draft.longPress,
                pageIds = pageOptions,
                profileIds = profileOptions,
                hostIds = hostOptions,
                onChange = { draft = draft.copy(longPress = it) },
            )
            ActionEditor(
                title = "Double tap",
                action = draft.doubleTap,
                pageIds = pageOptions,
                profileIds = profileOptions,
                hostIds = hostOptions,
                onChange = { draft = draft.copy(doubleTap = it) },
            )

            SectionLabel("Behaviour")
            ToggleRow("Confirm before running", draft.confirm) { draft = draft.copy(confirm = it) }
            ToggleRow("Repeat while held", draft.holdRepeat) { draft = draft.copy(holdRepeat = it) }
            if (draft.holdRepeat) {
                OutlinedTextField(
                    value = draft.holdRepeatMs.toString(),
                    onValueChange = { draft = draft.copy(holdRepeatMs = it.toIntOrNull() ?: 220) },
                    label = { Text("Repeat interval (ms)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            OutlinedTextField(
                value = draft.stateKey.orEmpty(),
                onValueChange = { draft = draft.copy(stateKey = it.ifBlank { null }) },
                label = { Text("Badge from host key, e.g. git.branch") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
            )

            SectionLabel("Send to")
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(hostOptions.size + 1) { i ->
                    if (i == 0) {
                        SelectableChipBox(
                            selected = draft.hostId == null,
                            onClick = { draft = draft.copy(hostId = null) },
                        ) { Text("Active host", fontSize = 11.sp) }
                    } else {
                        val (id, name) = hostOptions[i - 1]
                        SelectableChipBox(
                            selected = draft.hostId == id,
                            onClick = { draft = draft.copy(hostId = id) },
                        ) { Text(name, fontSize = 11.sp) }
                    }
                }
            }

            Button(
                onClick = {
                    viewModel.saveProfile(profile.withPage(page.withButton(draft.copy(index = slotIndex))))
                    onDone()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 16.dp),
            ) {
                Text("Save")
            }
        }
    }
}

@Composable
private fun Preview(button: ButtonDef) {
    val bg = parseHexColor(button.color) ?: DefaultButtonColor
    val fg = contrastingText(bg)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier
                .size(84.dp)
                .background(bg, RoundedCornerShape(12.dp)),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            DeckIcon(button.icon, fg, 26.dp)
            Text(button.label.orEmpty(), color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            button.sublabel?.let { Text(it, color = fg.copy(alpha = 0.7f), fontSize = 9.sp) }
        }
        Column {
            Text("Preview", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(
                text = button.tap?.describe() ?: "No tap action",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 14.dp, bottom = 4.dp),
    )
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 13.sp)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun SelectableChipBox(
    selected: Boolean,
    onClick: () -> Unit,
    background: Color? = null,
    content: @Composable () -> Unit,
) {
    Row(
        Modifier
            .size(width = 46.dp, height = 38.dp)
            .background(background ?: MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
            .border(
                width = if (selected) 2.dp else 0.dp,
                color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                shape = RoundedCornerShape(8.dp),
            )
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        content()
    }
}

@Composable
private fun LaunchedDone(onDone: () -> Unit) {
    androidx.compose.runtime.LaunchedEffect(Unit) { onDone() }
}
