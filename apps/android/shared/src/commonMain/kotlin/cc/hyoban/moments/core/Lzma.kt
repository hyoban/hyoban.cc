package cc.hyoban.moments.core

/**
 * Minimal classic LZMA1 (13-byte `.lzma` header + range-coded stream) decoder for static
 * build-packed resource tables (`cities.bin`, `gcj-area.bin`, `metro-lines.bin`, `ledger-rates.bin`).
 * Decodes directly into the exact target [ByteArray] without an intermediate ring-buffer allocation.
 */
object Lzma {
    fun readResource(owner: Class<*>, path: String): ByteArray? =
        owner.getResourceAsStream(path)?.use { decode(it.readBytes()) }

    fun decode(src: ByteArray): ByteArray {
        val props = src[0].toInt() and 0xFF
        val lc = props % 9
        val rem = props / 9
        val lp = rem % 5
        val pb = rem / 5

        var outSizeLong = 0L
        for (i in 0 until 8) {
            outSizeLong = outSizeLong or ((src[5 + i].toLong() and 0xFFL) shl (i * 8))
        }
        val outSize = outSizeLong.toInt()
        val out = ByteArray(outSize)
        if (outSize == 0) return out

        var inPos = 14 // Byte 13 is the leading 0x00 range-encoder byte.
        var code = 0
        for (i in 0 until 4) {
            code = (code shl 8) or (src[inPos++].toInt() and 0xFF)
        }
        var range = -1

        fun decodeBit(probs: ShortArray, index: Int): Int {
            if ((range and -0x1000000) == 0) {
                range = range shl 8
                code = (code shl 8) or (if (inPos < src.size) src[inPos++].toInt() and 0xFF else 0)
            }
            val p = probs[index].toInt()
            val bound = (range ushr 11) * p
            return if ((code xor Int.MIN_VALUE) < (bound xor Int.MIN_VALUE)) {
                range = bound
                probs[index] = (p + ((2048 - p) ushr 5)).toShort()
                0
            } else {
                range -= bound
                code -= bound
                probs[index] = (p - (p ushr 5)).toShort()
                1
            }
        }

        fun decodeBitTree(probs: ShortArray, offset: Int, numBits: Int): Int {
            var m = 1
            for (i in 0 until numBits) {
                m = (m shl 1) or decodeBit(probs, offset + m)
            }
            return m - (1 shl numBits)
        }

        fun decodeReverseBitTree(probs: ShortArray, offset: Int, numBits: Int): Int {
            var m = 1
            var symbol = 0
            for (i in 0 until numBits) {
                val bit = decodeBit(probs, offset + m)
                m = (m shl 1) or bit
                symbol = symbol or (bit shl i)
            }
            return symbol
        }

        fun decodeDirectBits(count: Int): Int {
            var res = 0
            for (i in 0 until count) {
                if ((range and -0x1000000) == 0) {
                    range = range shl 8
                    code = (code shl 8) or (if (inPos < src.size) src[inPos++].toInt() and 0xFF else 0)
                }
                range = range ushr 1
                res = res shl 1
                if ((code xor Int.MIN_VALUE) >= (range xor Int.MIN_VALUE)) {
                    code -= range
                    res = res or 1
                }
            }
            return res
        }

        fun probs(size: Int) = ShortArray(size) { 1024 }

        val isMatch = probs(12 * 16)
        val isRep = probs(12)
        val isRepG0 = probs(12)
        val isRepG1 = probs(12)
        val isRepG2 = probs(12)
        val isRep0Long = probs(12 * 16)
        val posSlotProbs = probs(4 * 64)
        val posDecoders = probs(115)
        val alignProbs = probs(16)
        val matchLenProbs = probs(514)
        val repLenProbs = probs(514)
        val litProbs = probs(0x300 shl (lc + lp))

        fun decodeLen(lenProbs: ShortArray, posState: Int): Int =
            if (decodeBit(lenProbs, 0) == 0) {
                2 + decodeBitTree(lenProbs, 2 + (posState shl 3), 3)
            } else if (decodeBit(lenProbs, 1) == 0) {
                10 + decodeBitTree(lenProbs, 130 + (posState shl 3), 3)
            } else {
                18 + decodeBitTree(lenProbs, 258, 8)
            }

        val posMask = (1 shl pb) - 1
        val litPosMask = (1 shl lp) - 1
        var state = 0
        var rep0 = 0
        var rep1 = 0
        var rep2 = 0
        var rep3 = 0
        var outPos = 0

        while (outPos < outSize) {
            val posState = outPos and posMask
            if (decodeBit(isMatch, (state shl 4) + posState) == 0) {
                val prevByte = if (outPos == 0) 0 else out[outPos - 1].toInt() and 0xFF
                val litOffset = (((outPos and litPosMask) shl lc) + (prevByte ushr (8 - lc))) * 0x300
                var symbol = 1
                if (state < 7) {
                    while (symbol < 0x100) {
                        symbol = (symbol shl 1) or decodeBit(litProbs, litOffset + symbol)
                    }
                } else {
                    var matchByte = out[outPos - rep0 - 1].toInt() and 0xFF
                    while (symbol < 0x100) {
                        val matchBit = (matchByte ushr 7) and 1
                        matchByte = matchByte shl 1
                        val bit = decodeBit(litProbs, litOffset + ((1 + matchBit) shl 8) + symbol)
                        symbol = (symbol shl 1) or bit
                        if (matchBit != bit) {
                            while (symbol < 0x100) {
                                symbol = (symbol shl 1) or decodeBit(litProbs, litOffset + symbol)
                            }
                            break
                        }
                    }
                }
                out[outPos++] = symbol.toByte()
                state = when {
                    state <= 3 -> 0
                    state <= 9 -> state - 3
                    else -> state - 6
                }
            } else {
                val len: Int
                if (decodeBit(isRep, state) == 0) {
                    rep3 = rep2
                    rep2 = rep1
                    rep1 = rep0
                    len = decodeLen(matchLenProbs, posState)
                    state = if (state < 7) 7 else 10
                    val posSlot = decodeBitTree(posSlotProbs, minOf(len - 2, 3) shl 6, 6)
                    if (posSlot < 4) {
                        rep0 = posSlot
                    } else {
                        val directBits = (posSlot ushr 1) - 1
                        var dist = (2 or (posSlot and 1)) shl directBits
                        if (posSlot < 14) {
                            dist += decodeReverseBitTree(posDecoders, dist - posSlot, directBits)
                        } else {
                            dist += decodeDirectBits(directBits - 4) shl 4
                            dist += decodeReverseBitTree(alignProbs, 0, 4)
                        }
                        rep0 = dist
                    }
                } else {
                    if (decodeBit(isRepG0, state) == 0) {
                        if (decodeBit(isRep0Long, (state shl 4) + posState) == 0) {
                            state = if (state < 7) 9 else 11
                            out[outPos] = out[outPos - rep0 - 1]
                            outPos++
                            continue
                        }
                    } else {
                        val dist: Int
                        if (decodeBit(isRepG1, state) == 0) {
                            dist = rep1
                        } else {
                            if (decodeBit(isRepG2, state) == 0) {
                                dist = rep2
                            } else {
                                dist = rep3
                                rep3 = rep2
                            }
                            rep2 = rep1
                        }
                        rep1 = rep0
                        rep0 = dist
                    }
                    len = decodeLen(repLenProbs, posState)
                    state = if (state < 7) 8 else 11
                }
                for (i in 0 until len) {
                    out[outPos] = out[outPos - rep0 - 1]
                    outPos++
                }
            }
        }
        return out
    }
}
