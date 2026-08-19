package com.coltstreamdeck.deck.ui.icons

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Merge
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material.icons.filled.VolumeMute
import androidx.compose.material.icons.filled.VolumeDown
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Curated Material icon lookup for the "mi:" icon form.
 *
 * A fixed map rather than reflection: reflection over the icon package defeats
 * R8 shrinking (every icon ends up in the APK) and is slow on an S7. Adding an
 * icon here is one line, and unknown names fall back to a neutral glyph.
 */
private val ICONS: Map<String, ImageVector> by lazy {
    mapOf(
        "add" to Icons.Filled.Add,
        "arrow_back" to Icons.Filled.ArrowBack,
        "arrow_down" to Icons.Filled.ArrowDownward,
        "arrow_forward" to Icons.Filled.ArrowForward,
        "arrow_up" to Icons.Filled.ArrowUpward,
        "bolt" to Icons.Filled.Bolt,
        "bug" to Icons.Filled.BugReport,
        "build" to Icons.Filled.Build,
        "cancel" to Icons.Filled.Cancel,
        "check" to Icons.Filled.Check,
        "check_circle" to Icons.Filled.CheckCircle,
        "clean" to Icons.Filled.CleaningServices,
        "close" to Icons.Filled.Close,
        "code" to Icons.Filled.Code,
        "copy" to Icons.Filled.ContentCopy,
        "delete" to Icons.Filled.Delete,
        "doc" to Icons.Filled.Description,
        "edit" to Icons.Filled.Edit,
        "fast_forward" to Icons.Filled.FastForward,
        "folder" to Icons.Filled.Folder,
        "history" to Icons.Filled.History,
        "home" to Icons.Filled.Home,
        "info" to Icons.Filled.Info,
        "keyboard" to Icons.Filled.Keyboard,
        "lightbulb" to Icons.Filled.Lightbulb,
        "list" to Icons.Filled.List,
        "merge" to Icons.Filled.Merge,
        "mic" to Icons.Filled.Mic,
        "more" to Icons.Filled.MoreHoriz,
        "paste" to Icons.Filled.ContentPaste,
        "pause" to Icons.Filled.Pause,
        "play_arrow" to Icons.Filled.PlayArrow,
        "psychology" to Icons.Filled.Psychology,
        "push" to Icons.Filled.CloudUpload,
        "refresh" to Icons.Filled.Refresh,
        "save" to Icons.Filled.Save,
        "science" to Icons.Filled.Science,
        "search" to Icons.Filled.Search,
        "settings" to Icons.Filled.Settings,
        "skip_next" to Icons.Filled.SkipNext,
        "skip_previous" to Icons.Filled.SkipPrevious,
        "stop" to Icons.Filled.Stop,
        "terminal" to Icons.Filled.Terminal,
        "undo" to Icons.Filled.Undo,
        "volume_down" to Icons.Filled.VolumeDown,
        "volume_mute" to Icons.Filled.VolumeMute,
        "volume_up" to Icons.Filled.VolumeUp,
        "warning" to Icons.Filled.Warning,
    )
}

/** Icon names offered in the button editor's picker. */
val IconCatalog: List<String> by lazy { ICONS.keys.sorted() }

@Composable
fun MaterialIconByName(name: String): ImageVector? = ICONS[name]
