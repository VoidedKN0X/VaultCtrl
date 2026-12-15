package com.vknxworks.vaultctrl.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import kotlin.math.abs

/**
 * Ctrl Tonal: the tones every screen is built from. From the wallpaper (Material You) when "Colour from
 * wallpaper" is on and the phone offers it, otherwise worked out from the app's own colour, so the app
 * looks the same either way, only in different hues.
 *
 * Dark mode is deep and close to black: [background] is the darkest tone, cards sit one step up on
 * [surface], small things (icon circles, chips) one more on [raised], and floating bars on [highest].
 */
@Immutable
data class Tonal(
    val background: Color,
    val surface: Color,
    val raised: Color,
    val highest: Color,
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val tertiary: Color,
    val text: Color,
    val muted: Color,
) {
    companion object {
        /** From a Material You scheme of the wallpaper. */
        fun from(s: ColorScheme, dark: Boolean) = Tonal(
            background = if (dark) s.surfaceContainerLowest else s.surface,
            surface = if (dark) s.surfaceContainer else s.surfaceContainerHigh,
            raised = if (dark) s.surfaceContainerHigh else s.surfaceContainerHighest,
            highest = if (dark) s.surfaceContainerHighest else s.surfaceDim,
            primary = s.primary,
            onPrimary = s.onPrimary,
            primaryContainer = s.primaryContainer,
            onPrimaryContainer = s.onPrimaryContainer,
            tertiary = s.tertiary,
            text = s.onSurface,
            muted = s.onSurfaceVariant,
        )

        /** Worked out from one colour, the same way: hue kept, tones set per role. */
        fun fromSeed(seed: Color, dark: Boolean): Tonal {
            val h = hue(seed)
            val t = h + 55f
            return if (dark) {
                Tonal(
                    background = hsl(h, 0.18f, 0.055f),
                    surface = hsl(h, 0.13f, 0.11f),
                    raised = hsl(h, 0.12f, 0.145f),
                    highest = hsl(h, 0.11f, 0.19f),
                    primary = hsl(h, 0.75f, 0.80f),
                    onPrimary = hsl(h, 0.55f, 0.18f),
                    primaryContainer = hsl(h, 0.42f, 0.27f),
                    onPrimaryContainer = hsl(h, 0.80f, 0.90f),
                    tertiary = hsl(t, 0.65f, 0.78f),
                    text = hsl(h, 0.12f, 0.92f),
                    muted = hsl(h, 0.10f, 0.72f),
                )
            } else {
                Tonal(
                    background = hsl(h, 0.30f, 0.975f),
                    surface = hsl(h, 0.25f, 0.935f),
                    raised = hsl(h, 0.22f, 0.905f),
                    highest = hsl(h, 0.20f, 0.88f),
                    primary = hsl(h, 0.60f, 0.33f),
                    onPrimary = Color.White,
                    primaryContainer = hsl(h, 0.60f, 0.86f),
                    onPrimaryContainer = hsl(h, 0.60f, 0.15f),
                    tertiary = hsl(t, 0.50f, 0.40f),
                    text = hsl(h, 0.15f, 0.10f),
                    muted = hsl(h, 0.10f, 0.35f),
                )
            }
        }

        private fun hue(c: Color): Float {
            val r = c.red
            val g = c.green
            val b = c.blue
            val max = maxOf(r, g, b)
            val min = minOf(r, g, b)
            val d = max - min
            if (d == 0f) return 0f
            val h = when (max) {
                r -> ((g - b) / d) % 6f
                g -> (b - r) / d + 2f
                else -> (r - g) / d + 4f
            } * 60f
            return if (h < 0f) h + 360f else h
        }

        private fun hsl(hue: Float, s: Float, l: Float): Color {
            val h = ((hue % 360f) + 360f) % 360f
            val c = (1f - abs(2f * l - 1f)) * s
            val x = c * (1f - abs((h / 60f) % 2f - 1f))
            val m = l - c / 2f
            val (r, g, b) = when {
                h < 60f -> Triple(c, x, 0f)
                h < 120f -> Triple(x, c, 0f)
                h < 180f -> Triple(0f, c, x)
                h < 240f -> Triple(0f, x, c)
                h < 300f -> Triple(x, 0f, c)
                else -> Triple(c, 0f, x)
            }
            return Color((r + m).coerceIn(0f, 1f), (g + m).coerceIn(0f, 1f), (b + m).coerceIn(0f, 1f))
        }
    }
}
