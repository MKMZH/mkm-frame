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
    MKM1("MKM 1 (موصى به)", "الطريقة اللي جربناها ونجحت: 4 إطارات صوت صغيرة في نهاية المقطع."),
    MKM2("MKM 2 (احتياطي)", "طريقة ثانية شفناها شغالة عند غيرنا: مسار الصوت مكرر مرتين. جرّبها لو توقفت MKM 1."),
    CLEAN("تجهيز نظيف", "بدون أي إضافة — للمقارنة فقط."),
}

enum class Quality(val title: String, val mbps: Int, val maxLong: Int = 3840) {
    ORIGINAL("الأصل بدون ضغط", 0),
    Q50("50 Mbps (يقطّع عند أغلب المشاهدين)", 50),
    Q40("40 Mbps (موصى به)", 40),
    HD1080("1080p فائق الحدة · 25 Mbps", 25, 1920),
    Q35("35 Mbps", 35),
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
        quality = Quality.Q40
        sharpen = if (sharpenBlocked == null) Sharpen.LIGHT else Sharpen.NONE
        prepare()
    }
    fun toggleColor(on: Boolean) {
        colorBoost = on
        if (on && quality == Quality.ORIGINAL) quality = Quality.Q40
    }
    private val historyStore = History(app)
    val history = mutableStateListOf<HistoryItem>().apply { addAll(historyStore.load()) }
    var preparedSettings by mutableStateOf(""); private set

    /** Sharpening needs a re-encode; with "original" chosen, switch to the best bitrate. */
    fun pickSharpen(s: Sharpen) {
        sharpen = s
        if (s != Sharpen.NONE && quality == Quality.ORIGINAL) quality = Quality.Q40
    }
    val isOver4k get() = report?.video?.let { maxOf(it.width, it.height) > 3840 } == true
    fun pickQuality(q: Quality) {
        if (q == Quality.ORIGINAL && isOver4k) return
        quality = q
        if (q == Quality.ORIGINAL) { sharpen = Sharpen.NONE; colorBoost = false; stabilize = false; autoLight = false; denoise = false; overlayText = "" }
    }
    val sharpenBlocked: String? get() {
        val v = report?.video ?: return null
        return when {
            v.color?.isHdr == true -> "مقطعك HDR — الحدة والألوان متوقفة عشان يبقى HDR بإضاءته وألوانه"
            v.profile.contains("10-bit") -> "مقطعك 10-bit — تحسين الحدة معطّل لهذا المقطع"
            else -> null
        }
    }
    val isHdr get() = report?.video?.color?.isHdr == true

    // ---------- trim ----------
    var trimStartMs by mutableStateOf(0L)
    var trimEndMs by mutableStateOf(0L)      // 0 = until the end
    val trimmed get() = trimStartMs > 0 || (trimEndMs > 0 && trimEndMs < (durationSec * 1000).toLong() - 50)
    val effectiveSec get() = if (!trimmed) durationSec else ((if (trimEndMs > 0) trimEndMs else (durationSec * 1000).toLong()) - trimStartMs) / 1000.0
    fun resetTrim() { trimStartMs = 0; trimEndMs = 0 }
    /** A small frame at [ms] for the trim preview, shown upright. */
    suspend fun frameAt(ms: Long): android.graphics.Bitmap? = withContext(Dispatchers.IO) {
        val u = sourceUri ?: return@withContext null
        runCatching {
            val m = android.media.MediaMetadataRetriever().apply { setDataSource(ctx, u) }
            val rot = m.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val vw = m.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val vh = m.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            var b = m.getScaledFrameAtTime(ms * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 360, 360)
            m.release()
            val portrait = if (rot % 180 != 0) vw > vh else vh > vw
            if (b != null && (b.height > b.width) != portrait && rot != 0)
                b = android.graphics.Bitmap.createBitmap(b, 0, 0, b.width, b.height, android.graphics.Matrix().apply { postRotate(rot.toFloat()) }, true)
            b
        }.getOrNull()
    }

    // ---------- remembered settings ----------
    private val prefs = app.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE)
    private fun saveSettings() = prefs.edit().putString("method", method.name).putString("quality", quality.name).putString("sharpen", sharpen.name)
        .putBoolean("color", colorBoost).putBoolean("keepOrig", keepOriginal).putFloat("musicVol", musicVol).putFloat("origVol", originalVol)
        .putBoolean("stab", stabilize).putBoolean("light", autoLight).putBoolean("denoise", denoise)
        .putBoolean("aClean", audioClean).putBoolean("aNorm", audioNormalize).putString("textPos", textPos.name).apply()
    private fun applySavedSettings() {
        if (!prefs.contains("quality")) { presetBest(); return }
        quality = runCatching { Quality.valueOf(prefs.getString("quality", "Q40")!!) }.getOrDefault(Quality.Q40)
        if (!prefs.getBoolean("v40", false)) { if (quality == Quality.Q35) quality = Quality.Q40; prefs.edit().putBoolean("v40", true).apply() }
        if (quality == Quality.ORIGINAL && isOver4k) quality = Quality.Q40
        sharpen = if (sharpenBlocked != null) Sharpen.NONE else runCatching { Sharpen.valueOf(prefs.getString("sharpen", "LIGHT")!!) }.getOrDefault(Sharpen.LIGHT)
        colorBoost = sharpenBlocked == null && prefs.getBoolean("color", false)
        if (quality == Quality.ORIGINAL) { sharpen = Sharpen.NONE; colorBoost = false }
        method = runCatching { Method.valueOf(prefs.getString("method", "MKM1")!!) }.getOrDefault(Method.MKM1)
        keepOriginal = prefs.getBoolean("keepOrig", false); musicVol = prefs.getFloat("musicVol", 1f); originalVol = prefs.getFloat("origVol", 0.35f)
        stabilize = prefs.getBoolean("stab", false); autoLight = prefs.getBoolean("light", false); denoise = prefs.getBoolean("denoise", false)
        audioClean = prefs.getBoolean("aClean", false); audioNormalize = prefs.getBoolean("aNorm", false)
        textPos = runCatching { TextPos.valueOf(prefs.getString("textPos", "BOTTOM")!!) }.getOrDefault(TextPos.BOTTOM)
        if (quality == Quality.ORIGINAL && videoFxOn) quality = Quality.Q40
    }

    // ---------- picture & sound extras ----------
    var stabilize by mutableStateOf(false)
    var autoLight by mutableStateOf(false)
    var denoise by mutableStateOf(false)
    var overlayText by mutableStateOf("")
    var textPos by mutableStateOf(TextPos.BOTTOM)
    var textSize by mutableStateOf(1f)
    var audioClean by mutableStateOf(false)
    var audioNormalize by mutableStateOf(false)
    /** Any of these needs the video re-encoded. */
    val videoFxOn get() = stabilize || autoLight || denoise || overlayText.isNotBlank()
    val audioFxOn get() = audioClean || audioNormalize
    val hasAudio get() = report?.audio != null
    fun setVideoFx(stab: Boolean = stabilize, light: Boolean = autoLight, dn: Boolean = denoise) {
        stabilize = stab; autoLight = light; denoise = dn
        if (videoFxOn && quality == Quality.ORIGINAL) quality = Quality.Q40
    }
    fun setText(t: String) { overlayText = t.take(120); if (videoFxOn && quality == Quality.ORIGINAL) quality = Quality.Q40 }
    val extrasLabel get() = listOfNotNull("تثبيت".takeIf { stabilize }, "إضاءة".takeIf { autoLight }, "تنظيف".takeIf { denoise },
        "نص".takeIf { overlayText.isNotBlank() }).joinToString("، ").ifEmpty { "بدون" }

    // ---------- captions ----------
    var caption by mutableStateOf(prefs.getString("caption", "") ?: "")
    val templates = mutableStateListOf<String>().apply {
        runCatching { val a = org.json.JSONArray(prefs.getString("templates", "[]")); for (i in 0 until a.length()) add(a.getString(i)) }
        if (isEmpty()) addAll(listOf("#fyp #4k #اكسبلور", "#تصويري #4k #fyp"))
    }
    private fun saveTemplates() = prefs.edit().putString("templates", org.json.JSONArray(templates.toList()).toString()).apply()
    fun saveCaption() = prefs.edit().putString("caption", caption).apply()
    fun addTemplate() { val c = caption.trim(); if (c.isNotEmpty() && c !in templates) { templates.add(0, c); saveTemplates() } }
    fun removeTemplate(t: String) { templates.remove(t); saveTemplates() }
    fun useTemplate(t: String) { caption = if (caption.isBlank()) t else caption.trimEnd() + " " + t; saveCaption() }

    // ---------- theme ----------
    fun setDark(d: Boolean) { ThemeState.dark = d; prefs.edit().putBoolean("dark", d).apply() }
    init { ThemeState.dark = app.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).getBoolean("dark", true) }

    // ---------- storage cleanup ----------
    data class Storage(val count: Int, val bytes: Long)
    var storage by mutableStateOf<Storage?>(null); private set
    private fun myDownloads(): List<Pair<Uri, Long>> {
        val out = mutableListOf<Pair<Uri, Long>>()
        ctx.contentResolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Downloads._ID, MediaStore.Downloads.SIZE),
            "(${MediaStore.Downloads.RELATIVE_PATH} LIKE ? AND ${MediaStore.Downloads.DISPLAY_NAME} LIKE ?) OR (${MediaStore.Downloads.RELATIVE_PATH} LIKE ? AND ${MediaStore.Downloads.DISPLAY_NAME} LIKE ?)", arrayOf("Download/MKM Frame%", "MKM_Frame_%.mp4", "Download/TokPure%", "TokPure_%.mp4"), null)?.use { c ->
            while (c.moveToNext()) out += android.content.ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0)) to c.getLong(1)
        }
        return out
    }
    fun refreshStorage() { viewModelScope.launch { storage = withContext(Dispatchers.IO) { runCatching { myDownloads().let { l -> Storage(l.size, l.sumOf { it.second }) } }.getOrNull() } } }
    /** Deletes prepared videos saved by this app (keeps the one just prepared). */
    fun cleanStorage() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                val keep = prepared?.name
                myDownloads().forEach { (u, _) ->
                    val name = ctx.contentResolver.query(u, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                    if (name != keep) runCatching { ctx.contentResolver.delete(u, null, null) }
                }
                File(ctx.cacheDir, "encoded.mp4").delete(); File(ctx.cacheDir, "with_sound.mp4").delete(); File(ctx.cacheDir, "trimmed.mp4").delete()
            }
            refreshStorage()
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
        quality == Quality.HD1080 -> "1080p فائق الحدة"
        quality == Quality.Q40 && sharpen == (if (sharpenBlocked == null) Sharpen.LIGHT else Sharpen.NONE) && !colorBoost -> "أفضل جودة"
        else -> "مخصص · ${quality.mbps} Mbps"
    }
    /** 120fps sources: drop to 60fps so TikTok's player doesn't lag. */
    var smooth60 by mutableStateOf(prefs.getBoolean("smooth60", true)); private set
    val canSmooth get() = (report?.video?.fps ?: 0.0) > 65.0
    fun pickSmooth60(v: Boolean) { smooth60 = v; prefs.edit().putBoolean("smooth60", v).apply() }

    fun presetBest() { quality = Quality.Q40; sharpen = if (sharpenBlocked == null) Sharpen.LIGHT else Sharpen.NONE; colorBoost = false }
    fun preset1080() { quality = Quality.HD1080; sharpen = if (sharpenBlocked == null) Sharpen.LIGHT else Sharpen.NONE; colorBoost = false }
    fun presetOriginal() { if (!isOver4k) { quality = Quality.ORIGINAL; sharpen = Sharpen.NONE; colorBoost = false; stabilize = false; autoLight = false; denoise = false; overlayText = "" } }
    fun newVideo() { sourceUri = null; report = null; prepared = null; preparedReport = null; thumb = null; error = null; removeSound(); resetTrim(); overlayText = ""; batchDone.clear(); results.clear(); link = "" }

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

    var compareTitle by mutableStateOf("قبل وبعد"); private set
    fun loadCompare() {
        val out = prepared ?: return
        val durUs = ((preparedReport?.video?.durationSec ?: 2.0) * 1e6).toLong()
        val t = durUs / 2
        loadCompareFor(out, t, (if (trimmed) trimStartMs * 1000 else 0L) + t, "قبل وبعد")
    }

    /** Frame at [outUs] of [out] next to the original at [srcUs]. */
    fun loadCompareFor(out: File, outUs: Long, srcUs: Long, title: String) {
        val uri = sourceUri ?: return
        compareBefore = null; compareAfter = null; compareError = null; compareTitle = title
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val mb = android.media.MediaMetadataRetriever().apply { setDataSource(out.path) }
                    val after = mb.getFrameAtTime(outUs, android.media.MediaMetadataRetriever.OPTION_CLOSEST) ?: error("تعذر قراءة لقطة من الملف المجهّز")
                    mb.release()
                    val ma = android.media.MediaMetadataRetriever().apply { setDataSource(ctx, uri) }
                    var before = ma.getScaledFrameAtTime(srcUs, android.media.MediaMetadataRetriever.OPTION_CLOSEST, after.width.coerceAtLeast(after.height), after.width.coerceAtLeast(after.height))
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
                    compareInfo = "اللقطة عند الثانية %.1f".format(srcUs / 1e6)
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
            error = "اسمح لـ TokPure بتثبيت التحديثات، ثم ارجع واضغط «تحديث الآن» مرة ثانية"
            activity.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:${activity.packageName}")))
            return
        }
        val dm = activity.getSystemService(android.app.DownloadManager::class.java)
        val req = android.app.DownloadManager.Request(android.net.Uri.parse(u.apkUrl))
            .setTitle("TokPure ${u.version}").setMimeType("application/vnd.android.package-archive")
            .setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "TokPure/TokPure_${u.version}.apk")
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

    fun pick(uri: Uri) { viewModelScope.launch { load(uri) } }

    /** Reads the video and applies the remembered settings. Returns false if it couldn't be read. */
    private suspend fun load(uri: Uri): Boolean {
        sourceUri = uri; report = null; prepared = null; preparedReport = null; savedTo = null; error = null; thumb = null
        results.clear(); link = ""; overlayText = ""; coverSaved = null; previewFile = null
        loadThumb(uri)
        sourceName = withContext(Dispatchers.IO) {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        } ?: "video.mp4"
        busy = "جاري تحليل الفيديو…"
        var ok = false
        try {
            report = withContext(Dispatchers.IO) { openSource(uri).use { Analyzer.analyze(it) } }
            durationSec = report?.video?.durationSec ?: 0.0
            applySavedSettings()   // last used settings, or "best quality" the first time
            resetTrim()
            ok = true
        } catch (e: Exception) { error = "تعذر تحليل الملف: ${e.message}" }
        busy = null
        return ok
    }

    // ---------- several videos in a row ----------
    val batchDone = mutableStateListOf<File>()
    var batchIndex by mutableStateOf(0); private set
    var batchTotal by mutableStateOf(0); private set
    /** Prepares every video with the current settings (no trim / song, those belong to one clip). */
    fun prepareBatch(uris: List<Uri>) {
        if (uris.isEmpty()) return
        if (uris.size == 1) { viewModelScope.launch { if (load(uris[0]) && autoStart) { autoStart = false; presetBest(); runPrepare() } }; return }
        viewModelScope.launch {
            batchDone.clear(); batchTotal = uris.size
            val failed = mutableListOf<String>()
            for ((i, u) in uris.withIndex()) {
                batchIndex = i + 1
                if (!load(u)) { failed += sourceName; continue }
                if (autoStart) presetBest()
                removeSound(); overlayText = ""
                if (runPrepare(batch = true)) prepared?.let { batchDone += it } else failed += sourceName
            }
            autoStart = false
            batchTotal = 0
            if (failed.isNotEmpty()) error = "ما تجهّز: ${failed.joinToString("، ")}"
            FrameService.finish(ctx, "✅ جهزت ${batchDone.size} من ${uris.size} مقاطع")
        }
    }
    /** Set by the "جهّز بأفضل جودة" share target: start right after the video is read. */
    var autoStart = false

    fun prepare() { viewModelScope.launch { runPrepare() } }

    private suspend fun runPrepare(batch: Boolean = false): Boolean {
        val uri = sourceUri ?: return false
        error = null; savedTo = null; progress = 0f; busy = "جاري التجهيز…"
        working = true; startedAt = System.currentTimeMillis()
        val encode = quality != Quality.ORIGINAL || videoFxOn
        if (quality == Quality.ORIGINAL && encode) quality = Quality.Q40
        val audioJob = soundUri != null || (audioFxOn && hasAudio)
        stages.clear()
        stages += StageItem("تحليل المقطع", 2)
        if (trimmed && !encode) stages += StageItem("قص المقطع", 0)
        if (stabilize) stages += StageItem("قياس الاهتزاز", 0)
        if (encode) stages += StageItem(if (sharpen != Sharpen.NONE || colorBoost || videoFxOn) "الضغط وتحسين الصورة" else "ضغط الفيديو بدقة 4K", 0)
        if (audioJob) stages += StageItem(if (soundUri != null) "تركيب الصوت" else "تحسين الصوت", 0)
        stages += StageItem("تجهيز ${method.title.substringBefore(" (")}", 0)
        stages += StageItem("الحفظ في التنزيلات", 0)
        var si = 1
        stage(si)
        saveSettings()
        val tStart = if (trimmed) trimStartMs * 1000 else 0L
        val tEnd = if (trimmed && trimEndMs > 0) trimEndMs * 1000 else Long.MAX_VALUE
        FrameService.start(ctx, if (batchTotal > 1) "جاري تجهيز $batchIndex من $batchTotal" else "جاري تجهيز ${sourceName}")
        var ok = false
        try {
            val dir = File(ctx.filesDir, "prepared").apply { mkdirs(); if (!batch || batchIndex <= 1) listFiles()?.forEach { it.delete() } }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val out = File(dir, "TokPure_$stamp.mp4")
            withContext(Dispatchers.IO) {
                val opt = RemuxOptions(referenceTail = method == Method.MKM1, duplicateAudio = method == Method.MKM2)
                val sound = if (audioJob) SoundPlan(soundUri, soundStartMs, soundEndMs, musicVol, keepOriginal, originalVol,
                    clean = audioClean, normalize = audioNormalize) else null
                fun report(p: Float) { progress = p; FrameService.progress(ctx, "جاري التجهيز ${(p * 100).toInt()}%", (p * 100).toInt()) }
                // 1) video: untouched, cut without re-encoding, or re-encoded
                var videoFile: File? = null
                if (trimmed && !encode) {
                    busy = "جاري قص المقطع (بدون إعادة ترميز)…"
                    val tmp = File(ctx.cacheDir, "trimmed.mp4").apply { delete() }
                    val real = TrimCopier.copy(ctx, uri, tStart, tEnd, tmp)
                    if (tStart - real > 300_000) error = "القص بدون ضغط يبدأ من أقرب نقطة مفتاحية — بدأ قبل اختيارك بـ %.1f ث".format((tStart - real) / 1e6)
                    videoFile = tmp
                    si++; stage(si)
                }
                if (encode) {
                    val span = if (sound != null) 0.85f else 0.97f
                    val stabShare = if (stabilize) 0.25f else 0f
                    val stab = if (stabilize) {
                        busy = "جاري قياس اهتزاز المقطع…"
                        Stabilizer.analyze(ctx, uri, tStart, tEnd) { report(it * stabShare * span) }.also { si++; stage(si) }
                    } else null
                    busy = if (smooth60 && canSmooth) "جاري ضغط الفيديو بدقة 4K و60 إطار (${quality.mbps} Mbps)… قد يأخذ دقائق" else "جاري ضغط الفيديو بدقة 4K وكل الإطارات (${quality.mbps} Mbps)… قد يأخذ دقائق"
                    val tmp = File(ctx.cacheDir, "encoded.mp4").apply { delete() }
                    val fx = buildFx(uri, stab)
                    val tc = Transcoder(ctx)
                    tc.run(uri, tmp, quality.mbps * 1_000_000, fx, maxLongSide = quality.maxLong, trimStartUs = tStart, trimEndUs = tEnd, maxFps = if (smooth60 && canSmooth) 60 else 0) {
                        report((stabShare + it * (1 - stabShare)) * span)
                    }
                    tc.note?.let { error = it }
                    videoFile = tmp
                    si++; stage(si)
                }
                // 2) sound: new soundtrack and/or cleaned sound, video samples copied as they are
                if (sound != null) {
                    busy = if (soundUri != null) "جاري تركيب الصوت (الفيديو ما ينلمس)…" else "جاري تحسين الصوت…"
                    val withSound = File(ctx.cacheDir, "with_sound.mp4").apply { delete() }
                    val vs = videoFile?.let { AudioMixer.Source.OfFile(it) } ?: AudioMixer.Source.OfUri(uri)
                    val base = progress ?: 0f
                    try {
                        AudioMixer.apply(ctx, vs, sound, withSound) { report(base + (0.97f - base) * it) }
                        videoFile?.delete()
                        videoFile = withSound
                    } catch (e: Exception) {
                        if (soundUri != null) throw e
                        withSound.delete(); error = "تعذر تحسين الصوت (${e.message}) — بقي الصوت الأصلي"
                    }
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
                "60 إطار".takeIf { encode && smooth60 && canSmooth },
                sharpen.takeIf { it != Sharpen.NONE && encode }?.let { "حدة ${it.title}" },
                "ألوان محسّنة".takeIf { colorBoost && encode },
                "تثبيت".takeIf { stabilize }, "إضاءة".takeIf { autoLight }, "تنظيف الصورة".takeIf { denoise }, "نص".takeIf { overlayText.isNotBlank() },
                "تنظيف الصوت".takeIf { audioClean && hasAudio }, "توحيد الصوت".takeIf { audioNormalize && hasAudio },
                soundUri?.let { "صوت: $soundName" },
                "مقصوص".takeIf { trimmed }).joinToString(" · ")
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
        if (!batch) FrameService.finish(ctx, if (ok) "✅ الفيديو جاهز للنشر" else "❌ فشل التجهيز — افتح التطبيق للتفاصيل")
        return ok
    }

    private fun buildFx(uri: Uri, stab: StabPath?): VideoFx {
        val blocked = sharpenBlocked != null
        return VideoFx(
            sharpen = if (blocked) 0f else sharpen.amount,
            color = if (colorBoost && !blocked) 1f else 0f,
            light = if (autoLight) AutoLight.amountFor(ctx, uri) else 0f,
            denoise = if (denoise) 0.85f else 0f,
            stab = stab,
            text = overlayText.trim().takeIf { it.isNotEmpty() }?.let { TextSpec(it, textPos, textSize) },
        )
    }

    // ---------- 3-second preview ----------
    var previewFile by mutableStateOf<File?>(null); private set
    var previewing3 by mutableStateOf(false); private set
    var previewProgress by mutableStateOf(0f); private set
    /** Runs the picture settings on 3 seconds of the clip so the result can be compared before the long job. */
    fun preview3(onReady: () -> Unit) {
        val uri = sourceUri ?: return
        if (previewing3) return
        viewModelScope.launch {
            previewing3 = true; previewProgress = 0f; error = null
            try {
                val total = (durationSec * 1e6).toLong()
                val base = if (trimmed) trimStartMs * 1000 else 0L
                val start = (base + if (!trimmed && total > 6_000_000) total / 2 - 1_500_000 else 0L).coerceAtLeast(0)
                val end = minOf(start + 3_000_000, if (trimmed && trimEndMs > 0) trimEndMs * 1000 else total)
                val f = File(ctx.cacheDir, "preview3.mp4").apply { delete() }
                withContext(Dispatchers.IO) {
                    val stab = if (stabilize) Stabilizer.analyze(ctx, uri, start, end) { previewProgress = it * 0.3f } else null
                    val q = if (quality == Quality.ORIGINAL) Quality.Q40 else quality
                    Transcoder(ctx).run(uri, f, q.mbps * 1_000_000, buildFx(uri, stab), maxLongSide = q.maxLong, trimStartUs = start, trimEndUs = end,
                        maxFps = if (smooth60 && canSmooth) 60 else 0) { previewProgress = (if (stab != null) 0.3f else 0f) + it * (if (stab != null) 0.7f else 1f) }
                }
                previewFile = f
                loadCompareFor(f, 1_500_000L, start + 1_500_000L, "معاينة 3 ثواني")
                onReady()
            } catch (e: Throwable) { error = "تعذرت المعاينة: ${e.message ?: e.javaClass.simpleName}" }
            previewing3 = false
        }
    }

    // ---------- auto check after posting ----------
    private var lastAutoLink: String? = null
    var autoNote by mutableStateOf<String?>(null); private set
    private val tiktokLink = Regex("""https?://(?:vm|vt|www|m)\.tiktok\.com/\S+""")
    /** Called when the app comes back to the front: a TikTok link on the clipboard after preparing = check it. */
    fun onClipboard(text: String?) {
        val l = text?.let { tiktokLink.find(it)?.value } ?: return
        if (l == lastAutoLink) return
        lastAutoLink = l
        if (inspecting) { inspectLink = l; inspect(); return }
        if (prepared == null || busy != null) return
        link = l
        autoNote = "لقيت رابط منشور في الحافظة — أفحصه الحين"
        verify(auto = true)
    }

    // ---------- check anyone's post ----------
    var inspecting by mutableStateOf(false)
    var inspectLink by mutableStateOf("")
    var inspectResult by mutableStateOf<VerificationResult?>(null); private set
    var inspectBusy by mutableStateOf(false); private set
    fun inspect() {
        val l = inspectLink.trim(); if (l.isEmpty() || inspectBusy) return
        viewModelScope.launch {
            inspectBusy = true; inspectResult = null; error = null
            try {
                val cookies = runCatching { CookieManager.getInstance().getCookie("https://www.tiktok.com") }.getOrNull()
                val r = withContext(Dispatchers.IO) { TikTokVerifier(cookies).verify(l, null, ctx.cacheDir, 0.0) }
                File(ctx.cacheDir, "served_${r.post.id}.mp4").delete()
                inspectResult = r
            } catch (e: Exception) { error = "تعذر الفحص: ${e.message}" }
            inspectBusy = false
        }
    }

    // ---------- cover ----------
    var coverSaved by mutableStateOf<String?>(null); private set
    suspend fun preparedFrameAt(ms: Long, size: Int = 480): android.graphics.Bitmap? = withContext(Dispatchers.IO) {
        val f = prepared ?: return@withContext null
        runCatching {
            val m = android.media.MediaMetadataRetriever().apply { setDataSource(f.path) }
            val b = m.getScaledFrameAtTime(ms * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST, size, size)
            m.release(); b
        }.getOrNull()
    }
    val preparedDurationMs get() = ((preparedReport?.video?.durationSec ?: durationSec) * 1000).toLong()
    /** Full-size frame + title, saved as a JPEG in Pictures/MKM Frame (TikTok Studio → Edit cover → Upload). */
    fun saveCover(ms: Long, title: String, pos: TextPos) {
        val f = prepared ?: return
        viewModelScope.launch {
            coverSaved = null
            try {
                coverSaved = withContext(Dispatchers.IO) {
                    val m = android.media.MediaMetadataRetriever().apply { setDataSource(f.path) }
                    val frame = m.getFrameAtTime(ms * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST) ?: error("تعذر أخذ اللقطة")
                    m.release()
                    val bm = frame.copy(android.graphics.Bitmap.Config.ARGB_8888, true)
                    if (title.isNotBlank()) {
                        val ov = TextOverlay.render(title.trim(), pos, bm.width, bm.height, 1.25f)
                        android.graphics.Canvas(bm).drawBitmap(ov, null, android.graphics.Rect(0, 0, bm.width, bm.height), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
                    }
                    val name = "TokPure_Cover_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".jpg"
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, name); put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                        put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/TokPure")
                    }
                    val u = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("تعذر الحفظ")
                    ctx.contentResolver.openOutputStream(u)!!.use { bm.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, it) }
                    "Pictures/TokPure/$name"
                }
            } catch (e: Throwable) { error = "تعذر حفظ الغلاف: ${e.message}" }
        }
    }

    // ---------- history summary ----------
    data class SettingStat(val settings: String, val total: Int, val good: Int)
    val historyStats: List<SettingStat> get() = history.filter { it.settings.isNotBlank() }
        .groupBy { it.settings.split(" · ").filter { p -> !p.startsWith("صوت:") && p != "مقصوص" }.joinToString(" · ") }
        .map { (k, v) -> SettingStat(k, v.size, v.count { it.verdict.startsWith("PASS") || it.encodedType == "original" }) }
        .sortedWith(compareByDescending<SettingStat> { it.good.toFloat() / it.total }.thenByDescending { it.total }).take(4)

    private fun saveToDownloads(f: File): String {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, f.name)
            put(MediaStore.Downloads.MIME_TYPE, "video/mp4")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/TokPure")
        }
        val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("تعذر الحفظ")
        ctx.contentResolver.openOutputStream(uri)!!.use { o -> f.inputStream().use { it.copyTo(o, 1 shl 20) } }
        return "Download/TokPure/${f.name}"
    }

    fun verify(auto: Boolean = false, attempt: Int = 0) {
        val l = link.trim(); if (l.isEmpty()) return
        viewModelScope.launch {
            error = null; busy = "جاري فحص النسخة اللي يعرضها TikTok…"
            try {
                val cookies = runCatching { CookieManager.getInstance().getCookie("https://www.tiktok.com") }.getOrNull()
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
                val good = r.verdict == com.mkm.frame.engine.Verdict.PASS || r.verdict == com.mkm.frame.engine.Verdict.PASS_IDENTICAL
                autoNote = null
                // Right after posting TikTok may still be processing: look again once a little later.
                if (!good && auto && attempt == 0) {
                    autoNote = "تيك توك ممكن للحين يعالج المنشور — بفحصه مرة ثانية بعد دقيقة ونص"
                    busy = null
                    kotlinx.coroutines.delay(90_000)
                    if (link.trim() == l) verify(auto = true, attempt = 1)
                    return@launch
                }
            } catch (e: Exception) { error = "تعذر الفحص: ${e.message}"; autoNote = null }
            busy = null
        }
    }
}
