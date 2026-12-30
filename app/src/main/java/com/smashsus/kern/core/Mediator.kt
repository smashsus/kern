package com.smashsus.kern.core

data class LedgerTotals(val rawBytes: Long, val keptBytes: Long, val count: Int)

/** Memory map and bytecode programs the mediator kernel runs on the VM. */
object MediatorPrograms {
    const val CHUNK_SIZE: Int = 256 * 1024

    const val IN_ADDR: Int = 0x0001_0000          // 256 KiB chunk staging area
    const val DIGEST_ADDR: Int = 0x0010_0000      // 32-byte digest output
    const val PACK_ADDR: Int = 0x0011_0000        // 256 KiB packed stream staging area
    const val MANIFEST_ADDR: Int = 0x0018_0000    // 8 bytes per unique chunk
    const val OUT_ADDR: Int = 0x0020_0000         // ledger totals: [raw, kept, count]
    const val SCRATCH_ADDR: Int = 0x0020_0100

    const val PTR_ADDR: Int = SCRATCH_ADDR
    const val LEN_ADDR: Int = SCRATCH_ADDR + 4
    const val DST_ADDR: Int = SCRATCH_ADDR + 8
    const val RAW_ADDR: Int = SCRATCH_ADDR + 16
    const val KEPT_ADDR: Int = SCRATCH_ADDR + 20
    const val PTR2_ADDR: Int = SCRATCH_ADDR + 24
    const val CNT_ADDR: Int = SCRATCH_ADDR + 28
    const val RESULT_ADDR: Int = SCRATCH_ADDR + 32  // PACK/UNPACK program result
    const val RAW_LEN_ADDR: Int = SCRATCH_ADDR + 36 // expected raw size for UNPACK

    const val MAX_MANIFEST_ENTRIES: Int = (OUT_ADDR - MANIFEST_ADDR) / 8

    /** Loads ptr/len/dst from scratch memory, hashes the region, halts. */
    fun hashProgram(): ByteArray =
        Assembler()
            .load32i(PTR_ADDR)
            .load32i(LEN_ADDR)
            .load32i(DST_ADDR)
            .hash()
            .halt()
            .build()

    /** Packs mem[PTR..PTR+LEN] into mem[DST..], stores packed size (or -1) at RESULT_ADDR. */
    fun packProgram(): ByteArray =
        Assembler()
            .load32i(PTR_ADDR)
            .load32i(LEN_ADDR)
            .load32i(DST_ADDR)
            .pack()
            .store32i(RESULT_ADDR)
            .halt()
            .build()

    /**
     * Unpacks mem[PTR..PTR+LEN] into mem[DST..DST+RAW_LEN] using the kern codec,
     * stores the produced raw size at RESULT_ADDR.
     */
    fun unpackProgram(): ByteArray =
        Assembler()
            .load32i(PTR_ADDR)
            .load32i(LEN_ADDR)
            .load32i(DST_ADDR)
            .load32i(RAW_LEN_ADDR)
            .unpack()
            .store32i(RESULT_ADDR)
            .halt()
            .build()

    /**
     * Sums [entryCount] manifest entries at MANIFEST_ADDR. Each entry is
     * (rawLen: i32, keptLen: i32). Writes raw, kept, count to OUT_ADDR.
     */
    fun ledgerProgram(entryCount: Int): ByteArray {
        val a = Assembler()
        a.push(0).store32i(RAW_ADDR)
        a.push(0).store32i(KEPT_ADDR)
        a.push(MANIFEST_ADDR).store32i(PTR2_ADDR)
        a.push(entryCount).store32i(CNT_ADDR)

        a.label("loop")
        a.load32i(CNT_ADDR).jz("end")

        // raw += mem32[ptr]
        a.load32i(RAW_ADDR)
        a.load32i(PTR2_ADDR)
        a.load32()
        a.add()
        a.store32i(RAW_ADDR)

        // kept += mem32[ptr + 4]
        a.load32i(KEPT_ADDR)
        a.load32i(PTR2_ADDR)
        a.push(4)
        a.add()
        a.load32()
        a.add()
        a.store32i(KEPT_ADDR)

        // ptr += 8; count -= 1
        a.load32i(PTR2_ADDR).push(8).add().store32i(PTR2_ADDR)
        a.load32i(CNT_ADDR).push(1).sub().store32i(CNT_ADDR)
        a.jmp("loop")

        a.label("end")
        a.load32i(RAW_ADDR).store32i(OUT_ADDR)
        a.load32i(KEPT_ADDR).store32i(OUT_ADDR + 4)
        a.push(entryCount).store32i(OUT_ADDR + 8)
        a.halt()
        return a.build()
    }
}

/** Compression boundary the chunk store talks to; [Mediator] implements it through VM programs. */
interface ChunkCodec {
    /** Returns packed bytes smaller than [data], or null when the chunk should be stored raw. */
    fun pack(data: ByteArray): ByteArray?

    /** Expands [payload] into exactly [rawSize] bytes. */
    fun unpack(payload: ByteArray, rawSize: Int): ByteArray
}

/** Host side shim that stages inputs in VM memory and executes the mediator bytecode. */
class Mediator(private val vm: KernVm) : ChunkCodec {
    private val hashProgram = MediatorPrograms.hashProgram()
    private val packProgram = MediatorPrograms.packProgram()
    private val unpackProgram = MediatorPrograms.unpackProgram()

    fun digestHex(addr: Int, len: Int, dst: Int = MediatorPrograms.DIGEST_ADDR): String {
        vm.writeInt(MediatorPrograms.PTR_ADDR, addr)
        vm.writeInt(MediatorPrograms.LEN_ADDR, len)
        vm.writeInt(MediatorPrograms.DST_ADDR, dst)
        vm.execute(hashProgram)
        return Hex.encode(vm.readBytes(dst, 32))
    }

    /** Runs the PACK kernel program over VM memory; null means the chunk should stay raw. */
    override fun pack(data: ByteArray): ByteArray? {
        if (data.isEmpty()) return null
        if (data.size > MediatorPrograms.CHUNK_SIZE) {
            throw KernVmException("chunk is ${data.size} bytes, staging area holds ${MediatorPrograms.CHUNK_SIZE}")
        }
        vm.writeBytes(MediatorPrograms.IN_ADDR, data)
        vm.writeInt(MediatorPrograms.PTR_ADDR, MediatorPrograms.IN_ADDR)
        vm.writeInt(MediatorPrograms.LEN_ADDR, data.size)
        vm.writeInt(MediatorPrograms.DST_ADDR, MediatorPrograms.PACK_ADDR)
        vm.execute(packProgram)
        val packedLen = vm.readInt(MediatorPrograms.RESULT_ADDR)
        if (packedLen <= 0) return null
        if (packedLen >= data.size) throw KernVmException("pack returned $packedLen bytes for ${data.size} raw")
        return vm.readBytes(MediatorPrograms.PACK_ADDR, packedLen)
    }

    /** Runs the UNPACK kernel program over VM memory and returns the restored chunk. */
    override fun unpack(payload: ByteArray, rawSize: Int): ByteArray {
        if (rawSize == 0) return ByteArray(0)
        if (rawSize < 0 || rawSize > MediatorPrograms.CHUNK_SIZE) {
            throw KernVmException("raw chunk is $rawSize bytes, staging area holds ${MediatorPrograms.CHUNK_SIZE}")
        }
        if (payload.isEmpty() || payload.size > MediatorPrograms.CHUNK_SIZE) {
            throw KernVmException("packed chunk is ${payload.size} bytes, staging area holds ${MediatorPrograms.CHUNK_SIZE}")
        }
        vm.writeBytes(MediatorPrograms.PACK_ADDR, payload)
        vm.writeInt(MediatorPrograms.PTR_ADDR, MediatorPrograms.PACK_ADDR)
        vm.writeInt(MediatorPrograms.LEN_ADDR, payload.size)
        vm.writeInt(MediatorPrograms.DST_ADDR, MediatorPrograms.IN_ADDR)
        vm.writeInt(MediatorPrograms.RAW_LEN_ADDR, rawSize)
        vm.execute(unpackProgram)
        val produced = vm.readInt(MediatorPrograms.RESULT_ADDR)
        if (produced != rawSize) throw KernVmException("unpack produced $produced bytes, expected $rawSize")
        return vm.readBytes(MediatorPrograms.IN_ADDR, rawSize)
    }

    /**
     * Runs the ledger program over (rawByteCount, storedByteCount) pairs.
     * Counts are 32-bit inside the VM; the returned totals widen them unsigned.
     */
    fun ledger(entries: List<Pair<Int, Int>>): LedgerTotals {
        if (entries.size > MediatorPrograms.MAX_MANIFEST_ENTRIES) {
            throw KernVmException("manifest holds ${MediatorPrograms.MAX_MANIFEST_ENTRIES} entries, got ${entries.size}")
        }
        val manifest = ByteArray(entries.size * 8)
        for ((i, e) in entries.withIndex()) {
            putInt(manifest, i * 8, e.first)
            putInt(manifest, i * 8 + 4, e.second)
        }
        vm.writeBytes(MediatorPrograms.MANIFEST_ADDR, manifest)
        vm.execute(MediatorPrograms.ledgerProgram(entries.size))
        val raw = vm.readInt(MediatorPrograms.OUT_ADDR).toLong() and 0xFFFF_FFFFL
        val kept = vm.readInt(MediatorPrograms.OUT_ADDR + 4).toLong() and 0xFFFF_FFFFL
        val count = vm.readInt(MediatorPrograms.OUT_ADDR + 8)
        return LedgerTotals(raw, kept, count)
    }

    private fun putInt(target: ByteArray, at: Int, value: Int) {
        target[at] = (value ushr 24).toByte()
        target[at + 1] = (value ushr 16).toByte()
        target[at + 2] = (value ushr 8).toByte()
        target[at + 3] = value.toByte()
    }
}
