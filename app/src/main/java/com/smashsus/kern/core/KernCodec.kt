package com.smashsus.kern.core

import java.io.ByteArrayOutputStream

/**
 * kern's own codec: LZ77 with recent-distance (rep) matches, lazy parsing and matched literals
 * on top of an adaptive binary range coder. No platform compression library is involved.
 * The VM executes this through its PACK/UNPACK kernel opcodes against VM linear memory.
 *
 * A literal after a match is coded against the byte predicted by the last distance (LZMA-style
 * matched literal), and recent distances are reused before a fresh distance is coded.
 */
object KernCodec {
    private const val LC = 4
    const val MIN_MATCH: Int = 3
    const val MAX_MATCH: Int = 273
    const val MAX_DISTANCE: Int = 262_144

    private const val PROB_BITS = 11
    private const val PROB_TOTAL = 1 shl PROB_BITS
    private const val MOVE_BITS = 5
    private const val TOP = 1 shl 24
    private const val HASH_BITS = 16
    private const val HASH_SIZE = 1 shl HASH_BITS
    private const val MAX_CHAIN = 128
    private const val NICE_LEN = 128

    // literal table: 256 prev-byte contexts, each 0x300 nodes
    // (0x000..0x0FF normal tree, 0x100..0x1FF matched/matchBit=0, 0x200..0x2FF matched/matchBit=1)
    private const val LIT_CTX_SIZE = 0x300
    private const val OFF_IS_MATCH = 0        // 4 states * 4 pos states
    private const val OFF_IS_REP = 16         // 4 states
    private const val OFF_IS_REP_G0 = 20      // 4 states
    private const val OFF_IS_REP_G1 = 24      // 4 states
    private const val OFF_IS_REP_G2 = 28      // 4 states
    private const val OFF_IS_REP0_LONG = 32   // 4 states * 4 pos states
    private const val LEN_GROUP = 274         // choice, choice2, low[8], mid[8], high[256]
    private const val OFF_LEN = 48
    private const val OFF_REP_LEN = OFF_LEN + LEN_GROUP
    private const val OFF_DIST_SLOT = OFF_REP_LEN + LEN_GROUP   // 64 nodes
    private const val OFF_DIST_ALIGN = OFF_DIST_SLOT + 64       // 16 nodes
    private const val OFF_LIT = OFF_DIST_ALIGN + 16             // 256 * 0x300
    private const val PROB_COUNT = OFF_LIT + (1 shl LC) * LIT_CTX_SIZE

    private fun newProbs(): IntArray = IntArray(PROB_COUNT) { PROB_TOTAL / 2 }

    /** Returns encoded payload, or null when encoding does not shrink the input. */
    fun encode(data: ByteArray): ByteArray? {
        if (data.isEmpty()) return null
        val encoded = Encoder(data).run()
        return if (encoded.size >= data.size) null else encoded
    }

    /**
     * Decodes [payload] into exactly [rawSize] bytes.
     * Throws [KernVmException] on malformed input.
     */
    fun decode(payload: ByteArray, rawSize: Int): ByteArray {
        if (rawSize == 0) return ByteArray(0)
        return try {
            Decoder(payload, rawSize).run()
        } catch (e: KernVmException) {
            throw e
        } catch (e: RuntimeException) {
            throw KernVmException("corrupt kern stream: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private class Encoder(private val data: ByteArray) {
        private val n = data.size
        private val out = ByteArrayOutputStream(maxOf(64, n / 2))
        private val probs = newProbs()
        private val head = IntArray(HASH_SIZE) { -1 }
        private val prev = IntArray(n) { -1 }
        private val reps = intArrayOf(1, 1, 1, 1)

        private var low = 0L
        private var range = 0xFFFF_FFFFL
        private var cache = 0
        private var cacheSize = 1

        fun run(): ByteArray {
            var pos = 0
            var state = 0
            var prevByte = 0

            while (pos < n) {
                val maxLen = minOf(MAX_MATCH, n - pos)
                var newLen = 0
                var newDist = 0
                if (maxLen >= MIN_MATCH) {
                    val h = findNewMatch(pos)
                    newLen = h.first
                    newDist = h.second
                }
                var repLen = 0
                var repIdx = -1
                if (state != 0) {
                    for (r in 0 until 4) {
                        val dist = reps[r]
                        if (dist in 1..pos) {
                            val l = matchLength(pos - dist, pos, maxLen)
                            if (l > repLen) {
                                repLen = l
                                repIdx = r
                            }
                        }
                    }
                }
                insert(pos)

                // pick a token: rep wins ties, short rep only for rep0 with length 1
                var kind = 0 // 0 literal, 1 new match, 2 rep, 3 short rep
                var len = 0
                var dist = 0
                if (repIdx >= 0 && repLen >= 2 && repLen >= newLen) {
                    kind = 2
                    len = repLen
                } else if (newLen >= MIN_MATCH) {
                    kind = 1
                    len = newLen
                    dist = newDist
                } else if (repIdx == 0 && repLen == 1) {
                    kind = 3
                    len = 1
                }

                if (kind != 0 && len < NICE_LEN && pos + 1 < n && kind != 3) {
                    // lazy: is the next position clearly better?
                    val nextMax = minOf(MAX_MATCH, n - pos - 1)
                    var nextBest = 0
                    if (nextMax >= MIN_MATCH) {
                        val h = findNewMatch(pos + 1)
                        if (h.first > nextBest) nextBest = h.first
                    }
                    for (r in 0 until 4) {
                        val d = reps[r]
                        if (d in 1..pos + 1) {
                            val l = matchLength(pos + 1 - d, pos + 1, nextMax)
                            if (l > nextBest) nextBest = l
                        }
                    }
                    if (nextBest > len) kind = 0
                }

                when (kind) {
                    0 -> {
                        encodeBit(OFF_IS_MATCH + state * 4 + (pos and 3), 0)
                        val matchByte = if (state != 0 && reps[0] in 1..pos) data[pos - reps[0]].toInt() and 0xFF else -1
                        encodeLiteral(prevByte, data[pos].toInt() and 0xFF, matchByte)
                        prevByte = data[pos].toInt() and 0xFF
                        state = 0
                        pos++
                    }
                    1 -> {
                        encodeBit(OFF_IS_MATCH + state * 4 + (pos and 3), 1)
                        encodeBit(OFF_IS_REP + state, 0)
                        encodeLength(OFF_LEN, len - MIN_MATCH)
                        encodeDistance(dist)
                        rotateReps(dist)
                        insertRun(pos, len)
                        prevByte = data[pos + len - 1].toInt() and 0xFF
                        state = 1
                        pos += len
                    }
                    2 -> {
                        encodeBit(OFF_IS_MATCH + state * 4 + (pos and 3), 1)
                        encodeBit(OFF_IS_REP + state, 1)
                        when (repIdx) {
                            0 -> {
                                encodeBit(OFF_IS_REP_G0 + state, 0)
                                encodeBit(OFF_IS_REP0_LONG + state * 4 + (pos and 3), 1)
                            }
                            1 -> {
                                encodeBit(OFF_IS_REP_G0 + state, 1)
                                encodeBit(OFF_IS_REP_G1 + state, 0)
                            }
                            2 -> {
                                encodeBit(OFF_IS_REP_G0 + state, 1)
                                encodeBit(OFF_IS_REP_G1 + state, 1)
                                encodeBit(OFF_IS_REP_G2 + state, 0)
                            }
                            else -> {
                                encodeBit(OFF_IS_REP_G0 + state, 1)
                                encodeBit(OFF_IS_REP_G1 + state, 1)
                                encodeBit(OFF_IS_REP_G2 + state, 1)
                            }
                        }
                        if (repIdx > 0) rotateReps(reps[repIdx])
                        encodeLength(OFF_REP_LEN, len - 2)
                        insertRun(pos, len)
                        prevByte = data[pos + len - 1].toInt() and 0xFF
                        state = 2
                        pos += len
                    }
                    else -> {
                        encodeBit(OFF_IS_MATCH + state * 4 + (pos and 3), 1)
                        encodeBit(OFF_IS_REP + state, 1)
                        encodeBit(OFF_IS_REP_G0 + state, 0)
                        encodeBit(OFF_IS_REP0_LONG + state * 4 + (pos and 3), 0)
                        prevByte = data[pos].toInt() and 0xFF
                        state = 3
                        pos++
                    }
                }
            }

            repeat(5) { shiftLow() }
            return out.toByteArray()
        }

        private fun rotateReps(newDist: Int) {
            reps[3] = reps[2]
            reps[2] = reps[1]
            reps[1] = reps[0]
            reps[0] = newDist
        }

        private fun insertRun(pos: Int, len: Int) {
            var k = 1
            while (k < len) {
                insert(pos + k)
                k++
            }
        }

        private fun matchLength(src: Int, dst: Int, maxLen: Int): Int {
            var l = 0
            while (l < maxLen && data[src + l] == data[dst + l]) l++
            return l
        }

        private fun hashAt(pos: Int): Int {
            val key = ((data[pos].toInt() and 0xFF) shl 16) or
                ((data[pos + 1].toInt() and 0xFF) shl 8) or
                (data[pos + 2].toInt() and 0xFF)
            return (key * 0x1E35A7BD) ushr (32 - HASH_BITS)
        }

        private fun insert(pos: Int) {
            if (pos + MIN_MATCH > n) return
            val h = hashAt(pos)
            prev[pos] = head[h]
            head[h] = pos
        }

        /** Longest fresh match at [pos] found through the 3-byte hash chain. */
        private fun findNewMatch(pos: Int): Pair<Int, Int> {
            if (pos + MIN_MATCH > n) return 0 to 0
            val maxLen = minOf(MAX_MATCH, n - pos)
            val limit = maxOf(0, pos - MAX_DISTANCE)
            var bestLen = MIN_MATCH - 1
            var bestDist = 0
            var cur = head[hashAt(pos)]
            var chain = 0
            while (cur >= limit && chain < MAX_CHAIN) {
                if (cur < 0) break
                if (bestLen < maxLen && data[cur + bestLen] == data[pos + bestLen]) {
                    var len = 0
                    while (len < maxLen && data[cur + len] == data[pos + len]) len++
                    if (len > bestLen) {
                        bestLen = len
                        bestDist = pos - cur
                        if (len == maxLen || len >= NICE_LEN) break
                    }
                }
                cur = prev[cur]
                chain++
            }
            return if (bestLen >= MIN_MATCH) bestLen to bestDist else 0 to 0
        }

        private fun encodeLiteral(prevByte: Int, value: Int, matchByte: Int) {
            val base = OFF_LIT + (prevByte ushr (8 - LC)) * LIT_CTX_SIZE
            var m = 1
            if (matchByte < 0) {
                for (i in 7 downTo 0) {
                    val bit = (value ushr i) and 1
                    encodeBit(base + m, bit)
                    m = (m shl 1) or bit
                }
                return
            }
            var matched = true
            for (i in 7 downTo 0) {
                val bit = (value ushr i) and 1
                if (matched) {
                    val matchBit = (matchByte ushr i) and 1
                    encodeBit(base + (if (matchBit == 0) 0x100 else 0x200) + m, bit)
                    if (bit != matchBit) matched = false
                } else {
                    encodeBit(base + m, bit)
                }
                m = (m shl 1) or bit
            }
        }

        private fun encodeLength(offset: Int, lenVal: Int) {
            when {
                lenVal < 8 -> {
                    encodeBit(offset, 0)
                    encodeTree(offset + 2, 3, lenVal)
                }
                lenVal < 16 -> {
                    encodeBit(offset, 1)
                    encodeBit(offset + 1, 0)
                    encodeTree(offset + 10, 3, lenVal - 8)
                }
                else -> {
                    encodeBit(offset, 1)
                    encodeBit(offset + 1, 1)
                    encodeTree(offset + 18, 8, lenVal - 16)
                }
            }
        }

        private fun encodeDistance(dist: Int) {
            val d = dist - 1
            val slot = if (d == 0) 0 else 32 - Integer.numberOfLeadingZeros(d)
            encodeTree(OFF_DIST_SLOT, 6, slot)
            if (slot > 0) {
                val footer = slot - 1
                val lowBits = minOf(4, footer)
                val direct = footer - lowBits
                val low = d - (1 shl footer)
                if (direct > 0) encodeDirect(low ushr lowBits, direct)
                var m = 1
                for (i in 0 until lowBits) {
                    val bit = (low ushr i) and 1
                    encodeBit(OFF_DIST_ALIGN + m, bit)
                    m = (m shl 1) or bit
                }
            }
        }

        private fun encodeTree(offset: Int, bits: Int, value: Int) {
            var m = 1
            for (i in bits - 1 downTo 0) {
                val bit = (value ushr i) and 1
                encodeBit(offset + m, bit)
                m = (m shl 1) or bit
            }
        }

        private fun encodeDirect(value: Int, count: Int) {
            for (i in count - 1 downTo 0) {
                range = range ushr 1
                if (((value ushr i) and 1) == 1) low += range
                while (range < TOP) {
                    range = (range shl 8) and 0xFFFF_FFFFL
                    shiftLow()
                }
            }
        }

        private fun encodeBit(offset: Int, bit: Int) {
            val prob = probs[offset]
            val bound = (range ushr PROB_BITS) * prob
            if (bit == 0) {
                range = bound
                probs[offset] = prob + ((PROB_TOTAL - prob) ushr MOVE_BITS)
            } else {
                low += bound
                range -= bound
                probs[offset] = prob - (prob ushr MOVE_BITS)
            }
            while (range < TOP) {
                range = (range shl 8) and 0xFFFF_FFFFL
                shiftLow()
            }
        }

        private fun shiftLow() {
            if (low < 0xFF00_0000L || low > 0xFFFF_FFFFL) {
                var temp = cache
                do {
                    out.write((temp + (low ushr 32).toInt()) and 0xFF)
                    temp = 0xFF
                } while (--cacheSize != 0)
                cache = ((low ushr 24) and 0xFF).toInt()
            }
            cacheSize++
            low = (low and 0xFF_FFFFL) shl 8
        }
    }

    private class Decoder(private val payload: ByteArray, private val rawSize: Int) {
        private val probs = newProbs()
        private var pos = 0
        private var range = 0xFFFF_FFFFL
        private var code = 0L
        private val reps = intArrayOf(1, 1, 1, 1)

        init {
            for (i in 0 until 5) {
                code = ((code shl 8) or readByte().toLong()) and 0xFFFF_FFFFL
            }
        }

        fun run(): ByteArray {
            if (payload.size < 5) throw KernVmException("truncated kern stream")
            val out = ByteArray(rawSize)
            var outPos = 0
            var state = 0
            var prevByte = 0

            while (outPos < rawSize) {
                val isMatch = decodeBit(OFF_IS_MATCH + state * 4 + (outPos and 3))
                if (isMatch == 0) {
                    val matchByte = if (state != 0 && reps[0] in 1..outPos) out[outPos - reps[0]].toInt() and 0xFF else -1
                    val value = decodeLiteral(prevByte, matchByte)
                    out[outPos++] = value.toByte()
                    prevByte = value
                    state = 0
                    continue
                }

                if (decodeBit(OFF_IS_REP + state) == 0) {
                    val len = decodeLength(OFF_LEN) + MIN_MATCH
                    val dist = decodeDistance() + 1
                    if (dist > outPos) throw KernVmException("distance $dist exceeds output $outPos")
                    state = 1
                    rotateReps(dist)
                    outPos = copyMatch(out, outPos, dist, len)
                    prevByte = out[outPos - 1].toInt() and 0xFF
                    continue
                }

                var dist = reps[0]
                var len: Int
                if (decodeBit(OFF_IS_REP_G0 + state) == 0) {
                    if (decodeBit(OFF_IS_REP0_LONG + state * 4 + (outPos and 3)) == 0) {
                        if (dist > outPos) throw KernVmException("short rep distance $dist exceeds output $outPos")
                        out[outPos] = out[outPos - dist]
                        outPos++
                        prevByte = out[outPos - 1].toInt() and 0xFF
                        state = 3
                        continue
                    }
                    len = decodeLength(OFF_REP_LEN) + 2
                } else {
                    val idx = if (decodeBit(OFF_IS_REP_G1 + state) == 0) 1 else if (decodeBit(OFF_IS_REP_G2 + state) == 0) 2 else 3
                    dist = reps[idx]
                    rotateReps(dist)
                    len = decodeLength(OFF_REP_LEN) + 2
                }
                if (dist > outPos) throw KernVmException("rep distance $dist exceeds output $outPos")
                state = 2
                outPos = copyMatch(out, outPos, dist, len)
                prevByte = out[outPos - 1].toInt() and 0xFF
            }
            return out
        }

        private fun copyMatch(out: ByteArray, outPos: Int, dist: Int, len: Int): Int {
            var dst = outPos
            var src = outPos - dist
            var remaining = len
            while (remaining > 0 && dst < rawSize) {
                out[dst++] = out[src++]
                remaining--
            }
            return dst
        }

        private fun rotateReps(newDist: Int) {
            reps[3] = reps[2]
            reps[2] = reps[1]
            reps[1] = reps[0]
            reps[0] = newDist
        }

        private fun decodeLiteral(prevByte: Int, matchByte: Int): Int {
            val base = OFF_LIT + (prevByte ushr (8 - LC)) * LIT_CTX_SIZE
            var m = 1
            if (matchByte < 0) {
                while (m < 256) m = (m shl 1) or decodeBit(base + m)
                return m and 0xFF
            }
            var matched = true
            for (i in 7 downTo 0) {
                val bit: Int
                if (matched) {
                    val matchBit = (matchByte ushr i) and 1
                    bit = decodeBit(base + (if (matchBit == 0) 0x100 else 0x200) + m)
                    if (bit != matchBit) matched = false
                } else {
                    bit = decodeBit(base + m)
                }
                m = (m shl 1) or bit
            }
            return m and 0xFF
        }

        private fun decodeLength(offset: Int): Int {
            return if (decodeBit(offset) == 0) {
                decodeTree(offset + 2, 3)
            } else if (decodeBit(offset + 1) == 0) {
                8 + decodeTree(offset + 10, 3)
            } else {
                16 + decodeTree(offset + 18, 8)
            }
        }

        private fun decodeDistance(): Int {
            val slot = decodeTree(OFF_DIST_SLOT, 6)
            if (slot == 0) return 0
            if (slot > 24) throw KernVmException("bad distance slot $slot")
            val footer = slot - 1
            val lowBits = minOf(4, footer)
            val direct = footer - lowBits
            val high = if (direct > 0) decodeDirect(direct) else 0
            var m = 1
            var lowVal = 0
            for (i in 0 until lowBits) {
                val b = decodeBit(OFF_DIST_ALIGN + m)
                lowVal = lowVal or (b shl i)
                m = (m shl 1) or b
            }
            return (1 shl footer) + (high shl lowBits) + lowVal
        }

        private fun decodeTree(offset: Int, bits: Int): Int {
            var m = 1
            repeat(bits) {
                m = (m shl 1) or decodeBit(offset + m)
            }
            return m - (1 shl bits)
        }

        private fun decodeDirect(count: Int): Int {
            var result = 0
            repeat(count) {
                range = range ushr 1
                val bit: Int
                if (code >= range) {
                    code -= range
                    bit = 1
                } else {
                    bit = 0
                }
                result = (result shl 1) or bit
                while (range < TOP) {
                    range = (range shl 8) and 0xFFFF_FFFFL
                    code = ((code shl 8) and 0xFFFF_FFFFL) or readByte().toLong()
                }
            }
            return result
        }

        private fun decodeBit(offset: Int): Int {
            val prob = probs[offset]
            val bound = (range ushr PROB_BITS) * prob
            val bit: Int
            if (code < bound) {
                range = bound
                probs[offset] = prob + ((PROB_TOTAL - prob) ushr MOVE_BITS)
                bit = 0
            } else {
                code -= bound
                range -= bound
                probs[offset] = prob - (prob ushr MOVE_BITS)
                bit = 1
            }
            while (range < TOP) {
                range = (range shl 8) and 0xFFFF_FFFFL
                code = ((code shl 8) and 0xFFFF_FFFFL) or readByte().toLong()
            }
            return bit
        }

        private fun readByte(): Int = if (pos < payload.size) payload[pos++].toInt() and 0xFF else 0
    }
}
