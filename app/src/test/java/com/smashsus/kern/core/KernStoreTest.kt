package com.smashsus.kern.core

import com.smashsus.kern.data.ChunkStore
import com.smashsus.kern.data.ImportOutcome
import com.smashsus.kern.data.KernStore
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Random

class KernStoreTest {
    private fun tempRoot(): File =
        Files.createTempDirectory("kern-test").toFile().also { it.deleteOnExit() }

    private fun sha256(bytes: ByteArray): String =
        Hex.encode(MessageDigest.getInstance("SHA-256").digest(bytes))

    private fun added(store: KernStore, name: String, bytes: ByteArray): ImportOutcome.Added {
        val outcome = store.import(name, "application/octet-stream", ByteArrayInputStream(bytes))
        assertTrue("expected Added, got $outcome", outcome is ImportOutcome.Added)
        return outcome as ImportOutcome.Added
    }

    @Test
    fun importSplitsChunksHashesAndShrinks() {
        val store = KernStore(tempRoot())
        val bytes = "hello kern ".repeat(40_000).toByteArray()
        val progress = ArrayList<Long>()
        val outcome = store.import(
            "notes.txt",
            "text/plain",
            ByteArrayInputStream(bytes),
            onProgress = { progress.add(it) },
        )
        assertTrue(outcome is ImportOutcome.Added)
        val result = outcome as ImportOutcome.Added
        val file = result.file
        assertEquals("notes.txt", file.name)
        assertEquals(bytes.size.toLong(), file.size)
        assertEquals(sha256(bytes), file.hash)
        assertEquals(2, file.chunkCount)
        assertEquals(2, result.newChunks)
        assertTrue(progress.isNotEmpty())
        assertEquals(bytes.size.toLong(), progress.last())

        val ledger = store.ledger()
        assertEquals(1, ledger.fileCount)
        assertEquals(bytes.size.toLong(), ledger.rawBytes)
        assertEquals(2, ledger.uniqueChunks)
        assertEquals(2, ledger.chunkCount)
        assertTrue("kern codec must shrink repeated text: kept=${ledger.keptBytes}", ledger.keptBytes < bytes.size / 4)
        assertEquals(ledger.rawBytes - ledger.keptBytes, ledger.savedBytes)
        assertTrue(
            "expected at least 60% saved, got ${ledger.savedBytes}/${ledger.rawBytes}",
            ledger.savedBytes * 100 >= ledger.rawBytes * 60,
        )

        val firstMeta = store.chunkStore.meta(store.chunkHashes(file.id).first())
        assertNotNull(firstMeta)
        assertEquals(ChunkStore.FLAG_KERN, firstMeta!!.encoding)
        assertTrue(firstMeta.storedSize < firstMeta.rawSize)

        assertArrayEquals(bytes, store.readRange(file.id, bytes.size + 10))
    }

    @Test
    fun duplicateContentUnderNewNameCostsNoNewBytes() {
        val store = KernStore(tempRoot())
        val bytes = "abc123".repeat(100_000).toByteArray()
        val first = added(store, "one.bin", bytes)
        val afterFirst = store.ledger()

        val second = added(store, "two.bin", bytes)
        val afterSecond = store.ledger()
        assertEquals(2, afterSecond.fileCount)
        assertEquals(bytes.size.toLong() * 2, afterSecond.rawBytes)
        assertEquals(afterFirst.keptBytes, afterSecond.keptBytes)
        assertEquals(afterSecond.rawBytes - afterFirst.keptBytes, afterSecond.savedBytes)
        assertEquals(3, afterSecond.uniqueChunks)
        assertEquals(6, afterSecond.chunkCount)
        assertTrue(first.file.id != second.file.id)

        val duplicate = store.import("two.bin", "application/octet-stream", ByteArrayInputStream(bytes))
        assertTrue(duplicate is ImportOutcome.Duplicate)
        assertEquals(second.file.id, (duplicate as ImportOutcome.Duplicate).existingId)
        assertEquals(2, store.snapshot().size)
    }

    @Test
    fun sharedLeadingChunkIsStoredOnce() {
        val store = KernStore(tempRoot())
        val random = Random(42)
        val first = ByteArray(MediatorPrograms.CHUNK_SIZE).also { random.nextBytes(it) }
        val aTail = ByteArray(1_000).also { random.nextBytes(it) }
        val bTail = ByteArray(2_000).also { random.nextBytes(it) }
        val a = first + aTail
        val b = first + bTail

        added(store, "a.bin", a)
        added(store, "b.bin", b)
        val ledger = store.ledger()
        assertEquals(2, ledger.fileCount)
        assertEquals(3, ledger.uniqueChunks)
        assertEquals(4, ledger.chunkCount)
        assertEquals(a.size.toLong() + b.size, ledger.rawBytes)
        // one 256 KiB chunk + two small tails, each with a 5-byte chunk header
        assertEquals((first.size + 5L) + (aTail.size + 5L) + (bTail.size + 5L), ledger.keptBytes)
        assertTrue(ledger.savedBytes >= MediatorPrograms.CHUNK_SIZE - 20)
        assertArrayEquals(b, store.readRange(store.snapshot().first { it.name == "b.bin" }.id, b.size + 5))
    }

    @Test
    fun incompressibleChunkIsStoredRaw() {
        val store = KernStore(tempRoot())
        val bytes = ByteArray(1_000).also { Random(7).nextBytes(it) }
        val file = added(store, "noise.bin", bytes).file
        val hash = store.chunkHashes(file.id).single()
        val meta = store.chunkStore.meta(hash)
        assertNotNull(meta)
        assertEquals(ChunkStore.FLAG_RAW, meta!!.encoding)
        assertEquals(bytes.size, meta.rawSize)
        assertEquals(bytes.size + ChunkStore.HEADER_SIZE, meta.storedSize)
        assertArrayEquals(bytes, store.chunkStore.get(hash))
    }

    @Test
    fun emptyFileRoundTrips() {
        val store = KernStore(tempRoot())
        val file = added(store, "empty.txt", ByteArray(0)).file
        assertEquals(0L, file.size)
        assertEquals(0, file.chunkCount)
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", file.hash)
        val ledger = store.ledger()
        assertEquals(1, ledger.fileCount)
        assertEquals(0L, ledger.rawBytes)
        assertEquals(0L, ledger.keptBytes)
        assertEquals(0, ledger.uniqueChunks)
        assertEquals(0, store.readRange(file.id, 100).size)
        val out = ByteArrayOutputStream()
        store.exportTo(file.id, out)
        assertEquals(0, out.size())
    }

    @Test
    fun deleteReleasesChunksOnlyWhenLastReferenceGoes() {
        val root = tempRoot()
        val store = KernStore(root)
        val bytes = "kern".repeat(200_000).toByteArray()
        val first = added(store, "one.txt", bytes).file
        val second = added(store, "two.txt", bytes).file

        assertTrue(store.delete(first.id))
        val afterFirstDelete = store.ledger()
        assertEquals(1, afterFirstDelete.fileCount)
        // three identical full chunks plus one shorter tail chunk: intra-file dedup leaves 2 unique chunks
        assertEquals(2, afterFirstDelete.uniqueChunks)
        assertTrue(store.chunkStore.totalStoredBytes() > 0)

        val reopened = KernStore(root)
        val loaded = reopened.load()
        assertEquals(1, loaded.size)
        assertEquals("two.txt", loaded[0].name)
        assertEquals(bytes.size.toLong(), loaded[0].size)
        assertArrayEquals(bytes, reopened.readRange(loaded[0].id, bytes.size + 1))

        assertTrue(reopened.delete(second.id))
        assertEquals(0, reopened.ledger().uniqueChunks)
        assertEquals(0L, reopened.chunkStore.totalStoredBytes())
        assertTrue(reopened.load().isEmpty())
    }

    @Test
    fun exportWritesExactBytesAndReloadKeepsOrder() {
        val root = tempRoot()
        val store = KernStore(root)
        val a = ByteArray(300_000).also { Random(1).nextBytes(it) }
        val b = "second".toByteArray()
        val first = added(store, "a.bin", a).file
        Thread.sleep(5)
        val second = added(store, "second.txt", b).file

        val out = ByteArrayOutputStream()
        store.exportTo(first.id, out)
        assertArrayEquals(a, out.toByteArray())

        val exportedDir = File(root, "exported")
        val exported = store.exportToFile(second.id, exportedDir)
        assertArrayEquals(b, exported.readBytes())

        val reopened = KernStore(root)
        val loaded = reopened.load()
        assertEquals(listOf(second.id, first.id), loaded.map { it.id })
        assertEquals(sha256(a), loaded[1].hash)
    }

    @Test
    fun cancellationStopsImportBeforeAnyChunkIsCommitted() {
        val store = KernStore(tempRoot())
        val outcome = store.import(
            "cancel.bin",
            "application/octet-stream",
            ByteArrayInputStream(ByteArray(1000)),
            isCancelled = { true },
        )
        assertTrue(outcome is ImportOutcome.Cancelled)
        assertEquals(0, store.snapshot().size)
        assertEquals(0L, store.chunkStore.totalStoredBytes())
    }

    @Test
    fun legacyDeflatedChunksRemainReadable() {
        val store = KernStore(tempRoot())
        val bytes = "legacy v0.1.0 chunk ".repeat(5000).toByteArray()
        val hash = sha256(bytes)
        val deflater = java.util.zip.Deflater()
        val deflated = ByteArrayOutputStream().also { out ->
            deflater.setInput(bytes)
            deflater.finish()
            val buf = ByteArray(4096)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                if (n > 0) out.write(buf, 0, n)
            }
            deflater.end()
        }.toByteArray()

        val f = store.chunkStore.fileFor(hash)
        f.parentFile.mkdirs()
        f.outputStream().use { out ->
            out.write(ChunkStore.LEGACY_DEFLATE)
            out.write(ChunkStore.intToBytes(bytes.size))
            out.write(deflated)
        }
        val meta = store.chunkStore.meta(hash)
        assertNotNull(meta)
        assertEquals(ChunkStore.LEGACY_DEFLATE, meta!!.encoding)
        assertArrayEquals(bytes, store.chunkStore.get(hash))
    }

    @Test
    fun corruptIndexLinesAreIgnored() {
        val root = tempRoot()
        val store = KernStore(root)
        added(store, "ok.txt", "fine".toByteArray())
        File(root, "index.kern").appendText("garbage line\n")
        val reopened = KernStore(root)
        assertEquals(1, reopened.load().size)
        try {
            reopened.exportTo("missing-id", ByteArrayOutputStream())
            fail("expected missing file to throw")
        } catch (expected: Exception) {
            // expected
        }
    }
}
