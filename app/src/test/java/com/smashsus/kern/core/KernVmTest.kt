package com.smashsus.kern.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.MessageDigest

class KernVmTest {
    @Test
    fun defaultMemoryLimitIsOneGiB() {
        assertEquals(1 shl 30, KernVm().limitBytes)
    }

    @Test
    fun arithmeticRunsOnTheStack() {
        val vm = KernVm()
        val program = Assembler().push(19).push(23).add().push(7).sub().push(3).mul().halt().build()
        assertEquals((19 + 23 - 7) * 3, vm.execute(program))
        assertTrue(vm.gasUsed > 0)
    }

    @Test
    fun storeAndLoadRunIndirectly() {
        val vm = KernVm()
        val program = Assembler().push(0x1234).push(0x30000).store32().push(0x30000).load32().halt().build()
        assertEquals(0x1234, vm.execute(program))
        assertEquals(0x1234, vm.readInt(0x30000))
    }

    @Test
    fun branchesLoop() {
        val vm = KernVm()
        // sum 1..10 by counting down from 10
        val program = Assembler()
            .push(0).store32i(0x100)
            .push(10).store32i(0x104)
            .label("loop")
            .load32i(0x104).jz("done")
            .load32i(0x100).load32i(0x104).add().store32i(0x100)
            .load32i(0x104).push(1).sub().store32i(0x104)
            .jmp("loop")
            .label("done")
            .load32i(0x100).halt()
            .build()
        assertEquals(55, vm.execute(program))
    }

    @Test
    fun hashProgramMatchesMessageDigestAcrossPageBoundary() {
        val vm = KernVm()
        val mediator = Mediator(vm)
        val data = ByteArray(70_000) { (it * 31 + 7).toByte() }
        val start = KernVm.PAGE_SIZE - 100
        vm.writeBytes(start, data)
        val expected = MessageDigest.getInstance("SHA-256").digest(data)
        assertEquals(Hex.encode(expected), mediator.digestHex(start, data.size))
        assertArrayEquals(expected, vm.readBytes(MediatorPrograms.DIGEST_ADDR, 32))
    }

    @Test
    fun emptyRegionHashIsSha256OfNothing() {
        val vm = KernVm()
        val mediator = Mediator(vm)
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            mediator.digestHex(MediatorPrograms.IN_ADDR, 0),
        )
    }

    @Test
    fun memoryLimitIsEnforced() {
        val vm = KernVm(2 * KernVm.PAGE_SIZE)
        vm.writeBytes(vm.limitBytes - 4, byteArrayOf(1, 2, 3, 4))
        try {
            vm.writeBytes(vm.limitBytes - 4, ByteArray(8))
            fail("expected out-of-bounds access to throw")
        } catch (expected: KernVmException) {
            // expected
        }
        try {
            vm.readInt(-4)
            fail("expected negative address to throw")
        } catch (expected: KernVmException) {
            // expected
        }
    }

    @Test
    fun stackUnderflowIsRejected() {
        val vm = KernVm()
        try {
            vm.execute(Assembler().add().halt().build())
            fail("expected stack underflow")
        } catch (expected: KernVmException) {
            // expected
        }
    }

    @Test
    fun stackOverflowIsRejected() {
        val vm = KernVm()
        val a = Assembler()
        repeat(KernVm.STACK_SIZE + 4) { a.push(1) }
        try {
            vm.execute(a.halt().build())
            fail("expected stack overflow")
        } catch (expected: KernVmException) {
            // expected
        }
    }

    @Test
    fun unknownOpcodeIsRejected() {
        val vm = KernVm()
        try {
            vm.execute(byteArrayOf(0x7F))
            fail("expected unknown opcode")
        } catch (expected: KernVmException) {
            // expected
        }
    }

    @Test
    fun gasLimitStopsEndlessLoops() {
        val vm = KernVm()
        val program = Assembler().label("loop").jmp("loop").build()
        try {
            vm.execute(program)
            fail("expected gas exhaustion")
        } catch (expected: KernVmException) {
            assertTrue(vm.gasUsed >= KernVm.MAX_STEPS)
        }
    }
}
