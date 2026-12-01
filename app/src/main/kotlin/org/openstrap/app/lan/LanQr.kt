// ISO/IEC 18004 QR code tables, masks and bit positions are fixed spec constants.
@file:Suppress("MagicNumber")

package org.openstrap.app.lan

/**
 * Minimal self-contained ISO/IEC 18004 QR Code encoder (Byte mode, Error Correction Level L, Versions 1..10).
 *
 * Keeps QR pairing 100% local with zero third-party dependencies. Supports payloads up to 271 UTF-8 bytes, which
 * comfortably covers the `unstrap://lan?host=...&port=...&token=...&fp=...` pairing URI (~160 bytes).
 */
object LanQr {
    class Matrix(val size: Int, private val modules: BooleanArray) {
        operator fun get(x: Int, y: Int): Boolean = modules[y * size + x]
    }

    // Version 1..10 Level L parameters: (totalCodewords, ecCodewordsPerBlock, numBlocks)
    private val VERSION_PARAMS = arrayOf(
        intArrayOf(0, 0, 0), // unused index 0
        intArrayOf(26, 7, 1), // V1: 19 data bytes (cap 17)
        intArrayOf(44, 10, 1), // V2: 34 data bytes (cap 32)
        intArrayOf(70, 15, 1), // V3: 55 data bytes (cap 53)
        intArrayOf(100, 20, 1), // V4: 80 data bytes (cap 78)
        intArrayOf(134, 26, 1), // V5: 108 data bytes (cap 106)
        intArrayOf(172, 18, 2), // V6: 136 data bytes (cap 134)
        intArrayOf(196, 20, 2), // V7: 156 data bytes (cap 154)
        intArrayOf(242, 24, 2), // V8: 194 data bytes (cap 192)
        intArrayOf(292, 30, 2), // V9: 232 data bytes (cap 230)
        intArrayOf(346, 18, 4), // V10: 274 data bytes (cap 271)
    )

    private val FORMAT_INFO_L = intArrayOf(
        0x77C4, 0x72F3, 0x7DAA, 0x789D, 0x662F, 0x6318, 0x6C41, 0x6976,
    )

    /** Encodes [text] as a QR code [Matrix], or returns null if [text] exceeds the supported 271-byte capacity. */
    fun encode(text: String): Matrix? {
        val data = text.toByteArray(Charsets.UTF_8)
        val version = chooseVersion(data.size) ?: return null
        val params = VERSION_PARAMS[version]
        val totalCodewords = params[0]
        val ecPerBlock = params[1]
        val numBlocks = params[2]
        val dataCodewords = totalCodewords - ecPerBlock * numBlocks

        val encodedData = encodeDataCodewords(data, version, dataCodewords)
        val allCodewords = interleaveWithEcc(encodedData, numBlocks, ecPerBlock)

        val size = version * 4 + 17
        val isFunction = BooleanArray(size * size)
        val baseModules = BooleanArray(size * size)
        QrPatterns.drawFunctionPatterns(version, size, baseModules, isFunction)
        QrPatterns.placeCodewords(size, baseModules, isFunction, allCodewords)

        var bestMask = 0
        var bestPenalty = Int.MAX_VALUE
        var bestModules = baseModules
        for (mask in 0..7) {
            val candidate = baseModules.copyOf()
            QrPatterns.applyMask(size, candidate, isFunction, mask)
            QrPatterns.drawFormatBits(size, candidate, FORMAT_INFO_L[mask])
            val penalty = QrPatterns.penaltyScore(size, candidate)
            if (penalty < bestPenalty) {
                bestPenalty = penalty
                bestMask = mask
                bestModules = candidate
            }
        }
        QrPatterns.drawFormatBits(size, bestModules, FORMAT_INFO_L[bestMask])
        return Matrix(size, bestModules)
    }

    private fun chooseVersion(byteLen: Int): Int? {
        for (v in 1..10) {
            val params = VERSION_PARAMS[v]
            val dataCodewords = params[0] - params[1] * params[2]
            val headerBits = 4 + if (v <= 9) 8 else 16
            if ((headerBits + byteLen * 8 + 7) / 8 <= dataCodewords) return v
        }
        return null
    }

    private fun encodeDataCodewords(data: ByteArray, version: Int, capacity: Int): ByteArray {
        val bits = ArrayList<Boolean>(capacity * 8)
        fun appendBits(value: Int, count: Int) {
            for (i in count - 1 downTo 0) bits.add(((value ushr i) and 1) != 0)
        }
        // Mode indicator: Byte (0100)
        appendBits(0b0100, 4)
        // Character count indicator: 8 bits for V1..9, 16 bits for V10+
        appendBits(data.size, if (version <= 9) 8 else 16)
        for (b in data) appendBits(b.toInt() and 0xFF, 8)
        // Terminator (up to 4 zero bits)
        val maxBits = capacity * 8
        val terminator = minOf(4, maxBits - bits.size)
        appendBits(0, terminator)
        // Pad to byte boundary
        while (bits.size % 8 != 0) bits.add(false)

        val out = ByteArray(capacity)
        val writtenBytes = bits.size / 8
        for (i in 0 until writtenBytes) {
            var v = 0
            for (b in 0 until 8) {
                if (bits[i * 8 + b]) v = v or (1 shl (7 - b))
            }
            out[i] = v.toByte()
        }
        var pad = 0
        for (i in writtenBytes until capacity) {
            out[i] = if (pad % 2 == 0) 0xEC.toByte() else 0x11.toByte()
            pad++
        }
        return out
    }

    private fun interleaveWithEcc(data: ByteArray, numBlocks: Int, ecLen: Int): ByteArray {
        val shortBlockLen = data.size / numBlocks
        val longBlocks = data.size % numBlocks
        val shortBlocks = numBlocks - longBlocks
        val dataBlocks = ArrayList<ByteArray>(numBlocks)
        val ecBlocks = ArrayList<ByteArray>(numBlocks)
        var offset = 0
        for (i in 0 until numBlocks) {
            val len = shortBlockLen + if (i >= shortBlocks) 1 else 0
            val block = data.copyOfRange(offset, offset + len)
            offset += len
            dataBlocks.add(block)
            ecBlocks.add(reedSolomon(block, ecLen))
        }
        val out = ByteArray(data.size + numBlocks * ecLen)
        var pos = 0
        val maxDataLen = shortBlockLen + if (longBlocks > 0) 1 else 0
        for (i in 0 until maxDataLen) {
            for (b in dataBlocks) {
                if (i < b.size) out[pos++] = b[i]
            }
        }
        for (i in 0 until ecLen) {
            for (ec in ecBlocks) {
                out[pos++] = ec[i]
            }
        }
        return out
    }

    private fun reedSolomon(data: ByteArray, degree: Int): ByteArray {
        val gen = ByteArray(degree)
        gen[degree - 1] = 1
        var root = 1
        repeat(degree) {
            for (j in 0 until degree) {
                val prod = gfMul(gen[j].toInt() and 0xFF, root)
                val next = if (j + 1 < degree) gen[j + 1].toInt() and 0xFF else 0
                gen[j] = (prod xor next).toByte()
            }
            root = gfMul(root, 0x02)
        }
        val rem = ByteArray(degree)
        for (b in data) {
            val factor = (b.toInt() and 0xFF) xor (rem[0].toInt() and 0xFF)
            System.arraycopy(rem, 1, rem, 0, degree - 1)
            rem[degree - 1] = 0
            for (j in 0 until degree) {
                rem[j] = ((rem[j].toInt() and 0xFF) xor gfMul(gen[j].toInt() and 0xFF, factor)).toByte()
            }
        }
        return rem
    }

    private fun gfMul(x: Int, y: Int): Int {
        var z = 0
        for (i in 7 downTo 0) {
            z = (z shl 1) xor ((z ushr 7) * 0x11D)
            z = z xor (((y ushr i) and 1) * x)
        }
        return z
    }
}

private object QrPatterns {
    private val ALIGNMENT_POSITIONS = arrayOf(
        intArrayOf(),
        intArrayOf(),
        intArrayOf(6, 18),
        intArrayOf(6, 22),
        intArrayOf(6, 26),
        intArrayOf(6, 30),
        intArrayOf(6, 34),
        intArrayOf(6, 22, 38),
        intArrayOf(6, 24, 42),
        intArrayOf(6, 26, 46),
        intArrayOf(6, 28, 50),
    )

    private val VERSION_INFO = intArrayOf(
        0, 0, 0, 0, 0, 0, 0,
        0x07C94, 0x085BC, 0x09A99, 0x0A4D3,
    )

    fun drawFunctionPatterns(version: Int, size: Int, modules: BooleanArray, isFunction: BooleanArray) {
        val setFunc: (Int, Int, Boolean) -> Unit = { x, y, dark ->
            if (x in 0 until size && y in 0 until size) {
                modules[y * size + x] = dark
                isFunction[y * size + x] = true
            }
        }
        for (i in 0 until size) {
            setFunc(6, i, i % 2 == 0)
            setFunc(i, 6, i % 2 == 0)
        }
        drawFinder(3, 3, setFunc)
        drawFinder(size - 4, 3, setFunc)
        drawFinder(3, size - 4, setFunc)
        drawAlignmentPatterns(ALIGNMENT_POSITIONS[version], setFunc)
        reserveFormatAndVersion(version, size, setFunc)
    }

    private fun drawFinder(cx: Int, cy: Int, setFunc: (Int, Int, Boolean) -> Unit) {
        for (dy in -4..4) {
            for (dx in -4..4) {
                val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                setFunc(cx + dx, cy + dy, dist != 2 && dist != 4)
            }
        }
    }

    private fun drawAlignmentPatterns(align: IntArray, setFunc: (Int, Int, Boolean) -> Unit) {
        for (i in align.indices) {
            for (j in align.indices) {
                if (isFinderCorner(i, j, align.lastIndex)) continue
                val cx = align[i]
                val cy = align[j]
                for (dy in -2..2) {
                    for (dx in -2..2) {
                        val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                        setFunc(cx + dx, cy + dy, dist != 1)
                    }
                }
            }
        }
    }

    private fun isFinderCorner(i: Int, j: Int, last: Int): Boolean {
        val topLeft = i == 0 && j == 0
        val topRight = i == 0 && j == last
        val bottomLeft = i == last && j == 0
        return topLeft || topRight || bottomLeft
    }

    private fun reserveFormatAndVersion(version: Int, size: Int, setFunc: (Int, Int, Boolean) -> Unit) {
        for (i in 0..8) {
            if (i != 6) {
                setFunc(8, i, false)
                setFunc(i, 8, false)
            }
        }
        for (i in 0..7) {
            setFunc(size - 1 - i, 8, false)
            setFunc(8, size - 1 - i, false)
        }
        setFunc(8, size - 8, true)

        if (version >= 7) {
            val bits = VERSION_INFO[version]
            for (i in 0 until 18) {
                val dark = ((bits ushr i) and 1) != 0
                val a = size - 11 + i % 3
                val b = i / 3
                setFunc(a, b, dark)
                setFunc(b, a, dark)
            }
        }
    }

    fun drawFormatBits(size: Int, modules: BooleanArray, bits: Int) {
        fun set(x: Int, y: Int, dark: Boolean) { modules[y * size + x] = dark }
        for (i in 0..5) set(8, i, ((bits ushr i) and 1) != 0)
        set(8, 7, ((bits ushr 6) and 1) != 0)
        set(8, 8, ((bits ushr 7) and 1) != 0)
        set(7, 8, ((bits ushr 8) and 1) != 0)
        for (i in 9..14) set(14 - i, 8, ((bits ushr i) and 1) != 0)
        for (i in 0..7) set(size - 1 - i, 8, ((bits ushr i) and 1) != 0)
        for (i in 8..14) set(8, size - 15 + i, ((bits ushr i) and 1) != 0)
        set(8, size - 8, true)
    }

    fun placeCodewords(size: Int, modules: BooleanArray, isFunction: BooleanArray, codewords: ByteArray) {
        var bitIndex = 0
        val totalBits = codewords.size * 8
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right = 5
            for (vert in 0 until size) {
                for (j in 0..1) {
                    val x = right - j
                    val upward = ((right + 1) and 2) == 0
                    val y = if (upward) size - 1 - vert else vert
                    if (!isFunction[y * size + x] && bitIndex < totalBits) {
                        val dark = (((codewords[bitIndex ushr 3].toInt() and 0xFF) ushr (7 - (bitIndex and 7))) and 1) != 0
                        modules[y * size + x] = dark
                        bitIndex++
                    }
                }
            }
            right -= 2
        }
    }

    fun applyMask(size: Int, modules: BooleanArray, isFunction: BooleanArray, mask: Int) {
        for (y in 0 until size) {
            for (x in 0 until size) {
                if (isFunction[y * size + x]) continue
                val invert = when (mask) {
                    0 -> (x + y) % 2 == 0
                    1 -> y % 2 == 0
                    2 -> x % 3 == 0
                    3 -> (x + y) % 3 == 0
                    4 -> (x / 3 + y / 2) % 2 == 0
                    5 -> (x * y) % 2 + (x * y) % 3 == 0
                    6 -> ((x * y) % 2 + (x * y) % 3) % 2 == 0
                    7 -> ((x + y) % 2 + (x * y) % 3) % 2 == 0
                    else -> false
                }
                if (invert) modules[y * size + x] = !modules[y * size + x]
            }
        }
    }

    fun penaltyScore(size: Int, modules: BooleanArray): Int {
        var score = 0
        // Adjacent modules in row/col with same color
        for (y in 0 until size) {
            var runColor = modules[y * size]
            var runLen = 1
            for (x in 1 until size) {
                val c = modules[y * size + x]
                if (c == runColor) {
                    runLen++
                } else {
                    if (runLen >= 5) score += 3 + (runLen - 5)
                    runColor = c
                    runLen = 1
                }
            }
            if (runLen >= 5) score += 3 + (runLen - 5)
        }
        for (x in 0 until size) {
            var runColor = modules[x]
            var runLen = 1
            for (y in 1 until size) {
                val c = modules[y * size + x]
                if (c == runColor) {
                    runLen++
                } else {
                    if (runLen >= 5) score += 3 + (runLen - 5)
                    runColor = c
                    runLen = 1
                }
            }
            if (runLen >= 5) score += 3 + (runLen - 5)
        }
        // 2x2 blocks of same color
        for (y in 0 until size - 1) {
            for (x in 0 until size - 1) {
                val c = modules[y * size + x]
                if (c == modules[y * size + x + 1] && c == modules[(y + 1) * size + x] && c == modules[(y + 1) * size + x + 1]) {
                    score += 3
                }
            }
        }
        return score
    }
}
