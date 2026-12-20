package com.mkm.frame

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer

/**
 * Cuts a video WITHOUT re-encoding: copies the coded frames between the key frame at (or just
 * before) [startUs] and [endUs]. Because the cut must begin on a key frame, the real start can be
 * slightly earlier than asked; the returned value is the actual start in microseconds.
 */
object TrimCopier {
    fun copy(ctx: Context, uri: Uri, startUs: Long, endUs: Long, out: File): Long {
        val vEx = MediaExtractor().apply { setDataSource(ctx, uri, null) }
        val aEx = MediaExtractor().apply { setDataSource(ctx, uri, null) }
        val mux = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            val vIdx = (0 until vEx.trackCount).first { vEx.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("video/") }
            val aIdx = (0 until aEx.trackCount).firstOrNull { aEx.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") }
            val vFmt = vEx.getTrackFormat(vIdx)
            if (vFmt.containsKey(MediaFormat.KEY_ROTATION)) mux.setOrientationHint(vFmt.getInteger(MediaFormat.KEY_ROTATION))
            vEx.selectTrack(vIdx); aIdx?.let { aEx.selectTrack(it) }
            val vt = mux.addTrack(vFmt)
            val at = aIdx?.let { mux.addTrack(aEx.getTrackFormat(it)) } ?: -1
            mux.start()

            vEx.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val realStart = vEx.sampleTime.coerceAtLeast(0)
            aIdx?.let { aEx.seekTo(realStart, MediaExtractor.SEEK_TO_CLOSEST_SYNC) }
            val cap = if (vFmt.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) maxOf(vFmt.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE), 8 shl 20) else 16 shl 20
            val buf = ByteBuffer.allocateDirect(cap)
            val info = MediaCodec.BufferInfo()
            var audioDone = aIdx == null

            fun audioUntil(t: Long) {
                while (!audioDone) {
                    val st = aEx.sampleTime
                    if (st < 0 || st >= endUs) { audioDone = true; return }
                    if (st > t) return
                    buf.clear()
                    val n = aEx.readSampleData(buf, 0)
                    if (st >= realStart) { info.set(0, n, st - realStart, 0); mux.writeSampleData(at, buf, info) }
                    aEx.advance()
                }
            }
            while (true) {
                val t = vEx.sampleTime
                if (t < 0 || t > endUs) break
                buf.clear()
                val n = vEx.readSampleData(buf, 0)
                info.set(0, n, t - realStart, if (vEx.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                mux.writeSampleData(vt, buf, info)
                audioUntil(t)
                vEx.advance()
            }
            audioUntil(endUs)
            mux.stop()
            return realStart
        } finally { runCatching { mux.release() }; vEx.release(); aEx.release() }
    }
}
