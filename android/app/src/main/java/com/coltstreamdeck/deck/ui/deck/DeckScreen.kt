package com.coltstreamdeck.deck.ui.deck

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.coltstreamdeck.deck.core.DeckRepository
import com.coltstreamdeck.deck.core.PendingPermission
import com.coltstreamdeck.deck.core.model.ButtonDef
import com.coltstreamdeck.deck.core.model.ConnectionState
import com.coltstreamdeck.deck.ui.components.DeckIcon
import kotlin.math.max

/**
 * The deck itself.
 *
 * Layout is a hand-rolled uniform grid rather than LazyVerticalGrid: the whole
 * page is always on screen (that is the point of a deck), so laziness buys
 * nothing, and a fixed grid lets every cell share one measured size instead of
 * each row negotiating its own height.
 */
@Composable
fun DeckScreen(
    onOpenSettings: () -> Unit,
    onOpenHosts: () -> Unit,
    onEditButton: (pageId: String, index: Int) -> Unit,
    viewModel: DeckViewModel = viewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val buttonStates by viewModel.buttonStates.collectAsState()
    val editMode by viewModel.editMode.collectAsState()
    val confirming by viewModel.confirming.collectAsState()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        viewModel.toasts.collect { snackbar.showSnackbar(it) }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 8.dp, vertical = 6.dp),
        ) {
            TopBar(
                state = state,
                editMode = editMode,
                onToggleEdit = { viewModel.setEditMode(!editMode) },
                onReconnect = viewModel::reconnect,
                onOpenSettings = onOpenSettings,
                onOpenHosts = onOpenHosts,
                onSelectHost = viewModel::selectHost,
            )

            if (state.permissions.isNotEmpty()) {
                PermissionCard(
                    pending = state.permissions.first(),
                    onDecision = { decision -> viewModel.respond(state.permissions.first(), decision) },
                )
            }

            val page = state.page
            if (page == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("No pages in this profile", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                return@Column
            }

            PageTabs(
                pages = state.profile?.pages.orEmpty().map { it.id to it.name },
                selected = page.id,
                onSelect = viewModel::selectPage,
            )

            Spacer(Modifier.size(6.dp))

            UniformGrid(
                rows = page.rows,
                cols = page.cols,
                gap = 6.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) { index ->
                val button = page.buttonAt(index)
                if (button == null) {
                    if (editMode) {
                        EmptySlot(
                            onClick = { onEditButton(page.id, index) },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                } else if (editMode) {
                    EditableCell(button = button, onClick = { onEditButton(page.id, index) })
                } else {
                    DeckButton(
                        modifier = Modifier.fillMaxSize(),
                        button = button,
                        state = buttonStates[button.id],
                        badgeText = viewModel.badgeFor(button, state),
                        enabled = state.connection == ConnectionState.CONNECTED || button.tap?.isLocal == true,
                        onGesture = { gesture -> viewModel.onButtonGesture(button, gesture) },
                        onPressFeedback = viewModel::haptic,
                    )
                }
            }

            if (state.settings.showStatusBar) {
                StatusStrip(state = state)
            }
        }
    }

    confirming?.let { button ->
        AlertDialog(
            onDismissRequest = viewModel::cancelConfirm,
            title = { Text(button.label ?: "Run this?") },
            text = { Text("Confirm before running this action.") },
            confirmButton = { TextButton(onClick = { viewModel.confirm(button) }) { Text("Run") } },
            dismissButton = { TextButton(onClick = viewModel::cancelConfirm) { Text("Cancel") } },
        )
    }
}

@Composable
private fun TopBar(
    state: DeckUiState,
    editMode: Boolean,
    onToggleEdit: () -> Unit,
    onReconnect: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenHosts: () -> Unit,
    onSelectHost: (String) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        ConnectionDot(state.connection)
        Spacer(Modifier.width(6.dp))

        Row(
            Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            state.hosts.filter { it.enabled }.forEach { host ->
                val status = state.statuses[host.id]
                val connected = status?.state == ConnectionState.CONNECTED
                FilterChip(
                    selected = state.activeHostId == host.id,
                    onClick = { onSelectHost(host.id) },
                    enabled = true,
                    label = {
                        Text(
                            text = host.name + if (connected) "" else " ·",
                            fontSize = 11.sp,
                            maxLines = 1,
                        )
                    },
                    leadingIcon = {
                        Box(
                            Modifier
                                .size(7.dp)
                                .background(dotColor(status?.state ?: ConnectionState.DISCONNECTED), RoundedCornerShape(4.dp)),
                        )
                    },
                )
            }
        }

        IconButton(onClick = onReconnect) {
            Icon(Icons.Filled.Refresh, contentDescription = "Reconnect", modifier = Modifier.size(20.dp))
        }
        IconButton(onClick = onToggleEdit) {
            Icon(
                if (editMode) Icons.Filled.Check else Icons.Filled.Edit,
                contentDescription = if (editMode) "Done editing" else "Edit layout",
                modifier = Modifier.size(20.dp),
                tint = if (editMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onOpenHosts) {
            Text("⚙", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = onOpenSettings) {
            Icon(Icons.Filled.Settings, contentDescription = "Settings", modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun ConnectionDot(state: ConnectionState) {
    Box(
        Modifier
            .size(10.dp)
            .background(dotColor(state), RoundedCornerShape(5.dp)),
    )
}

private fun dotColor(state: ConnectionState): Color = when (state) {
    ConnectionState.CONNECTED -> Color(0xFF4CAF50)
    ConnectionState.CONNECTING -> Color(0xFFFFC107)
    ConnectionState.UNAUTHORIZED -> Color(0xFFE91E63)
    ConnectionState.ERROR -> Color(0xFFFF5722)
    ConnectionState.DISCONNECTED -> Color(0xFF616161)
}

@Composable
private fun PageTabs(
    pages: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
) {
    if (pages.size <= 1) return
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        pages.forEach { (id, name) ->
            FilterChip(
                selected = id == selected,
                onClick = { onSelect(id) },
                label = { Text(name, fontSize = 11.sp) },
            )
        }
    }
}

@Composable
private fun EditableCell(button: ButtonDef, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            DeckIcon(button.icon, MaterialTheme.colorScheme.onSurfaceVariant, 20.dp)
            Text(
                text = button.label ?: button.id,
                fontSize = 10.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PermissionCard(pending: PendingPermission, onDecision: (String) -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF3A2E12)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    ) {
        Column(Modifier.padding(10.dp)) {
            Text(
                "Claude wants to run ${pending.request.tool}",
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                color = Color(0xFFFFE082),
            )
            Text(
                pending.request.summary,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                color = Color(0xFFF0E6D2),
                modifier = Modifier.padding(top = 4.dp),
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(onClick = { onDecision("allow") }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.Check, null, Modifier.size(16.dp))
                    Text(" Allow", fontSize = 12.sp)
                }
                OutlinedButton(onClick = { onDecision("allowAlways") }, modifier = Modifier.weight(1f)) {
                    Text("Always", fontSize = 12.sp)
                }
                OutlinedButton(onClick = { onDecision("deny") }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.Close, null, Modifier.size(16.dp))
                    Text(" Deny", fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun StatusStrip(state: DeckUiState) {
    val claudeStatus = state.telemetry["claude.status"]
    val project = state.telemetry["claude.project"]
    val branch = state.telemetry["git.branch"]
    val latest = state.activity.firstOrNull()

    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (!claudeStatus.isNullOrBlank()) {
            AssistChip(
                onClick = {},
                label = { Text(claudeStatus, fontSize = 10.sp) },
                colors = AssistChipDefaults.assistChipColors(
                    containerColor = when (claudeStatus) {
                        "working" -> Color(0xFF1B3A5C)
                        "waiting" -> Color(0xFF5C4A1B)
                        else -> MaterialTheme.colorScheme.surfaceVariant
                    },
                ),
            )
        }
        if (!project.isNullOrBlank()) {
            Text("$project${branch?.let { " · $it" } ?: ""}", fontSize = 10.sp, maxLines = 1)
        }
        Text(
            text = latest?.text ?: "",
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * A grid of `rows * cols` equally sized cells that exactly fills its bounds.
 *
 * Every cell gets identical dimensions computed once from the incoming
 * constraints, which keeps a 4x3 deck to a single measure pass and avoids the
 * rounding drift you get from nested weighted Rows.
 */
@Composable
private fun UniformGrid(
    rows: Int,
    cols: Int,
    gap: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
    cell: @Composable (index: Int) -> Unit,
) {
    Layout(
        content = { repeat(rows * cols) { index -> Box(Modifier.fillMaxSize()) { cell(index) } } },
        modifier = modifier,
    ) { measurables, constraints ->
        val gapPx = gap.roundToPx()
        val totalGapX = gapPx * max(0, cols - 1)
        val totalGapY = gapPx * max(0, rows - 1)
        val availableW = constraints.maxWidth
        // An unbounded height means no parent claimed the space; fall back to
        // square-ish cells so the deck still renders instead of collapsing.
        val availableH = if (constraints.hasBoundedHeight) constraints.maxHeight else {
            ((availableW - totalGapX) / cols) * rows + totalGapY
        }
        val cellW = ((availableW - totalGapX) / cols).coerceAtLeast(1)
        val cellH = ((availableH - totalGapY) / rows).coerceAtLeast(1)

        val cellConstraints = androidx.compose.ui.unit.Constraints.fixed(cellW, cellH)
        val placeables = measurables.map { it.measure(cellConstraints) }

        layout(availableW, availableH) {
            placeables.forEachIndexed { index, placeable ->
                val r = index / cols
                val c = index % cols
                placeable.placeRelative(x = c * (cellW + gapPx), y = r * (cellH + gapPx))
            }
        }
    }
}
