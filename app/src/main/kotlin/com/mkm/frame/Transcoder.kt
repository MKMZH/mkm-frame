package com.mkm.frame

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer

/**
 * Re-encodes ONLY the video to HEVC at a target bitrate, keeping the resolution, every frame and
 * its original timestamp (so 120 fps stays 120 fps). Audio is copied untouched.
 * Used only when the source bitrate is far too high for viewers to stream (e.g. 144 Mbps camera files).
 */
class Transcoder(private val ctx: Context) {

    /** Notes about which fallback was used, shown to the user. */
    var note: String? = null; private set

    /**
     * Tries the full pipeline first; if the phone's codecs produce nothing, retries without
     * B-frames, then without the GPU stage (no sharpening/colour), so the user still gets a file.
     */
    fun run(uri: Uri, out: File, bitrate: Int, sharpen: Float = 0f, color: Float = 0f, maxLongSide: Int = 3840, trimStartUs: Long = 0, trimEndUs: Long = Long.MAX_VALUE, maxFps: Int = 0, progress: (Float) -> Unit) {
        note = null
        val errors = mutableListOf<String>()
        val plans = listOf(Triple(true, sharpen, color), Triple(false, sharpen, color), Triple(false, 0f, 0f)).distinct()
        for ((i, p) in plans.withIndex()) {
            try {
                attempt(uri, out, bitrate, p.second, p.third, maxLongSide, p.first, trimStartUs, trimEndUs, maxFps, progress)
                if (i == 2 && (sharpen > 0f || color > 0f)) note = "تعذر تحسين الحدة/الألوان على هذا المقطع، فجُهّز بدونها"
                return
            } catch (e: Throwable) {
                errors += "${i + 1}: ${e.javaClass.simpleName} ${e.message ?: ""}".trim()
                out.delete()
            }
        }
        throw IllegalStateException(errors.joinToString(" | "))
    }

    private fun attempt(uri: Uri, out: File, bitrate: Int, sharpen: Float, color: Float, maxLongSide: Int, bFrames: Boolean, trimStartUs: Long, trimEndUs: Long, maxFps: Int, progress: (Float) -> Unit) {
        val vEx = MediaExtractor().apply { setDataSource(ctx, uri, null) }
        val aEx = MediaExtractor().apply { setDataSource(ctx, uri, null) }
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var sharp: GlSharpener? = null
        try {
            val vIdx = (0 until vEx.trackCount).first { vEx.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("video/") }
            val aIdx = (0 until aEx.trackCount).firstOrNull { aEx.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") }
            vEx.selectTrack(vIdx); aIdx?.let { aEx.selectTrack(it) }
            val inFmt = vEx.getTrackFormat(vIdx)
            val w = inFmt.getInteger(MediaFormat.KEY_WIDTH)
            val h = inFmt.getInteger(MediaFormat.KEY_HEIGHT)
            val durUs = if (inFmt.containsKey(MediaFormat.KEY_DURATION)) inFmt.getLong(MediaFormat.KEY_DURATION) else 0L
            val rotation = if (inFmt.containsKey(MediaFormat.KEY_ROTATION)) inFmt.getInteger(MediaFormat.KEY_ROTATION) else 0
            val srcFpsRaw = if (inFmt.containsKey(MediaFormat.KEY_FRAME_RATE)) runCatching { inFmt.getInteger(MediaFormat.KEY_FRAME_RATE) }.getOrElse { inFmt.getFloat(MediaFormat.KEY_FRAME_RATE).toInt() } else 120
            // Smooth mode: drop frames evenly so a 120fps clip plays as 60fps (players can't keep up with 4K120).
            val srcFps = srcFpsRaw
            val fps = if (maxFps in 1 until srcFps) maxFps else srcFps
            val stepUs = if (fps < srcFps) 1_000_000L / fps - 1_000_000L / srcFps / 2 else 0L
            var nextKeepUs = Long.MIN_VALUE

            // HDR (HLG / HDR10 / HDR10+): keep it as 10-bit HDR — but only on the direct path,
            // because the GPU stage works in 8-bit and would flatten it.
            val transfer = if (inFmt.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) inFmt.getInteger(MediaFormat.KEY_COLOR_TRANSFER) else 0
            val srcHdr = transfer == MediaFormat.COLOR_TRANSFER_ST2084 || transfer == MediaFormat.COLOR_TRANSFER_HLG
            // Output size: keep the source unless it is bigger than 4K (e.g. 8K), then scale down to fit.
            // The decoder applies the rotation tag when it renders to a surface, so frames arrive
            // upright: encode them at the upright (display) size and write no rotation tag.
            val (dw, dh) = if (rotation % 180 != 0) h to w else w to h
            val scale = minOf(1.0, maxLongSide.toDouble() / maxOf(dw, dh))
            val ow = ((dw * scale).toInt() / 2) * 2
            val oh = ((dh * scale).toInt() / 2) * 2
            val mime = MediaFormat.MIMETYPE_VIDEO_HEVC
            val needsGpu = sharpen > 0f || color > 0f || ow != dw || oh != dh
            val hdrProfile = when (transfer) {
                MediaFormat.COLOR_TRANSFER_ST2084 -> MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10
                else -> MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10
            }
            val encInfo = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { ci ->
                ci.isEncoder && ci.supportedTypes.any { it.equals(mime, true) } &&
                    runCatching { ci.getCapabilitiesForType(mime).videoCapabilities.areSizeAndRateSupported(ow, oh, fps.toDouble()) }.getOrDefault(false)
            } ?: throw IllegalStateException("مشفّر الجوال لا يدعم HEVC بدقة ${ow}×$oh و$fps إطار")
            val encName = encInfo.name
            val keepHdr = srcHdr && !needsGpu && encInfo.getCapabilitiesForType(mime).profileLevels.any { it.profile == hdrProfile }
            if (srcHdr && !keepHdr) note = "المقطع HDR وتحوّل لألوان عادية (${if (needsGpu) "بسبب التصغير أو تحسين الصورة" else "المشفّر لا يدعم HDR"})"

            val encFmt = MediaFormat.createVideoFormat(mime, ow, oh).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2) // fewer key frames → more bits left for detail
                setInteger(MediaFormat.KEY_PROFILE, if (keepHdr) hdrProfile else MediaCodecInfo.CodecProfileLevel.HEVCProfileMain)
                if (keepHdr && inFmt.containsKey(MediaFormat.KEY_HDR_STATIC_INFO)) setByteBuffer(MediaFormat.KEY_HDR_STATIC_INFO, inFmt.getByteBuffer(MediaFormat.KEY_HDR_STATIC_INFO))
                setInteger(MediaFormat.KEY_PRIORITY, 1)          // not real-time: may run as fast as possible
                setInteger(MediaFormat.KEY_COLOR_STANDARD, if (keepHdr) MediaFormat.COLOR_STANDARD_BT2020 else MediaFormat.COLOR_STANDARD_BT709)
                setInteger(MediaFormat.KEY_COLOR_TRANSFER, if (keepHdr) transfer else MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                setInteger(MediaFormat.KEY_COLOR_RANGE, if (inFmt.containsKey(MediaFormat.KEY_COLOR_RANGE)) inFmt.getInteger(MediaFormat.KEY_COLOR_RANGE) else MediaFormat.COLOR_RANGE_LIMITED)
            }
            // B-frames store only what changes between frames → better detail at the same bitrate.
            // Not every encoder accepts them: fall back to the plain setup if configure fails.
            encoder = MediaCodec.createByCodecName(encName)
            try {
                encoder.configure(if (bFrames) MediaFormat(encFmt).apply { setInteger(MediaFormat.KEY_MAX_B_FRAMES, 2) } else encFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            } catch (e: Exception) {
                encoder.reset()
                encoder.configure(encFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
            val surface = encoder.createInputSurface()
            encoder.start()
            if (needsGpu) sharp = GlSharpener(surface, dw, dh, ow, oh, sharpen, color)
            val decoderOut = sharp?.decoderSurface ?: surface
            val decFmt = MediaFormat(inFmt).apply {
                if (keepHdr && android.os.Build.VERSION.SDK_INT >= 31) setInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, transfer)
            }
            decoder = MediaCodec.createDecoderByType(inFmt.getString(MediaFormat.KEY_MIME)!!).apply { configure(decFmt, decoderOut, null, 0); start() }
            // Trim: start from the key frame before the cut, drop frames before it, stop after the end.
            if (trimStartUs > 0) { vEx.seekTo(trimStartUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC); aEx.seekTo(trimStartUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC) }
            val spanUs = (minOf(durUs, trimEndUs) - trimStartUs).coerceAtLeast(1)

            muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var muxV = -1; var muxA = -1; var started = false; var frames = 0; var decoded = 0; var lastOut = System.currentTimeMillis()
            val aBuf = ByteBuffer.allocate(1 shl 20); val aInfo = MediaCodec.BufferInfo()
            var audioDone = aIdx == null

            fun writeAudioUntil(ptsUs: Long) {
                while (!audioDone && aEx.sampleTime in 0..(ptsUs + trimStartUs)) {
                    if (aEx.sampleTime >= trimEndUs) { audioDone = true; break }
                    if (aEx.sampleTime < trimStartUs) { aEx.advance(); continue }
                    aInfo.size = aEx.readSampleData(aBuf, 0); if (aInfo.size < 0) { audioDone = true; break }
                    aInfo.offset = 0; aInfo.presentationTimeUs = aEx.sampleTime - trimStartUs
                    aInfo.flags = if (aEx.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                    muxer.writeSampleData(muxA, aBuf, aInfo)
                    if (!aEx.advance()) audioDone = true
                }
            }

            val info = MediaCodec.BufferInfo()
            var inDone = false; var decDone = false; var encDone = false
            while (!encDone) {
                if (!inDone) {
                    val i = decoder.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val n = vEx.readSampleData(decoder.getInputBuffer(i)!!, 0)
                        if (n < 0 || (trimEndUs != Long.MAX_VALUE && vEx.sampleTime > trimEndUs + 500_000)) { decoder.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                        else { decoder.queueInputBuffer(i, 0, n, vEx.sampleTime, 0); vEx.advance() }
                    }
                }
                if (!decDone) {
                    val o = decoder.dequeueOutputBuffer(info, 10_000)
                    if (o >= 0) {
                        val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        // Rendering to the encoder surface keeps this frame's original timestamp.
                        // Some decoders report size 0 for surface output: render every non-EOS buffer.
                        val inWindow = info.presentationTimeUs >= trimStartUs && info.presentationTimeUs <= trimEndUs
                        val keep = stepUs == 0L || info.presentationTimeUs >= nextKeepUs
                        val render = (!eos || info.size > 0) && inWindow && keep
                        if (render && stepUs > 0) nextKeepUs = info.presentationTimeUs + stepUs
                        decoder.releaseOutputBuffer(o, render)
                        if (render) { decoded++; sharp?.drawFrame(info.presentationTimeUs) }
                        if (eos) { encoder.signalEndOfInputStream(); decDone = true }
                    }
                }
                while (true) {
                    val e = encoder.dequeueOutputBuffer(info, if (decDone) 10_000 else 0)
                    if (e == MediaCodec.INFO_TRY_AGAIN_LATER) {
                        if (System.currentTimeMillis() - lastOut > 15_000) throw IllegalStateException("المشفّر توقف (فُك $decoded إطار، خرج $frames)")
                        break
                    }
                    lastOut = System.currentTimeMillis()
                    if (e == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        muxV = muxer.addTrack(encoder.outputFormat)
                        if (aIdx != null) muxA = muxer.addTrack(aEx.getTrackFormat(aIdx))
                        muxer.start(); started = true
                        continue
                    }
                    if (e < 0) continue
                    val buf = encoder.getOutputBuffer(e)!!
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0 && started) {
                        info.presentationTimeUs -= trimStartUs
                        if (info.presentationTimeUs < 0) info.presentationTimeUs = 0
                        muxer.writeSampleData(muxV, buf, info); frames++
                        writeAudioUntil(info.presentationTimeUs)
                        progress((info.presentationTimeUs.toFloat() / spanUs).coerceIn(0f, 1f))
                    }
                    encoder.releaseOutputBuffer(e, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) { encDone = true; break }
                }
            }
            if (muxA >= 0) writeAudioUntil(trimEndUs - trimStartUs)
            if (frames == 0) throw IllegalStateException("المشفّر لم يُخرج أي إطار (فُك $decoded إطار، مسار GPU=${sharp != null}, ${w}x$h دوران $rotation)")
            muxer.stop()
        } finally {
            runCatching { decoder?.stop() }; runCatching { decoder?.release() }
            runCatching { sharp?.release() }
            runCatching { encoder?.stop() }; runCatching { encoder?.release() }
            runCatching { muxer?.release() }
            vEx.release(); aEx.release()
        }
    }
}
