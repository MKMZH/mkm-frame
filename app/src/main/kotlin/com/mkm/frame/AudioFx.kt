package com.mkm.frame

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Sound clean-up on interleaved stereo float audio (48 kHz). */
object AudioFx {
    private const val RATE = 48000

    /** Wind rumble + steady background noise (car, AC, hiss). Speech and music stay. */
    fun clean(mix: FloatArray) {
        highPass(mix, 110.0)
        for (ch in 0..1) denoiseChannel(mix, ch)
    }

    /** Brings the clip to a steady, TikTok-like loudness, then keeps peaks under −1 dB. */
    fun normalize(mix: FloatArray, targetDb: Double = -14.0) {
        val l = loudnessDb(mix) ?: return
        val gainDb = (targetDb - l).coerceIn(-12.0, 12.0)
        val g = 10.0.pow(gainDb / 20).toFloat()
        for (i in mix.indices) mix[i] *= g
        limit(mix)
    }

    /** Only keeps peaks from clipping (5 ms look-ahead, smooth release). */
    fun limit(mix: FloatArray, ceiling: Float = 0.89f) {
        val frames = mix.size / 2
        val w = RATE / 200
        val cap = w + 2
        val qi = IntArray(cap); val qv = FloatArray(cap); var h = 0; var t = 0
        fun req(i: Int): Float { val p = max(abs(mix[i * 2]), abs(mix[i * 2 + 1])); return if (p > ceiling) ceiling / p else 1f }
        val rel = 1f - exp1(-1.0 / (0.12 * RATE))
        var next = 0; var g = 1f
        for (i in 0 until frames) {
            while (next < frames && next <= i + w) {
                val r = req(next)
                while (t > h && qv[(t - 1) % cap] >= r) t--
                qi[t % cap] = next; qv[t % cap] = r; t++; next++
            }
            while (t > h && qi[h % cap] < i) h++
            val target = qv[h % cap]
            g = if (target < g) g + (target - g) * 0.08f else g + (target - g) * rel
            val ri = req(i); if (g > ri) g = ri
            mix[i * 2] *= g; mix[i * 2 + 1] *= g
        }
    }

    private fun exp1(x: Double) = kotlin.math.exp(x).toFloat()

    /** Gated RMS loudness in 400 ms blocks (close to how loudness meters judge a clip). */
    private fun loudnessDb(mix: FloatArray): Double? {
        val frames = mix.size / 2
        val block = (RATE * 0.4).toInt(); val hop = block / 4
        val e = ArrayList<Double>()
        var s = 0
        while (s + block <= frames) {
            var acc = 0.0
            for (i in s until s + block) { val l = mix[i * 2]; val r = mix[i * 2 + 1]; acc += l * l + r * r }
            e += acc / (block * 2)
            s += hop
        }
        if (e.isEmpty()) return null
        fun db(x: Double) = 10 * log10(max(x, 1e-12))
        val abs = e.filter { db(it) > -70 }
        if (abs.isEmpty()) return null
        val rel = db(abs.average()) - 10
        val gated = abs.filter { db(it) > rel }
        return db((if (gated.isEmpty()) abs else gated).average())
    }

    private fun highPass(mix: FloatArray, fc: Double) {
        // 2nd-order Butterworth high-pass (bilinear transform)
        val k = tan(PI * fc / RATE); val q = 1 / sqrt(2.0)
        val norm = 1 / (1 + k / q + k * k)
        val b0 = norm; val b1 = -2 * norm; val b2 = norm
        val a1 = 2 * (k * k - 1) * norm; val a2 = (1 - k / q + k * k) * norm
        for (ch in 0..1) {
            var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
            var i = ch
            while (i < mix.size) {
                val x = mix[i].toDouble()
                val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
                x2 = x1; x1 = x; y2 = y1; y1 = y
                mix[i] = y.toFloat(); i += 2
            }
        }
    }

    // ---------- spectral noise reduction ----------
    private const val N = 1024
    private const val HOP = N / 2

    private val window = DoubleArray(N) { sqrt(0.5 - 0.5 * cos(2 * PI * it / N)) } // sqrt-Hann: analysis × synthesis = Hann, sums to 1 at 50 % overlap

    private fun denoiseChannel(mix: FloatArray, ch: Int) {
        val frames = mix.size / 2
        if (frames < N * 4) return
        val nFrames = (frames - N) / HOP + 1
        // 1) loudness of each frame; the quietest 10 % tell us what the background noise sounds like
        val energy = DoubleArray(nFrames) { f -> var a = 0.0; for (i in 0 until N) { val v = mix[(f * HOP + i) * 2 + ch]; a += v * v }; a }
        val cut = energy.sorted()[max(0, nFrames / 10)]
        val noise = DoubleArray(N / 2 + 1); var cnt = 0
        val re = DoubleArray(N); val im = DoubleArray(N)
        for (f in 0 until nFrames) {
            if (energy[f] > cut) continue
            load(mix, ch, f * HOP, re, im); fft(re, im)
            for (b in 0..N / 2) noise[b] += sqrt(re[b] * re[b] + im[b] * im[b])
            cnt++
        }
        if (cnt == 0) return
        for (b in noise.indices) noise[b] /= cnt
        // Nothing to clean if the "quiet" parts are already near silence.
        if (noise.average() < 1e-4) return
        // 2) subtract it, smoothly, and rebuild the sound
        val out = FloatArray(frames)
        val gPrev = DoubleArray(N / 2 + 1) { 1.0 }
        for (f in 0 until nFrames) {
            load(mix, ch, f * HOP, re, im); fft(re, im)
            for (b in 0..N / 2) {
                val mag = sqrt(re[b] * re[b] + im[b] * im[b])
                var g = if (mag > 1e-12) max(0.18, 1 - 1.6 * noise[b] / mag) else 0.18
                g = if (g > gPrev[b]) gPrev[b] + (g - gPrev[b]) * 0.7 else gPrev[b] + (g - gPrev[b]) * 0.35
                gPrev[b] = g
                re[b] *= g; im[b] *= g
                if (b in 1 until N / 2) { re[N - b] = re[b]; im[N - b] = -im[b] }
            }
            ifft(re, im)
            for (i in 0 until N) out[f * HOP + i] += (re[i] * window[i]).toFloat()
        }
        // edges that only one frame covered: keep the original there
        val covered = (nFrames - 1) * HOP + N
        for (i in 0 until frames) {
            mix[i * 2 + ch] = if (i < HOP || i >= covered - HOP) mix[i * 2 + ch] else out[i]
        }
    }

    private fun load(mix: FloatArray, ch: Int, start: Int, re: DoubleArray, im: DoubleArray) {
        for (i in 0 until N) { re[i] = mix[(start + i) * 2 + ch] * window[i]; im[i] = 0.0 }
    }

    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len; val wr = cos(ang); val wi = sin(ang)
            var i = 0
            while (i < n) {
                var cr = 1.0; var ci = 0.0
                for (k in 0 until len / 2) {
                    val ur = re[i + k]; val ui = im[i + k]
                    val vr = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                    val vi = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                    re[i + k] = ur + vr; im[i + k] = ui + vi
                    re[i + k + len / 2] = ur - vr; im[i + k + len / 2] = ui - vi
                    val nr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = nr
                }
                i += len
            }
            len = len shl 1
        }
    }

    private fun ifft(re: DoubleArray, im: DoubleArray) {
        for (i in im.indices) im[i] = -im[i]
        fft(re, im)
        val n = re.size.toDouble()
        for (i in re.indices) { re[i] /= n; im[i] = -im[i] / n }
    }
}
