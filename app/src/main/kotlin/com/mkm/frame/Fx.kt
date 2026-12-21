package com.mkm.frame

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/** Everything the GPU stage does to each frame. */
data class VideoFx(
    val sharpen: Float = 0f,
    val color: Float = 0f,
    val light: Float = 0f,          // 0..1 shadow lift
    val denoise: Float = 0f,        // 0..1
    val stab: StabPath? = null,
    val text: TextSpec? = null,     // words drawn on the video
) {
    val any get() = sharpen > 0f || color > 0f || light > 0f || denoise > 0f || stab != null || text != null
}

data class TextSpec(val text: String, val pos: TextPos, val size: Float = 1f)

/**
 * Per-frame picture offsets for stabilisation, in fractions of the displayed width/height
 * (image y pointing down). [at] gives where to sample from for the frame shown at [ptsUs].
 */
class StabPath(private val pts: LongArray, private val dx: FloatArray, private val dy: FloatArray, val zoom: Float) {
    fun at(ptsUs: Long): Pair<Float, Float> {
        if (pts.isEmpty()) return 0f to 0f
        var lo = 0; var hi = pts.size - 1
        while (lo < hi) { val m = (lo + hi + 1) / 2; if (pts[m] <= ptsUs) lo = m else hi = m - 1 }
        return dx[lo] to dy[lo]
    }
}

object Stabilizer {
    /**
     * Reads the video once (small grey grid of every frame), measures how the whole picture moves
     * between frames, smooths that path, and returns the offsets that cancel the shake.
     * Handles sideways/up-down shake (the common hand and car shake), not rotation.
     */
    fun analyze(ctx: Context, uri: Uri, trimStartUs: Long, trimEndUs: Long, progress: (Float) -> Unit): StabPath {
        val ex = MediaExtractor().apply { setDataSource(ctx, uri, null) }
        var dec: MediaCodec? = null
        val ptsL = ArrayList<Long>(); val mx = ArrayList<Float>(); val my = ArrayList<Float>()
        var rotation = 0; var cw = 0; var ch = 0
        try {
            val vi = (0 until ex.trackCount).first { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("video/") }
            ex.selectTrack(vi)
            val f = ex.getTrackFormat(vi)
            rotation = if (f.containsKey(MediaFormat.KEY_ROTATION)) f.getInteger(MediaFormat.KEY_ROTATION) else 0
            cw = f.getInteger(MediaFormat.KEY_WIDTH); ch = f.getInteger(MediaFormat.KEY_HEIGHT)
            val durUs = if (f.containsKey(MediaFormat.KEY_DURATION)) f.getLong(MediaFormat.KEY_DURATION) else 1L
            val span = (min(durUs, trimEndUs) - trimStartUs).coerceAtLeast(1)
            val df = MediaFormat(f).apply { setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible) }
            dec = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)!!).apply { configure(df, null, null, 0); start() }
            if (trimStartUs > 0) ex.seekTo(trimStartUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val step = max(8, max(cw, ch) / 480)
            val gw = cw / step; val gh = ch / step
            var prevCol: FloatArray? = null; var prevRow: FloatArray? = null
            var ax = 0f; var ay = 0f
            val info = MediaCodec.BufferInfo()
            var inDone = false
            while (true) {
                if (!inDone) {
                    val i = dec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val n = ex.readSampleData(dec.getInputBuffer(i)!!, 0)
                        if (n < 0 || (trimEndUs != Long.MAX_VALUE && ex.sampleTime > trimEndUs + 500_000)) { dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                        else { dec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val o = dec.dequeueOutputBuffer(info, 10_000)
                if (o < 0) continue
                val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                val t = info.presentationTimeUs
                if (info.size > 0 && t >= trimStartUs && t <= trimEndUs) {
                    val img = dec.getOutputImage(o)
                    if (img != null) {
                        val p = img.planes[0]; val buf = p.buffer; val rs = p.rowStride; val ps = p.pixelStride
                        val hi = if (ps >= 2) 1 else 0  // 10-bit: read the high byte
                        val col = FloatArray(gw); val row = FloatArray(gh)
                        for (gy in 0 until gh) {
                            val base = (gy * step) * rs
                            for (gx in 0 until gw) {
                                val v = (buf.get(base + gx * step * ps + hi).toInt() and 0xFF).toFloat()
                                col[gx] += v; row[gy] += v
                            }
                        }
                        img.close()
                        normalize(col); normalize(row)
                        if (prevCol != null) { ax += shift(prevCol, col); ay += shift(prevRow!!, row) }
                        prevCol = col; prevRow = row
                        ptsL += t; mx += ax * step; my += ay * step
                        progress(((t - trimStartUs).toFloat() / span).coerceIn(0f, 1f))
                    }
                }
                dec.releaseOutputBuffer(o, false)
                if (eos) break
            }
        } finally { runCatching { dec?.stop(); dec?.release() }; ex.release() }

        // Coded picture → upright picture (the way it plays).
        val n = ptsL.size
        val rx = FloatArray(n); val ry = FloatArray(n)
        val (dw, dh) = if (rotation % 180 != 0) ch to cw else cw to ch
        for (i in 0 until n) {
            val x = mx[i]; val y = my[i]
            when ((rotation % 360 + 360) % 360) {
                90 -> { rx[i] = -y; ry[i] = x }
                180 -> { rx[i] = -x; ry[i] = -y }
                270 -> { rx[i] = y; ry[i] = -x }
                else -> { rx[i] = x; ry[i] = y }
            }
        }
        // Smooth path (≈0.5 s Gaussian), correction = shake = raw − smooth, kept inside the crop margin.
        val zoom = 1.08f
        val margin = (1f - 1f / zoom) / 2f * 0.95f
        val sigma = max(3.0, n / max(1.0, (ptsL.lastOrNull() ?: 0L).minus(ptsL.firstOrNull() ?: 0L) / 1e6) * 0.5)
        val sx = gauss(rx, sigma); val sy = gauss(ry, sigma)
        val ox = FloatArray(n) { ((rx[it] - sx[it]) / dw).coerceIn(-margin, margin) }
        val oy = FloatArray(n) { ((ry[it] - sy[it]) / dh).coerceIn(-margin, margin) }
        return StabPath(ptsL.toLongArray(), ox, oy, zoom)
    }

    private fun normalize(a: FloatArray) {
        val m = a.average().toFloat(); var v = 0f
        for (i in a.indices) { a[i] -= m; v += a[i] * a[i] }
        val sd = kotlin.math.sqrt(v / a.size).coerceAtLeast(1e-3f)
        for (i in a.indices) a[i] /= sd
    }

    /** How far [cur] moved compared to [prev] (in grid cells, sub-cell accurate). Positive = picture moved right/down. */
    private fun shift(prev: FloatArray, cur: FloatArray): Float {
        val r = max(2, prev.size / 10)
        val cost = FloatArray(2 * r + 1)
        for (k in -r..r) {
            var s = 0f; var c = 0
            for (i in max(0, k) until min(cur.size, prev.size + k)) { s += abs(cur[i] - prev[i - k]); c++ }
            cost[k + r] = if (c > 0) s / c else Float.MAX_VALUE
        }
        var b = 0; for (i in cost.indices) if (cost[i] < cost[b]) b = i
        var sub = 0f
        if (b in 1 until cost.size - 1) {
            val l = cost[b - 1]; val m = cost[b]; val rr = cost[b + 1]
            val den = l - 2 * m + rr
            if (den > 1e-6f) sub = (0.5f * (l - rr) / den).coerceIn(-0.5f, 0.5f)
        }
        return (b - r) + sub
    }

    private fun gauss(a: FloatArray, sigma: Double): FloatArray {
        val r = (sigma * 3).toInt()
        val k = DoubleArray(2 * r + 1) { exp(-((it - r) * (it - r)) / (2 * sigma * sigma)) }
        return FloatArray(a.size) { i ->
            var s = 0.0; var w = 0.0
            for (j in -r..r) { val idx = i + j; if (idx in a.indices) { s += a[idx] * k[j + r]; w += k[j + r] } }
            (s / w).toFloat()
        }
    }
}

enum class TextPos(val title: String) { TOP("فوق"), MIDDLE("وسط"), BOTTOM("تحت") }

object TextOverlay {
    /** A transparent layer (half the output size, scaled up on the GPU) with the text drawn on it. */
    fun render(text: String, pos: TextPos, outW: Int, outH: Int, sizeScale: Float = 1f): Bitmap {
        val w = outW / 2; val h = outH / 2
        val bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bm)
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textSize = min(w, h) * 0.075f * sizeScale
            setShadowLayer(textSize * 0.12f, 0f, textSize * 0.05f, 0xC0000000.toInt())
        }
        val maxW = (w * 0.86f).toInt()
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, maxW)
            .setAlignment(Layout.Alignment.ALIGN_CENTER).setLineSpacing(0f, 1.1f).build()
        val y = when (pos) {
            TextPos.TOP -> h * 0.14f
            TextPos.MIDDLE -> (h - layout.height) / 2f
            TextPos.BOTTOM -> h * 0.74f - layout.height
        }
        // Soft dark band behind the text so it reads on bright video.
        val band = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x55000000 }
        val pad = paint.textSize * 0.45f
        c.drawRoundRect((w - maxW) / 2f - pad, y - pad, (w + maxW) / 2f + pad, y + layout.height + pad, pad, pad, band)
        c.save(); c.translate((w - maxW) / 2f, y); layout.draw(c); c.restore()
        return bm
    }
}

object AutoLight {
    /** How much to lift the shadows: more for dark clips, almost nothing for bright ones. */
    fun amountFor(ctx: Context, uri: Uri): Float = runCatching {
        val m = android.media.MediaMetadataRetriever().apply { setDataSource(ctx, uri) }
        val dur = m.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 1000L
        var sum = 0.0; var dark = 0.0; var cnt = 0
        for (k in 1..5) {
            val b = m.getScaledFrameAtTime(dur * 1000 * k / 6, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 96, 96) ?: continue
            for (y in 0 until b.height step 2) for (x in 0 until b.width step 2) {
                val p = b.getPixel(x, y)
                val l = (0.2126 * Color.red(p) + 0.7152 * Color.green(p) + 0.0722 * Color.blue(p)) / 255.0
                sum += l; if (l < 0.25) dark++; cnt++
            }
        }
        m.release()
        if (cnt == 0) return 0.4f
        val mean = sum / cnt; val darkShare = dark / cnt
        (((0.5 - mean) / 0.3) * 0.7 + darkShare * 0.6).toFloat().coerceIn(0.2f, 1f)
    }.getOrDefault(0.4f)
}
