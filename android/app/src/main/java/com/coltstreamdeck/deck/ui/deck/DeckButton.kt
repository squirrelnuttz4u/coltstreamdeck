package com.coltstreamdeck.deck.ui.deck

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.coltstreamdeck.deck.core.DeckRepository.Gesture
import com.coltstreamdeck.deck.core.model.ButtonDef
import com.coltstreamdeck.deck.core.model.ButtonState
import com.coltstreamdeck.deck.ui.components.DeckIcon
import com.coltstreamdeck.deck.ui.components.DefaultButtonColor
import com.coltstreamdeck.deck.ui.components.contrastingText
import com.coltstreamdeck.deck.ui.components.parseHexColor
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Delay before hold-to-repeat starts firing, matching a keyboard's typematic delay. */
private const val REPEAT_DELAY_MS = 420L

/**
 * A single deck cell.
 *
 * Visual and haptic feedback fire on touch-down rather than on release: a
 * control surface that only acknowledges a press when you lift your finger
 * feels broken, even when the action itself is fast.
 *
 * Long-press and double-tap handlers are only attached when the button
 * actually defines them, because `detectTapGestures` delays `onTap` while it
 * waits to see whether a second tap is coming - paying that latency on every
 * button would make the whole deck feel sluggish.
 */
@Composable
fun DeckButton(
    button: ButtonDef,
    state: ButtonState?,
    badgeText: String?,
    enabled: Boolean,
    onGesture: (Gesture) -> Unit,
    onPressFeedback: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = state?.label ?: button.label
    val sublabel = state?.sublabel ?: button.sublabel
    val icon = state?.icon ?: button.icon
    val disabled = state?.disabled == true || !enabled

    val baseColor = parseHexColor(state?.color ?: button.color) ?: DefaultButtonColor
    val fg = parseHexColor(state?.textColor ?: button.textColor) ?: contrastingText(baseColor)
    val active = state?.active == true

    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (pressed) 0.94f else 1f, label = "press-scale")

    val gesture by rememberUpdatedState(onGesture)
    val feedback by rememberUpdatedState(onPressFeedback)

    val holdRepeat = button.holdRepeat
    val repeatMs = button.holdRepeatMs.coerceAtLeast(60).toLong()
    val hasLongPress = button.longPress != null && !holdRepeat
    val hasDoubleTap = button.doubleTap != null

    Box(
        modifier = modifier
            .scale(scale)
            .clip(RoundedCornerShape(12.dp))
            .background(if (disabled) baseColor.copy(alpha = 0.35f) else baseColor)
            .then(
                if (active) Modifier.border(2.5.dp, Color(0xFF7FB2FF), RoundedCornerShape(12.dp))
                else Modifier,
            )
            .alpha(if (disabled) 0.55f else 1f)
            .pointerInput(button.id, disabled, holdRepeat, repeatMs, hasLongPress, hasDoubleTap) {
                if (disabled) return@pointerInput
                detectTapGestures(
                    onPress = {
                        pressed = true
                        feedback()
                        if (holdRepeat) {
                            coroutineScope {
                                val repeater = launch {
                                    delay(REPEAT_DELAY_MS)
                                    while (isActive) {
                                        gesture(Gesture.REPEAT)
                                        feedback()
                                        delay(repeatMs)
                                    }
                                }
                                tryAwaitRelease()
                                repeater.cancel()
                            }
                        } else {
                            tryAwaitRelease()
                        }
                        pressed = false
                    },
                    onTap = { _: Offset -> gesture(Gesture.TAP) },
                    onLongPress = if (hasLongPress) {
                        { _: Offset ->
                            gesture(Gesture.LONG)
                            feedback()
                        }
                    } else {
                        null
                    },
                    onDoubleTap = if (hasDoubleTap) {
                        { _: Offset -> gesture(Gesture.DOUBLE) }
                    } else {
                        null
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
        ) {
            if (!icon.isNullOrBlank()) {
                DeckIcon(spec = icon, tint = fg, size = 26.dp)
            }
            if (!label.isNullOrBlank()) {
                Text(
                    text = label,
                    color = fg,
                    fontSize = 12.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val sub = badgeText ?: sublabel
            if (!sub.isNullOrBlank()) {
                Text(
                    text = sub,
                    color = fg.copy(alpha = 0.72f),
                    fontSize = 9.sp,
                    lineHeight = 11.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        state?.progress?.let { p ->
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth(p.coerceIn(0f, 1f))
                    .height(3.dp)
                    .background(fg.copy(alpha = 0.85f)),
            )
        }
    }
}

/** Placeholder cell shown in edit mode for an empty slot. */
@Composable
fun EmptySlot(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.04f))
            .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(12.dp))
            .pointerInput(Unit) { detectTapGestures(onTap = { _: Offset -> onClick() }) },
        contentAlignment = Alignment.Center,
    ) {
        Text("+", color = Color.White.copy(alpha = 0.35f), fontSize = 22.sp)
    }
}
