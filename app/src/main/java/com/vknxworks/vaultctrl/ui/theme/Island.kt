package com.vknxworks.vaultctrl.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource

// Ctrl Tonal, the series' look: deep tones from the wallpaper (or the app's own colour), solid rounded
// cards one tone above the background, and a floating tab bar that blurs what scrolls under it.
// The same file in every Ctrl app; with "Reduce transparency" on, the tab bar is solid and nothing is blurred.

object IslandShapes {
    /** Cards and grouped lists. */
    val Island = RoundedCornerShape(28.dp)
    /** Small tiles and chips inside cards. */
    val Tile = RoundedCornerShape(12.dp)
}

/** The blur of the floating tab bar: the screen content registers as its source. */
object IslandHaze {
    val state = HazeState()
    internal var sources by mutableIntStateOf(0)
}

/** Marks the screen content as what the floating tab bar blurs. */
fun Modifier.islandSource(): Modifier = composed {
    DisposableEffect(Unit) {
        IslandHaze.sources++
        onDispose { IslandHaze.sources-- }
    }
    hazeSource(IslandHaze.state)
}

private val islandDark: Boolean
    @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.isDark

/** The fill of a card: the surface tone, solid. */
val glassFill: Color
    @Composable @ReadOnlyComposable get() = PulseColors.Card

/** The fill of the floating tab bar: the highest tone, see-through so the blur shows, or solid with "Reduce transparency". */
val glassBarFill: Color
    @Composable @ReadOnlyComposable get() = if (PulseAccent.reduceTransparency) PulseColors.BarTone else PulseColors.BarTone.copy(alpha = 0.42f)

/** A faint edge on the floating bar, so it reads as a separate layer. */
val glassEdge: Color
    @Composable @ReadOnlyComposable get() = if (islandDark) Color.White.copy(alpha = 0.07f) else Color.White.copy(alpha = 0.6f)

/** A card (the name is from Ctrl Island): a solid rounded block in the surface tone (or [fill]), clipped to [shape]. Put it before padding. */
fun Modifier.glass(shape: Shape = IslandShapes.Island, fill: Color? = null): Modifier = composed {
    val f = fill ?: glassFill
    this.clip(shape).background(f, shape)
}

/**
 * Room inside a card: content laid out with only top and bottom padding gets 16dp at the sides too,
 * so nothing touches the card's edge.
 */
fun Modifier.islandInset(padding: PaddingValues): Modifier =
    if (padding.calculateLeftPadding(LayoutDirection.Ltr) < 8.dp && padding.calculateTopPadding() > 0.dp) padding(horizontal = 16.dp) else this

fun Modifier.islandInset(@Suppress("UNUSED_PARAMETER") padding: Dp): Modifier = this

/** The floating tab bar: a strong blur of what scrolls under it, or a solid fill with "Reduce transparency". */
fun Modifier.islandBar(shape: Shape = RoundedCornerShape(percent = 50)): Modifier = composed {
    val fill = glassBarFill
    val bg = MaterialTheme.colorScheme.background
    val look = if (IslandHaze.sources > 0 && !PulseAccent.reduceTransparency) {
        Modifier.hazeEffect(IslandHaze.state, style = HazeStyle(backgroundColor = bg, tints = listOf(HazeTint(fill)), blurRadius = 44.dp, noiseFactor = 0f))
    } else {
        Modifier.background(fill)
    }
    this.then(look).border(1.dp, glassEdge, shape)
}

/** A switch track in the accent when on (Ctrl Tonal keeps it one solid colour). */
@Suppress("UNUSED_PARAMETER")
fun Modifier.islandTrack(checked: Boolean, track: Color, alpha: Float = 1f): Modifier =
    background(track.copy(alpha = track.alpha * alpha))

/** Wraps a switch's change so it ticks (on) or clicks (off) like the system switches. */
@Composable
fun islandToggle(onChange: (Boolean) -> Unit): (Boolean) -> Unit {
    val haptics = LocalHapticFeedback.current
    return {
        haptics.performHapticFeedback(if (it) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
        onChange(it)
    }
}

/** The plain background tone (Ctrl Tonal has no glows; kept so older callers still work). */
@Suppress("UNUSED_PARAMETER")
fun DrawScope.islandBackdrop(bg: Color, a: Color, b: Color, dark: Boolean, origin: Offset, window: Size) {
    drawRect(bg)
}

/** Paints the background tone behind this element. */
fun Modifier.islandBackground(): Modifier = composed { background(MaterialTheme.colorScheme.background) }
