package com.mkm.frame.engine

/**
 * An ISO-BMFF box. For boxes inside moov the bytes are kept in memory ([data] is the whole
 * moov payload buffer, [offset] the box start inside it). Top-level boxes only carry positions.
 */
class Box(
    val type: String,
    val filePos: Long,          // absolute position of the box start in the file
    val size: Long,             // total size including header
    val headerSize: Int,
    val data: ByteArray? = null,
    val offset: Int = 0,
) {
    val children = mutableListOf<Box>()
    val bodyPos get() = offset + headerSize
    val bodySize get() = (size - headerSize).toInt()

    fun body(): ByteArray = data!!.copyOfRange(bodyPos, bodyPos + bodySize)
    fun raw(): ByteArray = data!!.copyOfRange(offset, offset + size.toInt())

    fun child(type: String) = children.firstOrNull { it.type == type }
    fun all(type: String) = children.filter { it.type == type }
    fun path(vararg types: String): Box? {
        var b: Box? = this
        for (t in types) b = b?.child(t) ?: return null
        return b
    }

    override fun toString() = "$type@$filePos($size)"

    companion object {
        val CONTAINERS = setOf("moov", "trak", "mdia", "minf", "stbl", "edts", "dinf", "udta", "mvex", "tref", "ilst", "wave")

        /** Parses boxes contained in [data] between [start] and [end]. */
        fun parseTree(data: ByteArray, start: Int, end: Int, baseFilePos: Long): List<Box> {
            val out = mutableListOf<Box>()
            var p = start
            while (p + 8 <= end) {
                var size = data.u32(p)
                val type = data.fourcc(p + 4)
                var hdr = 8
                if (size == 1L) { size = data.u64(p + 8); hdr = 16 }
                else if (size == 0L) size = (end - p).toLong()
                if (size < hdr || p + size > end) break // garbage/padding at the end
                if (type == "uuid") hdr += 16
                val box = Box(type, baseFilePos + p, size, hdr, data, p)
                val bodyStart = p + hdr
                val boxEnd = (p + size).toInt()
                when {
                    type in CONTAINERS -> box.children += parseTree(data, bodyStart, boxEnd, baseFilePos)
                    type == "meta" -> {
                        // ISO meta is a FullBox (4 extra bytes); QuickTime meta is not.
                        val skip = if (bodyStart + 8 <= boxEnd && data.fourcc(bodyStart + 4) == "hdlr") 0 else 4
                        box.children += parseTree(data, bodyStart + skip, boxEnd, baseFilePos)
                    }
                }
                out += box
                p = boxEnd
            }
            return out
        }

        /** Scans top-level boxes of a file without loading payloads. */
        fun scanTop(src: ByteSource): List<Box> {
            val out = mutableListOf<Box>()
            var p = 0L
            val total = src.size
            while (p + 8 <= total) {
                val h = src.read(p, minOf(16L, total - p).toInt())
                var size = h.u32(0)
                val type = h.fourcc(4)
                var hdr = 8
                if (size == 1L) { if (h.size < 16) break; size = h.u64(8); hdr = 16 }
                else if (size == 0L) size = total - p
                if (size < hdr) break
                if (p + size > total) {
                    // Truncated last box: keep what exists (common with interrupted recordings).
                    out += Box(type, p, total - p, hdr)
                    break
                }
                out += Box(type, p, size, hdr)
                p += size
            }
            return out
        }
    }
}
