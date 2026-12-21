package com.mkm.frame.engine

import java.io.File

/** What an uploaded file shows about how it was prepared, read from its header only. */
data class MethodGuess(val key: String, val title: String, val detail: String)

object Inspect {
    /**
     * Looks for the two known ways people get TikTok to serve the original file:
     *  - four tiny (≈15 byte) AAC frames at the end of the audio track (PureFrame / MKM 1 style)
     *  - the audio track duplicated, both pointing at the same data (Haze / MKM 2 style)
     */
    fun detectMethod(mp4: Mp4File): MethodGuess {
        val audios = mp4.tracks.filter { it.handler == "soun" }
        if (audios.size >= 2) {
            val a = audios[0].chunkOffsets; val b = audios[1].chunkOffsets
            val shared = a.isNotEmpty() && b.isNotEmpty() && a.first() == b.first()
            return MethodGuess("dup", "مسار صوت مكرر (نفس طريقة MKM 2)",
                if (shared) "فيه مساري صوت يقرأون نفس البيانات" else "فيه ${audios.size} مسارات صوت")
        }
        val au = audios.firstOrNull()
        if (au != null) {
            val s = au.sampleSizes
            val tail = s.takeLast(4)
            if (s.size > 8 && tail.size == 4 && tail.all { it in 6..20 }) {
                val body = s.dropLast(4).sorted().let { it[it.size / 2] }
                if (body > 60) return MethodGuess("tail", "إطارات صوت صغيرة في النهاية (نفس طريقة MKM 1 / PureFrame)",
                    "آخر 4 إطارات صوت حجمها ${tail.joinToString("، ")} بايت")
            }
        }
        val tool = mp4.tags["©too"]
        return MethodGuess("none", "ما لقيت طريقة معروفة", if (tool != null) "أداة التجهيز: $tool" else "الملف يبدو عادي")
    }

    fun detectMethod(file: File): MethodGuess = ByteSource.open(file).use { detectMethod(Mp4File(it)) }
}
