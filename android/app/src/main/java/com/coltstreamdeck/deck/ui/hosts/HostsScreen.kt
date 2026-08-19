package com.coltstreamdeck.deck.ui.hosts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.coltstreamdeck.deck.core.model.ConnectionState
import com.coltstreamdeck.deck.core.model.HostDef
import com.coltstreamdeck.deck.core.model.HostStatus
import com.coltstreamdeck.deck.core.model.Transport
import com.coltstreamdeck.deck.ui.deck.DeckViewModel

/**
 * Host list and editor.
 *
 * The USB/Wi-Fi choice is the only thing here that changes semantics: USB pins
 * the address to 127.0.0.1 because `adb reverse` is what carries the traffic,
 * so the address field is hidden rather than shown-and-ignored.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HostsScreen(
    onBack: () -> Unit,
    viewModel: DeckViewModel = viewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    var editing by remember { mutableStateOf<HostDef?>(null) }
    var confirmDelete by remember { mutableStateOf<HostDef?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Hosts") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = { editing = HostDef(name = "New host") }) {
                        Icon(Icons.Filled.Add, "Add host")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Text(
                    "Over USB the phone always talks to 127.0.0.1 - the host daemon installs " +
                        "`adb reverse` so that address means \"the machine on the cable\". Give each " +
                        "machine its own port so the deck can tell them apart.",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
            items(state.hosts.size) { i ->
                val host = state.hosts[i]
                HostCard(
                    host = host,
                    status = state.statuses[host.id],
                    isActive = state.activeHostId == host.id,
                    onEdit = { editing = host },
                    onSelect = { viewModel.selectHost(host.id) },
                    onDelete = { confirmDelete = host },
                )
            }
            item { Text("", Modifier.padding(bottom = 24.dp)) }
        }
    }

    editing?.let { host ->
        HostEditorDialog(
            host = host,
            onDismiss = { editing = null },
            onSave = {
                viewModel.saveHost(it)
                editing = null
            },
        )
    }

    confirmDelete?.let { host ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Remove ${host.name}?") },
            text = { Text("The deck will stop connecting to this machine.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteHost(host.id)
                    confirmDelete = null
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun HostCard(
    host: HostDef,
    status: HostStatus?,
    isActive: Boolean,
    onEdit: () -> Unit,
    onSelect: () -> Unit,
    onDelete: () -> Unit,
) {
    val state = status?.state ?: ConnectionState.DISCONNECTED
    Card(
        onClick = onEdit,
        colors = CardDefaults.cardColors(
            containerColor = if (isActive) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceVariant,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(10.dp)
                        .background(stateColor(state), RoundedCornerShape(5.dp)),
                )
                Text(
                    host.name,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .weight(1f),
                )
                IconButton(onClick = onDelete) {
                    Icon(Icons.Filled.Delete, "Remove", tint = MaterialTheme.colorScheme.error)
                }
            }
            Text(host.summary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            Text(
                text = describe(state, status),
                fontSize = 11.sp,
                color = if (state == ConnectionState.UNAUTHORIZED || state == ConnectionState.ERROR) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            Row(
                Modifier.padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(selected = isActive, onClick = onSelect, label = { Text("Active", fontSize = 11.sp) })
                if (host.token.isBlank()) {
                    Text(
                        "No token - run `coltdeck pair` on the machine",
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.align(Alignment.CenterVertically),
                    )
                }
            }
        }
    }
}

private fun describe(state: ConnectionState, status: HostStatus?): String = when (state) {
    ConnectionState.CONNECTED ->
        "connected" +
            (status?.hostName?.let { " to $it" } ?: "") +
            (status?.os?.let { " ($it)" } ?: "") +
            (status?.latencyMs?.let { " · ${it}ms" } ?: "")
    ConnectionState.CONNECTING -> "connecting…"
    ConnectionState.UNAUTHORIZED -> status?.lastError ?: "token rejected"
    ConnectionState.ERROR -> status?.lastError ?: "connection failed"
    ConnectionState.DISCONNECTED ->
        status?.retryInSeconds?.let { "retrying in ${it}s" } ?: "not connected"
}

private fun stateColor(state: ConnectionState): Color = when (state) {
    ConnectionState.CONNECTED -> Color(0xFF4CAF50)
    ConnectionState.CONNECTING -> Color(0xFFFFC107)
    ConnectionState.UNAUTHORIZED -> Color(0xFFE91E63)
    ConnectionState.ERROR -> Color(0xFFFF5722)
    ConnectionState.DISCONNECTED -> Color(0xFF616161)
}

@Composable
private fun HostEditorDialog(
    host: HostDef,
    onDismiss: () -> Unit,
    onSave: (HostDef) -> Unit,
) {
    var draft by remember(host.id) { mutableStateOf(host) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Host") },
        text = {
            // The deck runs locked to landscape, so with the soft keyboard up there
            // is very little height left and the lower fields (IP address, port,
            // token) end up behind it - typing then looks like it does nothing.
            // heightIn gives the scroll container a bounded height, without which
            // verticalScroll measures as unbounded and refuses to scroll at all;
            // once it scrolls, Compose brings the focused field into view itself.
            Column(
                Modifier
                    .heightIn(max = 260.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                OutlinedTextField(
                    value = draft.name,
                    onValueChange = { draft = draft.copy(name = it) },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    Modifier.padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = draft.transport == Transport.USB,
                        onClick = { draft = draft.copy(transport = Transport.USB) },
                        label = { Text("USB") },
                    )
                    FilterChip(
                        selected = draft.transport == Transport.LAN,
                        onClick = {
                            // 127.0.0.1 is what USB hosts carry, and it is meaningless
                            // over Wi-Fi. Clearing it means the field starts empty, so
                            // typing an address replaces it instead of appending to it
                            // and producing something like "192.168.2.160127.0.0.1".
                            val stale = draft.address.isBlank() || draft.address == "127.0.0.1"
                            draft = draft.copy(
                                transport = Transport.LAN,
                                address = if (stale) "" else draft.address,
                            )
                        },
                        label = { Text("Wi-Fi") },
                    )
                }
                if (draft.transport == Transport.LAN) {
                    OutlinedTextField(
                        value = draft.address,
                        onValueChange = { draft = draft.copy(address = it.trim()) },
                        label = { Text("IP address") },
                        placeholder = { Text("192.168.1.50") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                    )
                }
                OutlinedTextField(
                    value = draft.port.toString(),
                    onValueChange = { draft = draft.copy(port = it.toIntOrNull() ?: draft.port) },
                    label = { Text("Port") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                )
                OutlinedTextField(
                    value = draft.token,
                    onValueChange = { draft = draft.copy(token = it.trim()) },
                    label = { Text("Pairing token") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Connect automatically", fontSize = 13.sp)
                    Switch(
                        checked = draft.autoConnect,
                        onCheckedChange = { draft = draft.copy(autoConnect = it, enabled = true) },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(draft) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
