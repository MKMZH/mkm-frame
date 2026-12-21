package com.mkm.frame.engine

import java.io.File

fun main(args: Array<String>) {
    if (args.isEmpty()) {
        println("""
            MKM Frame engine
              analyze <file>
              prepare <in> <out> [--tail] [--no-tag] [--moov-end] [--keep-handlers]
              patch-ts <in> <out>              (community timescale method, experimental)
              same <a> <b>                     (compare coded samples)
              check <tiktok-link> [prepared.mp4] [--fps N]
        """.trimIndent()); return
    }
    when (args[0]) {
        "analyze" -> println(Analyzer.analyze(File(args[1])).toArabic())
        "prepare" -> {
            val opt = RemuxOptions(
                faststart = "--moov-end" !in args, referenceTail = "--tail" in args, duplicateAudio = "--dup" in args,
                encoderTag = if ("--no-tag" in args) null else RemuxOptions().encoderTag,
                normalizeHandlers = "--keep-handlers" !in args,
            )
            val t0 = System.nanoTime()
            val r = Remuxer.remux(File(args[1]), File(args[2]), opt)
            println("تم في ${(System.nanoTime() - t0) / 1_000_000} ms · ${r.bytesWritten} بايت · فيديو ${r.videoSamples} عينة · صوت ${r.audioSamples} · مسارات محذوفة ${r.droppedTracks} ${r.notes}")
        }
        "patch-ts" -> {
            val fps = Analyzer.analyze(File(args[1])).video?.fps ?: error("no video")
            TimescalePatch.apply(File(args[1]), File(args[2]), fps).forEach(::println)
        }
        "method" -> args.drop(1).forEach { f -> val m = Inspect.detectMethod(java.io.File(f)); println("$f: ${m.key} | ${m.title} | ${m.detail}") }
        "same" -> {
            ByteSource.open(File(args[1])).use { a -> ByteSource.open(File(args[2])).use { b ->
                val ma = Mp4File(a); val mb = Mp4File(b)
                val va = Analyzer.sampleDigest(a, ma.video!!); val vb = Analyzer.sampleDigest(b, mb.video!!)
                println("video ${if (va == vb) "IDENTICAL" else "DIFFERENT"} $va")
                if (ma.audio != null && mb.audio != null) {
                    val n = ma.audio!!.sampleCount
                    val aa = Analyzer.sampleDigest(a, ma.audio!!, n); val ab = Analyzer.sampleDigest(b, mb.audio!!, n)
                    println("audio(first $n samples) ${if (aa == ab) "IDENTICAL" else "DIFFERENT"}")
                }
            } }
        }
        "check" -> {
            val prepared = args.getOrNull(2)?.takeIf { !it.startsWith("--") }?.let(::File)
            val fps = args.indexOf("--fps").takeIf { it > 0 }?.let { args[it + 1].toDouble() } ?: 120.0
            val work = File(System.getProperty("java.io.tmpdir"), "mkmframe").apply { mkdirs() }
            println(TikTokVerifier().verify(args[1], prepared, work, fps).toArabic())
        }
        else -> println("أمر غير معروف")
    }
}
