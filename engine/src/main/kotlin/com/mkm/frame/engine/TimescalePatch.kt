package com.mkm.frame.engine

import java.io.File
import java.io.RandomAccessFile

/**
 * The community "120 FPS method" (ut0ku/120fps-method and forks): divides the timescale AND the
 * duration of mvhd and every mdhd by fps/30, so the header declares ~30 fps while the samples
 * are untouched. Kept only as an experiment profile — the posts that TikTok served as untouched
 * originals in our survey did NOT carry this patch.
 */
object TimescalePatch {
    fun apply(input: File, output: File, sourceFps: Double, targetFps: Double = 30.0): List<String> {
        val factor = Math.round(sourceFps / targetFps).toInt()
        if (factor < 2) throw Mp4Exception("المعدل ${"%.2f".format(sourceFps)} لا يحتاج هذه الطريقة")
        input.copyTo(output, overwrite = true)
        val report = mutableListOf("القسمة على $factor")
        ByteSource.open(input).use { src ->
            val mp4 = Mp4File(src)
            val targets = listOf(mp4.moov.child("mvhd")!!) + mp4.tracks.map { it.mdhd }
            RandomAccessFile(output, "rw").use { raf ->
                for (b in targets) {
                    val d = b.data!!; val p = b.bodyPos; val v = d.u8(p)
                    val tsOff = p + if (v == 1) 20 else 12
                    val durOff = tsOff + 4
                    val ts = d.u32(tsOff); val dur = if (v == 1) d.u64(durOff) else d.u32(durOff)
                    val nts = maxOf(1L, ts / factor); val ndur = dur / factor
                    val absBase = mp4.moovTop.filePos
                    raf.seek(absBase + tsOff); raf.writeInt(nts.toInt())
                    raf.seek(absBase + durOff); if (v == 1) raf.writeLong(ndur) else raf.writeInt(ndur.toInt())
                    report += "${b.type}: timescale $ts→$nts, duration $dur→$ndur"
                }
            }
        }
        return report
    }
}
