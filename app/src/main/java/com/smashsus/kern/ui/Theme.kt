package com.smashsus.kern.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smashsus.kern.R

// Pure greyscale. Emphasis comes from inversion and weight, never from a hue.
data class KernPalette(
    val paper: Color,
    val ink: Color,
    val muted: Color,
    val line: Color,
    val stage: Color,
    val hover: Color,
    val scrim: Color,
)

val LightPalette = KernPalette(
    paper = Color(0xFFF2F2F2),
    ink = Color(0xFF0A0A0A),
    muted = Color(0xFF6C6C6C),
    line = Color(0xFFC6C6C6),
    stage = Color(0xFFE6E6E6),
    hover = Color(0xFFE2E2E2),
    scrim = Color(0x800A0A0A),
)

val DarkPalette = KernPalette(
    paper = Color(0xFF0D0D0D),
    ink = Color(0xFFEFEFEF),
    muted = Color(0xFF9B9B9B),
    line = Color(0xFF303030),
    stage = Color(0xFF161616),
    hover = Color(0xFF1B1B1B),
    scrim = Color(0xA8000000),
)

val LocalPalette = staticCompositionLocalOf { LightPalette }

val Display = FontFamily(
    Font(R.font.bricolage_medium, FontWeight.Normal),
    Font(R.font.bricolage_medium, FontWeight.Medium),
    Font(R.font.bricolage_medium, FontWeight.SemiBold),
    Font(R.font.bricolage_bold, FontWeight.Bold),
    Font(R.font.bricolage_bold, FontWeight.ExtraBold),
)

val Mono = FontFamily(
    Font(R.font.plex_mono_regular, FontWeight.Normal),
    Font(R.font.plex_mono_medium, FontWeight.Medium),
)

@Composable
fun KernTheme(dark: Boolean, content: @Composable () -> Unit) {
    val palette = if (dark) DarkPalette else LightPalette
    val colors = if (dark) {
        darkColorScheme(
            primary = palette.ink,
            onPrimary = palette.paper,
            background = palette.paper,
            onBackground = palette.ink,
            surface = palette.paper,
            onSurface = palette.ink,
        )
    } else {
        lightColorScheme(
            primary = palette.ink,
            onPrimary = palette.paper,
            background = palette.paper,
            onBackground = palette.ink,
            surface = palette.paper,
            onSurface = palette.ink,
        )
    }
    val typography = Typography(
        bodyLarge = TextStyle(fontFamily = Display, fontSize = 15.sp, lineHeight = 21.sp),
        labelLarge = TextStyle(fontFamily = Mono, fontSize = 11.sp),
    )
    CompositionLocalProvider(LocalPalette provides palette) {
        MaterialTheme(colorScheme = colors, typography = typography, content = content)
    }
}

/** Plain text that takes the palette directly instead of relying on Material's content color. */
@Composable
fun KText(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    family: FontFamily = Display,
    weight: FontWeight = FontWeight.Normal,
    size: TextUnit = 15.sp,
    lineHeight: TextUnit = TextUnit.Unspecified,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    decoration: TextDecoration? = null,
) {
    BasicText(
        text = text,
        modifier = modifier,
        style = TextStyle(
            color = color,
            fontFamily = family,
            fontWeight = weight,
            fontSize = size,
            lineHeight = if (lineHeight == TextUnit.Unspecified) size * 1.3f else lineHeight,
            letterSpacing = letterSpacing,
            textDecoration = decoration,
        ),
        maxLines = maxLines,
        softWrap = true,
        overflow = overflow,
    )
}

@Composable
fun Modifier.tap(onClick: () -> Unit, enabled: Boolean = true): Modifier {
    val interaction = remember { MutableInteractionSource() }
    return this.clickable(
        interactionSource = interaction,
        indication = null,
        enabled = enabled,
        onClick = onClick,
    )
}

@Composable
fun Rule(color: Color, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(color))
}

@Composable
fun KernButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    solid: Boolean = false,
    large: Boolean = false,
    square: Boolean = false,
) {
    val p = LocalPalette.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val inverted = if (solid) !pressed else pressed
    val bg = if (inverted) p.ink else Color.Transparent
    val fg = if (inverted) p.paper else p.ink
    Box(
        modifier = modifier
            .height(if (large) 48.dp else 38.dp)
            .background(bg)
            .border(1.dp, p.ink)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = if (large) 22.dp else 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        KText(
            text = text,
            color = fg,
            weight = FontWeight.SemiBold,
            size = if (large) 16.sp else 14.sp,
            letterSpacing = (-0.2).sp,
            maxLines = 1,
        )
    }
}

@Composable
fun KernIconButton(
    glyph: Glyph,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 38.dp,
    glyphSize: Dp = 18.dp,
) {
    val p = LocalPalette.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Box(
        modifier = modifier
            .size(size)
            .background(if (pressed) p.ink else Color.Transparent)
            .border(1.dp, p.ink)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        GlyphIcon(glyph, if (pressed) p.paper else p.ink, Modifier.size(glyphSize))
    }
}

enum class Glyph { CONTRAST, CLOSE, BACK, TRASH, MORE, OPEN, SHARE, SAVE, HASH }

@Composable
fun GlyphIcon(glyph: Glyph, tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) { drawGlyph(glyph, tint) }
}

private fun DrawScope.drawGlyph(glyph: Glyph, tint: Color) {
    val w = size.width
    val h = size.height
    val s = w * 0.085f
    fun line(x1: Float, y1: Float, x2: Float, y2: Float, cap: StrokeCap = StrokeCap.Butt) {
        drawLine(tint, Offset(x1 * w, y1 * h), Offset(x2 * w, y2 * h), strokeWidth = s, cap = cap)
    }
    when (glyph) {
        Glyph.CONTRAST -> {
            drawCircle(tint, radius = 0.40f * w, center = Offset(0.5f * w, 0.5f * h), style = Stroke(s))
            drawArc(
                color = tint,
                startAngle = -90f,
                sweepAngle = 180f,
                useCenter = true,
                topLeft = Offset(0.10f * w, 0.10f * h),
                size = androidx.compose.ui.geometry.Size(0.80f * w, 0.80f * h),
            )
        }
        Glyph.CLOSE -> {
            line(0.18f, 0.18f, 0.82f, 0.82f)
            line(0.82f, 0.18f, 0.18f, 0.82f)
        }
        Glyph.BACK -> {
            line(0.84f, 0.5f, 0.16f, 0.5f)
            line(0.16f, 0.5f, 0.42f, 0.24f)
            line(0.16f, 0.5f, 0.42f, 0.76f)
        }
        Glyph.TRASH -> {
            line(0.14f, 0.26f, 0.86f, 0.26f)
            line(0.38f, 0.26f, 0.40f, 0.12f)
            line(0.40f, 0.12f, 0.60f, 0.12f)
            line(0.60f, 0.12f, 0.62f, 0.26f)
            line(0.24f, 0.26f, 0.28f, 0.88f)
            line(0.28f, 0.88f, 0.72f, 0.88f)
            line(0.72f, 0.88f, 0.76f, 0.26f)
            line(0.42f, 0.40f, 0.43f, 0.74f)
            line(0.58f, 0.40f, 0.57f, 0.74f)
        }
        Glyph.MORE -> {
            for (cx in floatArrayOf(0.2f, 0.5f, 0.8f)) {
                drawCircle(tint, radius = 0.085f * w, center = Offset(cx * w, 0.5f * h))
            }
        }
        Glyph.OPEN -> {
            line(0.42f, 0.14f, 0.16f, 0.14f)
            line(0.16f, 0.14f, 0.16f, 0.86f)
            line(0.16f, 0.86f, 0.86f, 0.86f)
            line(0.86f, 0.86f, 0.86f, 0.58f)
            line(0.44f, 0.56f, 0.84f, 0.16f)
            line(0.84f, 0.16f, 0.58f, 0.16f)
            line(0.84f, 0.16f, 0.84f, 0.42f)
        }
        Glyph.SHARE -> {
            drawCircle(tint, radius = 0.10f * w, center = Offset(0.24f * w, 0.50f * h))
            drawCircle(tint, radius = 0.10f * w, center = Offset(0.76f * w, 0.22f * h))
            drawCircle(tint, radius = 0.10f * w, center = Offset(0.76f * w, 0.78f * h))
            line(0.32f, 0.45f, 0.68f, 0.26f, StrokeCap.Round)
            line(0.32f, 0.55f, 0.68f, 0.74f, StrokeCap.Round)
        }
        Glyph.SAVE -> {
            line(0.5f, 0.12f, 0.5f, 0.64f)
            line(0.5f, 0.64f, 0.30f, 0.44f)
            line(0.5f, 0.64f, 0.70f, 0.44f)
            line(0.14f, 0.72f, 0.14f, 0.88f)
            line(0.14f, 0.88f, 0.86f, 0.88f)
            line(0.86f, 0.88f, 0.86f, 0.72f)
        }
        Glyph.HASH -> {
            line(0.34f, 0.12f, 0.26f, 0.88f)
            line(0.66f, 0.12f, 0.58f, 0.88f)
            line(0.14f, 0.36f, 0.88f, 0.36f)
            line(0.12f, 0.64f, 0.86f, 0.64f)
        }
    }
}
