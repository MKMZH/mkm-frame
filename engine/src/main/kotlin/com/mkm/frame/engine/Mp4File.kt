package com.mkm.frame.engine

class SttsEntry(val count: Long, val delta: Long)
class StscEntry(val firstChunk: Long, val samplesPerChunk: Long, val descIndex: Long)

class ColorInfo(val primaries: Int, val transfer: Int, val matrix: Int, val fullRange: Boolean?, val kind: String) {
    val isHdr get() = transfer == 16 || transfer == 18
    val transferName get() = when (transfer) { 1 -> "BT.709"; 16 -> "PQ (HDR10)"; 18 -> "HLG"; 14, 15 -> "BT.2020"; 13 -> "sRGB"; 6 -> "BT.601"; 2 -> "غير محدد"; else -> "رمز $transfer" }
    val primariesName get() = when (primaries) { 1 -> "BT.709"; 9 -> "BT.2020"; 12 -> "Display P3"; 6, 5 -> "BT.601"; 2 -> "غير محدد"; else -> "رمز $primaries" }
}

class Track(val trak: Box, private val file: Mp4File) {
    val tkhd = trak.child("tkhd") ?: throw Mp4Exception("مسار بدون tkhd")
    val mdia = trak.child("mdia") ?: throw Mp4Exception("مسار بدون mdia")
    val mdhd = mdia.child("mdhd") ?: throw Mp4Exception("مسار بدون mdhd")
    val handler: String = mdia.child("hdlr")?.let { it.data!!.fourcc(it.bodyPos + 8) } ?: "????"
    val stbl: Box = mdia.path("minf", "stbl") ?: throw Mp4Exception("مسار بدون stbl")

    val trackId: Long
    val tkhdDuration: Long
    val matrix: IntArray
    init {
        val d = tkhd.data!!; val b = tkhd.bodyPos
        val v = d.u8(b)
        if (v == 1) { trackId = d.u32(b + 20); tkhdDuration = d.u64(b + 28) }
        else { trackId = d.u32(b + 12); tkhdDuration = d.u32(b + 20) }
        val mOff = b + (if (v == 1) 52 else 40)
        matrix = IntArray(9) { d.i32(mOff + it * 4) }
    }

    val timescale: Long
    val mediaDuration: Long
    init {
        val d = mdhd.data!!; val b = mdhd.bodyPos
        if (d.u8(b) == 1) { timescale = d.u32(b + 20); mediaDuration = d.u64(b + 24) }
        else { timescale = d.u32(b + 12); mediaDuration = d.u32(b + 16) }
    }

    /** Rotation in degrees derived from the tkhd matrix (0, 90, 180, 270). */
    val rotation: Int get() {
        val a = matrix[0]; val bb = matrix[1]
        return when {
            a == 0 && bb > 0 -> 90
            a < 0 && bb == 0 -> 180
            a == 0 && bb < 0 -> 270
            else -> 0
        }
    }

    // ---------- stsd ----------
    val stsd: Box = stbl.child("stsd") ?: throw Mp4Exception("مسار بدون stsd")
    val sampleEntryCount: Long = stsd.data!!.u32(stsd.bodyPos + 4)
    val codec: String = stsd.data!!.fourcc(stsd.bodyPos + 12)
    private val entryStart = stsd.bodyPos + 8
    private val entrySize = stsd.data!!.u32(entryStart).toInt()

    val width: Int get() = if (handler == "vide") stsd.data!!.u16(entryStart + 32) else 0
    val height: Int get() = if (handler == "vide") stsd.data!!.u16(entryStart + 34) else 0

    /** Child boxes of the first sample entry (avcC, hvcC, colr, esds, ...). */
    val entryChildren: List<Box> by lazy {
        val d = stsd.data!!
        val headerLen = when (handler) {
            "vide" -> 86
            "soun" -> {
                val ver = d.u16(entryStart + 16)
                36 + when (ver) { 1 -> 16; 2 -> 36; else -> 0 }
            }
            else -> 16
        }
        val s = entryStart + headerLen
        val e = entryStart + entrySize
        if (s >= e) emptyList() else Box.parseTree(d, s, e, 0)
    }

    val channels: Int get() = if (handler == "soun") stsd.data!!.u16(entryStart + 24) else 0
    val sampleRate: Long get() = if (handler == "soun") stsd.data!!.u32(entryStart + 32) ushr 16 else 0

    /** AAC AudioSpecificConfig from esds (null if absent). */
    val audioSpecificConfig: ByteArray? get() {
        val esds = entryChildren.firstOrNull { it.type == "esds" } ?: entryChildren.firstOrNull { it.type == "wave" }?.child("esds") ?: return null
        val d = esds.data!!
        var p = esds.bodyPos + 4
        val end = esds.offset + esds.size.toInt()
        fun len(): Int { var n = 0; repeat(4) { val b = d.u8(p++); n = (n shl 7) or (b and 0x7F); if (b and 0x80 == 0) return n }; return n }
        while (p < end) {
            val tag = d.u8(p++); val l = len()
            when (tag) {
                0x03 -> { p += 2; val f = d.u8(p++); if (f and 0x80 != 0) p += 2; if (f and 0x40 != 0) p += 1 + d.u8(p); if (f and 0x20 != 0) p += 2 }
                0x04 -> p += 13
                0x05 -> return d.copyOfRange(p, minOf(p + l, end))
                else -> p += l
            }
        }
        return null
    }
    /** AAC sampling_frequency_index (0..12), or null. */
    val aacSampleRateIndex: Int? get() {
        val c = audioSpecificConfig ?: return null
        if (c.size < 2) return null
        val idx = ((c.u8(0) and 0x07) shl 1) or (c.u8(1) ushr 7)
        return idx.takeIf { it in 0..12 }
    }

    val color: ColorInfo? get() {
        val c = entryChildren.firstOrNull { it.type == "colr" } ?: return null
        val d = c.data!!; val b = c.bodyPos
        return when (d.fourcc(b)) {
            "nclx" -> ColorInfo(d.u16(b + 4), d.u16(b + 6), d.u16(b + 8), (d.u8(b + 10) and 0x80) != 0, "nclx")
            "nclc" -> ColorInfo(d.u16(b + 4), d.u16(b + 6), d.u16(b + 8), null, "nclc")
            else -> null
        }
    }
    val hasDolbyVision get() = entryChildren.any { it.type == "dvcC" || it.type == "dvvC" || it.type == "dvwC" }
    val hasHdrMetadata get() = entryChildren.any { it.type == "mdcv" || it.type == "clli" }

    /** Human readable codec profile, e.g. "HEVC Main 10" or "H.264 High". */
    val codecProfile: String get() {
        entryChildren.firstOrNull { it.type == "hvcC" }?.let { b ->
            val d = b.data!!; val p = b.bodyPos
            val idc = d.u8(p + 1) and 0x1F
            val depth = (d.u8(p + 17) and 7) + 8
            val name = when (idc) { 1 -> "Main"; 2 -> "Main 10"; 3 -> "Main Still"; 4 -> "RExt"; else -> "profile $idc" }
            return "HEVC $name (${depth}-bit)"
        }
        entryChildren.firstOrNull { it.type == "avcC" }?.let { b ->
            val d = b.data!!; val p = b.bodyPos
            val name = when (d.u8(p + 1)) { 66 -> "Baseline"; 77 -> "Main"; 88 -> "Extended"; 100 -> "High"; 110 -> "High 10"; 122 -> "High 4:2:2"; 244 -> "High 4:4:4"; else -> "profile ${d.u8(p + 1)}" }
            return "H.264 $name L${d.u8(p + 3) / 10.0}"
        }
        return when (codec) { "mp4a" -> "AAC"; "Opus" -> "Opus"; "ac-3" -> "AC-3"; "ec-3" -> "E-AC-3"; else -> codec }
    }

    // ---------- sample tables ----------
    val stts: List<SttsEntry> by lazy {
        val b = stbl.child("stts") ?: return@lazy emptyList()
        val d = b.data!!; val n = d.u32(b.bodyPos + 4).toInt()
        List(n) { SttsEntry(d.u32(b.bodyPos + 8 + it * 8), d.u32(b.bodyPos + 12 + it * 8)) }
    }
    val stsc: List<StscEntry> by lazy {
        val b = stbl.child("stsc") ?: return@lazy emptyList()
        val d = b.data!!; val n = d.u32(b.bodyPos + 4).toInt()
        List(n) { StscEntry(d.u32(b.bodyPos + 8 + it * 12), d.u32(b.bodyPos + 12 + it * 12), d.u32(b.bodyPos + 16 + it * 12)) }
    }
    val sampleSizes: IntArray by lazy {
        stbl.child("stsz")?.let { b ->
            val d = b.data!!; val fixed = d.u32(b.bodyPos + 4); val n = d.u32(b.bodyPos + 8).toInt()
            if (fixed != 0L) IntArray(n) { fixed.toInt() } else IntArray(n) { d.i32(b.bodyPos + 12 + it * 4) }
        } ?: stbl.child("stz2")?.let { b ->
            val d = b.data!!; val field = d.u8(b.bodyPos + 7); val n = d.u32(b.bodyPos + 8).toInt(); val s = b.bodyPos + 12
            IntArray(n) { i -> when (field) { 4 -> (d.u8(s + i / 2) ushr (if (i % 2 == 0) 4 else 0)) and 0xF; 8 -> d.u8(s + i); else -> d.u16(s + i * 2) } }
        } ?: throw Mp4Exception("مسار بدون جدول أحجام")
    }
    val chunkOffsets: LongArray by lazy {
        stbl.child("stco")?.let { b ->
            val d = b.data!!; val n = d.u32(b.bodyPos + 4).toInt()
            LongArray(n) { d.u32(b.bodyPos + 8 + it * 4) }
        } ?: stbl.child("co64")?.let { b ->
            val d = b.data!!; val n = d.u32(b.bodyPos + 4).toInt()
            LongArray(n) { d.u64(b.bodyPos + 8 + it * 8) }
        } ?: throw Mp4Exception("مسار بدون جدول إزاحات")
    }
    val usesCo64 get() = stbl.child("co64") != null

    val sampleCount get() = sampleSizes.size
    val totalBytes: Long by lazy { sampleSizes.fold(0L) { a, s -> a + s } }
    val sttsTotal: Long by lazy { stts.fold(0L) { a, e -> a + e.count * e.delta } }
    val durationSec: Double get() = if (timescale > 0) sttsTotal.toDouble() / timescale else 0.0

    /** Number of samples in each chunk. */
    val samplesPerChunk: LongArray by lazy {
        val n = chunkOffsets.size
        val out = LongArray(n)
        for ((i, e) in stsc.withIndex()) {
            val last = if (i + 1 < stsc.size) stsc[i + 1].firstChunk - 1 else n.toLong()
            for (c in e.firstChunk..last) if (c in 1..n) out[(c - 1).toInt()] = e.samplesPerChunk
        }
        out
    }

    /** Byte size of each chunk (sum of its samples). */
    val chunkSizes: LongArray by lazy {
        val out = LongArray(chunkOffsets.size)
        var s = 0
        for (c in out.indices) {
            var total = 0L
            repeat(samplesPerChunk[c].toInt()) { if (s < sampleSizes.size) total += sampleSizes[s++] }
            out[c] = total
        }
        out
    }

    /** Average and exact frame rate from the real sample timing (not from metadata). */
    val fps: Double get() = if (sttsTotal > 0) sampleCount.toDouble() * timescale / sttsTotal else 0.0
    val isConstantFrameRate: Boolean get() {
        if (stts.isEmpty()) return false
        val main = stts.maxBy { it.count }
        // Allow the last frame to differ (very common), everything else must match within 1%.
        return stts.filter { it !== stts.last() || stts.size == 1 }.all { kotlin.math.abs(it.delta - main.delta) <= maxOf(1L, main.delta / 100) }
    }
    val bitrate: Double get() = if (durationSec > 0) totalBytes * 8 / durationSec else 0.0

    fun edit(): Box? = trak.path("edts", "elst")
}

/** A parsed MP4/MOV file: top-level layout plus the in-memory moov tree. */
class Mp4File(val src: ByteSource) {
    val top: List<Box> = Box.scanTop(src)
    val moovTop: Box = top.firstOrNull { it.type == "moov" } ?: throw Mp4Exception("الملف لا يحتوي على moov (ليس MP4 صالحًا أو أنه تالف)")
    val moov: Box
    init {
        if (moovTop.size > 256L * 1024 * 1024) throw Mp4Exception("moov كبير بشكل غير طبيعي")
        val bytes = src.read(moovTop.filePos, moovTop.size.toInt())
        moov = Box.parseTree(bytes, 0, bytes.size, moovTop.filePos).first()
    }
    val ftyp: Box? = top.firstOrNull { it.type == "ftyp" }
    val majorBrand: String? = ftyp?.let { src.read(it.filePos + 8, 4).fourcc(0) }
    val isFragmented get() = moov.child("mvex") != null || top.any { it.type == "moof" }

    val movieTimescale: Long
    val movieDuration: Long
    init {
        val mvhd = moov.child("mvhd") ?: throw Mp4Exception("moov بدون mvhd")
        val d = mvhd.data!!; val b = mvhd.bodyPos
        if (d.u8(b) == 1) { movieTimescale = d.u32(b + 20); movieDuration = d.u64(b + 24) }
        else { movieTimescale = d.u32(b + 12); movieDuration = d.u32(b + 16) }
    }

    /** Tracks that can be used. Broken or empty tracks (no sample description / no samples) are skipped. */
    val skippedTracks = mutableListOf<String>()
    val tracks: List<Track> = moov.all("trak").mapNotNull { t ->
        try {
            Track(t, this).takeIf { it.sampleCount > 0 && it.chunkOffsets.isNotEmpty() } ?: run { skippedTracks += "مسار فارغ"; null }
        } catch (e: Mp4Exception) { skippedTracks += e.message ?: "مسار تالف"; null }
    }
    val video: Track? get() = tracks.filter { it.handler == "vide" }.maxByOrNull { it.width.toLong() * it.height }
    val audio: Track? get() = tracks.firstOrNull { it.handler == "soun" }

    val moovBeforeMdat: Boolean get() {
        val m = top.indexOfFirst { it.type == "moov" }; val d = top.indexOfFirst { it.type == "mdat" }
        return d < 0 || m < d
    }

    /** iTunes-style metadata tags in moov/udta/meta/ilst, keyed by atom name. */
    val tags: Map<String, String> get() {
        val ilst = moov.path("udta", "meta", "ilst") ?: return emptyMap()
        val out = linkedMapOf<String, String>()
        for (item in ilst.children) {
            val d = item.data!!
            var p = item.bodyPos
            val end = item.offset + item.size.toInt()
            while (p + 16 <= end) {
                val sz = d.u32(p).toInt(); if (sz < 16) break
                if (d.fourcc(p + 4) == "data") out[item.type] = String(d, p + 16, sz - 16, Charsets.UTF_8)
                p += sz
            }
        }
        return out
    }
}
