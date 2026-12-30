package com.smashsus.kern.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Random

class KernCodecTest {
    private fun structuredLog(lines: Int): ByteArray = buildString {
        repeat(lines) { i ->
            append("{\"id\":").append(i)
            append(",\"user\":\"user_").append(i % 97)
            append("\",\"action\":\"").append(if (i % 2 == 0) "import" else "preview")
            append("\",\"bytes\":").append((i * 37) % 100_000)
            append(",\"ok\":true}\n")
        }
    }.toByteArray()

    private fun prose(bytes: Int): ByteArray {
        val sentences = listOf(
            "It is a truth universally acknowledged that a single file in possession of good bytes must be in want of a mediator. ",
            "The kernel inspects every chunk, hashes it on the virtual machine, and keeps one copy of what repeats. ",
            "A range coder turns probable symbols into short runs of bits while unlikely symbols pay their way. ",
            "Matches point back across the sliding window; recent distances are reused before fresh ones are coded. ",
            "Nothing is sent anywhere. The store lives on the device, chunk by chunk, addressed by its digest. ",
            "When the ledger runs, it sums what came in and what was kept, and the difference is the saving. ",
        )
        val out = StringBuilder(bytes + 128)
        var state = 0x9E3779B97F4A7C15uL
        while (out.length < bytes) {
            state = state * 6364136223846793005uL + 1442695040888963407uL
            val idx = ((state shr 33) % sentences.size.toULong()).toInt()
            out.append(sentences[idx])
            if (out.length % 700 < sentences[idx].length) out.append('\n')
        }
        return out.toString().toByteArray().copyOf(bytes)
    }

    @Test
    fun structuredLogSavesMoreThanSixtyPercent() {
        val raw = structuredLog(2500)
        val encoded = KernCodec.encode(raw)
        assertNotNull(encoded)
        val savedPct = (raw.size - encoded!!.size) * 100.0 / raw.size
        assertTrue("expected >60% saved, got $savedPct% (${encoded.size}/${raw.size})", savedPct > 60.0)
        assertArrayEquals(raw, KernCodec.decode(encoded, raw.size))
    }

    @Test
    fun proseSavesMoreThanSixtyPercent() {
        val raw = prose(200_000)
        val encoded = KernCodec.encode(raw)
        assertNotNull(encoded)
        val savedPct = (raw.size - encoded!!.size) * 100.0 / raw.size
        assertTrue("expected >60% saved, got $savedPct% (${encoded.size}/${raw.size})", savedPct > 60.0)
        assertArrayEquals(raw, KernCodec.decode(encoded, raw.size))
    }

    @Test
    fun roundTripsAcrossShapesAndSizes() {
        val random = Random(1234)
        val sizes = intArrayOf(1, 2, 3, 4, 5, 7, 15, 16, 17, 31, 64, 127, 255, 256, 257, 1023, 1024, 4096, 65535, 65536)
        for (n in sizes) {
            val patterns = listOf(
                ByteArray(n) { 0x41 },
                ByteArray(n) { (it % 7 + 32).toByte() },
                ByteArray(n) { (it * 31 + (it ushr 3)).toByte() },
                ByteArray(n).also { random.nextBytes(it) },
            )
            for ((index, data) in patterns.withIndex()) {
                val encoded = KernCodec.encode(data)
                if (encoded != null) {
                    assertTrue("encoded must be smaller", encoded.size < data.size)
                    assertArrayEquals("size=$n pattern=$index", data, KernCodec.decode(encoded, data.size))
                }
            }
        }
    }

    @Test
    fun randomNoiseDoesNotShrinkAndDecodeOfTruncatedStreamFails() {
        val noise = ByteArray(4096).also { Random(7).nextBytes(it) }
        assertNull(KernCodec.encode(noise))
        assertNull(KernCodec.encode(ByteArray(0)))

        try {
            KernCodec.decode(byteArrayOf(1, 2), 100)
            fail("expected truncated stream to be rejected")
        } catch (expected: KernVmException) {
            // expected
        }
    }

    @Test
    fun zeroRawSizeDecodesToEmpty() {
        assertArrayEquals(ByteArray(0), KernCodec.decode(byteArrayOf(), 0))
    }

    @Test
    fun decodingWithHugeDeclaredRawSizeDoesNotEscapeBuffer() {
        val raw = "the kernel packs this sentence and then some. ".repeat(200).toByteArray()
        val encoded = KernCodec.encode(raw)!!
        val decoded = KernCodec.decode(encoded, raw.size * 3)
        assertTrue(decoded.size == raw.size * 3)
        assertArrayEquals(raw, decoded.copyOf(raw.size))
    }
}
