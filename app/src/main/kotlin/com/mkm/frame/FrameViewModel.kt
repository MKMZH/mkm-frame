package com.mkm.frame

import android.app.Application
import android.content.ContentValues
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.CookieManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mkm.frame.engine.Analyzer
import com.mkm.frame.engine.ByteSource
import com.mkm.frame.engine.FileReport
import com.mkm.frame.engine.RemuxOptions
import com.mkm.frame.engine.Remuxer
import com.mkm.frame.engine.TikTokVerifier
import com.mkm.frame.engine.VerificationResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class Method(val title: String, val desc: String) {
    MKM1("MKM 1 (موصى به)", "نفس بنية الملفات اللي يعرضها TikTok بجودتها الأصلية: إعادة ترتيب الحاوية + 4 إطارات صوت صغيرة في النهاية. بدون إعادة ترميز."),
    CLEAN("تجهيز نظيف", "إعادة ترتيب الحاوية فقط بدون الإطارات الإضافية. مفيد للمقارنة في الاختبار."),
}

enum class Quality(val title: String, val mbps: Int) {
    ORIGINAL("الأصل بدون ضغط", 0),
    Q50("50 Mbps (تجريبي — قد يقطّع)", 50),
    Q35("35 Mbps (موصى به)", 35),
    Q25("25 Mbps", 25),
    Q15("15 Mbps (أخف)", 15),
}

enum class Sharpen(val title: String, val amount: Float) {
    NONE("بدون", 0f), LIGHT("خفيف", 0.6f), MEDIUM("متوسط", 1.1f), STRONG("قوي", 1.25f),
}

class FrameViewModel(app: Application) : AndroidViewModel(app) {
    var sourceUri by mutableStateOf<Uri?>(null); private set
    var sourceName by mutableStateOf(""); private set
    var report by mutableStateOf<FileReport?>(null); private set
    var method by mutableStateOf(Method.MKM1)
    var quality by mutableStateOf(Quality.ORIGINAL)
    var sharpen by mutableStateOf(Sharpen.NONE)
    var colorBoost by mutableStateOf(false)

    /** One tap: the settings that worked best in our tests, then prepare. */
    fun bestQuality() {
        method = Method.MKM1
        quality = Quality.Q35
        sharpen = if (sharpenBlocked == null) Sharpen.LIGHT else Sharpen.NONE
        prepare()
    }
    fun toggleColor(on: Boolean) {
        colorBoost = on
        if (on && quality == Quality.ORIGINAL) quality = Quality.Q35
    }
    private val historyStore = History(app)
    val history = mutableStateListOf<HistoryItem>().apply { addAll(historyStore.load()) }
    private var preparedSettings = ""

    /** Sharpening needs a re-encode; with "original" chosen, switch to the best bitrate. */
    fun pickSharpen(s: Sharpen) {
        sharpen = s
        if (s != Sharpen.NONE && quality == Quality.ORIGINAL) quality = Quality.Q35
    }
    val isOver4k get() = report?.video?.let { maxOf(it.width, it.height) > 3840 } == true
    fun pickQuality(q: Quality) {
        if (q == Quality.ORIGINAL && isOver4k) return
        quality = q
        if (q == Quality.ORIGINAL) { sharpen = Sharpen.NONE; colorBoost = false }
    }
    val sharpenBlocked: String? get() {
        val v = report?.video ?: return null
        return when {
            v.color?.isHdr == true -> "مقطعك HDR — تحسين الحدة يحوّله لألوان عادية، فهو معطّل لهذا المقطع"
            v.profile.contains("10-bit") -> "مقطعك 10-bit — تحسين الحدة معطّل لهذا المقطع"
            else -> null
        }
    }
    // ---------- flow state for the UI ----------
    data class StageItem(val title: String, val state: Int) // 0 waiting, 1 running, 2 done
    val stages = mutableStateListOf<StageItem>()
    var working by mutableStateOf(false); private set
    var stageText by mutableStateOf(""); private set
    private var startedAt = 0L
    var thumb by mutableStateOf<android.graphics.Bitmap?>(null); private set
    var durationSec by mutableStateOf(0.0); private set

    /** Seconds left, estimated from the progress so far (null while too early to tell). */
    val etaSec: Int? get() {
        val p = progress ?: return null
        val el = (System.currentTimeMillis() - startedAt) / 1000.0
        if (p < 0.05f || el < 3) return null
        return ((el / p) * (1 - p)).toInt()
    }
    private fun stage(i: Int) {
        for (k in stages.indices) stages[k] = stages[k].copy(state = when { k < i -> 2; k == i -> 1; else -> 0 })
        stageText = stages.getOrNull(i)?.title ?: ""
    }
    val qualityLabel get() = when {
        quality == Quality.ORIGINAL -> "الأصل بدون ضغط"
        quality == Quality.Q35 && sharpen == Sharpen.LIGHT && !colorBoost -> "أفضل جودة"
        else -> "مخصص · ${quality.mbps} Mbps"
    }
    fun presetBest() { quality = Quality.Q35; sharpen = if (sharpenBlocked == null) Sharpen.LIGHT else Sharpen.NONE; colorBoost = false }
    fun presetOriginal() { if (!isOver4k) { quality = Quality.ORIGINAL; sharpen = Sharpen.NONE; colorBoost = false } }
    fun newVideo() { sourceUri = null; report = null; prepared = null; preparedReport = null; thumb = null; error = null; removeSound() }

    private fun loadThumb(uri: Uri) {
        viewModelScope.launch {
            thumb = withContext(Dispatchers.IO) {
                runCatching {
                    val m = android.media.MediaMetadataRetriever().apply { setDataSource(ctx, uri) }
                    val dur = m.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
                    val rot = m.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                    val vw = m.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                    val vh = m.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                    var b = m.getScaledFrameAtTime(minOf(1_000_000L, dur * 500), android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 720, 720)
                    m.release()
                    // Show it the way it plays: portrait videos upright.
                    val displayPortrait = if (rot % 180 != 0) vw > vh else vh > vw
                    if (b != null && (b.height > b.width) != displayPortrait && rot != 0)
                        b = android.graphics.Bitmap.createBitmap(b, 0, 0, b.width, b.height, android.graphics.Matrix().apply { postRotate(rot.toFloat()) }, true)
                    b
                }.getOrNull()
            }
        }
    }

    // ---------- added sound ----------
    var soundUri by mutableStateOf<Uri?>(null); private set
    var soundName by mutableStateOf(""); private set
    var soundDurMs by mutableStateOf(0L); private set
    var soundFromVideo by mutableStateOf(false); private set
    var soundStartMs by mutableStateOf(0L)
    var trimOutro by mutableStateOf(true)
    var keepOriginal by mutableStateOf(false)
    var musicVol by mutableStateOf(1f)
    var originalVol by mutableStateOf(0.35f)
    private var player: android.media.MediaPlayer? = null
    var previewing by mutableStateOf(false); private set

    fun pickSound(uri: Uri) {
        stopPreview()
        val mmr = android.media.MediaMetadataRetriever()
        try {
            mmr.setDataSource(ctx, uri)
            soundDurMs = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            soundFromVideo = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"
            if (mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) != "yes") { error = "الملف المختار ما فيه صوت"; return }
        } catch (e: Exception) { error = "تعذر قراءة ملف الصوت"; return } finally { mmr.release() }
        soundUri = uri; soundStartMs = 0; trimOutro = soundFromVideo
        soundName = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "صوت"
    }
    fun removeSound() { stopPreview(); soundUri = null }
    /** Last usable point of the song (before the ~4 s TikTok outro of saved videos). */
    val soundEndMs get() = if (trimOutro && soundFromVideo) (soundDurMs - 4000).coerceAtLeast(1000) else soundDurMs

    fun togglePreview() {
        if (previewing) { stopPreview(); return }
        val u = soundUri ?: return
        runCatching {
            player = android.media.MediaPlayer().apply {
                setDataSource(ctx, u); prepare(); seekTo(soundStartMs.toInt()); start()
            }
            previewing = true
            viewModelScope.launch {
                val stopAt = minOf(soundEndMs, soundStartMs + 10_000)
                while (previewing && (player?.currentPosition ?: Int.MAX_VALUE) < stopAt) kotlinx.coroutines.delay(200)
                stopPreview()
            }
        }.onFailure { error = "تعذر تشغيل الصوت" }
    }
    fun stopPreview() { runCatching { player?.stop(); player?.release() }; player = null; previewing = false }
    override fun onCleared() { stopPreview(); super.onCleared() }

    // ---------- before / after ----------
    var compareBefore by mutableStateOf<android.graphics.Bitmap?>(null); private set
    var compareAfter by mutableStateOf<android.graphics.Bitmap?>(null); private set
    var compareError by mutableStateOf<String?>(null); private set
    var compareInfo by mutableStateOf(""); private set

    fun loadCompare() {
        val uri = sourceUri ?: return; val out = prepared ?: return
        compareBefore = null; compareAfter = null; compareError = null
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val mb = android.media.MediaMetadataRetriever().apply { setDataSource(out.path) }
                    val durUs = (mb.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 2000L) * 1000
                    val t = durUs / 2
                    val after = mb.getFrameAtTime(t, android.media.MediaMetadataRetriever.OPTION_CLOSEST) ?: error("تعذر قراءة لقطة من الملف المجهّز")
                    mb.release()
                    val ma = android.media.MediaMetadataRetriever().apply { setDataSource(ctx, uri) }
                    var before = ma.getScaledFrameAtTime(t, android.media.MediaMetadataRetriever.OPTION_CLOSEST, after.width.coerceAtLeast(after.height), after.width.coerceAtLeast(after.height))
                        ?: error("تعذر قراءة لقطة من الأصل")
                    val rot = ma.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                    ma.release()
                    // Make both frames the same orientation and size.
                    if ((before.width > before.height) != (after.width > after.height) && rot != 0) {
                        val m = android.graphics.Matrix().apply { postRotate(rot.toFloat()) }
                        before = android.graphics.Bitmap.createBitmap(before, 0, 0, before.width, before.height, m, true)
                    }
                    if (before.width != after.width || before.height != after.height)
                        before = android.graphics.Bitmap.createScaledBitmap(before, after.width, after.height, true)
                    compareInfo = "اللقطة عند الثانية %.1f".format(t / 1e6)
                    compareBefore = before; compareAfter = after
                }
            } catch (e: Throwable) { compareError = "تعذر المقارنة: ${e.message ?: e.javaClass.simpleName}" }
        }
    }

    // ---------- updates ----------
    var update by mutableStateOf<UpdateInfo?>(null); private set
    var updateDownloading by mutableStateOf(false); private set

    fun checkUpdate(local: String) {
        viewModelScope.launch {
            val u = withContext(Dispatchers.IO) { runCatching { Updater.latest() }.getOrNull() }
            if (u != null && Updater.newer(u.version, local)) update = u
        }
    }

    fun downloadUpdate(activity: android.content.Context) {
        val u = update ?: return
        if (!activity.packageManager.canRequestPackageInstalls()) {
            error = "اسمح لـ MKM Frame بتثبيت التحديثات، ثم ارجع واضغط «تحديث الآن» مرة ثانية"
            activity.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:${activity.packageName}")))
            return
        }
        val dm = activity.getSystemService(android.app.DownloadManager::class.java)
        val req = android.app.DownloadManager.Request(android.net.Uri.parse(u.apkUrl))
            .setTitle("MKM Frame ${u.version}").setMimeType("application/vnd.android.package-archive")
            .setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "MKM Frame/MKM_Frame_${u.version}.apk")
        val id = dm.enqueue(req)
        updateDownloading = true
        val app = activity.applicationContext
        val rx = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: android.content.Intent) {
                if (i.getLongExtra(android.app.DownloadManager.EXTRA_DOWNLOAD_ID, -1) != id) return
                app.unregisterReceiver(this); updateDownloading = false
                val apk = dm.getUriForDownloadedFile(id) ?: run { error = "فشل تنزيل التحديث"; return }
                app.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(apk, "application/vnd.android.package-archive")
                    .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
        val f = android.content.IntentFilter(android.app.DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        if (android.os.Build.VERSION.SDK_INT >= 33) app.registerReceiver(rx, f, android.content.Context.RECEIVER_EXPORTED) else app.registerReceiver(rx, f)
    }

    fun deleteHistory(h: HistoryItem) { history.remove(h); historyStore.save(history) }
    var progress by mutableStateOf<Float?>(null); private set
    var prepared by mutableStateOf<File?>(null); private set
    var preparedReport by mutableStateOf<FileReport?>(null); private set
    var savedTo by mutableStateOf<String?>(null); private set
    var error by mutableStateOf<String?>(null)
    var busy by mutableStateOf<String?>(null); private set
    var link by mutableStateOf("")
    val results = mutableStateListOf<VerificationResult>()

    private val ctx get() = getApplication<Application>()

    private fun openSource(uri: Uri): ByteSource {
        val pfd = ctx.contentResolver.openFileDescriptor(uri, "r") ?: error("تعذر فتح الملف")
        return ByteSource(FileInputStream(pfd.fileDescriptor).channel, pfd)
    }

    fun pick(uri: Uri) {
        sourceUri = uri; report = null; prepared = null; preparedReport = null; savedTo = null; error = null; thumb = null
        loadThumb(uri)
        sourceName = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: "video.mp4"
        viewModelScope.launch {
            busy = "جاري تحليل الفيديو…"
            try {
                report = withContext(Dispatchers.IO) { openSource(uri).use { Analyzer.analyze(it) } }
                val v = report?.video
                val over4k = v != null && maxOf(v.width, v.height) > 3840
                durationSec = v?.durationSec ?: 0.0
                presetBest()   // default: the best result from our tests
            }
            catch (e: Exception) { error = "تعذر تحليل الملف: ${e.message}" }
            busy = null
        }
    }

    fun prepare() {
        val uri = sourceUri ?: return
        viewModelScope.launch {
            error = null; savedTo = null; progress = 0f; busy = "جاري التجهيز…"
            working = true; startedAt = System.currentTimeMillis()
            stages.clear()
            stages += StageItem("تحليل المقطع", 2)
            if (quality != Quality.ORIGINAL) stages += StageItem(if (sharpen != Sharpen.NONE || colorBoost) "الضغط وتحسين الصورة" else "ضغط الفيديو بدقة 4K", 0)
            if (soundUri != null) stages += StageItem("تركيب الصوت", 0)
            stages += StageItem("تجهيز MKM 1", 0)
            stages += StageItem("الحفظ في التنزيلات", 0)
            var si = 1
            stage(si)
            FrameService.start(ctx, "جاري تجهيز ${sourceName}")
            var ok = false
            try {
                val dir = File(ctx.filesDir, "prepared").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val out = File(dir, "MKM_Frame_$stamp.mp4")
                withContext(Dispatchers.IO) {
                    val opt = RemuxOptions(referenceTail = method == Method.MKM1)
                    val sound = soundUri?.let { SoundPlan(it, soundStartMs, soundEndMs, musicVol, keepOriginal, originalVol) }
                    // 1) video: untouched or re-encoded
                    var videoFile: File? = null
                    if (quality != Quality.ORIGINAL) {
                        busy = "جاري ضغط الفيديو بدقة 4K وكل الإطارات (${quality.mbps} Mbps)… قد يأخذ دقائق"
                        val tmp = File(ctx.cacheDir, "encoded.mp4").apply { delete() }
                        val amount = if (sharpenBlocked == null) sharpen.amount else 0f
                        val col = if (colorBoost && sharpenBlocked == null) 1f else 0f
                        val tc = Transcoder(ctx)
                        val span = if (sound != null) 0.85f else 0.97f
                        tc.run(uri, tmp, quality.mbps * 1_000_000, amount, col) {
                            progress = it * span
                            FrameService.progress(ctx, "جاري التجهيز ${(it * span * 100).toInt()}%", (it * span * 100).toInt())
                        }
                        tc.note?.let { error = it }
                        videoFile = tmp
                        si++; stage(si)
                    }
                    // 2) sound: new soundtrack, video samples copied as they are
                    if (sound != null) {
                        busy = "جاري تركيب الصوت (الفيديو ما ينلمس)…"
                        val withSound = File(ctx.cacheDir, "with_sound.mp4").apply { delete() }
                        val vs = videoFile?.let { AudioMixer.Source.OfFile(it) } ?: AudioMixer.Source.OfUri(uri)
                        val base = progress ?: 0f
                        AudioMixer.apply(ctx, vs, sound, withSound) { progress = base + (0.97f - base) * it }
                        videoFile?.delete()
                        videoFile = withSound
                        si++; stage(si)
                    }
                    // 3) container (MKM 1)
                    busy = "جاري ترتيب الحاوية…"
                    val vf = videoFile
                    if (vf == null) {
                        openSource(uri).use { src -> Remuxer.remux(src, out, opt) { done, total -> progress = if (total > 0) done.toFloat() / total else null } }
                    } else {
                        try { Remuxer.remux(vf, out, opt) }
                        catch (e: Exception) {
                            vf.copyTo(out, overwrite = true)
                            error = "تعذر تطبيق MKM 1 على الناتج (${e.message}) — حُفظ الملف كما هو"
                        }
                        vf.delete()
                    }
                }
                prepared = out
                preparedSettings = listOfNotNull(method.title.substringBefore(" ("), quality.title.substringBefore(" ("),
                    sharpen.takeIf { it != Sharpen.NONE && quality != Quality.ORIGINAL }?.let { "حدة ${it.title}" },
                    "ألوان محسّنة".takeIf { colorBoost && quality != Quality.ORIGINAL },
                    soundUri?.let { "صوت: $soundName" }).joinToString(" · ")
                preparedReport = withContext(Dispatchers.IO) { Analyzer.analyze(out) }
                si++; stage(si)
                busy = "جاري الحفظ في التنزيلات…"
                savedTo = withContext(Dispatchers.IO) { saveToDownloads(out) }
                ok = true
                stage(stages.size)
            } catch (e: Throwable) {
                val extra = (e as? android.media.MediaCodec.CodecException)?.diagnosticInfo ?: ""
                val where = e.stackTrace.firstOrNull { it.className.startsWith("com.mkm") }?.let { " @${it.fileName}:${it.lineNumber}" } ?: ""
                error = "فشل التجهيز: ${e.javaClass.simpleName}${e.message?.takeIf { it.isNotBlank() }?.let { " — $it" } ?: ""} $extra$where"
            }
            progress = null; busy = null; working = false
            FrameService.finish(ctx, if (ok) "✅ الفيديو جاهز للنشر" else "❌ فشل التجهيز — افتح التطبيق للتفاصيل")
        }
    }

    private fun saveToDownloads(f: File): String {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, f.name)
            put(MediaStore.Downloads.MIME_TYPE, "video/mp4")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/MKM Frame")
        }
        val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("تعذر الحفظ")
        ctx.contentResolver.openOutputStream(uri)!!.use { o -> f.inputStream().use { it.copyTo(o, 1 shl 20) } }
        return "Download/MKM Frame/${f.name}"
    }

    fun verify() {
        val l = link.trim(); if (l.isEmpty()) return
        viewModelScope.launch {
            error = null; busy = "جاري فحص النسخة اللي يعرضها TikTok…"
            try {
                val cookies = CookieManager.getInstance().getCookie("https://www.tiktok.com")
                val want = (preparedReport ?: report)?.video?.fps?.let { Math.round(it).toDouble() } ?: 120.0
                val r = withContext(Dispatchers.IO) { TikTokVerifier(cookies).verify(l, prepared, ctx.cacheDir, want) }
                results.add(0, r)
                val v = r.served?.video
                val item = HistoryItem(System.currentTimeMillis(), l, r.post.id, r.verdict.name, r.post.encodedType ?: "",
                    v?.width ?: 0, v?.height ?: 0, v?.fps ?: 0.0, v?.bitrateMbps ?: 0.0,
                    if (prepared != null) preparedSettings else "", if (prepared != null) sourceName else "", r.toArabic())
                history.removeAll { it.postId == item.postId && item.postId.isNotEmpty() }
                history.add(0, item); historyStore.save(history)
                File(ctx.cacheDir, "served_${r.post.id}.mp4").delete()
            } catch (e: Exception) { error = "تعذر الفحص: ${e.message}" }
            busy = null
        }
    }
}
