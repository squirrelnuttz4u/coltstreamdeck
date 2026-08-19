package com.coltstreamdeck.deck.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.coltstreamdeck.deck.ui.icons.MaterialIconByName

/**
 * Renders an icon reference from a profile.
 *
 * Three forms are supported so a layout can be authored by hand without asset
 * plumbing: "mi:play_arrow" (Material icon), "emoji:🚀" (any glyph) and
 * "text:CC" (up to three characters set large).
 */
@Composable
fun DeckIcon(
    spec: String?,
    tint: Color,
    size: Dp = 28.dp,
    modifier: Modifier = Modifier,
) {
    if (spec.isNullOrBlank()) return
    val (kind, value) = spec.split(':', limit = 2).let {
        if (it.size == 2) it[0] to it[1] else "emoji" to spec
    }

    Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
        when (kind) {
            "mi" -> {
                val vector = MaterialIconByName(value)
                Icon(
                    imageVector = vector ?: Icons.Filled.RadioButtonUnchecked,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(size),
                )
            }

            "text" -> Text(
                text = value.take(3),
                color = tint,
                fontSize = fontFor(size, value.take(3).length),
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )

            else -> Text(
                text = value.take(2),
                color = tint,
                fontSize = with(androidx.compose.ui.platform.LocalDensity.current) { size.toSp() * 0.86f },
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun fontFor(size: Dp, chars: Int): TextUnit {
    val scale = when (chars) {
        1 -> 0.92f
        2 -> 0.62f
        else -> 0.45f
    }
    return with(androidx.compose.ui.platform.LocalDensity.current) { size.toSp() * scale }
}

/** Small muted caption used across screens. */
@Composable
fun Caption(text: String, modifier: Modifier = Modifier, color: Color? = null) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = color ?: MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

/** Parse "#RRGGBB" or "#AARRGGBB"; returns null on anything unparseable. */
fun parseHexColor(value: String?): Color? {
    val raw = value?.trim()?.removePrefix("#") ?: return null
    return runCatching {
        when (raw.length) {
            6 -> Color(("FF$raw").toLong(16))
            8 -> Color(raw.toLong(16))
            else -> null
        }
    }.getOrNull()
}

/** Pick black or white text for legibility on [background]. */
fun contrastingText(background: Color): Color {
    // Rec. 601 luma is a good enough proxy and cheap to compute per cell.
    val luma = 0.299f * background.red + 0.587f * background.green + 0.114f * background.blue
    return if (luma > 0.6f) Color(0xFF10141A) else Color(0xFFF3F5F8)
}

val DefaultButtonColor = Color(0xFF2A3138)
