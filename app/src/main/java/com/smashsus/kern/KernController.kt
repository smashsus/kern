package com.smashsus.kern

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.content.FileProvider
import com.smashsus.kern.data.FileKinds
import com.smashsus.kern.data.ImportOutcome
import com.smashsus.kern.data.KernFile
import com.smashsus.kern.data.KernStore
import com.smashsus.kern.data.Kind
import com.smashsus.kern.data.Ledger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

sealed interface Preview {
    data object None : Preview
    data object Loading : Preview
    data class Text(val text: String, val truncated: Boolean, val totalSize: Long) : Preview
    data class Image(val bitmap: Bitmap, val width: Int, val height: Int) : Preview
    data class Opaque(val stamp: String, val hex: String, val note: String) : Preview
}

data class ImportProgress(
    val index: Int,
    val total: Int,
    val name: String,
    val bytesDone: Long,
    val bytesTotal: Long,
)

data class Toast(val id: Long, val text: String)

data class KernState(
    val files: List<KernFile> = emptyList(),
    val ledger: Ledger = Ledger(0, 0, 0, 0, 0, 0),
    val importing: ImportProgress? = null,
    val selectedId: String? = null,
    val preview: Preview = Preview.None,
    val toasts: List<Toast> = emptyList(),
    val dark: Boolean = false,
)

/**
 * Holds the store and serializes every store operation on one background thread.
 * All UI state lives in [state].
 */
class KernController(context: Context) {
    companion object {
        const val TEXT_LIMIT = 400 * 1024
        const val IMAGE_LIMIT = 24 * 1024 * 1024
        const val HEX_PREVIEW_BYTES = 192
    }

    private val appContext = context.applicationContext
    private val dispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "kern-store").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val store = KernStore(File(appContext.filesDir, "kern"))
    private val prefs = appContext.getSharedPreferences("kern", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(KernState(dark = prefs.getBoolean("dark", false)))
    val state: StateFlow<KernState> = _state.asStateFlow()

    private var importJob: Job? = null
    private val previewToken = AtomicLong(0)
    private val toastSeq = AtomicLong(0)

    init {
        scope.launch {
            val files = store.load()
            val ledger = store.ledger()
            _state.update { it.copy(files = files, ledger = ledger) }
        }
    }

    fun toggleTheme() {
        val dark = !_state.value.dark
        prefs.edit().putBoolean("dark", dark).apply()
        _state.update { it.copy(dark = dark) }
    }

    fun toast(text: String) {
        val toast = Toast(toastSeq.incrementAndGet(), text)
        _state.update { it.copy(toasts = it.toasts + toast) }
        scope.launch {
            delay(2800)
            _state.update { s -> s.copy(toasts = s.toasts.filterNot { it.id == toast.id }) }
        }
    }

    fun importUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        if (importJob?.isActive == true) {
            toast("an import is already running")
            return
        }
        importJob = scope.launch {
            val job = coroutineContext[Job]
            val total = uris.size
            _state.update { it.copy(importing = ImportProgress(0, total, "", 0, -1)) }
            var added = 0
            var duplicates = 0
            var failed = 0

            for ((index, uri) in uris.withIndex()) {
                val meta = queryMeta(uri)
                _state.update { it.copy(importing = ImportProgress(index, total, meta.name, 0, meta.size)) }
                try {
                    val stream = appContext.contentResolver.openInputStream(uri)
                    if (stream == null) {
                        failed++
                        continue
                    }
                    stream.use { input ->
                        val outcome = store.import(
                            name = meta.name,
                            mime = meta.mime,
                            input = input,
                            onProgress = { done ->
                                _state.update { s ->
                                    val p = s.importing
                                    if (p != null) s.copy(importing = p.copy(bytesDone = done)) else s
                                }
                            },
                            isCancelled = { job?.isActive == false },
                        )
                        when (outcome) {
                            is ImportOutcome.Added -> added++
                            is ImportOutcome.Duplicate -> duplicates++
                            ImportOutcome.Cancelled -> Unit
                        }
                    }
                } catch (e: Exception) {
                    failed++
                    Log.w("kern", "import failed: ${meta.name}", e)
                }
            }

            val files = store.snapshot()
            val ledger = store.ledger()
            val selected = _state.value.selectedId?.takeIf { id -> files.any { it.id == id } }
            _state.update {
                it.copy(
                    files = files,
                    ledger = ledger,
                    importing = null,
                    selectedId = selected,
                    preview = if (selected == null) Preview.None else it.preview,
                )
            }
            val parts = ArrayList<String>()
            if (added > 0) parts.add("$added added")
            if (duplicates > 0) parts.add("$duplicates duplicate${if (duplicates == 1) "" else "s"} skipped")
            if (failed > 0) parts.add("$failed failed")
            if (parts.isEmpty()) parts.add("nothing imported")
            if (ledger.savedBytes > 0) parts.add("${FileKinds.formatBytes(ledger.savedBytes)} saved")
            toast(parts.joinToString(" · "))
        }
    }

    fun select(id: String?) {
        val file = _state.value.files.firstOrNull { it.id == id }
        val token = previewToken.incrementAndGet()
        if (file == null) {
            _state.update { it.copy(selectedId = null, preview = Preview.None) }
            return
        }
        _state.update { it.copy(selectedId = id, preview = Preview.Loading) }
        scope.launch {
            val preview = try {
                buildPreview(file)
            } catch (e: Exception) {
                Log.w("kern", "preview failed: ${file.name}", e)
                Preview.Opaque(FileKinds.stampOf(file.name), "", "preview failed: ${e.message ?: "unknown error"}")
            }
            if (previewToken.get() == token) {
                _state.update { it.copy(preview = preview) }
            }
        }
    }

    fun deleteFile(file: KernFile) {
        scope.launch {
            val removed = store.delete(file.id)
            val files = store.snapshot()
            val ledger = store.ledger()
            _state.update { s ->
                s.copy(
                    files = files,
                    ledger = ledger,
                    selectedId = if (s.selectedId == file.id) null else s.selectedId,
                    preview = if (s.selectedId == file.id) Preview.None else s.preview,
                )
            }
            if (removed) toast("removed ${file.name}")
        }
    }

    fun openExternally(file: KernFile) {
        scope.launch {
            val target = prepareExport(file) ?: return@launch
            val uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.files", target)
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, file.mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            intent.clipData = android.content.ClipData.newRawUri(file.name, uri)
            try {
                appContext.startActivity(intent)
            } catch (e: Exception) {
                toast("no app opens ${file.mime}")
            }
        }
    }

    fun shareFile(file: KernFile) {
        scope.launch {
            val target = prepareExport(file) ?: return@launch
            val uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.files", target)
            val send = Intent(Intent.ACTION_SEND)
                .setType(file.mime)
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            send.clipData = android.content.ClipData.newRawUri(file.name, uri)
            val chooser = Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                appContext.startActivity(chooser)
            } catch (e: Exception) {
                toast("nothing to share with")
            }
        }
    }

    fun saveCopy(file: KernFile, target: Uri) {
        scope.launch {
            try {
                val out = appContext.contentResolver.openOutputStream(target)
                if (out == null) {
                    toast("could not open destination")
                    return@launch
                }
                out.use { store.exportTo(file.id, it) }
                toast("saved ${file.name}")
            } catch (e: Exception) {
                Log.w("kern", "save failed: ${file.name}", e)
                toast("save failed: ${e.message ?: "unknown error"}")
            }
        }
    }

    private fun prepareExport(file: KernFile): File? {
        return try {
            store.exportToFile(file.id, File(appContext.cacheDir, "share"))
        } catch (e: Exception) {
            Log.w("kern", "export failed: ${file.name}", e)
            toast("could not stage ${file.name}")
            null
        }
    }

    private fun buildPreview(file: KernFile): Preview {
        val ext = FileKinds.extOf(file.name)
        val kind = FileKinds.kindOf(ext)

        if (kind == Kind.TEXT) {
            val bytes = store.readRange(file.id, TEXT_LIMIT + 1)
            val truncated = bytes.size > TEXT_LIMIT || file.size > TEXT_LIMIT
            val shown = if (bytes.size > TEXT_LIMIT) bytes.copyOf(TEXT_LIMIT) else bytes
            return Preview.Text(String(shown, Charsets.UTF_8), truncated, file.size)
        }

        if (kind == Kind.IMAGE && ext != "svg" && file.size <= IMAGE_LIMIT) {
            val bytes = store.readRange(file.id, IMAGE_LIMIT)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= 1600 && bounds.outHeight / (sample * 2) >= 1600) sample *= 2
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                if (bitmap != null) return Preview.Image(bitmap, bitmap.width, bitmap.height)
            }
            return Preview.Opaque(
                FileKinds.stampOf(file.name),
                hexDump(store.readRange(file.id, 96)),
                "image could not be decoded on this device",
            )
        }

        val head = store.readRange(file.id, HEX_PREVIEW_BYTES)
        val note = when (kind) {
            Kind.IMAGE -> "image is too large or uses a codec the decoder does not know"
            Kind.VIDEO -> "video stays in the kernel; hand it to a player"
            Kind.AUDIO -> "audio stays in the kernel; hand it to a player"
            Kind.PDF -> "pdf is stored as-is; open it in a reader"
            Kind.ARCHIVE -> "archive is stored as-is; export it to unpack"
            Kind.OFFICE -> "office document is stored as-is; open it in an editor"
            Kind.TEXT -> "text could not be previewed"
            Kind.OTHER -> if (ext.isEmpty()) "no extension, no inline preview" else "no inline preview for .$ext"
        }
        return Preview.Opaque(FileKinds.stampOf(file.name), hexDump(head), note)
    }

    private fun hexDump(bytes: ByteArray): String {
        if (bytes.isEmpty()) return "(empty file)"
        val sb = StringBuilder()
        var off = 0
        while (off < bytes.size) {
            val lineLen = minOf(16, bytes.size - off)
            sb.append(String.format("%08x  ", off))
            for (i in 0 until 16) {
                if (i < lineLen) sb.append(String.format("%02x ", bytes[off + i].toInt() and 0xFF)) else sb.append("   ")
                if (i == 7) sb.append(' ')
            }
            sb.append(' ')
            for (i in 0 until lineLen) {
                val c = bytes[off + i].toInt() and 0xFF
                sb.append(if (c in 0x20..0x7E) c.toChar() else '.')
            }
            if (off + 16 < bytes.size) sb.append('\n')
            off += 16
        }
        return sb.toString()
    }

    private data class FileMeta(val name: String, val size: Long, val mime: String)

    private fun queryMeta(uri: Uri): FileMeta {
        var name = "file"
        var size = -1L
        try {
            appContext.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null, null, null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val ni = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (ni >= 0 && !cursor.isNull(ni)) {
                        cursor.getString(ni)?.takeIf { it.isNotBlank() }?.let { name = it }
                    }
                    val si = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (si >= 0 && !cursor.isNull(si)) size = cursor.getLong(si)
                }
            }
        } catch (e: Exception) {
            Log.w("kern", "metadata query failed: $uri", e)
        }
        val mime = appContext.contentResolver.getType(uri)?.takeIf { it.isNotBlank() }
            ?: FileKinds.mimeFor(name)
        return FileMeta(name, size, mime)
    }
}
