package com.mkm.frame.engine

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

/**
 * How the output container is laid out. Nothing here touches the coded video/audio data:
 * every sample is copied byte for byte.
 */
data class RemuxOptions(
    /** Put moov before mdat (fast start). */
    val faststart: Boolean = true,
    val keepAudio: Boolean = true,
    /** Movie (mvhd) timescale. 1000 is what ffmpeg writes. */
    val movieTimescale: Long = 1000,
    /** Value for the ©too tag, or null to write no metadata at all. */
    val encoderTag: String? = "Lavf61.9.100",
    /** Replace handler names with the plain ffmpeg ones (VideoHandler / SoundHandler). */
    val normalizeHandlers: Boolean = true,
    /**
     * EXPERIMENTAL – reproduces a layout observed in files that TikTok served untouched:
     * a moov-sized `free` box after moov, and 4 tiny AAC frames appended in a second mdat.
     * Those frames carry an AAC program-config element (decoders report "LFE+LFE2").
     */
    val referenceTail: Boolean = false,
    /**
     * EXPERIMENTAL "MKM 2" – the other layout seen on posts TikTok served untouched (Haze method,
     * dickynews): the audio track is listed twice (both point at the same audio data, same
     * alternate group so players use one), and 4 standard silent stereo AAC frames close the audio.
     */
    val duplicateAudio: Boolean = false,
)

data class RemuxResult(
    val output: File,
    val bytesWritten: Long,
    val videoSamples: Int,
    val audioSamples: Int,
    val droppedTracks: List<String>,
    val notes: List<String>,
)

object Remuxer {
    /**
     * The 15-byte AAC frame observed (4 times) at the end of the reference files. It is a single
     * program_config_element; bits 9..12 carry the sampling-frequency index, which the reference
     * files set to the stream's own index (0x98 for 48 kHz, 0xa0 for 44.1 kHz).
     */
    private val TAIL_TEMPLATE: ByteArray = byteArrayOf(
        0xa0.toByte(), 0xa0.toByte(), 0x00, 0x40, 0x01, 0x28, 0x00, 0x64, 0x00, 0x00, 0x03, 0x50, 0x00, 0x00, 0x38,
    )
    const val TAIL_FRAMES = 4
    const val TAIL_FRAME_SIZE = 15
    /** The classic silent AAC-LC stereo frame (seen 17× at the end of a Haze-method post). */
    val SILENT_STEREO: ByteArray = byteArrayOf(0x21, 0x10, 0x04, 0x60, 0x8c.toByte(), 0x1c)
    private var tailSize = TAIL_FRAME_SIZE
    fun tailFrame(sampleRateIndex: Int): ByteArray = TAIL_TEMPLATE.copyOf().also {
        it[1] = ((it[1].toInt() and 0x87) or (sampleRateIndex shl 3)).toByte()
    }

    private class Chunk(val track: Int, val index: Int, val srcOffset: Long, val size: Long) { var dst = 0L }

    fun remux(input: File, output: File, opt: RemuxOptions = RemuxOptions(), progress: (Long, Long) -> Unit = { _, _ -> }): RemuxResult {
        require(input.canonicalPath != output.canonicalPath) { "ملف الإخراج يجب أن يختلف عن الأصل" }
        return ByteSource.open(input).use { remux(it, output, opt, progress) }
    }

    fun remux(src: ByteSource, output: File, opt: RemuxOptions = RemuxOptions(), progress: (Long, Long) -> Unit = { _, _ -> }): RemuxResult {
        run {
            val mp4 = Mp4File(src)
            if (mp4.isFragmented) throw Mp4Exception("الملف مجزّأ (fragmented MP4) — غير مدعوم بعد في المحرك")
            val video = mp4.video ?: throw Mp4Exception("لا يوجد مسار فيديو")
            if (video.sampleEntryCount != 1L) throw Mp4Exception("مسار الفيديو يحتوي أكثر من وصف عينات — غير مدعوم")
            val audio = if (opt.keepAudio) mp4.audio else null
            val selected = listOfNotNull(video, audio)
            val dropped = mp4.tracks.filter { it !in selected }.map { "${it.handler}/${it.codec}" }
            val notes = mutableListOf<String>()
            val sri = audio?.aacSampleRateIndex
            val tailFrameBytes: ByteArray? = when {
                audio == null || audio.codec != "mp4a" -> null
                opt.referenceTail && sri != null -> tailFrame(sri)
                opt.duplicateAudio && audio.channels == 2 -> SILENT_STEREO
                else -> null
            }
            val tail = tailFrameBytes != null
            tailSize = tailFrameBytes?.size ?: TAIL_FRAME_SIZE
            if (opt.referenceTail && !tail) notes += "الذيل المرجعي يحتاج صوت AAC — لم يُضف"

            // ---- chunk plan (keeps the original interleaving order) ----
            val chunks = ArrayList<Chunk>()
            selected.forEachIndexed { ti, t ->
                val sizes = t.chunkSizes
                t.chunkOffsets.forEachIndexed { ci, off ->
                    if (off + sizes[ci] > src.size) throw Mp4Exception("بيانات المسار ${t.handler} تتجاوز نهاية الملف (ملف ناقص؟)")
                    chunks += Chunk(ti, ci, off, sizes[ci])
                }
            }
            chunks.sortWith(compareBy<Chunk> { it.srcOffset }.thenBy { it.track })
            val mainData = chunks.sumOf { it.size }
            val tailData = if (tail) (tailSize * TAIL_FRAMES).toLong() else 0L

            // ---- iterate: build moov, place data, rebuild until offsets are stable ----
            var useCo64 = false
            var moovBytes: ByteArray
            var layout: Layout
            while (true) {
                // First pass with zero offsets only to learn the moov size.
                moovBytes = buildMoov(mp4, selected, chunks, tail, useCo64, opt, 0L)
                layout = Layout.compute(opt, moovBytes.size.toLong(), mainData, tailData)
                assign(chunks, layout.mainDataStart)
                val maxOff = maxOf(chunks.maxOfOrNull { it.dst } ?: 0L, layout.tailDataStart)
                if (!useCo64 && maxOff > 0xFFFFFFFFL) { useCo64 = true; continue }
                moovBytes = buildMoov(mp4, selected, chunks, tail, useCo64, opt, layout.tailDataStart)
                check(moovBytes.size.toLong() == layout.moovSize) { "حجم moov تغير بين المرورين" }
                break
            }

            // ---- write ----
            output.parentFile?.mkdirs()
            RandomAccessFile(output, "rw").use { raf ->
                raf.setLength(0)
                val ch = raf.channel
                fun put(b: ByteArray) { val bb = ByteBuffer.wrap(b); while (bb.hasRemaining()) ch.write(bb) }
                put(ftyp(video))
                if (opt.faststart) {
                    put(moovBytes)
                    if (tail) put(freeShadow(moovBytes))
                }
                put(ByteWriter().box("free") {}.toByteArray())
                put(mdatHeader(mainData, layout.mdatHeaderSize))
                // Copy chunk data, merging runs that are contiguous in the source.
                var done = 0L
                var i = 0
                while (i < chunks.size) {
                    var j = i
                    var len = chunks[i].size
                    while (j + 1 < chunks.size && chunks[j + 1].srcOffset == chunks[j].srcOffset + chunks[j].size) { j++; len += chunks[j].size }
                    check(ch.position() == chunks[i].dst) { "خطأ داخلي في ترتيب البيانات" }
                    src.copyTo(chunks[i].srcOffset, len, ch)
                    ch.position(chunks[i].dst + len)
                    done += len
                    progress(done, mainData)
                    i = j + 1
                }
                if (tail) {
                    put(mdatHeader(tailData, 8))
                    check(ch.position() == layout.tailDataStart)
                    repeat(TAIL_FRAMES) { put(tailFrameBytes!!) }
                }
                if (!opt.faststart) put(moovBytes)
                ch.force(false)
            }
            return RemuxResult(output, output.length(), video.sampleCount, (audio?.sampleCount ?: 0) + if (tail) TAIL_FRAMES else 0, dropped, notes)
        }
    }

    private class Layout(val moovSize: Long, val mdatHeaderSize: Int, val mainDataStart: Long, val tailDataStart: Long) {
        companion object {
            fun compute(opt: RemuxOptions, moovSize: Long, mainData: Long, tailData: Long): Layout {
                val mdatHdr = if (mainData + 8 > 0xFFFFFFFFL) 16 else 8
                var pos = ftypSizeHint
                if (opt.faststart) { pos += moovSize; if (tailData > 0) pos += moovSize }
                pos += 8 // free
                pos += mdatHdr
                val main = pos
                val tailStart = if (tailData > 0) main + mainData + 8 else 0L
                return Layout(moovSize, mdatHdr, main, tailStart)
            }
        }
    }

    // ftyp size depends on the brands; set before layout computation.
    private var ftypSizeHint = 32L

    private fun assign(chunks: List<Chunk>, start: Long) {
        var p = start
        for (c in chunks) { c.dst = p; p += c.size }
    }

    private fun ftyp(video: Track): ByteArray {
        val brands = mutableListOf("isom", "iso2")
        if (video.codec == "avc1" || video.codec == "avc3") brands += "avc1"
        brands += "mp41"
        return ByteWriter().box("ftyp") { fourcc("isom"); u32(512); brands.forEach { fourcc(it) } }.toByteArray()
    }

    private fun mdatHeader(dataSize: Long, headerSize: Int): ByteArray =
        if (headerSize == 16) ByteWriter().u32(1).fourcc("mdat").u64(dataSize + 16).toByteArray()
        else ByteWriter().u32(dataSize + 8).fourcc("mdat").toByteArray()

    private fun freeShadow(moov: ByteArray): ByteArray = moov.copyOf().also { it[4] = 'f'.code.toByte(); it[5] = 'r'.code.toByte(); it[6] = 'e'.code.toByte(); it[7] = 'e'.code.toByte() }

    private fun rescale(v: Long, from: Long, to: Long): Long = if (from == to || from == 0L) v else ((v.toDouble() * to / from) + 0.5).toLong()

    // ------------------------------------------------------------------ moov
    private fun buildMoov(mp4: Mp4File, tracks: List<Track>, chunks: List<Chunk>, tail: Boolean, co64: Boolean, opt: RemuxOptions, tailOffset: Long): ByteArray {
        ftypSizeHint = ftyp(tracks.first()).size.toLong()
        val newTs = opt.movieTimescale
        val oldTs = mp4.movieTimescale
        val trackDurations = tracks.mapIndexed { i, t -> trackDuration(t, oldTs, newTs, tail && i == 1) }
        val dup = opt.duplicateAudio && tracks.size == 2 && tracks[1].handler == "soun"
        val w = ByteWriter(64 * 1024)
        w.box("moov") {
            // mvhd: rewrite as version 0/1 depending on size, keep rate/volume/matrix from source.
            val mv = mp4.moov.child("mvhd")!!
            val d = mv.data!!; val b = mv.bodyPos; val v = d.u8(b)
            val tail0 = b + (if (v == 1) 32 else 20) // rate onwards
            val movieDur = trackDurations.maxOrNull() ?: 0L
            val v1 = movieDur > 0xFFFFFFFFL
            fullBox("mvhd", if (v1) 1 else 0, 0) {
                if (v1) { u64(0); u64(0); u32(newTs); u64(movieDur) } else { u32(0); u32(0); u32(newTs); u32(movieDur) }
                bytes(d, tail0, 76) // rate(4) volume(2) reserved(10) matrix(36) pre_defined(24)
                u32((tracks.size + 1 + (if (dup) 1 else 0)).toLong())
            }
            tracks.forEachIndexed { i, t ->
                trak(this, t, i + 1, chunks.filter { it.track == i }.sortedBy { it.index }.map { it.dst },
                    trackDurations[i], oldTs, newTs, tail && i == 1, co64, opt, tailOffset, altGroup = if (dup && i == 1) 1 else null)
            }
            if (dup) trak(this, tracks[1], tracks.size + 1, chunks.filter { it.track == 1 }.sortedBy { it.index }.map { it.dst },
                trackDurations[1], oldTs, newTs, tail, co64, opt, tailOffset, altGroup = 1)
            opt.encoderTag?.let { tag -> udta(this, tag) }
        }
        return w.toByteArray()
    }

    private fun trackDuration(t: Track, oldTs: Long, newTs: Long, tail: Boolean): Long {
        val elst = t.edit()
        val tailTicks = if (tail) rescale(TAIL_FRAMES * 1024L, t.timescale, newTs) else 0L
        if (elst != null) {
            val segs = parseElst(elst)
            if (segs.isNotEmpty()) return segs.sumOf { rescale(it.first, oldTs, newTs) } + tailTicks
        }
        return rescale(t.mediaDuration, t.timescale, newTs) + tailTicks
    }

    /** (segment_duration, media_time, rate) entries. */
    private fun parseElst(b: Box): List<Triple<Long, Long, Int>> {
        val d = b.data!!; val p = b.bodyPos; val v = d.u8(p); val n = d.u32(p + 4).toInt()
        return List(n) {
            if (v == 1) { val o = p + 8 + it * 20; Triple(d.u64(o), d.u64(o + 8), d.i32(o + 16)) }
            else { val o = p + 8 + it * 12; Triple(d.u32(o), d.i32(o + 4).toLong(), d.i32(o + 8)) }
        }
    }

    private fun trak(w: ByteWriter, t: Track, newId: Int, offsets: List<Long>, duration: Long, oldTs: Long, newTs: Long,
                     tail: Boolean, co64: Boolean, opt: RemuxOptions, tailOffset: Long, altGroup: Int? = null) = w.box("trak") {
        // tkhd: keep flags/matrix/size, patch id and duration.
        run {
            val d = t.tkhd.data!!; val b = t.tkhd.bodyPos; val v = d.u8(b)
            val v1 = duration > 0xFFFFFFFFL
            val rest = b + (if (v == 1) 36 else 24) // reserved(8) layer volume ... after duration
            fullBox("tkhd", if (v1) 1 else 0, 3) {
                if (v1) { u64(0); u64(0); u32(newId); u32(0); u64(duration) } else { u32(0); u32(0); u32(newId); u32(0); u32(duration) }
                // reserved(8) layer(2) alt(2) volume(2) reserved(2) matrix(36) width(4) height(4)
                if (altGroup == null) bytes(d, rest, 60) else { bytes(d, rest, 10); u16(altGroup); bytes(d, rest + 12, 48) }
            }
        }
        // edts: rescale segment durations to the new movie timescale; extend last segment for the tail.
        t.edit()?.let { e ->
            val segs = parseElst(e)
            if (segs.isNotEmpty()) box("edts") {
                val v1 = segs.any { it.first > 0xFFFFFFFFL || it.second > Int.MAX_VALUE }
                fullBox("elst", if (v1) 1 else 0, 0) {
                    u32(segs.size)
                    segs.forEachIndexed { i, s ->
                        var dur = rescale(s.first, oldTs, newTs)
                        if (tail && i == segs.lastIndex) dur += rescale(TAIL_FRAMES * 1024L, t.timescale, newTs)
                        if (v1) { u64(dur); u64(s.second) } else { u32(dur); u32(s.second.toInt()) }
                        u32(s.third)
                    }
                }
            }
        }
        box("mdia") {
            // mdhd: patch duration when frames are appended.
            run {
                val d = t.mdhd.data!!; val b = t.mdhd.bodyPos; val v = d.u8(b)
                val dur = t.mediaDuration + if (tail) TAIL_FRAMES * 1024L else 0L
                val lang = d.u16(b + (if (v == 1) 32 else 20))
                if (dur > 0xFFFFFFFFL) fullBox("mdhd", 1, 0) { u64(0); u64(0); u32(t.timescale); u64(dur); u16(lang); u16(0) }
                else fullBox("mdhd", 0, 0) { u32(0); u32(0); u32(t.timescale); u32(dur); u16(lang); u16(0) }
            }
            val hdlr = t.mdia.child("hdlr")!!
            if (opt.normalizeHandlers) {
                val name = if (t.handler == "vide") "VideoHandler" else "SoundHandler"
                fullBox("hdlr", 0, 0) { u32(0); fourcc(t.handler); u32(0); u32(0); u32(0); bytes(name.toByteArray()); u8(0) }
            } else bytes(hdlr.raw())
            box("minf") {
                val minf = t.mdia.child("minf")!!
                minf.child(if (t.handler == "vide") "vmhd" else "smhd")?.let { bytes(it.raw()) }
                    ?: if (t.handler == "vide") fullBox("vmhd", 0, 1) { zeros(8) } else fullBox("smhd", 0, 0) { zeros(4) }
                box("dinf") { fullBox("dref", 0, 0) { u32(1); fullBox("url ", 0, 1) {} } }
                box("stbl") { stbl(this, t, offsets, tail, co64, tailOffset) }
            }
        }
    }

    private fun stbl(w: ByteWriter, t: Track, offsets: List<Long>, tail: Boolean, co64: Boolean, tailOffset: Long) {
        val keep = listOf("stsd", "stts", "ctts", "cslg", "stss", "stps", "sdtp", "stsc", "stsz", "stz2", "sgpd", "sbgp", "subs")
        for (b in t.stbl.children) {
            when (b.type) {
                "stco", "co64" -> {}
                "stsd" -> w.bytes(isoAudioStsd(t) ?: b.raw())
                "stts" -> if (tail) w.fullBox("stts", 0, 0) {
                    val e = t.stts.toMutableList()
                    if (e.isNotEmpty() && e.last().delta == 1024L) e[e.lastIndex] = SttsEntry(e.last().count + TAIL_FRAMES, 1024)
                    else e += SttsEntry(TAIL_FRAMES.toLong(), 1024)
                    u32(e.size); e.forEach { u32(it.count); u32(it.delta) }
                } else w.bytes(b.raw())
                "stsc" -> if (tail) w.fullBox("stsc", 0, 0) {
                    val e = t.stsc.toMutableList()
                    e += StscEntry(t.chunkOffsets.size + 1L, TAIL_FRAMES.toLong(), 1)
                    u32(e.size); e.forEach { u32(it.firstChunk); u32(it.samplesPerChunk); u32(it.descIndex) }
                } else w.bytes(b.raw())
                "stsz", "stz2" -> if (tail) w.fullBox("stsz", 0, 0) {
                    val s = t.sampleSizes
                    u32(0); u32(s.size + TAIL_FRAMES); s.forEach { u32(it) }; repeat(TAIL_FRAMES) { u32(tailSize) }
                } else w.bytes(b.raw())
                in keep -> w.bytes(b.raw())
                else -> {} // drop unknown/vendor boxes inside stbl
            }
        }
        val all = if (tail) offsets + tailOffset else offsets
        if (co64) w.fullBox("co64", 0, 0) { u32(all.size); all.forEach { u64(it) } }
        else w.fullBox("stco", 0, 0) { u32(all.size); all.forEach { u32(it) } }
    }

    /**
     * QuickTime (MOV) sound descriptions v1/v2 keep esds inside a 'wave' box. Rewrite them as a
     * plain ISO mp4a v0 entry so the output is a clean isom file. Codec data is copied as-is.
     */
    private fun isoAudioStsd(t: Track): ByteArray? {
        if (t.handler != "soun" || t.codec != "mp4a") return null
        val d = t.stsd.data!!; val entry = t.stsd.bodyPos + 8
        if (d.u16(entry + 16) == 0) return null
        val esds = t.entryChildren.firstOrNull { it.type == "esds" } ?: t.entryChildren.firstOrNull { it.type == "wave" }?.child("esds") ?: return null
        val rate = t.audioSpecificConfig?.let { rateFromAsc(it) } ?: t.sampleRate
        return ByteWriter().fullBox("stsd", 0, 0) {
            u32(1)
            box("mp4a") {
                zeros(6); u16(1); u16(0); u16(0); u32(0)
                u16(t.channels.coerceAtLeast(1)); u16(16); u16(0); u16(0); u32((rate shl 16) and 0xFFFFFFFFL)
                bytes(esds.raw())
            }
        }.toByteArray()
    }
    private val RATES = longArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)
    private fun rateFromAsc(c: ByteArray): Long? {
        if (c.size < 2) return null
        val i = ((c.u8(0) and 7) shl 1) or (c.u8(1) ushr 7)
        return RATES.getOrNull(i)
    }

    private fun udta(w: ByteWriter, tag: String) = w.box("udta") {
        fullBox("meta", 0, 0) {
            fullBox("hdlr", 0, 0) { u32(0); fourcc("mdir"); fourcc("appl"); u32(0); u32(0); u8(0) }
            box("ilst") {
                box("\u00A9too") { box("data") { u32(1); u32(0); bytes(tag.toByteArray(Charsets.UTF_8)) } }
            }
        }
    }
}
