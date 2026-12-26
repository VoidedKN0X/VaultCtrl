package com.vknxworks.vaultctrl.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.vknxworks.vaultctrl.R

/** The accent fill (hero cards, primary buttons, power keys, the selected tab, switches that are on). One place. */
private val AccentFill get() = PulseAccent.fill(Color(0xFF60A5FA))

/**
 * One Ctrl / Signal palette. There are two, [CtrlPalettes.Dark] and [CtrlPalettes.Light], and the app uses the
 * one matching the phone's dark theme setting.
 */
@Immutable
data class CtrlPalette(
    val isDark: Boolean,
    /** Accent as a fill; content on it is [OnAccent]. Same in both palettes. */
    val Accent: Color,
    /** Accent as text, icons and thin lines on the background: the fill is too pale for that on white. */
    val AccentText: Color,
    val Background: Color,
    val Surface: Color,
    val Raised: Color,
    /** Card borders. */
    val Outline: Color,
    /** Borders on controls: avatar, back button, text fields, the bottom bar. */
    val ControlOutline: Color,
    /** Lines between list rows. */
    val Divider: Color,
    val Text: Color,
    val Muted: Color,
    /** Disabled or stopped. */
    val Inactive: Color,
    val SwitchTrackOff: Color,
    val SwitchKnobOff: Color,
    val ProgressTrack: Color,
    /** Default progress fill (the main figure uses the accent). */
    val ProgressFill: Color,
    /** Edge of empty PIN cells. */
    val EmptyCell: Color,
    val Error: Color,
    val OnError: Color,
    /** Text and icons on the accent fill. */
    val OnAccent: Color,
)

object CtrlPalettes {
    /** The app's own colour: the seed of every tone when wallpaper colours are off or unavailable. */
    private val TonalSeed = Color(0xFF60A5FA)

    /** Ctrl Tonal: the palettes below with their tones from the wallpaper (or [TonalSeed]). */
    val Dark: CtrlPalette get() = BaseDark.withTonal(PulseAccent.tonal(TonalSeed, true))

    val Light: CtrlPalette get() = BaseLight.withTonal(PulseAccent.tonal(TonalSeed, false))

    private val BaseDark get() = CtrlPalette(
        isDark = true,
        Accent = AccentFill,
        AccentText = AccentFill,
        Background = Color(0xFF000000),
        Surface = Color(0xFF111215),
        Raised = Color(0xFF1A1B1F),
        Outline = Color(0xFF111215),
        ControlOutline = Color(0xFF1F2025),
        Divider = Color(0xFF1C1D22),
        Text = Color(0xFFF4F5F7),
        Muted = Color(0xFF8E929B),
        Inactive = Color(0xFF7A7E87),
        SwitchTrackOff = Color(0xFF26272D),
        SwitchKnobOff = Color(0xFF7A7E87),
        ProgressTrack = Color(0xFF1F2025),
        ProgressFill = Color(0xFFF4F5F7),
        EmptyCell = Color(0xFF2E2F35),
        Error = Color(0xFFFB7185),
        OnError = Color(0xFF000000),
        OnAccent = Color(0xFF000000),
    )

    /** "Signal Light". */
    private val BaseLight get() = CtrlPalette(
        isDark = false,
        Accent = AccentFill,
        AccentText = PulseAccent.ink(Color(0xFF6D28D9)),
        Background = Color(0xFFF3F4F7),
        Surface = Color(0xFFFFFFFF),
        Raised = Color(0xFFE9EBEF),
        Outline = Color(0xFFFFFFFF),
        ControlOutline = Color(0xFFD9DCE2),
        Divider = Color(0xFFECEEF1),
        Text = Color(0xFF111216),
        Muted = Color(0xFF5E626C),
        Inactive = Color(0xFF747882),
        SwitchTrackOff = Color(0xFFDADDE3),
        SwitchKnobOff = Color(0xFF747882),
        ProgressTrack = Color(0xFFE3E6EA),
        ProgressFill = Color(0xFF111216),
        EmptyCell = Color(0xFFCDD1D8),
        Error = Color(0xFFD12B4A),
        OnError = Color(0xFFFFFFFF),
        OnAccent = Color(0xFF000000),
    )
}

/** The palette in use right now (dark or light, following the phone). */
val LocalCtrlColors = staticCompositionLocalOf { CtrlPalettes.Dark }

/**
 * Ctrl / Signal, the look shared by every Ctrl app: high contrast, one accent, dark or light following the
 * phone. Components write `CtrlColors.Surface` and always get the colour for the current theme.
 */
object CtrlColors {
    val Accent: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.Accent
    val AccentText: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.AccentText
    val Background: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.Background
    val Surface: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.Surface
    val Raised: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.Raised
    val Outline: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.Outline
    val ControlOutline: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.ControlOutline
    val Divider: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.Divider
    val Text: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.Text
    val Muted: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.Muted
    val Inactive: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.Inactive
    val SwitchTrackOff: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.SwitchTrackOff
    val SwitchKnobOff: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.SwitchKnobOff
    val ProgressTrack: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.ProgressTrack
    val ProgressFill: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.ProgressFill
    val EmptyCell: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.EmptyCell
    val Error: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.Error
    val OnError: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.OnError
    val OnAccent: Color @Composable @ReadOnlyComposable get() = LocalCtrlColors.current.OnAccent
    /** "Due soon" amber, readable on both backgrounds. */
    val Warning: Color @Composable @ReadOnlyComposable get() = if (LocalCtrlColors.current.isDark) Color(0xFFFFC46B) else Color(0xFF9A5B00)
}

/** Material's colour scheme built from a palette, for the stock components (text buttons, menus, cursors). */
private fun schemeFor(p: CtrlPalette) = (if (p.isDark) darkColorScheme() else lightColorScheme()).copy(
    // Material uses primary for text buttons and other accent text, so it's the readable accent;
    // fills use primaryContainer.
    primary = p.AccentText,
    onPrimary = if (p.isDark) p.OnAccent else Color.White,
    primaryContainer = p.Accent,
    onPrimaryContainer = p.OnAccent,
    inversePrimary = p.Accent,
    secondary = p.Text,
    onSecondary = p.Background,
    secondaryContainer = p.Raised,
    onSecondaryContainer = p.Text,
    tertiary = p.AccentText,
    onTertiary = if (p.isDark) p.OnAccent else Color.White,
    tertiaryContainer = p.Raised,
    onTertiaryContainer = p.Text,
    background = p.Background,
    onBackground = p.Text,
    surface = p.Background,
    onSurface = p.Text,
    surfaceVariant = p.Raised,
    onSurfaceVariant = p.Muted,
    surfaceTint = Color.Transparent,
    surfaceBright = p.Raised,
    surfaceDim = p.Background,
    surfaceContainerLowest = p.Background,
    surfaceContainerLow = p.Surface,
    surfaceContainer = p.Surface,
    surfaceContainerHigh = p.Raised,
    surfaceContainerHighest = p.Raised,
    inverseSurface = p.Text,
    inverseOnSurface = p.Background,
    outline = p.ControlOutline,
    outlineVariant = p.Outline,
    error = p.Error,
    onError = p.OnError,
    errorContainer = p.Error,
    onErrorContainer = p.OnError,
    scrim = Color.Black,
)

private val DarkScheme get() = schemeFor(CtrlPalettes.Dark)
private val LightScheme get() = schemeFor(CtrlPalettes.Light)

val SystemSans: FontFamily = FontFamily.Default

/** The phone's own monospace font: only for code-like text (addresses, rules, IDs). No fonts are bundled. */
val JetBrainsMono: FontFamily = FontFamily.Monospace

private fun style(size: Int, line: Int, weight: Int, tracking: Double = 0.0) = TextStyle(
    fontFamily = SystemSans,
    fontSize = size.sp,
    lineHeight = line.sp,
    fontWeight = FontWeight(weight),
    letterSpacing = tracking.em,
)

private fun mono(size: Int, line: Int, weight: FontWeight, tracking: Double = 0.0) = TextStyle(
    fontFamily = JetBrainsMono,
    fontSize = size.sp,
    lineHeight = line.sp,
    fontWeight = weight,
    letterSpacing = tracking.em,
)

/** The mono styles that Material's type scale has no slot for. */
object CtrlType {
    /** Section labels: always UPPERCASE, muted. */
    val Label = mono(11, 14, FontWeight.Normal, 0.16)
    /** Labels on the accent (hero card). */
    val LabelStrong = mono(11, 14, FontWeight.SemiBold, 0.16)
    /** "SUM/CTRL" in the top bar. */
    val Wordmark = mono(13, 16, FontWeight.SemiBold, 0.14)
    /** Small data readouts: counts, codes, protocols, versions. */
    val Data = mono(12, 16, FontWeight.Normal)
    /** Trailing status in list rows. */
    val Status = mono(11, 14, FontWeight.Medium, 0.1)
    /** Keypad digits. */
    val Key = mono(26, 30, FontWeight.Medium)
    /** Big readouts in JetBrains Mono. */
    val Readout = mono(40, 44, FontWeight.SemiBold, -0.04)
    /** The giant number on a hero card. */
    val Hero = style(64, 60, 700, -0.05)
}

private val AppTypography = Typography(
    displayLarge = style(64, 60, 700, -0.05),
    displayMedium = style(56, 56, 700, -0.04),
    displaySmall = style(40, 42, 700, -0.035),
    headlineLarge = style(40, 42, 700, -0.035),
    headlineMedium = style(30, 34, 700, -0.03),
    headlineSmall = style(24, 30, 700, -0.02),
    titleLarge = style(18, 24, 600),
    titleMedium = style(16, 22, 600),
    titleSmall = style(14, 20, 600),
    bodyLarge = style(16, 24, 400),
    bodyMedium = style(14, 20, 400),
    bodySmall = style(12, 17, 400),
    labelLarge = style(14, 20, 600),
    labelMedium = style(12, 16, 500),
    labelSmall = mono(11, 14, FontWeight.Medium, 0.1),
)

/** Shapes: cards 22dp, hero cards and sheets 26dp, controls 14 to 16dp, chips 10dp. */
object CtrlShapes {
    val Card = RoundedCornerShape(22.dp)
    val Hero = RoundedCornerShape(30.dp)
    val Sheet = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
    val Dialog = RoundedCornerShape(30.dp)
    val Button = RoundedCornerShape(percent = 50)
    val Control = RoundedCornerShape(14.dp)
    val Field = RoundedCornerShape(16.dp)
    val Chip = RoundedCornerShape(percent = 50)
    val Key = RoundedCornerShape(22.dp)
    val Dot = RoundedCornerShape(percent = 50)
}

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(26.dp),
)

/** Horizontal page margin used everywhere. */
val Gutter = 20.dp

/**
 * Ctrl / Signal, dark or light: follows the phone's dark theme setting, with no setting of its own and no
 * wallpaper colours.
 */
@Composable
fun VaultCtrlTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val pulseContext = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.remember(androidx.compose.ui.platform.LocalConfiguration.current) { PulseAccent.load(pulseContext); 0 }
    val palette = if (dark) CtrlPalettes.Dark else CtrlPalettes.Light
    CompositionLocalProvider(LocalCtrlColors provides palette) {
        MaterialTheme(
            colorScheme = if (dark) DarkScheme else LightScheme,
            typography = AppTypography,
            shapes = AppShapes,
            content = { NoKeyboardLearning(content) },
        )
    }
}

/** Ctrl Tonal: a palette with its backgrounds, text, accent text and controls taken from [t]. */
private fun CtrlPalette.withTonal(t: Tonal) = copy(
    Accent = t.primary,
    AccentText = t.primary,
    Background = t.background,
    Surface = t.surface,
    Raised = t.raised,
    Outline = t.raised,
    ControlOutline = t.highest,
    Divider = t.raised,
    Text = t.text,
    Muted = t.muted,
    SwitchTrackOff = t.highest,
    ProgressTrack = t.raised,
    OnAccent = t.onPrimary,
)

/**
 * Asks the keyboard not to learn from anything typed in the app (EditorInfo's "no personalised learning" flag on
 * every text field): searches, addresses, names and messages typed here don't come back later as suggestions in
 * other apps and aren't synced by the keyboard's maker. Words the keyboard already knows are still suggested.
 * It is a request: a keyboard can ignore it.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun NoKeyboardLearning(content: @Composable () -> Unit) {
    androidx.compose.ui.platform.InterceptPlatformTextInput(
        interceptor = { request, next ->
            next.startInputMethod(
                androidx.compose.ui.platform.PlatformTextInputMethodRequest { info ->
                    request.createInputConnection(info).also {
                        info.imeOptions = info.imeOptions or android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                    }
                },
            )
        },
        content = content,
    )
}
