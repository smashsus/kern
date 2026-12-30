package com.smashsus.kern.data

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Content-addressed chunk store on disk. Each chunk file is
 * [flag:1][rawSize:4 big-endian][payload]. Payload is deflate-compressed when that is smaller.
 */
class ChunkStore(private val dir: File) {
    companion object {
        const val FLAG_RAW = 0
        const val FLAG_DEFLATE = 1
        const val HEADER_SIZE = 5

        fun intToBytes(v: Int): ByteArray = byteArrayOf(
            (v ushr 24).toByte(),
            (v ushr 16).toByte(),
            (v ushr 8).toByte(),
            v.toByte()
        )

        fun bytesToInt(b: ByteArray, at: Int): Int =
            ((b[at].toInt() and 0xFF) shl 24) or
                ((b[at + 1].toInt() and 0xFF) shl 16) or
                ((b[at + 2].toInt() and 0xFF) shl 8) or
                (b[at + 3].toInt() and 0xFF)
    }

    data class PutResult(val storedSize: Int, val existed: Boolean, val encoding: Int)
    data class Meta(val rawSize: Int, val storedSize: Int, val encoding: Int)

    init {
        dir.mkdirs()
    }

    fun fileFor(hash: String): File = File(dir, hash.substring(0, 2) + File.separator + hash)

    fun exists(hash: String): Boolean = fileFor(hash).isFile

    fun meta(hash: String): Meta? {
        val f = fileFor(hash)
        if (!f.isFile) return null
        val header = ByteArray(HEADER_SIZE)
        try {
            f.inputStream().use { ins ->
                var off = 0
                while (off < HEADER_SIZE) {
                    val n = ins.read(header, off, HEADER_SIZE - off)
                    if (n <= 0) return null
                    off += n
                }
            }
        } catch (e: IOException) {
            return null
        }
        val raw = bytesToInt(header, 1)
        return Meta(raw, f.length().toInt(), header[0].toInt() and 0xFF)
    }

    fun put(hash: String, data: ByteArray): PutResult {
        val f = fileFor(hash)
        if (f.isFile) {
            val encoding = try {
                f.inputStream().use { it.read() }
            } catch (e: IOException) {
                -1
            }
            return PutResult(f.length().toInt(), true, encoding)
        }

        val deflated = deflate(data)
        val useDeflate = deflated.size < data.size
        val payload = if (useDeflate) deflated else data
        val flag = if (useDeflate) FLAG_DEFLATE else FLAG_RAW

        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, "$hash.tmp")
        tmp.outputStream().use { out ->
            out.write(flag)
            out.write(intToBytes(data.size))
            out.write(payload)
        }
        if (!tmp.renameTo(f)) {
            tmp.delete()
            if (!f.isFile) throw IOException("cannot store chunk $hash")
        }
        return PutResult(HEADER_SIZE + payload.size, false, flag)
    }

    fun get(hash: String): ByteArray {
        val f = fileFor(hash)
        if (!f.isFile) throw IOException("missing chunk $hash")
        val raw = f.readBytes()
        if (raw.size < HEADER_SIZE) throw IOException("corrupt chunk $hash")
        val flag = raw[0].toInt() and 0xFF
        val rawSize = bytesToInt(raw, 1)
        val payload = raw.copyOfRange(HEADER_SIZE, raw.size)
        return when (flag) {
            FLAG_RAW -> {
                if (payload.size != rawSize) throw IOException("corrupt raw chunk $hash")
                payload
            }
            FLAG_DEFLATE -> inflate(payload, rawSize)
            else -> throw IOException("unknown chunk encoding $flag")
        }
    }

    fun delete(hash: String): Boolean = fileFor(hash).delete()

    fun totalStoredBytes(): Long {
        if (!dir.isDirectory) return 0
        var total = 0L
        dir.walkTopDown().forEach { f ->
            if (f.isFile && f.name.length == 64) total += f.length()
        }
        return total
    }

    private fun deflate(data: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION)
        try {
            deflater.setInput(data)
            deflater.finish()
            val out = ByteArrayOutputStream(data.size / 2 + 64)
            val buf = ByteArray(16 * 1024)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                if (n > 0) out.write(buf, 0, n) else if (deflater.needsInput()) break
            }
            return out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun inflate(payload: ByteArray, rawSize: Int): ByteArray {
        val inflater = Inflater()
        try {
            inflater.setInput(payload)
            val out = ByteArray(rawSize)
            var off = 0
            while (off < rawSize && !inflater.finished()) {
                val n = inflater.inflate(out, off, rawSize - off)
                if (n == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                } else {
                    off += n
                }
            }
            if (off != rawSize) throw IOException("inflated chunk size mismatch: $off != $rawSize")
            return out
        } finally {
            inflater.end()
        }
    }
}
