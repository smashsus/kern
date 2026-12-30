package com.smashsus.kern.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smashsus.kern.ImportProgress
import com.smashsus.kern.Toast
import com.smashsus.kern.data.FileKinds

enum class SheetAction { OPEN, SHARE, SAVE, COPY_HASH }

@Composable
fun ImportOverlay(progress: ImportProgress) {
    val p = LocalPalette.current
    val fileFraction = if (progress.bytesTotal > 0) {
        (progress.bytesDone.toFloat() / progress.bytesTotal.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val fraction = if (progress.total > 0) {
        ((progress.index + fileFraction) / progress.total.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Box(Modifier.fillMaxSize().background(p.ink).systemBarsPadding()) {
        Box(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().height(4.dp)
                .background(p.paper.copy(alpha = 0.18f))
        ) {
            Box(Modifier.fillMaxWidth(fraction).height(4.dp).background(p.paper))
        }

        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .padding(start = 24.dp, end = 24.dp, bottom = 44.dp)
        ) {
            KText(
                "importing into the kernel",
                p.paper.copy(alpha = 0.64f),
                family = Mono,
                weight = FontWeight.Medium,
                size = 11.sp,
                letterSpacing = 0.4.sp,
            )
            Spacer(Modifier.height(12.dp))
            val counter = if (progress.total > 0) "${progress.index + 1}/${progress.total}" else "…"
            KText(
                counter,
                p.paper,
                weight = FontWeight.Bold,
                size = 76.sp,
                lineHeight = 72.sp,
                letterSpacing = (-3.2).sp,
                maxLines = 1,
            )
            Spacer(Modifier.height(14.dp))
            if (progress.name.isNotBlank()) {
                KText(progress.name, p.paper, family = Mono, size = 12.sp, lineHeight = 17.sp, maxLines = 2)
                Spacer(Modifier.height(4.dp))
            }
            val byteLine = if (progress.bytesTotal > 0) {
                "${FileKinds.formatBytes(progress.bytesDone)} / ${FileKinds.formatBytes(progress.bytesTotal)} · hashing chunks in the vm"
            } else {
                "${FileKinds.formatBytes(progress.bytesDone)} · hashing chunks in the vm"
            }
            KText(byteLine, p.paper.copy(alpha = 0.62f), family = Mono, size = 10.5.sp, lineHeight = 15.sp)
        }
    }
}

@Composable
fun OpenWithSheet(
    stamp: String,
    name: String,
    mime: String,
    compact: Boolean,
    onDismiss: () -> Unit,
    onAction: (SheetAction) -> Unit,
) {
    val p = LocalPalette.current
    Box(
        Modifier.fillMaxSize().background(p.scrim).tap { onDismiss() },
        contentAlignment = if (compact) Alignment.BottomCenter else Alignment.Center,
    ) {
        Column(
            Modifier
                .then(if (compact) Modifier.fillMaxWidth() else Modifier.width(440.dp))
                .background(p.paper)
                .border(1.dp, p.ink)
                .tap { }
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 18.dp, end = 12.dp, top = 16.dp, bottom = 14.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Column(Modifier.weight(1f)) {
                    KText("open with…", p.ink, weight = FontWeight.Bold, size = 22.sp, letterSpacing = (-0.6).sp, lineHeight = 25.sp)
                    Spacer(Modifier.height(4.dp))
                    KText("$stamp · $mime · $name", p.muted, family = Mono, size = 10.5.sp, lineHeight = 14.sp, maxLines = 2)
                }
                Spacer(Modifier.width(10.dp))
                KernIconButton(Glyph.CLOSE, onDismiss, size = 32.dp, glyphSize = 13.dp)
            }
            SheetRow(Glyph.OPEN, "open in another app", "hand the bytes to any viewer or editor on the device") {
                onAction(SheetAction.OPEN)
            }
            SheetRow(Glyph.SHARE, "share", "send a copy through the system share sheet") {
                onAction(SheetAction.SHARE)
            }
            SheetRow(Glyph.SAVE, "save a copy", "write the file anywhere via the system picker") {
                onAction(SheetAction.SAVE)
            }
            SheetRow(Glyph.HASH, "copy sha-256", "fingerprint of the exact bytes") {
                onAction(SheetAction.COPY_HASH)
            }
        }
    }
}

@Composable
private fun SheetRow(glyph: Glyph, title: String, note: String, onClick: () -> Unit) {
    val p = LocalPalette.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val fg = if (pressed) p.paper else p.ink
    val sub = if (pressed) p.paper.copy(alpha = 0.72f) else p.muted
    Column(
        Modifier.fillMaxWidth()
            .background(if (pressed) p.ink else Color.Transparent)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
    ) {
        Rule(p.line)
        Row(Modifier.padding(horizontal = 18.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
            GlyphIcon(glyph, fg, Modifier.size(18.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                KText(title, fg, weight = FontWeight.SemiBold, size = 15.sp, lineHeight = 18.sp)
                Spacer(Modifier.height(2.dp))
                KText(note, sub, family = Mono, size = 10.sp, lineHeight = 13.sp)
            }
        }
    }
}

@Composable
fun ToastStack(toasts: List<Toast>, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        toasts.forEach { t ->
            key(t.id) {
                Box(
                    Modifier.widthIn(max = 460.dp)
                        .background(p.ink)
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    KText(t.text, p.paper, family = Mono, size = 11.5.sp, lineHeight = 16.sp, maxLines = 3)
                }
            }
        }
    }
}
