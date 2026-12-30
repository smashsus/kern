package com.smashsus.kern.core

import java.io.ByteArrayOutputStream
import java.security.MessageDigest

class KernVmException(message: String) : RuntimeException(message)

object Op {
    const val PUSH = 0x01
    const val POP = 0x02
    const val DUP = 0x03
    const val ADD = 0x04
    const val SUB = 0x05
    const val MUL = 0x06
    const val MIN = 0x07
    const val LOAD32 = 0x10
    const val STORE32 = 0x11
    const val LOAD32I = 0x12
    const val STORE32I = 0x13
    const val JMP = 0x20
    const val JZ = 0x21
    const val JNZ = 0x22
    const val HASH = 0x30
    const val PACK = 0x31
    const val UNPACK = 0x32
    const val HALT = 0xFF
}

object Hex {
    private const val DIGITS = "0123456789abcdef"
    fun encode(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(DIGITS[v ushr 4]).append(DIGITS[v and 0x0F])
        }
        return sb.toString()
    }
}

/**
 * Stack machine with a paged, sandboxed linear memory capped at 1 GiB by default.
 * The mediator programs (chunk hashing, packing, unpacking, ledger accounting) execute on this VM.
 * HASH, PACK and UNPACK are kernel operations over VM memory: chunk digest, kern codec encode,
 * and kern codec decode respectively. Everything else is plain bytecode.
 */
class KernVm(val memoryLimitBytes: Int = DEFAULT_MEMORY_LIMIT) {
    companion object {
        const val DEFAULT_MEMORY_LIMIT: Int = 1 shl 30
        const val PAGE_SIZE: Int = 64 * 1024
        const val MAX_STEPS: Int = 2_000_000
        const val STACK_SIZE: Int = 64
    }

    private val pageCount: Int = memoryLimitBytes / PAGE_SIZE
    private val pages: Array<ByteArray?> = arrayOfNulls(pageCount)

    var gasUsed: Long = 0
        private set

    val limitBytes: Int get() = pageCount * PAGE_SIZE

    private fun checkRange(addr: Long, len: Long) {
        if (addr < 0 || len < 0 || addr + len > limitBytes.toLong()) {
            throw KernVmException("memory access out of bounds: $addr+$len")
        }
    }

    private fun ensurePage(index: Int): ByteArray {
        val existing = pages[index]
        if (existing != null) return existing
        val created = ByteArray(PAGE_SIZE)
        pages[index] = created
        return created
    }

    fun writeBytes(addr: Int, src: ByteArray, srcOffset: Int = 0, len: Int = src.size - srcOffset) {
        checkRange(addr.toLong(), len.toLong())
        var remaining = len
        var dst = addr
        var srcPos = srcOffset
        while (remaining > 0) {
            val pageIndex = dst ushr 16
            val offset = dst and 0xFFFF
            val n = minOf(remaining, PAGE_SIZE - offset)
            System.arraycopy(src, srcPos, ensurePage(pageIndex), offset, n)
            dst += n
            srcPos += n
            remaining -= n
        }
    }

    fun readBytes(addr: Int, len: Int): ByteArray {
        checkRange(addr.toLong(), len.toLong())
        val out = ByteArray(len)
        var remaining = len
        var src = addr
        var outPos = 0
        while (remaining > 0) {
            val pageIndex = src ushr 16
            val offset = src and 0xFFFF
            val n = minOf(remaining, PAGE_SIZE - offset)
            val page = pages[pageIndex]
            if (page != null) System.arraycopy(page, offset, out, outPos, n)
            src += n
            outPos += n
            remaining -= n
        }
        return out
    }

    fun readInt(addr: Int): Int {
        val b = readBytes(addr, 4)
        return ((b[0].toInt() and 0xFF) shl 24) or
            ((b[1].toInt() and 0xFF) shl 16) or
            ((b[2].toInt() and 0xFF) shl 8) or
            (b[3].toInt() and 0xFF)
    }

    fun writeInt(addr: Int, value: Int) {
        writeBytes(
            addr,
            byteArrayOf(
                (value ushr 24).toByte(),
                (value ushr 16).toByte(),
                (value ushr 8).toByte(),
                value.toByte()
            )
        )
    }

    /** SHA-256 over a memory region, written to [dstAddr]; returns the 32 raw digest bytes. */
    fun sha256(addr: Int, len: Int, dstAddr: Int): ByteArray {
        checkRange(addr.toLong(), len.toLong())
        checkRange(dstAddr.toLong(), 32)
        val md = MessageDigest.getInstance("SHA-256")
        var remaining = len
        var pos = addr
        while (remaining > 0) {
            val pageIndex = pos ushr 16
            val offset = pos and 0xFFFF
            val n = minOf(remaining, PAGE_SIZE - offset)
            val page = pages[pageIndex]
            if (page != null) md.update(page, offset, n)
            pos += n
            remaining -= n
        }
        val digest = md.digest()
        writeBytes(dstAddr, digest)
        return digest
    }

    fun execute(program: ByteArray): Int {
        val stack = IntArray(STACK_SIZE)
        var sp = 0
        var pc = 0
        gasUsed = 0

        fun push(v: Int) {
            if (sp >= STACK_SIZE) throw KernVmException("stack overflow")
            stack[sp++] = v
        }

        fun pop(): Int {
            if (sp <= 0) throw KernVmException("stack underflow")
            return stack[--sp]
        }

        while (true) {
            if (pc < 0 || pc >= program.size) throw KernVmException("pc out of bounds: $pc")
            if (++gasUsed > MAX_STEPS) throw KernVmException("gas exhausted")
            when (val op = program[pc++].toInt() and 0xFF) {
                Op.PUSH -> {
                    push(codeInt(program, pc))
                    pc += 4
                }
                Op.POP -> pop()
                Op.DUP -> {
                    val v = pop()
                    push(v)
                    push(v)
                }
                Op.ADD -> {
                    val b = pop()
                    val a = pop()
                    push(a + b)
                }
                Op.SUB -> {
                    val b = pop()
                    val a = pop()
                    push(a - b)
                }
                Op.MUL -> {
                    val b = pop()
                    val a = pop()
                    push(a * b)
                }
                Op.MIN -> {
                    val b = pop()
                    val a = pop()
                    push(minOf(a, b))
                }
                Op.LOAD32 -> push(readInt(pop()))
                Op.STORE32 -> {
                    val a = pop()
                    val v = pop()
                    writeInt(a, v)
                }
                Op.LOAD32I -> {
                    push(readInt(codeInt(program, pc)))
                    pc += 4
                }
                Op.STORE32I -> {
                    writeInt(codeInt(program, pc), pop())
                    pc += 4
                }
                Op.JMP -> pc = codeInt(program, pc)
                Op.JZ -> {
                    val target = codeInt(program, pc)
                    pc = if (pop() == 0) target else pc + 4
                }
                Op.JNZ -> {
                    val target = codeInt(program, pc)
                    pc = if (pop() != 0) target else pc + 4
                }
                Op.HASH -> {
                    val dst = pop()
                    val len = pop()
                    val ptr = pop()
                    sha256(ptr, len, dst)
                }
                Op.PACK -> {
                    val dst = pop()
                    val len = pop()
                    val src = pop()
                    checkRange(src.toLong(), len.toLong())
                    val packed = KernCodec.encode(readBytes(src, len))
                    if (packed == null) {
                        push(-1)
                    } else {
                        checkRange(dst.toLong(), packed.size.toLong())
                        writeBytes(dst, packed)
                        push(packed.size)
                    }
                }
                Op.UNPACK -> {
                    val rawLen = pop()
                    val dst = pop()
                    val len = pop()
                    val src = pop()
                    checkRange(rawLen.toLong(), 0)
                    checkRange(src.toLong(), len.toLong())
                    checkRange(dst.toLong(), rawLen.toLong())
                    if (rawLen == 0) {
                        push(0)
                    } else {
                        val raw = KernCodec.decode(readBytes(src, len), rawLen)
                        writeBytes(dst, raw)
                        push(rawLen)
                    }
                }
                Op.HALT -> return if (sp > 0) stack[sp - 1] else 0
                else -> throw KernVmException("unknown opcode 0x${op.toString(16)} at ${pc - 1}")
            }
        }
    }

    private fun codeInt(program: ByteArray, at: Int): Int {
        if (at < 0 || at + 4 > program.size) throw KernVmException("truncated instruction at $at")
        return ((program[at].toInt() and 0xFF) shl 24) or
            ((program[at + 1].toInt() and 0xFF) shl 16) or
            ((program[at + 2].toInt() and 0xFF) shl 8) or
            (program[at + 3].toInt() and 0xFF)
    }
}

class Assembler {
    private val bytes = ByteArrayOutputStream()
    private val labels = HashMap<String, Int>()
    private val fixups = ArrayList<Pair<Int, String>>()

    fun label(name: String): Assembler {
        labels[name] = bytes.size()
        return this
    }

    private fun emit(v: Int) {
        bytes.write(v and 0xFF)
    }

    private fun imm32(v: Int) {
        emit(v ushr 24)
        emit(v ushr 16)
        emit(v ushr 8)
        emit(v)
    }

    private fun labelRef(name: String) {
        fixups.add(bytes.size() to name)
        imm32(0)
    }

    fun push(v: Int): Assembler {
        emit(Op.PUSH)
        imm32(v)
        return this
    }

    fun pop(): Assembler {
        emit(Op.POP)
        return this
    }

    fun dup(): Assembler {
        emit(Op.DUP)
        return this
    }

    fun add(): Assembler {
        emit(Op.ADD)
        return this
    }

    fun sub(): Assembler {
        emit(Op.SUB)
        return this
    }

    fun mul(): Assembler {
        emit(Op.MUL)
        return this
    }

    fun min(): Assembler {
        emit(Op.MIN)
        return this
    }

    /** pops an address, pushes mem32[address] */
    fun load32(): Assembler {
        emit(Op.LOAD32)
        return this
    }

    /** pops address then value, stores value at mem32[address] */
    fun store32(): Assembler {
        emit(Op.STORE32)
        return this
    }

    fun load32i(addr: Int): Assembler {
        emit(Op.LOAD32I)
        imm32(addr)
        return this
    }

    /** pops value, stores at addr */
    fun store32i(addr: Int): Assembler {
        emit(Op.STORE32I)
        imm32(addr)
        return this
    }

    fun jmp(label: String): Assembler {
        emit(Op.JMP)
        labelRef(label)
        return this
    }

    fun jz(label: String): Assembler {
        emit(Op.JZ)
        labelRef(label)
        return this
    }

    fun jnz(label: String): Assembler {
        emit(Op.JNZ)
        labelRef(label)
        return this
    }

    /** pops dst, len, ptr; writes sha256(mem[ptr..ptr+len]) to mem[dst..dst+32] */
    fun hash(): Assembler {
        emit(Op.HASH)
        return this
    }

    /** pops dst, len, ptr; packs mem[ptr..ptr+len] into mem[dst..]; pushes packed size or -1 */
    fun pack(): Assembler {
        emit(Op.PACK)
        return this
    }

    /** pops rawLen, dst, len, src; unpacks mem[src..src+len] into mem[dst..dst+rawLen]; pushes rawLen */
    fun unpack(): Assembler {
        emit(Op.UNPACK)
        return this
    }

    fun halt(): Assembler {
        emit(Op.HALT)
        return this
    }

    fun build(): ByteArray {
        val out = bytes.toByteArray()
        for ((at, name) in fixups) {
            val target = labels[name] ?: throw KernVmException("unknown label: $name")
            out[at] = (target ushr 24).toByte()
            out[at + 1] = (target ushr 16).toByte()
            out[at + 2] = (target ushr 8).toByte()
            out[at + 3] = target.toByte()
        }
        return out
    }
}
