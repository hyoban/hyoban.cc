package cc.hyoban.moments.data.media

/**
 * Where a HEIF's EXIF item ends, as its first bytes say. EXIF readers take the item in as one
 * block, and a phone's can run far past a file's start: OPPO's carry a thumbnail of over 400 kB in it.
 */
object HeifExif {
    /** The offset just past [head]'s EXIF item; null when [head] isn't a HEIF or doesn't say where it is. */
    fun end(head: ByteArray): Long? = runCatching { find(head) }.getOrNull()

    private class Box(val type: String, val body: Int, val end: Long)

    private fun find(d: ByteArray): Long? {
        if (d.size < 12 || String(d, 4, 4, Charsets.ISO_8859_1) != "ftyp") return null
        val meta = boxes(d, 0, d.size.toLong()).firstOrNull { it.type == "meta" }?.takeIf { it.end <= d.size } ?: return null
        val inner = boxes(d, meta.body + 4, meta.end)
        val iinf = inner.firstOrNull { it.type == "iinf" } ?: return null
        val iloc = inner.firstOrNull { it.type == "iloc" } ?: return null
        val ids = exifIds(d, iinf).ifEmpty { return null }
        return extents(d, iloc).filterKeys { it in ids }.values.flatten()
            .takeIf { it.isNotEmpty() && it.none { (_, length) -> length == 0L } }
            ?.maxOf { (at, length) -> at + length }
    }

    /** The boxes from [start] to [end], the last one perhaps running past what [d] holds. */
    private fun boxes(d: ByteArray, start: Int, end: Long): List<Box> = buildList {
        var at = start.toLong()
        while (at + 8 <= end && at + 8 <= d.size) {
            val i = at.toInt()
            val size = num(d, i, 4)
            val type = String(d, i + 4, 4, Charsets.ISO_8859_1)
            val (header, length) = when (size) {
                0L -> 8 to end - at
                1L -> 16 to num(d, i + 8, 8)
                else -> 8 to size
            }
            if (length < header) break
            add(Box(type, i + header, at + length))
            at += length
        }
    }

    /** The ids of the EXIF items [iinf] lists. */
    private fun exifIds(d: ByteArray, iinf: Box): Set<Long> {
        val wide = d[iinf.body].toInt() != 0
        val first = iinf.body + 4 + if (wide) 4 else 2
        return boxes(d, first, iinf.end).filter { it.type == "infe" }.mapNotNull { infe ->
            val version = d[infe.body].toInt()
            if (version < 2) return@mapNotNull null
            val idSize = if (version == 2) 2 else 4
            val at = infe.body + 4
            num(d, at, idSize).takeIf { String(d, at + idSize + 2, 4, Charsets.ISO_8859_1) == "Exif" }
        }.toSet()
    }

    /** Each item's extents in the file, as offset and length, from [iloc]; items kept elsewhere than the file are left out. */
    private fun extents(d: ByteArray, iloc: Box): Map<Long, List<Pair<Long, Long>>> {
        val version = d[iloc.body].toInt()
        var at = iloc.body + 4
        val offsetSize = d[at].toInt() shr 4 and 0xf
        val lengthSize = d[at].toInt() and 0xf
        val baseSize = d[at + 1].toInt() shr 4 and 0xf
        val indexSize = if (version == 1 || version == 2) d[at + 1].toInt() and 0xf else 0
        at += 2
        val countSize = if (version < 2) 2 else 4
        val count = num(d, at, countSize)
        at += countSize
        val found = mutableMapOf<Long, List<Pair<Long, Long>>>()
        repeat(count.toInt()) {
            val id = num(d, at, countSize)
            at += countSize
            val method = if (version == 1 || version == 2) num(d, at, 2).toInt() and 0xf else 0
            if (version == 1 || version == 2) at += 2
            at += 2 // data reference index
            val base = num(d, at, baseSize)
            at += baseSize
            val extents = num(d, at, 2).toInt()
            at += 2
            val list = List(extents) {
                at += indexSize
                val offset = num(d, at, offsetSize)
                at += offsetSize
                val length = num(d, at, lengthSize)
                at += lengthSize
                base + offset to length
            }
            if (method == 0) found[id] = list
        }
        return found
    }

    /** The big-endian number of [size] bytes at [at]; 0 for none. */
    private fun num(d: ByteArray, at: Int, size: Int): Long {
        require(at + size <= d.size)
        var value = 0L
        for (i in 0 until size) value = (value shl 8) or (d[at + i].toLong() and 0xff)
        return value
    }
}
