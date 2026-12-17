package cc.hyoban.moments.core

/** Reads unsigned and ZigZag-signed base-128 varints and UTF-8 strings from [bytes]. */
class VarintReader(private val bytes: ByteArray) {
    private var pos = 0

    fun uvar(): Int {
        var value = 0
        var shift = 0
        while (true) {
            val b = bytes[pos++].toInt() and 0xff
            value = value or ((b and 0x7f) shl shift)
            if ((b and 0x80) == 0) return value
            shift += 7
        }
    }

    fun svar(): Int {
        val raw = uvar()
        return (raw ushr 1) xor -(raw and 1)
    }

    fun utf8(): String {
        val length = uvar()
        if (length == 0) return ""
        val out = bytes.decodeToString(pos, pos + length)
        pos += length
        return out
    }
}
