package com.smashsus.kern.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color as AndroidColor
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smashsus.kern.KernController
import com.smashsus.kern.KernState
import com.smashsus.kern.Preview
import com.smashsus.kern.data.FileKinds
import com.smashsus.kern.data.KernFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun KernScreen(controller: KernController) {
    val state by controller.state.collectAsState()
    val context = LocalContext.current
    val activity = context as? ComponentActivity
    val dark = state.dark

    DisposableEffect(dark) {
        val transparent = AndroidColor.TRANSPARENT
        activity?.enableEdgeToEdge(
            statusBarStyle = if (dark) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent),
            navigationBarStyle = if (dark) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent),
        )
        onDispose { }
    }

    KernTheme(dark) {
        val p = LocalPalette.current
        BoxWithConstraints(Modifier.fillMaxSize().background(p.paper)) {
            val compact = maxWidth < 720.dp
            var sheetFile by remember { mutableStateOf<KernFile?>(null) }
            var pendingSave by remember { mutableStateOf<KernFile?>(null) }

            val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
                if (uris.isNotEmpty()) controller.importUris(uris)
            }
            val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
                val file = pendingSave
                pendingSave = null
                if (uri != null && file != null) controller.saveCopy(file, uri)
            }

            val openWith: (KernFile) -> Unit = { file ->
                controller.select(file.id)
                sheetFile = file
            }

            BackHandler(enabled = sheetFile != null) { sheetFile = null }
            BackHandler(enabled = sheetFile == null && compact && state.selectedId != null) {
                controller.select(null)
            }

            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val copyHash: (KernFile) -> Unit = { file ->
                clipboard?.setPrimaryClip(ClipData.newPlainText("sha-256", file.hash))
                controller.toast("sha-256 copied")
            }
            val launchPicker = { picker.launch(arrayOf("*/*")) }

            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                TopBar(
                    state = state,
                    compact = compact,
                    onImport = launchPicker,
                    onToggleTheme = { controller.toggleTheme() },
                )

                val selected = state.files.firstOrNull { it.id == state.selectedId }
                when {
                    state.files.isEmpty() -> EmptyState(compact, onImport = launchPicker, modifier = Modifier.weight(1f))

                    compact && selected != null -> Reader(
                        file = selected,
                        preview = state.preview,
                        compact = true,
                        onBack = { controller.select(null) },
                        onMore = { openWith(selected) },
                        onDelete = { controller.deleteFile(selected) },
                        onCopyHash = { copyHash(selected) },
                        modifier = Modifier.weight(1f),
                    )

                    compact -> FileList(
                        files = state.files,
                        selectedId = state.selectedId,
                        compact = true,
                        onSelect = { controller.select(it.id) },
                        onMore = openWith,
                        modifier = Modifier.weight(1f),
                    )

                    else -> Row(Modifier.weight(1f)) {
                        FileList(
                            files = state.files,
                            selectedId = state.selectedId,
                            compact = false,
                            onSelect = { controller.select(it.id) },
                            onMore = openWith,
                            modifier = Modifier.width(372.dp).fillMaxHeight(),
                        )
                        Box(Modifier.width(1.dp).fillMaxHeight().background(p.ink))
                        if (selected != null) {
                            Reader(
                                file = selected,
                                preview = state.preview,
                                compact = false,
                                onBack = {},
                                onMore = { openWith(selected) },
                                onDelete = { controller.deleteFile(selected) },
                                onCopyHash = { copyHash(selected) },
                                modifier = Modifier.weight(1f),
                            )
                        } else {
                            ReaderIdle(Modifier.weight(1f))
                        }
                    }
                }
            }

            val importing = state.importing
            if (importing != null) ImportOverlay(importing)

            sheetFile?.let { file ->
                OpenWithSheet(
                    stamp = FileKinds.stampOf(file.name),
                    name = file.name,
                    mime = file.mime,
                    compact = compact,
                    onDismiss = { sheetFile = null },
                    onAction = { action ->
                        sheetFile = null
                        when (action) {
                            SheetAction.OPEN -> controller.openExternally(file)
                            SheetAction.SHARE -> controller.shareFile(file)
                            SheetAction.SAVE -> {
                                pendingSave = file
                                saver.launch(file.name)
                            }
                            SheetAction.COPY_HASH -> copyHash(file)
                        }
                    },
                )
            }

            ToastStack(
                toasts = state.toasts,
                modifier = Modifier.align(Alignment.BottomStart).navigationBarsPadding().padding(14.dp),
            )
        }
    }
}

@Composable
private fun TopBar(
    state: KernState,
    compact: Boolean,
    onImport: () -> Unit,
    onToggleTheme: () -> Unit,
) {
    val p = LocalPalette.current
    val ledger = state.ledger
    val pct = if (ledger.rawBytes > 0L) ledger.savedBytes * 100L / ledger.rawBytes else 0L
    val filesLabel = if (state.files.size == 1) "1 file" else "${state.files.size} files"
    val text = when {
        state.files.isEmpty() -> "empty kernel"
        compact -> "$filesLabel · $pct% saved · ${FileKinds.formatBytes(ledger.savedBytes)}"
        else -> "$filesLabel · ${FileKinds.formatBytes(ledger.rawBytes)} in · " +
            "${FileKinds.formatBytes(ledger.keptBytes)} kept · ${FileKinds.formatBytes(ledger.savedBytes)} saved ($pct%)"
    }
    Column(Modifier.fillMaxWidth().background(p.paper)) {
        Row(
            Modifier.fillMaxWidth().height(62.dp).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                KText(
                    "kern",
                    p.ink,
                    weight = FontWeight.ExtraBold,
                    size = 25.sp,
                    letterSpacing = (-1.4).sp,
                    lineHeight = 26.sp,
                    maxLines = 1,
                )
                Box(Modifier.padding(start = 3.dp, bottom = 4.dp).size(6.dp).background(p.ink))
            }
            Spacer(Modifier.width(18.dp))
            KText(
                text,
                p.muted,
                Modifier.weight(1f),
                family = Mono,
                size = 11.sp,
                lineHeight = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                KernIconButton(Glyph.CONTRAST, onToggleTheme, size = 38.dp)
                KernButton("import", onImport)
            }
        }
        Rule(p.ink)
    }
}

@Composable
private fun EmptyState(compact: Boolean, onImport: () -> Unit, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    LazyColumn(
        modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        contentPadding = PaddingValues(horizontal = if (compact) 22.dp else 44.dp, vertical = 24.dp),
    ) {
        item {
            Column {
                KText(
                    "drop files\ninto the\nkernel.",
                    p.ink,
                    weight = FontWeight.Bold,
                    size = if (compact) 54.sp else 86.sp,
                    lineHeight = if (compact) 50.sp else 78.sp,
                    letterSpacing = if (compact) (-2.4).sp else (-4.sp),
                )
                Spacer(Modifier.height(24.dp))
                KText(
                    "kern is the mediator between you and your bytes. every file lands in a 1 GB " +
                        "sandboxed vm, split into content-addressed chunks: duplicates collapse, " +
                        "the kernel codec packs the rest, nothing leaves the device.",
                    p.ink.copy(alpha = 0.78f),
                    size = 16.sp,
                    lineHeight = 23.sp,
                    modifier = Modifier.widthIn(max = 540.dp),
                )
                Spacer(Modifier.height(28.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    KernButton("import files", onImport, solid = true, large = true)
                    Spacer(Modifier.width(16.dp))
                    KText(
                        "or share files to kern from any app",
                        p.muted,
                        family = Mono,
                        size = 10.5.sp,
                        lineHeight = 14.sp,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
            }
        }
    }
}

@Composable
private fun FileList(
    files: List<KernFile>,
    selectedId: String?,
    compact: Boolean,
    onSelect: (KernFile) -> Unit,
    onMore: (KernFile) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    LazyColumn(modifier.background(p.paper)) {
        items(files, key = { it.id }) { file ->
            val selected = file.id == selectedId
            val fg = if (selected) p.paper else p.ink
            val sub = if (selected) p.paper.copy(alpha = 0.72f) else p.muted
            Column(Modifier.fillMaxWidth().background(if (selected) p.ink else p.paper)) {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                    Row(
                        Modifier.weight(1f)
                            .tap { onSelect(file) }
                            .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(38.dp).border(1.dp, fg),
                            contentAlignment = Alignment.Center,
                        ) {
                            KText(
                                FileKinds.stampOf(file.name),
                                fg,
                                family = Mono,
                                weight = FontWeight.Medium,
                                size = 10.sp,
                                letterSpacing = 0.2.sp,
                                maxLines = 1,
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            KText(
                                file.name,
                                fg,
                                weight = FontWeight.Medium,
                                size = 15.sp,
                                lineHeight = 19.sp,
                                letterSpacing = (-0.15).sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(3.dp))
                            KText(
                                "${FileKinds.formatBytes(file.size)} · ${file.mime}",
                                sub,
                                family = Mono,
                                size = 10.5.sp,
                                lineHeight = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Box(
                        Modifier.fillMaxHeight()
                            .tap { onMore(file) }
                            .padding(horizontal = if (compact) 15.dp else 14.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (compact) {
                            GlyphIcon(Glyph.MORE, sub, Modifier.size(16.dp))
                        } else {
                            KText("open with…", sub, family = Mono, size = 10.sp, maxLines = 1)
                        }
                    }
                }
                Rule(p.line)
            }
        }
    }
}

@Composable
private fun ReaderIdle(modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(92.dp).border(1.dp, p.line), contentAlignment = Alignment.Center) {
                KText("kern", p.muted, weight = FontWeight.Bold, size = 20.sp, letterSpacing = (-0.8).sp)
            }
            Spacer(Modifier.height(16.dp))
            KText("select a file to inspect", p.muted, family = Mono, size = 11.sp)
        }
    }
}

@Composable
private fun Reader(
    file: KernFile,
    preview: Preview,
    compact: Boolean,
    onBack: () -> Unit,
    onMore: () -> Unit,
    onDelete: () -> Unit,
    onCopyHash: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    Column(
        modifier.fillMaxSize().background(p.paper)
            .padding(horizontal = if (compact) 14.dp else 22.dp, vertical = if (compact) 12.dp else 18.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            if (compact) {
                KernIconButton(Glyph.BACK, onBack, size = 38.dp)
                Spacer(Modifier.width(10.dp))
            }
            Column(Modifier.weight(1f)) {
                KText(
                    file.name,
                    p.ink,
                    weight = FontWeight.SemiBold,
                    size = if (compact) 21.sp else 25.sp,
                    lineHeight = if (compact) 24.sp else 28.sp,
                    letterSpacing = (-0.6).sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                KText(
                    "${FileKinds.formatBytes(file.size)} · ${file.mime} · ${dateLabel(file.addedAt)}",
                    p.muted,
                    family = Mono,
                    size = 10.5.sp,
                    lineHeight = 14.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(10.dp))
            if (compact) {
                KernIconButton(Glyph.TRASH, onDelete, size = 38.dp)
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    KernButton("open with…", onMore, solid = true)
                    KernIconButton(Glyph.TRASH, onDelete)
                }
            }
        }
        if (compact) {
            Spacer(Modifier.height(10.dp))
            KernButton("open with…", onMore, solid = true, modifier = Modifier.fillMaxWidth())
        }
        Spacer(Modifier.height(14.dp))
        Box(
            Modifier.weight(1f).fillMaxWidth()
                .border(1.dp, p.ink)
                .background(p.stage)
                .clipToBounds()
        ) {
            Stage(file, preview, compact, onOpenWith = onMore)
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            KText("sha-256", p.muted, family = Mono, size = 10.5.sp)
            Spacer(Modifier.width(10.dp))
            KText(
                file.hash,
                p.ink,
                Modifier.weight(1f),
                family = Mono,
                size = 10.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(8.dp))
            KText(
                "copy",
                p.ink,
                Modifier.tap(onClick = onCopyHash).padding(vertical = 6.dp),
                family = Mono,
                weight = FontWeight.Medium,
                size = 10.5.sp,
                decoration = androidx.compose.ui.text.style.TextDecoration.Underline,
            )
        }
    }
}

@Composable
private fun Stage(file: KernFile, preview: Preview, compact: Boolean, onOpenWith: () -> Unit) {
    val p = LocalPalette.current
    when (preview) {
        Preview.None, Preview.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            KText(
                if (preview == Preview.Loading) "reading…" else "…",
                p.muted,
                family = Mono,
                size = 11.sp,
            )
        }

        is Preview.Text -> Column(Modifier.fillMaxSize()) {
            if (preview.truncated) {
                Column(Modifier.fillMaxWidth().background(p.paper)) {
                    KText(
                        "showing first ${FileKinds.formatBytes(KernController.TEXT_LIMIT.toLong())} of " +
                            FileKinds.formatBytes(preview.totalSize),
                        p.muted,
                        Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        family = Mono,
                        size = 10.5.sp,
                    )
                    Rule(p.line)
                }
            }
            SelectionContainer(Modifier.weight(1f).fillMaxWidth().background(p.paper)) {
                val scroll = rememberScrollState()
                KText(
                    preview.text,
                    p.ink,
                    Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 16.dp, vertical = 14.dp),
                    family = Mono,
                    size = 12.sp,
                    lineHeight = 20.sp,
                )
            }
        }

        is Preview.Image -> Box(Modifier.fillMaxSize().padding(12.dp), contentAlignment = Alignment.Center) {
            Image(
                bitmap = preview.bitmap.asImageBitmap(),
                contentDescription = file.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }

        is Preview.Opaque -> OpaqueView(preview, compact, onOpenWith)
    }
}

@Composable
private fun OpaqueView(preview: Preview.Opaque, compact: Boolean, onOpenWith: () -> Unit) {
    val p = LocalPalette.current
    val scroll = rememberScrollState()
    Column(
        Modifier.fillMaxSize().verticalScroll(scroll).padding(if (compact) 18.dp else 26.dp)
    ) {
        Box(Modifier.size(64.dp).border(1.dp, p.ink), contentAlignment = Alignment.Center) {
            KText(
                preview.stamp,
                p.ink,
                family = Mono,
                weight = FontWeight.Medium,
                size = 11.sp,
                letterSpacing = 0.4.sp,
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(14.dp))
        KText(
            "no inline preview",
            p.ink,
            weight = FontWeight.Bold,
            size = 24.sp,
            letterSpacing = (-0.6).sp,
            lineHeight = 27.sp,
        )
        Spacer(Modifier.height(6.dp))
        KText(preview.note, p.muted, size = 14.sp, lineHeight = 20.sp, modifier = Modifier.widthIn(max = 420.dp))
        Spacer(Modifier.height(14.dp))
        KernButton("open with…", onOpenWith, solid = true)
        Spacer(Modifier.height(20.dp))
        KText("first bytes", p.muted, family = Mono, size = 10.5.sp)
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier.fillMaxWidth().border(1.dp, p.line).background(p.paper)
                .horizontalScroll(rememberScrollState()).padding(12.dp)
        ) {
            KText(preview.hex, p.ink, family = Mono, size = 10.5.sp, lineHeight = 16.sp)
        }
    }
}

private fun dateLabel(epochMs: Long): String {
    return SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(epochMs))
}
