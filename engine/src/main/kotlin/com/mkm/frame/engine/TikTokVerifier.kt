package com.mkm.frame.engine

import java.io.File
import java.net.CookieManager
import java.net.HttpCookie
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

data class Gear(val name: String, val width: Int, val height: Int, val fps: Int, val codec: String, val bitrate: Long, val size: Long, val urls: List<String>)

/** What TikTok's public page says it serves for one post. */
data class PostInfo(
    val url: String, val id: String, val author: String,
    val encodedType: String?, val videoQuality: String?, val codec: String?, val definition: String?,
    val width: Int, val height: Int, val bitrate: Long, val size: Long, val durationSec: Long,
    val playUrls: List<String>, val gears: List<Gear>,
) {
    /** TikTok marks posts it serves without transcoding as encodedType = "original". */
    val servedAsOriginal get() = encodedType == "original" || videoQuality == "original"
    val bestFps get() = gears.maxOfOrNull { it.fps } ?: 0
}

enum class Verdict { PASS_IDENTICAL, PASS, PARTIAL, FAIL }

data class VerificationResult(
    val verdict: Verdict, val post: PostInfo, val served: FileReport?, val servedSha256: String?,
    val preparedSha256: String?, val lines: List<String>, val method: MethodGuess? = null,
) {
    fun toArabic() = buildString {
        appendLine(when (verdict) {
            Verdict.PASS_IDENTICAL -> "✅ نجاح مؤكد: TikTok يعرض ملفك نفسه بايت ببايت"
            Verdict.PASS -> "✅ نجاح: النسخة المعروضة 4K وبمعدل الإطارات الكامل"
            Verdict.PARTIAL -> "⚠️ جزئي: النسخة المعروضة أقل من المطلوب في أحد الشرطين"
            Verdict.FAIL -> "❌ فشل: TikTok أعاد ترميز المقطع"
        })
        lines.forEach { appendLine("• $it") }
    }
}

class TikTokVerifier(private val cookieHeader: String? = null) {
    private val cookies = CookieManager()
    private val ua = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36"

    private fun open(url: String, referer: String? = null, range: String? = null): HttpURLConnection {
        var u = url
        repeat(6) {
            val c = URL(u).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 20000; c.readTimeout = 60000
            c.setRequestProperty("User-Agent", ua)
            c.setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            referer?.let { c.setRequestProperty("Referer", it) }
            range?.let { c.setRequestProperty("Range", it) }
            val jar = cookies.cookieStore.get(URI(u)).joinToString("; ") { "${it.name}=${it.value}" }
            val all = listOfNotNull(cookieHeader?.takeIf { it.isNotBlank() }, jar.takeIf { it.isNotBlank() }).joinToString("; ")
            if (all.isNotEmpty()) c.setRequestProperty("Cookie", all)
            var code = -1
            for (attempt in 1..3) {
                try { code = c.responseCode; break }
                catch (e: java.net.UnknownHostException) { if (attempt == 3) throw Mp4Exception("الجوال ما قدر يوصل لـ ${URL(u).host} — تأكد من الإنترنت أو جرّب شبكة ثانية"); Thread.sleep(1500L * attempt) }
            }
            c.headerFields["Set-Cookie"]?.forEach { h -> runCatching { HttpCookie.parse(h).forEach { cookies.cookieStore.add(URI(u), it) } } }
            if (code in 300..399) { u = URL(URL(u), c.getHeaderField("Location")).toString(); c.disconnect() }
            else return c
        }
        throw Mp4Exception("تحويلات كثيرة")
    }

    fun fetchPost(link: String): PostInfo {
        val m = Regex("https?://(?:[\\w-]+\\.)?tiktok\\.com/[^\\s\"'<>]+").find(link) ?: throw Mp4Exception("لم أجد رابط TikTok")
        val c = open(m.value)
        val finalUrl = c.url.toString()
        val html = c.inputStream.bufferedReader().readText()
        val script = Regex("<script id=\"__UNIVERSAL_DATA_FOR_REHYDRATION__\"[^>]*>(.*?)</script>", RegexOption.DOT_MATCHES_ALL).find(html)
            ?: throw Mp4Exception("الصفحة لا تحتوي بيانات المنشور (قد يكون خاصًا أو يحتاج تسجيل دخول)")
        val root = Json.parse(script.groupValues[1])
        val detail = root.obj("__DEFAULT_SCOPE__").obj("webapp.video-detail")
        val item = detail.obj("itemInfo").obj("itemStruct") ?: throw Mp4Exception("المنشور غير متاح (status ${detail.num("statusCode")})")
        val v = item.obj("video") ?: throw Mp4Exception("المنشور ليس فيديو")
        val gears = (v.arr("bitrateInfo") ?: emptyList()).map { g ->
            val pa = g.obj("PlayAddr")
            Gear(g.str("GearName") ?: "?", pa.num("Width")?.toInt() ?: 0, pa.num("Height")?.toInt() ?: 0, g.num("BitrateFPS")?.toInt() ?: 0,
                g.str("CodecType") ?: "?", g.num("Bitrate") ?: 0, pa.num("DataSize") ?: 0, pa.arr("UrlList")?.map { it.toString() } ?: emptyList())
        }
        val pas = v.obj("PlayAddrStruct")
        val play = pas.arr("UrlList")?.map { it.toString() } ?: listOfNotNull(v.str("playAddr"))
        return PostInfo(finalUrl, item.str("id") ?: "", item.obj("author").str("uniqueId") ?: "",
            v.str("encodedType"), v.str("videoQuality"), v.str("codecType"), v.str("definition"),
            v.num("width")?.toInt() ?: 0, v.num("height")?.toInt() ?: 0, v.num("bitrate") ?: 0,
            v.num("size") ?: pas.num("DataSize") ?: 0, v.num("duration") ?: 0, play, gears)
    }

    /** Downloads the best stream TikTok serves for the post. */
    fun download(post: PostInfo, dest: File, progress: (Long, Long) -> Unit = { _, _ -> }): File {
        val candidates = if (post.servedAsOriginal || post.gears.isEmpty()) post.playUrls
        else post.gears.sortedWith(compareBy<Gear>({ -it.fps }, { -it.width.toLong() * it.height }, { -it.bitrate })).first().urls + post.playUrls
        var last: Exception? = null
        for (u in candidates) {
            try {
                val c = open(u, "https://www.tiktok.com/")
                if (c.responseCode !in 200..299) throw Mp4Exception("HTTP ${c.responseCode}")
                val total = c.contentLengthLong
                dest.outputStream().use { out ->
                    c.inputStream.use { ins ->
                        val buf = ByteArray(1 shl 16); var done = 0L
                        while (true) { val n = ins.read(buf); if (n < 0) break; out.write(buf, 0, n); done += n; progress(done, total) }
                    }
                }
                if (dest.length() > 1024) return dest
            } catch (e: Exception) { last = e }
        }
        throw Mp4Exception("تعذر تنزيل النسخة المعروضة: ${last?.message}")
    }

    /**
     * Downloads only the start of the served file (ftyp + moov), which is enough to count frames
     * and read resolution/bitrate when moov is at the front. Returns (partial file, total size) or
     * null if moov is not at the front.
     */
    fun downloadHead(post: PostInfo, dest: File): Pair<File, Long>? {
        val urls = if (post.servedAsOriginal || post.gears.isEmpty()) post.playUrls
            else post.gears.sortedWith(compareBy<Gear>({ -it.fps }, { -it.width.toLong() * it.height }, { -it.bitrate })).first().urls + post.playUrls
        for (u in urls) {
            val r = runCatching { headFrom(u, dest) }
            if (r.isSuccess) return r.getOrNull()
        }
        throw Mp4Exception("تعذر قراءة رأس الملف المعروض")
    }

    private fun headFrom(url: String, dest: File): Pair<File, Long>? {
        // Read the start of the stream only, then hang up (works whether or not Range is honoured).
        val c = open(url, "https://www.tiktok.com/")
        if (c.responseCode !in 200..299) throw Mp4Exception("HTTP ${c.responseCode}")
        val total = c.getHeaderField("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: c.contentLengthLong
        val ins = c.inputStream
        val buf = java.io.ByteArrayOutputStream()
        fun readTo(n: Long) { val b = ByteArray(65536); while (buf.size() < n) { val k = ins.read(b, 0, minOf(b.size.toLong(), n - buf.size()).toInt()); if (k < 0) break; buf.write(b, 0, k) } }
        try {
            readTo(1L shl 20)
            val head = buf.toByteArray()
            var p = 0L; var moovEnd = -1L
            while (p + 16 <= head.size) {
                var size = head.u32(p.toInt()); val type = head.fourcc(p.toInt() + 4)
                if (size == 1L) size = head.u64(p.toInt() + 8)
                if (type == "moov") { moovEnd = p + size; break }
                if (type == "mdat" || size < 8) return null
                p += size
            }
            if (moovEnd < 0 || moovEnd > 300L * 1024 * 1024) return null
            readTo(moovEnd)
        } finally { runCatching { ins.close() }; c.disconnect() }
        val bytes = buf.toByteArray()
        dest.writeBytes(bytes)
        return dest to total
    }

    /**
     * Full check of a published post against the file we prepared. Success is judged on the copy
     * TikTok actually serves, never on the prepared file.
     */
    fun verify(link: String, prepared: File?, work: File, wantFps: Double = 120.0): VerificationResult {
        val post = fetchPost(link)
        val lines = mutableListOf<String>()
        lines += "المنشور ${post.id} (@${post.author}) — نوع الترميز لدى TikTok: ${post.encodedType ?: "?"} / الجودة: ${post.videoQuality ?: "?"}"
        lines += "يعلن TikTok: ${post.width}×${post.height} ${post.codec ?: ""} ${"%.1f".format(post.bitrate / 1e6)} Mbps"
        lines += if (post.servedAsOriginal) "TikTok يقدّم الملف الأصلي بدون إعادة ترميز" else "TikTok أعاد ترميز المقطع إلى مستويات جودة خاصة به"
        if (post.gears.isNotEmpty()) post.gears.forEach { lines += "  مستوى ${it.name}: ${it.width}×${it.height} @${it.fps}fps ${it.codec} ${"%.2f".format(it.bitrate / 1e6)} Mbps" }
        val served = File(work, "served_${post.id}.mp4")
        val head = runCatching { downloadHead(post, served) }.onFailure { if (System.getenv("MKM_DEBUG") != null) it.printStackTrace() }.getOrNull()
        val rep: FileReport
        val sha: String
        val prepSha: String?
        if (head != null) {
            // Only the header (with every frame's size and timing) was downloaded – a few MB instead of the whole video.
            val (file, total) = head
            rep = Analyzer.analyze(file).let { it.copy(sizeBytes = if (total > 0) total else it.sizeBytes) }
            val n = file.length().toInt()
            sha = Analyzer.sha256(file.readBytes()) + ":" + total
            prepSha = prepared?.takeIf { it.length() >= n }?.let { f ->
                Analyzer.sha256(f.inputStream().use { ins -> ByteArray(n).also { b -> var r = 0; while (r < n) { val k = ins.read(b, r, n - r); if (k < 0) break; r += k } } }) + ":" + f.length()
            }
            lines += "فُحص رأس الملف المعروض (${"%.1f".format(n / 1048576.0)} MB) بدل تنزيل ${"%.0f".format(total / 1048576.0)} MB"
        } else {
            download(post, served)
            rep = Analyzer.analyze(served)
            sha = Analyzer.fileSha256(served)
            prepSha = prepared?.let { Analyzer.fileSha256(it) }
        }
        val method = runCatching { Inspect.detectMethod(head?.first ?: served) }.getOrNull()
        method?.let { lines += "طريقة التجهيز: ${it.title} — ${it.detail}" }
        val v = rep.video
        lines += "النسخة المنزّلة فعليًا: ${v?.width}×${v?.height} · ${v?.frames} إطار / ${"%.3f".format(v?.durationSec ?: 0.0)} ث = ${"%.3f".format(v?.fps ?: 0.0)} fps · ${"%.2f".format(v?.bitrateMbps ?: 0.0)} Mbps · ${v?.profile}"
        v?.color?.let { lines += "الألوان في النسخة المعروضة: ${it.primariesName} / ${it.transferName}" }
        val identical = prepSha != null && prepSha == sha
        if (prepared != null) lines += if (identical) "الملف المعروض مطابق لملفك المجهّز (نفس البنية ونفس حجم كل إطار) ✔" else "البصمة تختلف عن الملف المجهّز (TikTok عدّل الملف أو أعاد ترميزه)"
        val ok4k = rep.is4k
        val okFps = (v?.fps ?: 0.0) >= wantFps - 0.5
        val verdict = when {
            identical && ok4k && okFps -> Verdict.PASS_IDENTICAL
            ok4k && okFps -> Verdict.PASS
            post.servedAsOriginal || ok4k -> Verdict.PARTIAL
            else -> Verdict.FAIL
        }
        return VerificationResult(verdict, post, rep, sha, prepSha, lines, method)
    }
}
