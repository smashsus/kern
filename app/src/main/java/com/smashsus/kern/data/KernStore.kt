package com.smashsus.kern.data

import com.smashsus.kern.core.Hex
import com.smashsus.kern.core.KernVm
import com.smashsus.kern.core.Mediator
import com.smashsus.kern.core.MediatorPrograms
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID

data class KernFile(
    val id: String,
    val name: String,
    val size: Long,
    val mime: String,
    val addedAt: Long,
    val hash: String,
    val chunkCount: Int,
)

data class Ledger(
    val fileCount: Int,
    val rawBytes: Long,
    val keptBytes: Long,
    val savedBytes: Long,
    val chunkCount: Int,
    val uniqueChunks: Int,
)

sealed interface ImportOutcome {
    data class Added(val file: KernFile, val newChunks: Int, val totalChunks: Int) : ImportOutcome
    data class Duplicate(val existingId: String) : ImportOutcome
    data object Cancelled : ImportOutcome
}

/**
 * The mediator's file store. Bytes are split into fixed 256 KiB chunks. Each chunk is
 * hashed by the VM's HASH program, packed by the VM's PACK program through kern's own
 * codec, stored once, and indexed by that hash. Duplicate chunks and duplicate files
 * cost zero extra bytes; unpacking a chunk runs the VM's UNPACK program.
 */
class KernStore(private val root: File, val vm: KernVm = KernVm()) {
    private val mediator = Mediator(vm)
    val chunkStore = ChunkStore(File(root, "chunks"), mediator)
    private val indexFile = File(root, "index.kern")
    private val setDir = File(root, "chunksets").apply { mkdirs() }
    private val files = ArrayList<KernFile>()
    private val chunkCache = HashMap<String, List<String>>()
    private val refs = HashMap<String, Int>()

    @Synchronized
    fun load(): List<KernFile> {
        files.clear()
        chunkCache.clear()
        refs.clear()
        if (indexFile.isFile) {
            indexFile.readLines().forEach { line ->
                if (line.isBlank()) return@forEach
                val file = parseLine(line) ?: return@forEach
                val set = readChunkSet(file.id) ?: return@forEach
                if (set.size != file.chunkCount) return@forEach
                files.add(file)
                chunkCache[file.id] = set
                for (h in set) refs[h] = (refs[h] ?: 0) + 1
            }
        }
        sortFiles()
        return files.toList()
    }

    @Synchronized
    fun snapshot(): List<KernFile> = files.toList()

    @Synchronized
    fun chunkHashes(id: String): List<String> = chunkCache[id] ?: emptyList()

    @Synchronized
    fun import(
        name: String,
        mime: String,
        input: InputStream,
        onProgress: (Long) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): ImportOutcome {
        val chunkHashes = ArrayList<String>()
        val fullDigest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(MediatorPrograms.CHUNK_SIZE)
        var total = 0L
        var newChunks = 0

        while (true) {
            if (isCancelled()) return ImportOutcome.Cancelled
            val n = readChunk(input, buf)
            if (n <= 0) break
            fullDigest.update(buf, 0, n)
            vm.writeBytes(MediatorPrograms.IN_ADDR, buf, 0, n)
            val digestHex = mediator.digestHex(MediatorPrograms.IN_ADDR, n)
            val put = chunkStore.put(digestHex, buf.copyOf(n))
            if (!put.existed) newChunks++
            chunkHashes.add(digestHex)
            total += n
            onProgress(total)
        }

        val fileHash = Hex.encode(fullDigest.digest())
        val duplicate = files.firstOrNull { it.name == name && it.hash == fileHash }
        if (duplicate != null) return ImportOutcome.Duplicate(duplicate.id)

        val id = UUID.randomUUID().toString().replace("-", "").take(16)
        val file = KernFile(id, name, total, mime, System.currentTimeMillis(), fileHash, chunkHashes.size)
        writeChunkSet(id, chunkHashes)
        chunkCache[id] = chunkHashes
        for (h in chunkHashes) refs[h] = (refs[h] ?: 0) + 1
        files.add(file)
        sortFiles()
        saveIndex()
        return ImportOutcome.Added(file, newChunks, chunkHashes.size)
    }

    @Synchronized
    fun ledger(): Ledger {
        var raw = 0L
        var occurrences = 0
        val seen = HashSet<String>()
        val entries = ArrayList<Pair<Int, Int>>()
        for (f in files) {
            raw += f.size
            val set = chunkCache[f.id] ?: continue
            for (h in set) {
                occurrences++
                if (seen.add(h)) {
                    val meta = chunkStore.meta(h) ?: continue
                    entries.add(meta.rawSize to meta.storedSize)
                }
            }
        }
        val totals = mediator.ledger(entries)
        return Ledger(
            fileCount = files.size,
            rawBytes = raw,
            keptBytes = totals.keptBytes,
            savedBytes = raw - totals.keptBytes,
            chunkCount = occurrences,
            uniqueChunks = entries.size,
        )
    }

    @Synchronized
    fun delete(id: String): Boolean {
        val file = files.firstOrNull { it.id == id } ?: return false
        val set = chunkCache.remove(id) ?: emptyList()
        for (h in set) {
            val left = (refs[h] ?: 1) - 1
            if (left <= 0) {
                refs.remove(h)
                chunkStore.delete(h)
            } else {
                refs[h] = left
            }
        }
        files.remove(file)
        File(setDir, id).delete()
        saveIndex()
        return true
    }

    @Synchronized
    fun readRange(id: String, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val set = chunkCache[id] ?: return ByteArray(0)
        for (h in set) {
            if (out.size() >= limit) break
            val data = chunkStore.get(h)
            val take = minOf(data.size, limit - out.size())
            out.write(data, 0, take)
        }
        return out.toByteArray()
    }

    @Synchronized
    fun exportTo(id: String, out: OutputStream) {
        val set = chunkCache[id] ?: throw IOException("unknown file $id")
        for (h in set) out.write(chunkStore.get(h))
        out.flush()
    }

    @Synchronized
    fun exportToFile(id: String, dir: File): File {
        val file = files.firstOrNull { it.id == id } ?: throw IOException("unknown file $id")
        dir.mkdirs()
        val target = File(dir, safeName(file.name))
        target.outputStream().use { exportTo(id, it) }
        return target
    }

    private fun safeName(name: String): String {
        val cleaned = name.map { ch ->
            if (ch.code < 0x20 || ch in "\\/:*?\"<>|") '_' else ch
        }.joinToString("").trim().trim('.')
        return cleaned.ifBlank { "file" }
    }

    private fun readChunk(input: InputStream, buf: ByteArray): Int {
        var off = 0
        while (off < buf.size) {
            val n = input.read(buf, off, buf.size - off)
            if (n < 0) break
            off += n
        }
        return off
    }

    private fun sortFiles() {
        files.sortWith(compareByDescending<KernFile> { it.addedAt }.thenByDescending { it.id })
    }

    private fun readChunkSet(id: String): List<String>? {
        val f = File(setDir, id)
        if (!f.isFile) return null
        return f.readLines().filter { it.isNotBlank() }
    }

    private fun writeChunkSet(id: String, hashes: List<String>) {
        val tmp = File(setDir, "$id.tmp")
        tmp.writeText(hashes.joinToString("\n"))
        val target = File(setDir, id)
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    private fun encodeLine(f: KernFile): String {
        val enc = Base64.getUrlEncoder().withoutPadding()
        return listOf(
            f.id,
            enc.encodeToString(f.name.toByteArray(Charsets.UTF_8)),
            f.size.toString(),
            enc.encodeToString(f.mime.toByteArray(Charsets.UTF_8)),
            f.addedAt.toString(),
            f.hash,
            f.chunkCount.toString(),
        ).joinToString("\t")
    }

    private fun parseLine(line: String): KernFile? {
        val p = line.split("\t")
        if (p.size != 7) return null
        return try {
            val dec = Base64.getUrlDecoder()
            KernFile(
                id = p[0],
                name = String(dec.decode(p[1]), Charsets.UTF_8),
                size = p[2].toLong(),
                mime = String(dec.decode(p[3]), Charsets.UTF_8),
                addedAt = p[4].toLong(),
                hash = p[5],
                chunkCount = p[6].toInt(),
            )
        } catch (e: Exception) {
            null
        }
    }

    private fun saveIndex() {
        root.mkdirs()
        val tmp = File(root, "index.kern.tmp")
        tmp.bufferedWriter().use { w ->
            for (f in files) {
                w.write(encodeLine(f))
                w.newLine()
            }
        }
        if (!tmp.renameTo(indexFile)) {
            tmp.copyTo(indexFile, overwrite = true)
            tmp.delete()
        }
    }
}
