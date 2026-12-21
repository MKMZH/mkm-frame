package com.mkm.frame.engine

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Integration tests: every prepared file is checked with an independent tool (ffprobe/ffmpeg),
 * not only with our own parser.
 */
class RemuxerTest {
    private val media = File(System.getenv("MKM_TEST_MEDIA") ?: "/home/claude/testmedia")
    private val out = File(System.getProperty("java.io.tmpdir"), "mkm-tests").apply { mkdirs() }

    private fun run(vararg cmd: String): Pair<Int, String> {
        val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
        val text = p.inputStream.bufferedReader().readText()
        return p.waitFor() to text
    }
    private fun probe(f: File, sel: String, entries: String): Map<String, String> {
        val (_, t) = run("ffprobe", "-v", "error", "-select_streams", sel, "-show_entries", entries, "-of", "default=nw=1", f.path)
        return t.lines().filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
    }
    private fun framemd5(f: File, map: String, limit: Int? = null): List<String> {
        val args = mutableListOf("ffmpeg", "-v", "error", "-i", f.path, "-map", map, "-c", "copy")
        if (limit != null) args += listOf("-frames:a", "$limit")
        args += listOf("-f", "framemd5", "-")
        val (code, t) = run(*args.toTypedArray())
        assertEquals(0, code, t)
        // keep size + md5 columns only (timestamps legitimately differ when the timescale changes)
        return t.lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { l -> l.split(",").map { it.trim() }.let { it[it.size - 2] + ":" + it.last() } }
    }

    private val sources get() = listOf("src_hlg_extra.mp4", "src_4k120_h264.mov").map { File(media, it) }.filter { it.exists() }

    @Test fun plainRemuxKeepsEveryVideoAndAudioPacket() {
        if (sources.isEmpty()) fail("no test media in $media")
        for (src in sources) {
            val dst = File(out, src.nameWithoutExtension + "_plain.mp4")
            val r = Remuxer.remux(src, dst, RemuxOptions())
            checkCommon(src, dst)
            assertEquals(framemd5(src, "0:a:0"), framemd5(dst, "0:a:0"), "audio packets differ for ${src.name}")
            val (code, err) = run("ffmpeg", "-v", "error", "-i", dst.path, "-f", "null", "-")
            assertEquals(0, code); assertTrue(err.isBlank(), "decode errors: $err")
            println("✔ ${src.name}: plain remux OK, dropped=${r.droppedTracks}")
        }
    }

    @Test fun referenceTailProfile() {
        for (src in sources) {
            val dst = File(out, src.nameWithoutExtension + "_ref.mp4")
            Remuxer.remux(src, dst, RemuxOptions(referenceTail = true))
            checkCommon(src, dst)
            val n = probe(src, "a:0", "stream=nb_frames")["nb_frames"]!!.toInt()
            assertEquals(n + Remuxer.TAIL_FRAMES, probe(dst, "a:0", "stream=nb_frames")["nb_frames"]!!.toInt())
            assertEquals(framemd5(src, "0:a:0"), framemd5(dst, "0:a:0", n), "original audio packets must be untouched")
            val layout = ByteSource.open(dst).use { s -> Mp4File(s).top.map { it.type } }
            assertEquals(listOf("ftyp", "moov", "free", "free", "mdat", "mdat"), layout)
            // Same decoder behaviour as the PureFrame/Zilem reference files: PCE accepted, no rate mismatch.
            val (_, warn) = run("ffmpeg", "-v", "warning", "-i", dst.path, "-map", "0:a", "-f", "null", "-")
            assertTrue("Sample rate index" !in warn, warn)
            assertEquals("tail", Inspect.detectMethod(dst).key, "MKM 1 must be detected")
            assertEquals("none", Inspect.detectMethod(src).key, "source must not be flagged")
            println("✔ ${src.name}: reference layout $layout")
        }
    }

    @Test fun mkm2DuplicateAudioProfile() {
        val src = sources.first()
        val dst = File(out, "mkm2.mp4")
        Remuxer.remux(src, dst, RemuxOptions(duplicateAudio = true))
        val (_, streams) = run("ffprobe", "-v", "error", "-show_entries", "stream=codec_type", "-of", "csv=p=0", dst.path)
        assertEquals(listOf("video", "audio", "audio"), streams.lines().filter { it.isNotBlank() })
        assertEquals(framemd5(src, "0:v:0"), framemd5(dst, "0:v:0"))
        val n = probe(src, "a:0", "stream=nb_frames")["nb_frames"]!!.toInt()
        assertEquals(framemd5(src, "0:a:0"), framemd5(dst, "0:a:0", n))
        assertEquals(framemd5(dst, "0:a:0"), framemd5(dst, "0:a:1"), "both audio tracks must carry the same data")
        val (code, err) = run("ffmpeg", "-v", "error", "-i", dst.path, "-map", "0", "-f", "null", "-")
        assertEquals(0, code); assertTrue(err.isBlank(), "decode errors: $err")
        assertEquals("dup", Inspect.detectMethod(dst).key)
        println("✔ MKM 2: video + 2× audio, silent tail decodes cleanly")
    }

    @Test fun tailFrameMatchesObservedBytes() {
        fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
        assertEquals("a09800400128006400000350000038", hex(Remuxer.tailFrame(3))) // 48 kHz (PureFrame posts)
        assertEquals("a0a000400128006400000350000038", hex(Remuxer.tailFrame(4))) // 44.1 kHz (Zilem/Kuronai posts)
    }

    @Test fun moovAtEndProfileAndBackToFaststart() {
        val src = sources.first()
        val end = File(out, "moov_end.mp4")
        Remuxer.remux(src, end, RemuxOptions(faststart = false, encoderTag = null, normalizeHandlers = false))
        val layout = ByteSource.open(end).use { s -> Mp4File(s).top.map { it.type } }
        assertEquals("moov", layout.last()); checkCommon(src, end)
        val back = File(out, "moov_end_fixed.mp4")
        Remuxer.remux(end, back, RemuxOptions())
        assertTrue(ByteSource.open(back).use { Mp4File(it).moovBeforeMdat })
        checkCommon(src, back)
        println("✔ moov-at-end source → faststart OK")
    }

    private fun checkCommon(src: File, dst: File) {
        val sv = probe(src, "v:0", "stream=codec_name,width,height,r_frame_rate,avg_frame_rate,nb_frames,pix_fmt,color_transfer,color_primaries,color_space")
        val dv = probe(dst, "v:0", "stream=codec_name,width,height,r_frame_rate,avg_frame_rate,nb_frames,pix_fmt,color_transfer,color_primaries,color_space")
        assertEquals(sv, dv, "video stream properties changed for ${src.name}")
        assertEquals("120/1", dv["avg_frame_rate"]); assertEquals("2160", dv["width"]); assertEquals("3840", dv["height"])
        assertEquals(framemd5(src, "0:v:0"), framemd5(dst, "0:v:0"), "video packets differ for ${src.name}")
        ByteSource.open(src).use { a -> ByteSource.open(dst).use { b ->
            val ma = Mp4File(a); val mb = Mp4File(b)
            assertEquals(Analyzer.sampleDigest(a, ma.video!!), Analyzer.sampleDigest(b, mb.video!!))
            assertEquals(2, mb.tracks.size, "only video + audio must remain")
        } }
        val (_, streams) = run("ffprobe", "-v", "error", "-show_entries", "stream=codec_type", "-of", "csv=p=0", dst.path)
        assertEquals(listOf("video", "audio"), streams.lines().filter { it.isNotBlank() })
    }

    @Test fun timescalePatchDividesHeaders() {
        val src = sources.first()
        val dst = File(out, "ts_patch.mp4")
        TimescalePatch.apply(src, dst, 120.0)
        ByteSource.open(src).use { a -> ByteSource.open(dst).use { b ->
            val ma = Mp4File(a); val mb = Mp4File(b)
            assertEquals(ma.video!!.timescale / 4, mb.video!!.timescale)
            assertEquals(ma.movieTimescale / 4, mb.movieTimescale)
            assertEquals(Analyzer.sampleDigest(a, ma.video!!), Analyzer.sampleDigest(b, mb.video!!))
            assertEquals(30.0, mb.video!!.fps, 0.01)
        } }
        println("✔ timescale patch: header now declares 30 fps, samples untouched")
    }
}
