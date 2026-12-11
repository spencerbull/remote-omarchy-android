package com.omarchy.gliff.ui

import android.content.Context
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import kotlin.math.pow

enum class OmarchyMode {
    DARK,
    LIGHT,
}

/**
 * 24-bit sRGB color ported directly from `crates/gliff/src/theme.rs`, implementing
 * Omarchy's exact hex parser, linear mix, sRGB relative luminance, and WCAG contrast math.
 */
@Immutable
data class OmarchyRgb(val r: Int, val g: Int, val b: Int) {

    fun toHex(): String = "#%02x%02x%02x".format(r and 0xFF, g and 0xFF, b and 0xFF)

    fun toComposeColor(alpha: Float = 1f): Color = Color(
        red = (r and 0xFF) / 255f,
        green = (g and 0xFF) / 255f,
        blue = (b and 0xFF) / 255f,
        alpha = alpha,
    )

    fun toArgb(): Int = (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    /** Blend towards [other] by [amount] in 0..1, matching Omarchy's `mix_color`. */
    fun mix(other: OmarchyRgb, amount: Float): OmarchyRgb {
        val t = amount.coerceIn(0f, 1f)
        fun ch(a: Int, b: Int): Int =
            (a.toFloat() * (1f - t) + b.toFloat() * t + 0.5f).toInt().coerceIn(0, 255)
        return OmarchyRgb(ch(r, other.r), ch(g, other.g), ch(b, other.b))
    }

    /** Perceived brightness in 0..1 (sRGB relative luminance). */
    fun luminance(): Float {
        fun lin(c: Int): Float {
            val v = c / 255f
            return if (v <= 0.04045f) {
                v / 12.92f
            } else {
                ((v + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat()
            }
        }
        return 0.2126f * lin(r) + 0.7152f * lin(g) + 0.0722f * lin(b)
    }

    /** WCAG 2.x contrast ratio against [other], from 1.0 (identical) to 21.0. */
    fun contrast(other: OmarchyRgb): Float {
        val a = luminance() + 0.05f
        val b = other.luminance() + 0.05f
        return maxOf(a, b) / minOf(a, b)
    }

    /**
     * Text color that reads best on top of this color, mirroring `crates/gliff/src/theme.rs`:
     * white (`#ffffff`), or near-black at 80% blended over this color (`rgb(0 0 6 / 80%)`).
     */
    fun contrastingForegroundIsDark(): Boolean {
        val nearBlack = mix(NEAR_BLACK_TINT, 0.8f)
        return contrast(nearBlack) > contrast(WHITE)
    }

    fun contrastingForeground(): OmarchyRgb =
        if (contrastingForegroundIsDark()) mix(NEAR_BLACK_TINT, 0.8f) else WHITE

    fun contrastingForegroundCss(): String =
        if (contrastingForegroundIsDark()) "rgb(0 0 6 / 80%)" else "#ffffff"

    companion object {
        val BLACK = OmarchyRgb(0, 0, 0)
        val WHITE = OmarchyRgb(255, 255, 255)
        private val NEAR_BLACK_TINT = OmarchyRgb(0, 0, 6)

        /** Accepts `#rrggbb` only, the form Omarchy's own color math requires. */
        fun parse(s: String): OmarchyRgb? {
            if (s.length != 7 || s[0] != '#') return null
            for (i in 1..6) {
                val c = s[i]
                val isHex = (c in '0'..'9') || (c in 'a'..'f') || (c in 'A'..'F')
                if (!isHex) return null
            }
            val r = s.substring(1, 3).toIntOrNull(16) ?: return null
            val g = s.substring(3, 5).toIntOrNull(16) ?: return null
            val b = s.substring(5, 7).toIntOrNull(16) ?: return null
            return OmarchyRgb(r, g, b)
        }
    }
}

/**
 * Resolved semantic palette parsed from an Omarchy `colors.toml` with the exact fallback chain
 * from `crates/gliff/src/theme.rs` and Omarchy's `omarchy-theme-color`.
 */
@Immutable
data class OmarchyPalette(
    val name: String,
    val mode: OmarchyMode,
    val background: OmarchyRgb,
    val foreground: OmarchyRgb,
    val accent: OmarchyRgb,
    val darkBackground: OmarchyRgb,
    val darkerBackground: OmarchyRgb,
    val lighterBackground: OmarchyRgb,
    val red: OmarchyRgb,
    val green: OmarchyRgb,
    val yellow: OmarchyRgb,
    val cyan: OmarchyRgb,
    val blue: OmarchyRgb,
    val magenta: OmarchyRgb,
    val muted: OmarchyRgb,
    val selection: OmarchyRgb,
    val darkForeground: OmarchyRgb,
    val brightForeground: OmarchyRgb,
    val brightRed: OmarchyRgb,
) {
    val isLight: Boolean get() = mode == OmarchyMode.LIGHT

    // 3-tier Omarchy architectural surface hierarchy for crisp Dark & Light legibility:
    //   bgCanvas         -> screen background / GL clear canvas
    //   surfaceCard      -> host cards, HUD bar, dialogs, sheets
    //   surfaceElevated  -> keycaps, chips, inset wells
    val bgCanvasRgb: OmarchyRgb
        get() = when (mode) {
            OmarchyMode.DARK -> if (background == OmarchyRgb.BLACK) OmarchyRgb.BLACK else darkBackground
            OmarchyMode.LIGHT -> darkBackground
        }

    val surfaceCardRgb: OmarchyRgb
        get() = when (mode) {
            OmarchyMode.DARK -> if (background == OmarchyRgb.BLACK) {
                if (darkBackground != OmarchyRgb.BLACK) darkBackground else OmarchyRgb(10, 10, 10)
            } else {
                background
            }
            OmarchyMode.LIGHT -> background.mix(OmarchyRgb.WHITE, 0.45f)
        }

    val surfaceElevatedRgb: OmarchyRgb
        get() = when (mode) {
            OmarchyMode.DARK -> if (lighterBackground != background) {
                lighterBackground
            } else {
                surfaceCardRgb.mix(foreground, 0.08f)
            }
            OmarchyMode.LIGHT -> if (
                lighterBackground != background &&
                lighterBackground.contrast(foreground) >= 4.5f
            ) {
                lighterBackground
            } else {
                background.mix(foreground, 0.08f)
            }
        }

    val borderSubtleRgb: OmarchyRgb
        get() = surfaceCardRgb.mix(foreground, if (isLight) 0.18f else 0.16f)

    val borderStrongRgb: OmarchyRgb
        get() = surfaceCardRgb.mix(foreground, if (isLight) 0.34f else 0.30f)

    val textSecondaryRgb: OmarchyRgb
        get() {
            if (darkForeground.contrast(surfaceCardRgb) >= 3.8f) {
                return darkForeground
            }
            for (mixAmount in floatArrayOf(0.36f, 0.26f, 0.18f, 0.10f)) {
                val candidate = foreground.mix(surfaceCardRgb, mixAmount)
                if (candidate.contrast(surfaceCardRgb) >= 3.8f) {
                    return candidate
                }
            }
            return foreground
        }

    /** Ensure a semantic color stays legible when drawn as text/icon on [surface]. */
    fun readableOn(color: OmarchyRgb, surface: OmarchyRgb = surfaceCardRgb): OmarchyRgb {
        if (color.contrast(surface) >= 3.6f) return color
        var candidate = color
        for (step in 1..6) {
            candidate = color.mix(foreground, step * 0.14f)
            if (candidate.contrast(surface) >= 4.0f) return candidate
        }
        return foreground
    }

    /** Destructive/error tone: prefers `red`, falls back to `brightRed` when `red` is low-contrast. */
    val dangerRgb: OmarchyRgb
        get() = if (red.contrast(surfaceCardRgb) >= 3.4f) red else readableOn(brightRed)

    /** 4-swatch preview strip representing this theme's signature colors. */
    val previewSwatches: List<OmarchyRgb>
        get() = listOf(background, accent, green, red)

    companion object {
        private val FALLBACK_ACCENT = OmarchyRgb(0x35, 0x84, 0xe4)
        private val FALLBACK_RED = OmarchyRgb(0xe0, 0x1b, 0x24)
        private val FALLBACK_GREEN = OmarchyRgb(0x2e, 0xc2, 0x7e)
        private val FALLBACK_YELLOW = OmarchyRgb(0xe5, 0xa5, 0x0a)

        /**
         * Parse Omarchy's `colors.toml` identically to `crates/gliff/src/theme.rs`:
         * one `key = value` per line, quotes stripped, inline comments after closing quote
         * dropped, malformed keys skipped.
         */
        fun parseColorsToml(text: String): Map<String, String> {
            val out = LinkedHashMap<String, String>()
            for (line in text.lineSequence()) {
                val eq = line.indexOf('=')
                if (eq < 0) continue
                val rawKey = line.substring(0, eq)
                val rawValue = line.substring(eq + 1)

                val key = buildString(rawKey.length) {
                    for (c in rawKey) {
                        if (c != '"' && c != '\'' && c != ' ') append(c)
                    }
                }
                if (key.isEmpty() || key[0] == '#') continue
                if (!key.all {
                        (it in 'a'..'z') || (it in 'A'..'Z') || (it in '0'..'9') || it == '_' || it == '-'
                    }
                ) {
                    continue
                }

                val openQuote = rawValue.indexOfFirst { it == '"' || it == '\'' }
                val value = if (openQuote >= 0) {
                    val rest = rawValue.substring(openQuote + 1)
                    val closeQuote = rest.indexOfFirst { it == '"' || it == '\'' }
                    if (closeQuote >= 0) rest.substring(0, closeQuote) else rest
                } else {
                    rawValue.trim()
                }
                out[key] = value
            }
            return out
        }

        /**
         * Resolve an [OmarchyPalette] from raw `colors.toml` text.
         * Returns `null` if no valid `#rrggbb` background key is present.
         */
        fun fromColorsToml(
            text: String,
            legacyLightMarker: Boolean = false,
            name: String = "",
        ): OmarchyPalette? {
            val raw = parseColorsToml(text)
            fun color(vararg keys: String): OmarchyRgb? {
                for (k in keys) {
                    val parsed = raw[k]?.let { OmarchyRgb.parse(it) }
                    if (parsed != null) return parsed
                }
                return null
            }

            val background = color("background", "bg", "color0") ?: return null
            val foreground = color("foreground", "fg", "color7") ?: if (background.luminance() > 0.5f) {
                OmarchyRgb.BLACK
            } else {
                OmarchyRgb.WHITE
            }
            val mode = when (raw["mode"] ?: raw["theme_type"]) {
                "light" -> OmarchyMode.LIGHT
                "dark" -> OmarchyMode.DARK
                else -> when {
                    legacyLightMarker -> OmarchyMode.LIGHT
                    background.r + background.g + background.b > 382 -> OmarchyMode.LIGHT
                    else -> OmarchyMode.DARK
                }
            }

            val blue = color("blue", "color4")
            val accent = color("accent") ?: blue ?: FALLBACK_ACCENT
            val darkBackground = color("dark_background", "dark_bg")
                ?: background.mix(OmarchyRgb.BLACK, 0.25f)
            val darkerBackground = color("darker_background", "darker_bg")
                ?: darkBackground.mix(OmarchyRgb.BLACK, 0.25f)
            val lighterBackground = color("lighter_background", "lighter_bg") ?: background
            val red = color("red", "color1") ?: FALLBACK_RED
            val green = color("green", "color2") ?: FALLBACK_GREEN
            val yellow = color("yellow", "color3") ?: FALLBACK_YELLOW
            val cyan = color("cyan", "color6") ?: accent
            val magenta = color("magenta", "color5") ?: accent
            val muted = color("muted") ?: color("dark_foreground") ?: background.mix(foreground, 0.35f)
            val selection = color("selection") ?: lighterBackground.mix(accent, 0.25f)
            val darkForeground = color("dark_foreground") ?: muted
            val brightForeground = color("bright_foreground") ?: foreground
            val brightRed = color("bright_red", "color9") ?: red

            return OmarchyPalette(
                name = name,
                mode = mode,
                background = background,
                foreground = foreground,
                accent = accent,
                darkBackground = darkBackground,
                darkerBackground = darkerBackground,
                lighterBackground = lighterBackground,
                red = red,
                green = green,
                yellow = yellow,
                cyan = cyan,
                blue = blue ?: accent,
                magenta = magenta,
                muted = muted,
                selection = selection,
                darkForeground = darkForeground,
                brightForeground = brightForeground,
                brightRed = brightRed,
            )
        }
    }
}

/**
 * Animated Compose color palette provided via [LocalOmarchyPalette].
 */
@Immutable
data class OmarchyColors(
    val source: OmarchyPalette,
    val bg: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val border: Color,
    val borderStrong: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accent: Color,
    val onAccent: Color,
    val cyan: Color,
    val green: Color,
    val amber: Color,
    val red: Color,
    val onRed: Color,
    val selection: Color,
) {
    val isLight: Boolean get() = source.isLight
    val mode: OmarchyMode get() = source.mode
    val themeName: String get() = source.name
}

fun OmarchyPalette.toImmediateColors(): OmarchyColors = OmarchyColors(
    source = this,
    bg = bgCanvasRgb.toComposeColor(),
    surface = surfaceCardRgb.toComposeColor(),
    surfaceElevated = surfaceElevatedRgb.toComposeColor(),
    border = borderSubtleRgb.toComposeColor(),
    borderStrong = borderStrongRgb.toComposeColor(),
    textPrimary = foreground.toComposeColor(),
    textSecondary = textSecondaryRgb.toComposeColor(),
    accent = accent.toComposeColor(),
    onAccent = accent.contrastingForeground().toComposeColor(),
    cyan = readableOn(cyan).toComposeColor(),
    green = readableOn(green).toComposeColor(),
    amber = readableOn(yellow).toComposeColor(),
    red = dangerRgb.toComposeColor(),
    onRed = dangerRgb.contrastingForeground().toComposeColor(),
    selection = selection.toComposeColor(),
)

val LocalOmarchyPalette = staticCompositionLocalOf<OmarchyColors> {
    OmarchyThemes.defaultPalette.toImmediateColors()
}

/**
 * Omarchy architectural geometry: tight, crisp corners (`4.dp`–`8.dp`), zero Material pill bloat.
 */
object OmarchyRadii {
    val Sharp = 4.dp
    val Card = 6.dp
    val Dialog = 8.dp
}

private val OmarchyShapes = Shapes(
    extraSmall = RoundedCornerShape(OmarchyRadii.Sharp),
    small = RoundedCornerShape(OmarchyRadii.Sharp),
    medium = RoundedCornerShape(OmarchyRadii.Card),
    large = RoundedCornerShape(OmarchyRadii.Dialog),
    extraLarge = RoundedCornerShape(OmarchyRadii.Dialog),
)

@Composable
fun OmarchyTheme(
    palette: OmarchyPalette,
    content: @Composable () -> Unit,
) {
    val target = palette.toImmediateColors()
    val animSpec = tween<Color>(durationMillis = 320)

    val bg by animateColorAsState(target.bg, animSpec, label = "omarchy_bg")
    val surface by animateColorAsState(target.surface, animSpec, label = "omarchy_surface")
    val surfaceElevated by animateColorAsState(target.surfaceElevated, animSpec, label = "omarchy_surface_elevated")
    val border by animateColorAsState(target.border, animSpec, label = "omarchy_border")
    val borderStrong by animateColorAsState(target.borderStrong, animSpec, label = "omarchy_border_strong")
    val textPrimary by animateColorAsState(target.textPrimary, animSpec, label = "omarchy_text_primary")
    val textSecondary by animateColorAsState(target.textSecondary, animSpec, label = "omarchy_text_secondary")
    val accent by animateColorAsState(target.accent, animSpec, label = "omarchy_accent")
    val onAccent by animateColorAsState(target.onAccent, animSpec, label = "omarchy_on_accent")
    val cyan by animateColorAsState(target.cyan, animSpec, label = "omarchy_cyan")
    val green by animateColorAsState(target.green, animSpec, label = "omarchy_green")
    val amber by animateColorAsState(target.amber, animSpec, label = "omarchy_amber")
    val red by animateColorAsState(target.red, animSpec, label = "omarchy_red")
    val onRed by animateColorAsState(target.onRed, animSpec, label = "omarchy_on_red")
    val selection by animateColorAsState(target.selection, animSpec, label = "omarchy_selection")

    val animatedColors = OmarchyColors(
        source = palette,
        bg = bg,
        surface = surface,
        surfaceElevated = surfaceElevated,
        border = border,
        borderStrong = borderStrong,
        textPrimary = textPrimary,
        textSecondary = textSecondary,
        accent = accent,
        onAccent = onAccent,
        cyan = cyan,
        green = green,
        amber = amber,
        red = red,
        onRed = onRed,
        selection = selection,
    )

    val colorScheme: ColorScheme = if (palette.isLight) {
        lightColorScheme(
            primary = accent,
            onPrimary = onAccent,
            secondary = cyan,
            onSecondary = onAccent,
            background = bg,
            onBackground = textPrimary,
            surface = surface,
            onSurface = textPrimary,
            surfaceVariant = surfaceElevated,
            onSurfaceVariant = textSecondary,
            outline = border,
            outlineVariant = borderStrong,
            error = red,
            onError = onRed,
        )
    } else {
        darkColorScheme(
            primary = accent,
            onPrimary = onAccent,
            secondary = cyan,
            onSecondary = onAccent,
            background = bg,
            onBackground = textPrimary,
            surface = surface,
            onSurface = textPrimary,
            surfaceVariant = surfaceElevated,
            onSurfaceVariant = textSecondary,
            outline = border,
            outlineVariant = borderStrong,
            error = red,
            onError = onRed,
        )
    }

    // Dynamically match Android status & navigation bar icon luminance to Dark/Light Omarchy themes.
    val view = LocalView.current
    if (!view.isInEditMode) {
        val isLight = palette.isLight
        SideEffect {
            val window = (view.context as? android.app.Activity)?.window ?: return@SideEffect
            val insets = WindowCompat.getInsetsController(window, view)
            insets.isAppearanceLightStatusBars = isLight
            insets.isAppearanceLightNavigationBars = isLight
        }
    }

    CompositionLocalProvider(LocalOmarchyPalette provides animatedColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = GliffTypography,
            shapes = OmarchyShapes,
            content = content,
        )
    }
}

@Immutable
data class OmarchyThemePreset(
    val id: String,
    val displayName: String,
    val colorsToml: String,
) {
    val palette: OmarchyPalette by lazy {
        checkNotNull(OmarchyPalette.fromColorsToml(colorsToml, name = displayName)) {
            "Built-in Omarchy preset '$id' failed to parse"
        }
    }
}

/**
 * Persisted user preferences for Omarchy theme syncing and manual theme selection.
 */
class ThemePreferences(context: Context) {
    private val prefs = context.getSharedPreferences("omarchy_theme_prefs", Context.MODE_PRIVATE)

    fun isFollowRemoteEnabled(): Boolean = prefs.getBoolean(KEY_FOLLOW_REMOTE, true)

    fun setFollowRemoteEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_FOLLOW_REMOTE, enabled).apply()
    }

    fun selectedPresetId(): String = prefs.getString(KEY_PRESET_ID, OmarchyThemes.DEFAULT_ID)
        ?: OmarchyThemes.DEFAULT_ID

    fun setSelectedPresetId(id: String) {
        prefs.edit().putString(KEY_PRESET_ID, id).apply()
    }

    companion object {
        private const val KEY_FOLLOW_REMOTE = "follow_remote_theme"
        private const val KEY_PRESET_ID = "selected_preset_id"
    }
}

/**
 * Curated catalog of authentic built-in Omarchy OS themes extracted directly from
 * `omarchy/themes/<name>/colors.toml`.
 */
object OmarchyThemes {
    const val DEFAULT_ID = "tokyo-night"

    val all: List<OmarchyThemePreset> = listOf(
        OmarchyThemePreset(
            id = "tokyo-night",
            displayName = "Tokyo Night",
            colorsToml = """
                mode = "dark"
                accent = "#7aa2f7"
                selection = "#292e42"
                muted = "#414868"
                background = "#1a1b26"
                dark_background = "#13141c"
                darker_background = "#0e0e14"
                lighter_background = "#24283b"
                foreground = "#a9b1d6"
                dark_foreground = "#565f89"
                bright_foreground = "#c0caf5"
                red = "#f7768e"
                yellow = "#e0af68"
                green = "#9ece6a"
                cyan = "#449dab"
                blue = "#7aa2f7"
                magenta = "#ad8ee6"
                bright_red = "#ff7a93"
            """.trimIndent(),
        ),
        OmarchyThemePreset(
            id = "solitude",
            displayName = "Solitude",
            colorsToml = """
                mode = "dark"
                accent = "#798186"
                selection = "#343d41"
                muted = "#4b4e55"
                background = "#101315"
                dark_background = "#0c0e10"
                darker_background = "#080a0b"
                lighter_background = "#101315"
                foreground = "#cacccc"
                dark_foreground = "#4b4e55"
                bright_foreground = "#a5aeb4"
                red = "#565d60"
                yellow = "#d9dbdc"
                green = "#9fa5a9"
                cyan = "#707070"
                blue = "#798186"
                magenta = "#aeaeae"
                bright_red = "#de6145"
            """.trimIndent(),
        ),
        OmarchyThemePreset(
            id = "catppuccin",
            displayName = "Catppuccin",
            colorsToml = """
                mode = "dark"
                accent = "#89b4fa"
                selection = "#45475a"
                muted = "#585b70"
                background = "#1e1e2e"
                dark_background = "#161622"
                darker_background = "#101019"
                lighter_background = "#313244"
                foreground = "#cdd6f4"
                dark_foreground = "#6c7086"
                bright_foreground = "#cdd6f4"
                red = "#f38ba8"
                yellow = "#f9e2af"
                green = "#a6e3a1"
                cyan = "#94e2d5"
                blue = "#89b4fa"
                magenta = "#f5c2e7"
                bright_red = "#f38ba8"
            """.trimIndent(),
        ),
        OmarchyThemePreset(
            id = "catppuccin-latte",
            displayName = "Catppuccin Latte",
            colorsToml = """
                mode = "light"
                accent = "#1e66f5"
                selection = "#ccd0da"
                muted = "#acb0be"
                background = "#eff1f5"
                dark_background = "#e3e4e8"
                darker_background = "#d7d8dc"
                lighter_background = "#dce0e8"
                foreground = "#4c4f69"
                dark_foreground = "#9ca0b0"
                bright_foreground = "#4c4f69"
                red = "#d20f39"
                yellow = "#df8e1d"
                green = "#40a02b"
                cyan = "#179299"
                blue = "#1e66f5"
                magenta = "#ea76cb"
                bright_red = "#d20f39"
            """.trimIndent(),
        ),
        OmarchyThemePreset(
            id = "everforest",
            displayName = "Everforest",
            colorsToml = """
                mode = "dark"
                accent = "#7fbbb3"
                selection = "#3d484d"
                muted = "#475258"
                background = "#2d353b"
                dark_background = "#21272c"
                darker_background = "#181d20"
                lighter_background = "#343f44"
                foreground = "#d3c6aa"
                dark_foreground = "#4f585e"
                bright_foreground = "#d3c6aa"
                red = "#e67e80"
                yellow = "#dbbc7f"
                green = "#a7c080"
                cyan = "#83c092"
                blue = "#7fbbb3"
                magenta = "#d699b6"
                bright_red = "#e67e80"
            """.trimIndent(),
        ),
        OmarchyThemePreset(
            id = "gruvbox",
            displayName = "Gruvbox",
            colorsToml = """
                mode = "dark"
                accent = "#7daea3"
                selection = "#504945"
                muted = "#665c54"
                background = "#282828"
                dark_background = "#1e1e1e"
                darker_background = "#161616"
                lighter_background = "#3c3836"
                foreground = "#d4be98"
                dark_foreground = "#7c6f64"
                bright_foreground = "#d4be98"
                red = "#ea6962"
                yellow = "#d8a657"
                green = "#a9b665"
                cyan = "#89b482"
                blue = "#7daea3"
                magenta = "#d3869b"
                bright_red = "#ea6962"
            """.trimIndent(),
        ),
        OmarchyThemePreset(
            id = "nord",
            displayName = "Nord",
            colorsToml = """
                mode = "dark"
                accent = "#81a1c1"
                selection = "#434c5e"
                muted = "#4c566a"
                background = "#2e3440"
                dark_background = "#222730"
                darker_background = "#191c23"
                lighter_background = "#3b4252"
                foreground = "#d8dee9"
                dark_foreground = "#667080"
                bright_foreground = "#d8dee9"
                red = "#bf616a"
                yellow = "#ebcb8b"
                green = "#a3be8c"
                cyan = "#88c0d0"
                blue = "#81a1c1"
                magenta = "#b48ead"
                bright_red = "#bf616a"
            """.trimIndent(),
        ),
        OmarchyThemePreset(
            id = "kanagawa",
            displayName = "Kanagawa",
            colorsToml = """
                mode = "dark"
                accent = "#dcd7ba"
                selection = "#363646"
                muted = "#54546D"
                background = "#1f1f28"
                dark_background = "#17171e"
                darker_background = "#111116"
                lighter_background = "#223249"
                foreground = "#dcd7ba"
                dark_foreground = "#727169"
                bright_foreground = "#dcd7ba"
                red = "#c34043"
                yellow = "#c0a36e"
                green = "#76946a"
                cyan = "#6a9589"
                blue = "#7e9cd8"
                magenta = "#957fb8"
                bright_red = "#e82424"
            """.trimIndent(),
        ),
        OmarchyThemePreset(
            id = "rose-pine",
            displayName = "Rosé Pine",
            colorsToml = """
                mode = "light"
                accent = "#56949f"
                selection = "#dfdad9"
                muted = "#cecacd"
                background = "#faf4ed"
                dark_background = "#ede7e1"
                darker_background = "#e1dbd5"
                lighter_background = "#f2e9e1"
                foreground = "#575279"
                dark_foreground = "#9893a5"
                bright_foreground = "#575279"
                red = "#b4637a"
                yellow = "#ea9d34"
                green = "#286983"
                cyan = "#d7827e"
                blue = "#56949f"
                magenta = "#907aa9"
                bright_red = "#b4637a"
            """.trimIndent(),
        ),
        OmarchyThemePreset(
            id = "matte-black",
            displayName = "Matte Black",
            colorsToml = """
                mode = "dark"
                accent = "#e68e0d"
                selection = "#2a2a2a"
                muted = "#333333"
                background = "#121212"
                dark_background = "#0d0d0d"
                darker_background = "#090909"
                lighter_background = "#1e1e1e"
                foreground = "#bebebe"
                dark_foreground = "#555555"
                bright_foreground = "#bebebe"
                red = "#D35F5F"
                yellow = "#b91c1c"
                green = "#FFC107"
                cyan = "#bebebe"
                blue = "#e68e0d"
                magenta = "#D35F5F"
                bright_red = "#B91C1C"
            """.trimIndent(),
        ),
        OmarchyThemePreset(
            id = "flexoki-light",
            displayName = "Flexoki Light",
            colorsToml = """
                mode = "light"
                accent = "#205EA6"
                selection = "#CECDC3"
                muted = "#B7B5AC"
                background = "#FFFCF0"
                dark_background = "#f2efe4"
                darker_background = "#e5e2d8"
                lighter_background = "#E6E4D9"
                foreground = "#100F0F"
                dark_foreground = "#878580"
                bright_foreground = "#100F0F"
                red = "#D14D41"
                yellow = "#D0A215"
                green = "#879A39"
                cyan = "#3AA99F"
                blue = "#205EA6"
                magenta = "#CE5D97"
                bright_red = "#D14D41"
            """.trimIndent(),
        ),
        OmarchyThemePreset(
            id = "hackerman",
            displayName = "Hackerman",
            colorsToml = """
                mode = "dark"
                accent = "#82FB9C"
                selection = "#1f253a"
                muted = "#2d3450"
                background = "#0B0C16"
                dark_background = "#080910"
                darker_background = "#06060c"
                lighter_background = "#151828"
                foreground = "#ddf7ff"
                dark_foreground = "#6a6e95"
                bright_foreground = "#ddf7ff"
                red = "#50f872"
                yellow = "#50f7d4"
                green = "#4fe88f"
                cyan = "#7cf8f7"
                blue = "#829dd4"
                magenta = "#86a7df"
                bright_red = "#85ff9d"
            """.trimIndent(),
        ),
        OmarchyThemePreset(
            id = "lumon",
            displayName = "Lumon",
            colorsToml = """
                mode = "dark"
                accent = "#8bc9eb"
                selection = "#243d56"
                muted = "#304860"
                background = "#16242d"
                dark_background = "#101b21"
                darker_background = "#0b1216"
                lighter_background = "#1b2d40"
                foreground = "#d6e2ee"
                dark_foreground = "#4d86b0"
                bright_foreground = "#f2fcff"
                red = "#4d86b0"
                yellow = "#6fa4c9"
                green = "#5e95bc"
                cyan = "#b4e4f6"
                blue = "#6fb8e3"
                magenta = "#8bc9eb"
                bright_red = "#73a6cb"
            """.trimIndent(),
        ),
        OmarchyThemePreset(
            id = "ristretto",
            displayName = "Ristretto",
            colorsToml = """
                mode = "dark"
                accent = "#f38d70"
                selection = "#403e41"
                muted = "#72696a"
                background = "#2c2525"
                dark_background = "#211b1b"
                darker_background = "#181414"
                lighter_background = "#3d2f2a"
                foreground = "#e6d9db"
                dark_foreground = "#72696a"
                bright_foreground = "#e6d9db"
                red = "#fd6883"
                yellow = "#f9cc6c"
                green = "#adda78"
                cyan = "#85dacc"
                blue = "#f38d70"
                magenta = "#a8a9eb"
                bright_red = "#ff8297"
            """.trimIndent(),
        ),
        OmarchyThemePreset(
            id = "ethereal",
            displayName = "Ethereal",
            colorsToml = """
                mode = "dark"
                accent = "#7d82d9"
                selection = "#252e56"
                muted = "#6d7db6"
                background = "#060B1E"
                dark_background = "#040816"
                darker_background = "#030610"
                lighter_background = "#131a3a"
                foreground = "#ffcead"
                dark_foreground = "#6d7db6"
                bright_foreground = "#ffcead"
                red = "#ED5B5A"
                yellow = "#E9BB4F"
                green = "#92a593"
                cyan = "#a3bfd1"
                blue = "#7d82d9"
                magenta = "#c89dc1"
                bright_red = "#faaaa9"
            """.trimIndent(),
        ),
        OmarchyThemePreset(
            id = "vantablack",
            displayName = "Vantablack",
            colorsToml = """
                mode = "dark"
                accent = "#8d8d8d"
                selection = "#1a1a1a"
                muted = "#7a7a7a"
                background = "#000000"
                dark_background = "#090909"
                darker_background = "#070707"
                lighter_background = "#1a1a1a"
                foreground = "#ffffff"
                dark_foreground = "#505050"
                bright_foreground = "#ffffff"
                red = "#a4a4a4"
                yellow = "#cecece"
                green = "#b6b6b6"
                cyan = "#b0b0b0"
                blue = "#8d8d8d"
                magenta = "#9b9b9b"
                bright_red = "#a4a4a4"
            """.trimIndent(),
        ),
        OmarchyThemePreset(
            id = "jade-horse",
            displayName = "Jade Horse",
            colorsToml = """
                mode = "dark"
                accent = "#8bcbb1"
                selection = "#2b5147"
                muted = "#64887b"
                background = "#142620"
                dark_background = "#0f1e19"
                darker_background = "#0a1713"
                lighter_background = "#203b31"
                foreground = "#dfede5"
                dark_foreground = "#91ad9f"
                bright_foreground = "#f0faf4"
                red = "#d88d91"
                yellow = "#c5cc91"
                green = "#8bcbb1"
                cyan = "#86c7c5"
                blue = "#96b7d0"
                magenta = "#b7a1c8"
                bright_red = "#e6a6aa"
            """.trimIndent(),
        ),
        OmarchyThemePreset(
            id = "anduril-bluechip",
            displayName = "Anduril Bluechip",
            colorsToml = """
                mode = "dark"
                accent = "#3d7bff"
                selection = "#12254d"
                muted = "#4d4f52"
                background = "#0a0b0c"
                dark_background = "#060707"
                darker_background = "#020202"
                lighter_background = "#1a1c1e"
                foreground = "#d6d4cd"
                dark_foreground = "#77787a"
                bright_foreground = "#efeeea"
                red = "#d8414f"
                yellow = "#ba9f80"
                green = "#8fa67a"
                cyan = "#3fa9d6"
                blue = "#3d7bff"
                magenta = "#8f8fc4"
                bright_red = "#f05d6b"
            """.trimIndent(),
        ),
        OmarchyThemePreset(
            id = "starship",
            displayName = "Starship",
            colorsToml = """
                mode = "dark"
                accent = "#ff9f0a"
                selection = "#3a3a3c"
                muted = "#8e8e93"
                background = "#1c1c1e"
                dark_background = "#161618"
                darker_background = "#0e0e10"
                lighter_background = "#2c2c2e"
                foreground = "#f5f5f7"
                dark_foreground = "#98989d"
                bright_foreground = "#ffffff"
                red = "#ff5f4a"
                yellow = "#ffc27a"
                green = "#ff9f0a"
                cyan = "#a6dcef"
                blue = "#8fb8de"
                magenta = "#ff8fa3"
                bright_red = "#ff8373"
            """.trimIndent(),
        ),
        OmarchyThemePreset(
            id = "retro-82",
            displayName = "Retro 82",
            colorsToml = """
                mode = "dark"
                accent = "#faa968"
                selection = "#134e5a"
                muted = "#2a6b78"
                background = "#05182e"
                dark_background = "#031222"
                darker_background = "#020c17"
                lighter_background = "#0a2540"
                foreground = "#f6dcac"
                dark_foreground = "#3f8f8a"
                bright_foreground = "#f6dcac"
                red = "#f85525"
                yellow = "#e97b3c"
                green = "#028391"
                cyan = "#8cbfb8"
                blue = "#3f8f8a"
                magenta = "#3f8f8a"
                bright_red = "#f85525"
            """.trimIndent(),
        ),
        OmarchyThemePreset(
            id = "last-horizon",
            displayName = "Last Horizon",
            colorsToml = """
                mode = "dark"
                accent = "#b59790"
                selection = "#584e51"
                muted = "#584e51"
                background = "#0c0b0c"
                dark_background = "#090809"
                darker_background = "#060606"
                lighter_background = "#0c0b0c"
                foreground = "#FAFCFB"
                dark_foreground = "#584e51"
                bright_foreground = "#e2dddc"
                red = "#c38b7b"
                yellow = "#6B5E73"
                green = "#87a9b0"
                cyan = "#a5a0b6"
                blue = "#b59790"
                magenta = "#c4d8e2"
                bright_red = "#c38b7b"
            """.trimIndent(),
        ),
        OmarchyThemePreset(
            id = "miasma",
            displayName = "Miasma",
            colorsToml = """
                mode = "dark"
                accent = "#78824b"
                selection = "#383838"
                muted = "#666666"
                background = "#222222"
                dark_background = "#191919"
                darker_background = "#121212"
                lighter_background = "#2c2c2c"
                foreground = "#c2c2b0"
                dark_foreground = "#555555"
                bright_foreground = "#c2c2b0"
                red = "#685742"
                yellow = "#b36d43"
                green = "#5f875f"
                cyan = "#c9a554"
                blue = "#78824b"
                magenta = "#bb7744"
                bright_red = "#685742"
            """.trimIndent(),
        ),
        OmarchyThemePreset(
            id = "lupine",
            displayName = "Lupine",
            colorsToml = """
                mode = "light"
                accent = "#3264eb"
                selection = "#d0d0d0"
                muted = "#9e9e9e"
                background = "#fafafa"
                dark_background = "#ececec"
                darker_background = "#dedede"
                lighter_background = "#f5f5f5"
                foreground = "#212121"
                dark_foreground = "#757575"
                bright_foreground = "#000000"
                red = "#c900c4"
                yellow = "#026fde"
                green = "#4a2fd0"
                cyan = "#0c67de"
                blue = "#3264eb"
                magenta = "#8a4ad7"
                bright_red = "#f930fb"
            """.trimIndent(),
        ),
        OmarchyThemePreset(
            id = "white",
            displayName = "White",
            colorsToml = """
                mode = "light"
                accent = "#6e6e6e"
                selection = "#c0c0c0"
                muted = "#808080"
                background = "#ffffff"
                dark_background = "#f5f5f5"
                darker_background = "#e8e8e8"
                lighter_background = "#c0c0c0"
                foreground = "#000000"
                dark_foreground = "#c0c0c0"
                bright_foreground = "#000000"
                red = "#2a2a2a"
                yellow = "#4a4a4a"
                green = "#3a3a3a"
                cyan = "#3e3e3e"
                blue = "#1a1a1a"
                magenta = "#2e2e2e"
                bright_red = "#2a2a2a"
            """.trimIndent(),
        ),
    )

    val defaultPreset: OmarchyThemePreset
        get() = all.first()

    val defaultPalette: OmarchyPalette
        get() = defaultPreset.palette

    fun byId(id: String?): OmarchyThemePreset {
        if (id.isNullOrBlank()) return defaultPreset
        return all.firstOrNull { it.id.equals(id.trim(), ignoreCase = true) }
            ?: all.firstOrNull { it.displayName.equals(id.trim(), ignoreCase = true) }
            ?: defaultPreset
    }

    fun formatThemeDisplayName(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return "Omarchy"
        all.firstOrNull { it.id.equals(trimmed, ignoreCase = true) }?.let { return it.displayName }
        return trimmed
            .replace('-', ' ')
            .replace('_', ' ')
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
            .joinToString(" ") { word ->
                word.replaceFirstChar { ch -> ch.uppercaseChar() }
            }
    }
}
