package com.mkm.frame

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** How the new sound is put on the video. The video frames themselves are never re-encoded here. */
data class SoundPlan(
    val uri: Uri,
    val startMs: Long,          // where the song starts
    val endLimitMs: Long,       // never read past this point (e.g. before the TikTok outro)
    val musicGain: Float,       // 0..1.5
    val keepOriginal: Boolean,
    val originalGain: Float,    // 0..1
    val fadeOutMs: Long = 1200,
)

object AudioMixer {
    private const val RATE = 48000
    private const val CH = 2

    /** Builds the new soundtrack and writes [video]'s untouched video + that sound into [out]. */
    fun apply(ctx: Context, video: Source, plan: SoundPlan, out: File, progress: (Float) -> Unit) {
        val durUs = videoDurationUs(ctx, video)
        if (durUs > 5L * 60 * 1_000_000) throw IllegalStateException("إضافة الصوت تدعم مقاطع حتى 5 دقائق")
        val samples = ((durUs * RATE) / 1_000_000L).toInt()
        val mix = FloatArray(samples * CH)

        // 1) the song, from startMs, never beyond endLimitMs
        val songLenUs = minOf(durUs, (plan.endLimitMs - plan.startMs) * 1000)
        if (songLenUs <= 0) throw IllegalStateException("نقطة بداية الصوت بعد نهايته")
        decodeInto(ctx, Source.OfUri(plan.uri), plan.startMs * 1000, songLenUs, mix, plan.musicGain) { progress(it * 0.4f) }
        // 2) the video's own sound, if kept
        if (plan.keepOriginal && plan.originalGain > 0f)
            runCatching { decodeInto(ctx, video, 0, durUs, mix, plan.originalGain) { progress(0.4f + it * 0.2f) } }
        // 3) fade out at the end of the song (or of the video)
        val fadeEnd = minOf(samples, ((songLenUs * RATE) / 1_000_000L).toInt())
        val fadeLen = ((plan.fadeOutMs * RATE) / 1000).toInt().coerceAtMost(fadeEnd)
        for (i in 0 until fadeLen) {
            val idx = fadeEnd - fadeLen + i
            val g = 1f - i.toFloat() / fadeLen
            mix[idx * 2] *= g; mix[idx * 2 + 1] *= g
        }
        val (frames, fmt) = encodeAac(mix) { progress(0.6f + it * 0.3f) }
        muxVideoWithAudio(ctx, video, frames, fmt, out)
        progress(1f)
    }

    sealed class Source {
        data class OfUri(val uri: Uri) : Source()
        data class OfFile(val file: File) : Source()
        fun extractor(ctx: Context) = MediaExtractor().apply {
            when (this@Source) { is OfUri -> setDataSource(ctx, uri, null); is OfFile -> setDataSource(file.path) }
        }
    }

    private fun videoDurationUs(ctx: Context, s: Source): Long {
        val ex = s.extractor(ctx)
        try {
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)!!.startsWith("video/") && f.containsKey(MediaFormat.KEY_DURATION)) return f.getLong(MediaFormat.KEY_DURATION)
            }
        } finally { ex.release() }
        throw IllegalStateException("تعذر معرفة طول الفيديو")
    }

    /** Decodes the first audio track of [src] from [fromUs] for [lenUs], resamples to 48 kHz stereo and adds it into [mix]. */
    private fun decodeInto(ctx: Context, src: Source, fromUs: Long, lenUs: Long, mix: FloatArray, gain: Float, progress: (Float) -> Unit) {
        val ex = src.extractor(ctx)
        var dec: MediaCodec? = null
        try {
            val idx = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") }
                ?: throw IllegalStateException("الملف المختار ما فيه صوت")
            ex.selectTrack(idx)
            val fmt = ex.getTrackFormat(idx)
            if (fromUs > 0) ex.seekTo(fromUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            dec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!).apply { configure(fmt, null, null, 0); start() }
            var srcRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var srcCh = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var isFloat = false
            val info = MediaCodec.BufferInfo()
            var inDone = false
            val endUs = fromUs + lenUs
            val totalOut = mix.size / 2
            while (true) {
                if (!inDone) {
                    val i = dec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val n = ex.readSampleData(dec.getInputBuffer(i)!!, 0)
                        if (n < 0 || ex.sampleTime > endUs + 200_000) { dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                        else { dec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val o = dec.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val of = dec.outputFormat
                    srcRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE); srcCh = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    isFloat = of.containsKey(MediaFormat.KEY_PCM_ENCODING) && of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    continue
                }
                if (o < 0) continue
                if (info.size > 0) {
                    val buf = dec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                    buf.position(info.offset); buf.limit(info.offset + info.size)
                    val frames = info.size / (srcCh * if (isFloat) 4 else 2)
                    for (f in 0 until frames) {
                        val tUs = info.presentationTimeUs + f * 1_000_000L / srcRate
                        var l: Float; var r: Float
                        if (isFloat) { l = buf.float; r = if (srcCh > 1) buf.float else l; repeat(maxOf(0, srcCh - 2)) { buf.float } }
                        else { l = buf.short / 32768f; r = if (srcCh > 1) buf.short / 32768f else l; repeat(maxOf(0, srcCh - 2)) { buf.short } }
                        if (tUs < fromUs || tUs >= endUs) continue
                        // nearest-sample placement at 48 kHz (sample-and-hold upsampling for lower rates)
                        val first = (((tUs - fromUs) * RATE) / 1_000_000L).toInt()
                        val last = (((tUs - fromUs + 1_000_000L / srcRate) * RATE) / 1_000_000L).toInt().coerceAtMost(totalOut)
                        for (k in first until maxOf(first + 1, last)) if (k in 0 until totalOut) { mix[k * 2] += l * gain; mix[k * 2 + 1] += r * gain }
                    }
                    progress(((info.presentationTimeUs - fromUs).toFloat() / lenUs).coerceIn(0f, 1f))
                }
                dec.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        } finally { runCatching { dec?.stop(); dec?.release() }; ex.release() }
    }

    class Frame(val data: ByteArray, val ptsUs: Long, val flags: Int)

    private fun encodeAac(mix: FloatArray, progress: (Float) -> Unit): Pair<List<Frame>, MediaFormat> {
        val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, CH).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 256_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1 shl 16)
        }
        val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply { configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); start() }
        val out = ArrayList<Frame>()
        var outFmt: MediaFormat? = null
        val total = mix.size / 2
        var pos = 0
        var inDone = false
        val info = MediaCodec.BufferInfo()
        try {
            while (true) {
                if (!inDone) {
                    val i = enc.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val b = enc.getInputBuffer(i)!!.order(ByteOrder.nativeOrder()); b.clear()
                        val n = minOf(b.capacity() / 4, total - pos)
                        if (n <= 0) { enc.queueInputBuffer(i, 0, 0, pos * 1_000_000L / RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                        else {
                            for (k in 0 until n) {
                                b.putShort((mix[(pos + k) * 2].coerceIn(-1f, 1f) * 32767).toInt().toShort())
                                b.putShort((mix[(pos + k) * 2 + 1].coerceIn(-1f, 1f) * 32767).toInt().toShort())
                            }
                            enc.queueInputBuffer(i, 0, n * 4, pos * 1_000_000L / RATE, 0)
                            pos += n; progress(pos.toFloat() / total)
                        }
                    }
                }
                val o = enc.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { outFmt = enc.outputFormat; continue }
                if (o < 0) continue
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    val b = enc.getOutputBuffer(o)!!; b.position(info.offset); b.limit(info.offset + info.size)
                    out += Frame(ByteArray(info.size).also { b.get(it) }, info.presentationTimeUs, info.flags)
                }
                enc.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        } finally { runCatching { enc.stop(); enc.release() } }
        return out to (outFmt ?: throw IllegalStateException("تعذر ترميز الصوت"))
    }

    /** Copies the video samples byte-for-byte and interleaves the new AAC frames. */
    private fun muxVideoWithAudio(ctx: Context, video: Source, audio: List<Frame>, aFmt: MediaFormat, out: File) {
        val ex = video.extractor(ctx)
        val mux = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            val vIdx = (0 until ex.trackCount).first { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("video/") }
            val vFmt = ex.getTrackFormat(vIdx)
            if (vFmt.containsKey(MediaFormat.KEY_ROTATION)) mux.setOrientationHint(vFmt.getInteger(MediaFormat.KEY_ROTATION))
            ex.selectTrack(vIdx)
            val vt = mux.addTrack(vFmt); val at = mux.addTrack(aFmt)
            mux.start()
            val cap = if (vFmt.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) maxOf(vFmt.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE), 8 shl 20) else 16 shl 20
            val buf = ByteBuffer.allocateDirect(cap)
            val info = MediaCodec.BufferInfo()
            var a = 0
            fun audioUntil(t: Long) {
                while (a < audio.size && audio[a].ptsUs <= t) {
                    val f = audio[a++]
                    info.set(0, f.data.size, f.ptsUs, 0)
                    mux.writeSampleData(at, ByteBuffer.wrap(f.data), info)
                }
            }
            while (true) {
                buf.clear()
                val n = ex.readSampleData(buf, 0)
                if (n < 0) break
                val t = ex.sampleTime
                info.set(0, n, t, if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                mux.writeSampleData(vt, buf, info)
                audioUntil(t)
                ex.advance()
            }
            audioUntil(Long.MAX_VALUE)
            mux.stop()
        } finally { runCatching { mux.release() }; ex.release() }
    }
}
