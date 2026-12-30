package com.smashsus.kern.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MediatorTest {
    @Test
    fun emptyLedgerIsZero() {
        val vm = KernVm()
        val totals = Mediator(vm).ledger(emptyList())
        assertEquals(0L, totals.rawBytes)
        assertEquals(0L, totals.keptBytes)
        assertEquals(0, totals.count)
    }

    @Test
    fun ledgerSumsManifestEntriesInBytecode() {
        val vm = KernVm()
        val totals = Mediator(vm).ledger(listOf(13 to 7, 100 to 80, 50 to 50))
        assertEquals(163L, totals.rawBytes)
        assertEquals(137L, totals.keptBytes)
        assertEquals(3, totals.count)
        assertEquals(163, vm.readInt(MediatorPrograms.OUT_ADDR))
        assertEquals(137, vm.readInt(MediatorPrograms.OUT_ADDR + 4))
        assertEquals(3, vm.readInt(MediatorPrograms.OUT_ADDR + 8))
    }

    @Test
    fun ledgerMatchesKotlinSumOverManyEntries() {
        val vm = KernVm()
        val entries = (1..1000).map { (it * 4096) to (it * 1024) }
        val totals = Mediator(vm).ledger(entries)
        assertEquals(entries.sumOf { it.first.toLong() }, totals.rawBytes)
        assertEquals(entries.sumOf { it.second.toLong() }, totals.keptBytes)
        assertEquals(1000, totals.count)
    }

    @Test
    fun oversizedManifestIsRejected() {
        val vm = KernVm()
        val entries = List(MediatorPrograms.MAX_MANIFEST_ENTRIES + 1) { 1 to 1 }
        try {
            Mediator(vm).ledger(entries)
            fail("expected manifest capacity check")
        } catch (expected: KernVmException) {
            // expected
        }
    }

    @Test
    fun packAndUnpackRoundTripThroughKernelPrograms() {
        val mediator = Mediator(KernVm())
        val raw = "the mediator packs this through vm memory. ".repeat(1200).toByteArray()
        val packed = mediator.pack(raw)
        assertNotNull(packed)
        assertTrue(packed!!.size < raw.size)
        assertArrayEquals(raw, mediator.unpack(packed, raw.size))
    }

    @Test
    fun packReturnsNullForIncompressibleInput() {
        val mediator = Mediator(KernVm())
        val noise = ByteArray(4096).also { java.util.Random(7).nextBytes(it) }
        assertNull(mediator.pack(noise))
    }

    @Test
    fun packRejectsChunksLargerThanStagingArea() {
        val mediator = Mediator(KernVm())
        try {
            mediator.pack(ByteArray(MediatorPrograms.CHUNK_SIZE + 1))
            fail("expected chunk size check")
        } catch (expected: KernVmException) {
            // expected
        }
    }

    @Test
    fun unpackRejectsOversizedRawSize() {
        val mediator = Mediator(KernVm())
        try {
            mediator.unpack(byteArrayOf(1, 2, 3, 4, 5), MediatorPrograms.CHUNK_SIZE + 1)
            fail("expected raw size check")
        } catch (expected: KernVmException) {
            // expected
        }
    }
}
