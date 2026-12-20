package com.mkm.frame.engine

import java.io.File
import java.security.MessageDigest

data class VideoReport(
    val codec: String, val profile: String, val width: Int, val height: Int, val rotation: Int,
    val frames: Int, val durationSec: Double, val fps: Double, val constantFrameRate: Boolean,
    val bitrateMbps: Double, val color: ColorInfo?, val dolbyVision: Boolean, val hdrMetadata: Boolean,
    val timescale: Long,
)
data class AudioReport(val codec: String, val channels: Int, val sampleRate: Long, val bitrateKbps: Double, val durationSec: Double)

data class FileReport(
    val sizeBytes: Long, val majorBrand: String?, val topLayout: List<String>, val moovFirst: Boolean,
    val fragmented: Boolean, val movieTimescale: Long, val movieDurationSec: Double,
    val video: VideoReport?, val audio: AudioReport?, val otherTracks: List<String>, val tags: Map<String, String>,
    val issues: List<String>,
) {
    val is4k get() = video != null && minOf(video.width, video.height) >= 2160 && maxOf(video.width, video.height) >= 3840
    fun toArabic(): String = buildString {
        appendLine("الحجم: ${"%.1f".format(sizeBytes / 1048576.0)} MB · الحاوية: ${majorBrand ?: "?"} · ترتيب الصناديق: ${topLayout.joinToString(" ")}")
        video?.let { v ->
            appendLine("الفيديو: ${v.profile} · ${v.width}×${v.height}${if (v.rotation != 0) " (تدوير ${v.rotation}°)" else ""}")
            appendLine("  الإطارات: ${v.frames} في ${"%.3f".format(v.durationSec)} ث = ${"%.3f".format(v.fps)} إطار/ث ${if (v.constantFrameRate) "(ثابت)" else "(متغير)"}")
            appendLine("  معدل البت: ${"%.2f".format(v.bitrateMbps)} Mbps · الألوان: ${v.color?.let { "${it.primariesName} / ${it.transferName}${if (it.isHdr) " · HDR" else ""}" } ?: "بدون وسم colr"}${if (v.dolbyVision) " · Dolby Vision" else ""}")
        }
        audio?.let { a -> appendLine("الصوت: ${a.codec} · ${a.channels} قناة · ${a.sampleRate} Hz · ${"%.0f".format(a.bitrateKbps)} kbps") }
        if (otherTracks.isNotEmpty()) appendLine("مسارات إضافية: ${otherTracks.joinToString()}")
        if (tags.isNotEmpty()) appendLine("الوسوم: " + tags.entries.joinToString { "${it.key}=${it.value}" })
        if (issues.isNotEmpty()) { appendLine("ملاحظات:"); issues.forEach { appendLine("  • $it") } }
    }
}

object Analyzer {
    fun analyze(file: File): FileReport = ByteSource.open(file).use { analyze(Mp4File(it), file.length()) }

    fun analyze(src: ByteSource): FileReport = analyze(Mp4File(src), src.size)

    fun analyze(mp4: Mp4File, size: Long): FileReport {
        val v = mp4.video
        val a = mp4.audio
        val issues = mutableListOf<String>()
        val vr = v?.let {
            VideoReport(it.codec, it.codecProfile, it.width, it.height, it.rotation, it.sampleCount, it.durationSec, it.fps,
                it.isConstantFrameRate, it.bitrate / 1e6, it.color, it.hasDolbyVision, it.hasHdrMetadata, it.timescale)
        }
        val ar = a?.let { AudioReport(it.codecProfile, it.channels, it.sampleRate, it.bitrate / 1e3, it.durationSec) }
        if (v == null) issues += "لا يوجد مسار فيديو"
        vr?.let {
            if (it.codec !in setOf("avc1", "avc3", "hvc1", "hev1")) issues += "الترميز ${it.codec} غير مقبول في TikTok (المسموح H.264 أو HEVC)"
            if (it.codec == "hev1") issues += "HEVC موسوم hev1 — بعض المشغلات تفضّل hvc1"
            if (it.rotation != 0) issues += "الفيديو مخزن بالعرض مع وسم تدوير ${it.rotation}° — قد يظهر بشكل خاطئ إذا عُرض الأصل كما هو"
            if (!it.constantFrameRate) issues += "معدل الإطارات متغير (VFR)"
            if (it.bitrateMbps > 20) issues += "معدل البت ${"%.1f".format(it.bitrateMbps)} Mbps أعلى من 20 — قد يتقطع عند المشاهدين ذوي الإنترنت الضعيف"
            if (it.color == null) issues += "لا يوجد وسم ألوان (colr) — المشغل سيفترض BT.709"
        }
        if (mp4.isFragmented) issues += "ملف مجزأ (fragmented)"
        if (!mp4.moovBeforeMdat) issues += "moov في نهاية الملف (ليس fast-start)"
        if (a == null) issues += "لا يوجد مسار صوت"
        else if (a.codec != "mp4a") issues += "الصوت ${a.codec} وليس AAC"
        if (v != null && a != null && a.durationSec + 0.05 < v.durationSec) issues += "الصوت أقصر من الفيديو بـ ${"%.2f".format(v.durationSec - a.durationSec)} ث"
        val others = mp4.tracks.filter { it !== v && it !== a }.map { "${it.handler}/${it.codec}" }
        return FileReport(size, mp4.majorBrand, mp4.top.map { it.type }, mp4.moovBeforeMdat, mp4.isFragmented,
            mp4.movieTimescale, if (mp4.movieTimescale > 0) mp4.movieDuration.toDouble() / mp4.movieTimescale else 0.0,
            vr, ar, others, mp4.tags, issues)
    }

    /**
     * SHA-256 over every sample of a track in decode order. Two files with the same digest carry
     * bit-identical coded video (or audio) – i.e. no re-encoding happened.
     */
    fun sampleDigest(src: ByteSource, track: Track, limitSamples: Int = Int.MAX_VALUE): String {
        val md = MessageDigest.getInstance("SHA-256")
        val sizes = track.sampleSizes
        val perChunk = track.samplesPerChunk
        var s = 0
        loop@ for (c in track.chunkOffsets.indices) {
            var pos = track.chunkOffsets[c]
            repeat(perChunk[c].toInt()) {
                if (s >= sizes.size || s >= limitSamples) return@repeat
                md.update(src.read(pos, sizes[s])); pos += sizes[s]; s++
            }
            if (s >= limitSamples) break@loop
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun sha256(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    fun fileSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered(1 shl 20).use { ins ->
            val buf = ByteArray(1 shl 20)
            while (true) { val n = ins.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
