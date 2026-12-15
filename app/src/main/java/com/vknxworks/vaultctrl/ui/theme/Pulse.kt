package com.vknxworks.vaultctrl.ui.theme
import androidx.compose.material3.ColorScheme

import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.composed
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.runtime.remember
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.BlendMode
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Ctrl / Pulse additions to the shared palette: the strong pill used for main buttons, selected chips and
 * the selected tab (white in dark mode, near-black in light), and the soft accent glow behind each screen.
 */
object PulseColors {
    val Strong: Color @Composable @ReadOnlyComposable get() = PulseAccent.tonal(Color(0xFF60A5FA), LocalCtrlColors.current.isDark).primary
    val OnStrong: Color @Composable @ReadOnlyComposable get() = PulseAccent.tonal(Color(0xFF60A5FA), LocalCtrlColors.current.isDark).onPrimary
    /** The floating tab bar's translucent fill. */
    val Bar: Color @Composable @ReadOnlyComposable get() = if (LocalCtrlColors.current.isDark) Color(0xE61C1D22) else Color(0xEBFFFFFF)
    /** The small rounded tile behind row icons. */
    val Tile: Color @Composable @ReadOnlyComposable get() = PulseAccent.tonal(Color(0xFF60A5FA), LocalCtrlColors.current.isDark).raised
    /** The app's accent (or the wallpaper's, when that option is on), used for the glow and the ring. */
    val Glow: Color get() = PulseAccent.fill(Color(0xFF60A5FA))
    /** Ctrl Island's second hue (the wallpaper's tertiary colour when that option is on). */
    val Glow2: Color get() = PulseAccent.second(Color(0xFF2563EB))
    /** The selected tab of the floating bar: a soft tint of the accent. */
    val TabFill: Color @Composable @ReadOnlyComposable get() = PulseAccent.tonal(Color(0xFF60A5FA), LocalCtrlColors.current.isDark).primaryContainer
    /** The selected tab's icon and name: the accent, lighter in dark mode and deeper in light mode. */
    val TabInk: Color @Composable @ReadOnlyComposable get() = PulseAccent.tonal(Color(0xFF60A5FA), LocalCtrlColors.current.isDark).onPrimaryContainer
    /** Ctrl Tonal: the card tone and the floating bar's tone. */
    val Card: Color @Composable @ReadOnlyComposable get() = PulseAccent.tonal(Color(0xFF60A5FA), LocalCtrlColors.current.isDark).surface
    val BarTone: Color @Composable @ReadOnlyComposable get() = PulseAccent.tonal(Color(0xFF60A5FA), LocalCtrlColors.current.isDark).highest
}

/**
 * "Colour from wallpaper" (Settings, on by default since Ctrl Island): when on, the accent, glow and ring take the
 * wallpaper's colour (Material You) instead of the app's own; black, white and the cards stay Pulse.
 * Kept in its own small preferences file; [load] runs from the theme before any colour is read.
 */
object PulseAccent {
    private const val FILE = "pulse"
    private const val KEY = "wallpaper_accent"
    private const val KEY_SOLID = "reduce_transparency"
    private var prefs: SharedPreferences? = null
    var enabled by mutableStateOf(true)
        private set
    var reduceTransparency by mutableStateOf(false)
        private set
    private var dark by mutableStateOf<Color?>(null)
    private var dark2 by mutableStateOf<Color?>(null)
    private var darkScheme by mutableStateOf<ColorScheme?>(null)
    private var lightScheme by mutableStateOf<ColorScheme?>(null)
    private var light by mutableStateOf<Color?>(null)

    fun load(context: Context) {
        val p = prefs ?: context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).also { prefs = it }
        enabled = p.getBoolean(KEY, true)
        reduceTransparency = p.getBoolean(KEY_SOLID, false)
        runCatching { dynamicDarkColorScheme(context) }.getOrNull()?.let {
            darkScheme = it
            dark = it.primary
            dark2 = it.tertiary
        }
        runCatching { dynamicLightColorScheme(context) }.getOrNull()?.let {
            lightScheme = it
            light = it.primary
        }
    }

    fun set(on: Boolean) {
        enabled = on
        prefs?.edit()?.putBoolean(KEY, on)?.apply()
    }

    fun changeReduceTransparency(on: Boolean) {
        reduceTransparency = on
        prefs?.edit()?.putBoolean(KEY_SOLID, on)?.apply()
    }

    /** The accent as a fill (and as text in dark mode). */
    fun fill(base: Color): Color = if (enabled) dark ?: base else base
    /** Ctrl Island's second hue: the other glow and the far end of gradients. */
    fun second(base: Color): Color = if (enabled) dark2 ?: base else base
    /** The accent as text or icons on light backgrounds. */
    fun ink(base: Color): Color = if (enabled) light ?: base else base

    /** Ctrl Tonal's tones: the wallpaper's when that's on and available, otherwise worked out from [seed]. */
    fun tonal(seed: Color, isDark: Boolean): Tonal {
        val scheme = if (enabled) (if (isDark) darkScheme else lightScheme) else null
        return if (scheme != null) Tonal.from(scheme, isDark) else Tonal.fromSeed(seed, isDark)
    }
}

/** The soft accent glow behind the top of a screen, brightest behind the status bar. */
@Suppress("UNUSED_PARAMETER")
fun Modifier.pulseGlow(dark: Boolean): Modifier = this

/**
 * What shows behind the status bar: the screen's background with the same accent glow as [pulseGlow],
 * slightly see-through and fading out just below the clock, so the top of the screen follows the theme
 * instead of a flat black (or white) strip, and lists scroll softly under it. Put it last in the root Box.
 */
@Composable
fun BoxScope.PulseStatusBar(dark: Boolean) {
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    if (top <= 0.dp) return
    val fade = 14.dp
    val bg = MaterialTheme.colorScheme.background
    Box(
        Modifier
            .align(Alignment.TopCenter)
            .fillMaxWidth()
            .height(top + fade)
            .drawBehind {
                // Ctrl Tonal: the background tone, slightly see-through, fading out just below the clock.
                val solid = top.toPx() / size.height
                drawRect(Brush.verticalGradient(0f to bg.copy(alpha = 0.94f), solid to bg.copy(alpha = 0.94f), 1f to bg.copy(alpha = 0f)))
            },
    )
}

/**
 * The Pulse hero: one glowing ring showing [fraction] (0..1) in the accent, with [content] (usually a
 * big number and a label) centred inside. A blurred copy of the ring underneath gives it a soft glow.
 */
@Composable
fun CtrlHeroRing(
    fraction: Float,
    modifier: Modifier = Modifier,
    size: Dp = 236.dp,
    stroke: Dp = 18.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val sweep by animateFloatAsState(fraction.coerceIn(0f, 1f) * 360f, animationSpec = tween(900), label = "ring")
    val dark = LocalCtrlColors.current.isDark
    val track = if (dark) Color(0xFF16171B) else Color(0xFFE6E8EC)
    val accent = PulseColors.Glow
    val brush = Brush.sweepGradient(0f to accent, 0.5f to lerp(accent, Color.White, 0.45f), 1f to accent)
    fun DrawScope.arc(paint: Brush, alpha: Float = 1f) {
        val w = stroke.toPx()
        val inset = w / 2 + 8.dp.toPx()
        val arcSize = Size(this.size.width - inset * 2, this.size.height - inset * 2)
        rotate(-90f) { drawArc(paint, 0f, sweep, false, Offset(inset, inset), arcSize, alpha = alpha, style = Stroke(w, cap = StrokeCap.Round)) }
    }
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        if (sweep > 0f) {
            Canvas(Modifier.matchParentSize().blur(14.dp, BlurredEdgeTreatment.Unbounded)) { arc(brush, alpha = if (dark) 0.55f else 0.35f) }
        }
        Canvas(Modifier.matchParentSize()) {
            val w = stroke.toPx()
            val inset = w / 2 + 8.dp.toPx()
            drawArc(track, 0f, 360f, false, Offset(inset, inset), Size(this.size.width - inset * 2, this.size.height - inset * 2), style = Stroke(w))
            if (sweep > 0f) arc(brush)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = stroke * 2), content = content)
    }
}

/**
 * The screen background with the accent glow, placed against the whole window: any full-screen page,
 * scaffold, header or lock screen that used to paint the plain background paints this instead, so the
 * glow is the same everywhere and lines up with the root's, with no seams, while still hiding whatever
 * scrolls underneath.
 */
fun Modifier.pulseBackground(): Modifier = islandBackground()
