package com.omarchy.gliff.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Typography hierarchy informed by `omarchy.org` (`Geist Variable` sans + `JetBrains Mono` mono):
 * crisp monospace for technical titles, endpoints, telemetry, badges, and keycaps;
 * clean geometric sans for readable descriptions and form copy.
 */
internal val GliffTypography = Typography(
    headlineSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        letterSpacing = (-0.4).sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        letterSpacing = (-0.1).sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontSize = 13.5.sp,
        lineHeight = 19.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.5.sp,
        letterSpacing = 0.2.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 11.5.sp,
        letterSpacing = 0.1.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 10.5.sp,
        letterSpacing = 0.35.sp,
    ),
)

@Composable
fun GliffTheme(
    palette: OmarchyPalette = OmarchyThemes.defaultPalette,
    content: @Composable () -> Unit,
) {
    OmarchyTheme(palette = palette, content = content)
}

/**
 * Official Omarchy geometric labyrinth emblem (`omarchy.org/brand/omarchy-logo.svg`),
 * mapped onto its exact 15x15 architectural grid with EvenOdd fill.
 */
@Composable
fun OmarchyLogoMark(
    modifier: Modifier = Modifier,
    color: Color = LocalOmarchyPalette.current.accent,
) {
    Canvas(modifier = modifier) {
        val u = minOf(size.width, size.height) / 15f
        val ox = (size.width - u * 15f) * 0.5f
        val oy = (size.height - u * 15f) * 0.5f
        fun px(x: Float) = ox + x * u
        fun py(y: Float) = oy + y * u

        val path = Path().apply {
            fillType = PathFillType.EvenOdd
            // Outer labyrinth frame & central open chamber
            moveTo(px(15f), py(15f))
            lineTo(px(9f), py(15f))
            lineTo(px(9f), py(14f))
            lineTo(px(14f), py(14f))
            lineTo(px(14f), py(1f))
            lineTo(px(8f), py(1f))
            lineTo(px(8f), py(3f))
            lineTo(px(3f), py(3f))
            lineTo(px(3f), py(12f))
            lineTo(px(12f), py(12f))
            lineTo(px(12f), py(3f))
            lineTo(px(11f), py(3f))
            lineTo(px(11f), py(2f))
            lineTo(px(13f), py(2f))
            lineTo(px(13f), py(13f))
            lineTo(px(8f), py(13f))
            lineTo(px(8f), py(15f))
            lineTo(px(0f), py(15f))
            lineTo(px(0f), py(0f))
            lineTo(px(15f), py(0f))
            close()

            // Bottom-left L-cutout
            moveTo(px(1f), py(14f))
            lineTo(px(7f), py(14f))
            lineTo(px(7f), py(13f))
            lineTo(px(2f), py(13f))
            lineTo(px(2f), py(8f))
            lineTo(px(1f), py(8f))
            close()

            // Top-left L-cutout
            moveTo(px(1f), py(7f))
            lineTo(px(2f), py(7f))
            lineTo(px(2f), py(2f))
            lineTo(px(7f), py(2f))
            lineTo(px(7f), py(1f))
            lineTo(px(1f), py(1f))
            close()
        }

        drawPath(path = path, color = color)
    }
}

/**
 * Remote Omarchy emblem: the official 15x15 Omarchy geometric labyrinth frame with a crisp
 * remote pointer cursor centered inside its open inner chamber.
 */
@Composable
fun RemoteOmarchyLogoMark(
    modifier: Modifier = Modifier,
    frameColor: Color = LocalOmarchyPalette.current.textPrimary,
    cursorColor: Color = LocalOmarchyPalette.current.accent,
) {
    Canvas(modifier = modifier) {
        val u = minOf(size.width, size.height) / 15f
        val ox = (size.width - u * 15f) * 0.5f
        val oy = (size.height - u * 15f) * 0.5f
        fun px(x: Float) = ox + x * u
        fun py(y: Float) = oy + y * u

        val frame = Path().apply {
            fillType = PathFillType.EvenOdd
            moveTo(px(15f), py(15f))
            lineTo(px(9f), py(15f))
            lineTo(px(9f), py(14f))
            lineTo(px(14f), py(14f))
            lineTo(px(14f), py(1f))
            lineTo(px(8f), py(1f))
            lineTo(px(8f), py(3f))
            lineTo(px(3f), py(3f))
            lineTo(px(3f), py(12f))
            lineTo(px(12f), py(12f))
            lineTo(px(12f), py(3f))
            lineTo(px(11f), py(3f))
            lineTo(px(11f), py(2f))
            lineTo(px(13f), py(2f))
            lineTo(px(13f), py(13f))
            lineTo(px(8f), py(13f))
            lineTo(px(8f), py(15f))
            lineTo(px(0f), py(15f))
            lineTo(px(0f), py(0f))
            lineTo(px(15f), py(0f))
            close()

            moveTo(px(1f), py(14f))
            lineTo(px(7f), py(14f))
            lineTo(px(7f), py(13f))
            lineTo(px(2f), py(13f))
            lineTo(px(2f), py(8f))
            lineTo(px(1f), py(8f))
            close()

            moveTo(px(1f), py(7f))
            lineTo(px(2f), py(7f))
            lineTo(px(2f), py(2f))
            lineTo(px(7f), py(2f))
            lineTo(px(7f), py(1f))
            lineTo(px(1f), py(1f))
            close()
        }
        drawPath(path = frame, color = frameColor)

        val cursor = Path().apply {
            moveTo(px(5.85f), py(4.75f))
            lineTo(px(5.85f), py(9.68f))
            lineTo(px(7.06f), py(8.53f))
            lineTo(px(7.94f), py(10.35f))
            lineTo(px(9.02f), py(9.84f))
            lineTo(px(8.14f), py(8.06f))
            lineTo(px(9.83f), py(8.06f))
            close()
        }
        drawPath(path = cursor, color = cursorColor)
        drawPath(
            path = cursor,
            color = cursorColor,
            style = Stroke(width = 0.35f * u, join = StrokeJoin.Round),
        )
    }
}

/**
 * Vector emblem inspired by `pkgbuild/gliff.svg` (display stand + screen + remote pointer
 * with crisp hard shadow), dynamically tinted to the active Omarchy palette.
 */
@Composable
fun GliffScreenMark(
    modifier: Modifier = Modifier,
    foreground: Color = LocalOmarchyPalette.current.textPrimary,
    shadow: Color = LocalOmarchyPalette.current.bg,
    accent: Color = LocalOmarchyPalette.current.accent,
) {
    Canvas(modifier = modifier) {
        val s = minOf(size.width, size.height) / 512f
        val ox = (size.width - s * 512f) * 0.5f
        val oy = (size.height - s * 512f) * 0.5f
        fun sx(x: Float) = ox + x * s
        fun sy(y: Float) = oy + y * s

        // Stand neck
        drawRect(shadow, Offset(sx(236f), sy(338f)), Size(40f * s, 64f * s))
        drawRect(foreground, Offset(sx(236f), sy(330f)), Size(40f * s, 64f * s))

        // Stand base
        drawRoundRect(
            color = shadow,
            topLeft = Offset(sx(164f), sy(392f)),
            size = Size(184f * s, 28f * s),
            cornerRadius = CornerRadius(14f * s, 14f * s),
        )
        drawRoundRect(
            color = foreground,
            topLeft = Offset(sx(164f), sy(382f)),
            size = Size(184f * s, 28f * s),
            cornerRadius = CornerRadius(14f * s, 14f * s),
        )

        // Screen body with hard shadow
        drawRoundRect(
            color = shadow,
            topLeft = Offset(sx(76f), sy(108f)),
            size = Size(360f * s, 248f * s),
            cornerRadius = CornerRadius(22f * s, 22f * s),
        )
        drawRoundRect(
            color = foreground,
            topLeft = Offset(sx(76f), sy(96f)),
            size = Size(360f * s, 248f * s),
            cornerRadius = CornerRadius(22f * s, 22f * s),
        )

        // Subtle inner accent bezel strip
        drawRect(
            color = accent.copy(alpha = 0.25f),
            topLeft = Offset(sx(96f), sy(116f)),
            size = Size(320f * s, 16f * s),
        )

        // Remote pointer arrow
        val pointer = Path().apply {
            moveTo(sx(222f), sy(140f))
            lineTo(sx(222f), sy(286f))
            lineTo(sx(258f), sy(252f))
            lineTo(sx(284f), sy(306f))
            lineTo(sx(316f), sy(291f))
            lineTo(sx(290f), sy(238f))
            lineTo(sx(340f), sy(238f))
            close()
        }
        drawPath(pointer, color = shadow)
        drawPath(
            pointer,
            color = shadow,
            style = Stroke(width = 14f * s, join = StrokeJoin.Round),
        )
    }
}

/**
 * Compact 4-block color swatch strip representing an Omarchy palette (`bg`, `accent`, `green`, `red`).
 */
@Composable
fun OmarchySwatchStrip(
    palette: OmarchyPalette,
    modifier: Modifier = Modifier,
    swatchSize: Dp = 9.dp,
    borderColor: Color = LocalOmarchyPalette.current.borderStrong,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        palette.previewSwatches.forEach { rgb ->
            Box(
                modifier = Modifier
                    .size(swatchSize)
                    .background(rgb.toComposeColor(), RoundedCornerShape(2.dp))
                    .border(0.75.dp, borderColor.copy(alpha = 0.6f), RoundedCornerShape(2.dp)),
            )
        }
    }
}
