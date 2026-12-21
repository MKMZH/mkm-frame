package com.mkm.frame

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import com.mkm.frame.engine.FileReport
import com.mkm.frame.engine.Verdict
import com.mkm.frame.engine.VerificationResult

private val Bg = Color(0xFF0B1020)
private val CardBg = Color(0xFF141B2E)
private val Accent = Color(0xFF22D3EE)
private val Pink = Color(0xFFF43F5E)
private val Muted = Color(0xFF94A3B8)
private val Good = Color(0xFF34D399)
private val Warn = Color(0xFFFBBF24)

class MainActivity : ComponentActivity() {
    private val vm: FrameViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleShare(intent)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        setContent {
            val dark = ThemeState.dark
            LaunchedEffect(dark) {
                androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark
                }
            }
            val scheme = if (dark) darkColorScheme(primary = UiAccent, secondary = UiAccent, background = UiBg, surface = UiCard, surfaceContainerLow = UiCard, onSurface = UiText, onSurfaceVariant = UiMuted, outline = UiLine, onPrimary = UiOnAccent)
                else lightColorScheme(primary = UiAccent, secondary = UiAccent, background = UiBg, surface = UiCard, surfaceContainerLow = UiCard, onSurface = UiText, onSurfaceVariant = UiMuted, outline = UiLine, onPrimary = UiOnAccent)
            MaterialTheme(colorScheme = scheme) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    var screen by rememberSaveable { mutableStateOf("home") }
                    val showWeb = screen == "studio"
                    val keepOn = vm.busy != null || showWeb
                    LaunchedEffect(Unit) { vm.checkUpdate(BuildConfig.VERSION_NAME) }
                    // While preparing, "back" sends the app to the background instead of closing it.
                    BackHandler(enabled = screen == "home" && vm.working) { moveTaskToBack(true) }
                    LaunchedEffect(keepOn) {
                        if (keepOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                    Surface(Modifier.fillMaxSize(), color = UiBg) {
                        when {
                            screen == "studio" -> StudioScreen(vm) { screen = "home" }
                            screen == "compare" -> CompareScreen(vm) { screen = "home" }
                            screen == "history" -> HistoryV2(vm, openInspect = { screen = "inspect" }) { screen = "home" }
                            screen == "inspect" -> InspectScreen(vm) { screen = "home" }
                            vm.working || vm.batchTotal > 1 -> WorkingV2(vm)
                            vm.batchDone.size > 1 -> BatchDoneScreen(vm)
                            vm.prepared != null -> DoneV2(vm, openCompare = { screen = "compare"; vm.loadCompare() }, openInApp = { screen = "studio" })
                            else -> HomeV2(vm, openHistory = { screen = "history" }, openInspect = { screen = "inspect" }, openCompare = { screen = "compare" })
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handleShare(intent) }

    private fun handleShare(i: Intent?) {
        if (i == null || vm.working) return
        val quick = i.component?.className?.endsWith("QuickShare") == true
        val uris: List<Uri> = when (i.action) {
            Intent.ACTION_SEND -> listOfNotNull(if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_STREAM))
            Intent.ACTION_SEND_MULTIPLE -> (if (Build.VERSION.SDK_INT >= 33) i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") i.getParcelableArrayListExtra(Intent.EXTRA_STREAM)) ?: emptyList()
            else -> emptyList()
        }
        if (uris.isEmpty()) return
        // "MKM Frame · جهّز بأفضل جودة": start right away with the best settings.
        vm.autoStart = quick
        if (uris.size == 1 && !quick) vm.pick(uris[0]) else vm.prepareBatch(uris)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Android lets an app read the clipboard only while it has focus.
        if (hasFocus) runCatching {
            val cm = getSystemService(android.content.ClipboardManager::class.java)
            vm.onClipboard(cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString())
        }
    }
}

@Composable
private fun Section(title: String, step: Int, content: @Composable ColumnScope.() -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = CardBg), shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(28.dp).background(Accent.copy(alpha = .15f), RoundedCornerShape(50)), contentAlignment = Alignment.Center) {
                    Text("$step", color = Accent, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(10.dp))
                Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
            content()
        }
    }
}

@Composable
private fun HomeScreen(vm: FrameViewModel, openStudio: () -> Unit, openCompare: () -> Unit) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::pick) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().navigationBarsPadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column {
            Text("MKM Frame", fontSize = 28.sp, fontWeight = FontWeight.Black, color = Color.White)
            Text("ارفع مقاطعك لتيك توك بدقتها ومعدل إطاراتها الأصلي — كل شي على جوالك", color = Muted)
        }

        vm.update?.let { u ->
            Card(colors = CardDefaults.cardColors(containerColor = Accent.copy(alpha = .14f)), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("🔔 تحديث جديد: ${u.version}", color = Accent, fontWeight = FontWeight.Bold)
                    if (u.notes.isNotBlank()) Text(u.notes.take(400), color = Color.White, fontSize = 13.sp)
                    val ctx = androidx.compose.ui.platform.LocalContext.current
                    Button(onClick = { vm.downloadUpdate(ctx) }, enabled = !vm.updateDownloading, modifier = Modifier.fillMaxWidth()) {
                        Text(if (vm.updateDownloading) "جاري تنزيل التحديث…" else "تحديث الآن")
                    }
                }
            }
        }
        vm.error?.let { Banner(it, Pink) }
        vm.busy?.let { b ->
            Card(colors = CardDefaults.cardColors(containerColor = Accent.copy(alpha = .1f))) {
                Column(Modifier.padding(14.dp).fillMaxWidth()) {
                    Text(b, color = Accent)
                    Spacer(Modifier.height(8.dp))
                    val p = vm.progress
                    if (p != null) LinearProgressIndicator(progress = { p }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        }

        Section("اختر الفيديو", 1) {
            Button(onClick = { picker.launch(arrayOf("video/*")) }, enabled = vm.busy == null, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.VideoLibrary, null); Spacer(Modifier.width(8.dp)); Text(if (vm.sourceUri == null) "اختيار من الملفات" else "اختيار فيديو آخر")
            }
            Text("اختره من «الملفات» وليس من تطبيق يضغط الفيديو، عشان يوصل الأصل كامل.", color = Muted, fontSize = 13.sp)
            vm.report?.let { ReportView(vm.sourceName, it) }
        }

        if (vm.report != null) Section("التجهيز", 2) {
            if (vm.isOver4k) Text("مقطعك أكبر من 4K (8K). بيتصغّر إلى 4K، وهذا يدمج كل 4 بكسلات في بكسل واحد فيطلع 4K أحدّ وأنظف.", color = Accent, fontSize = 13.sp)
            SoundCard(vm)
            Button(onClick = vm::bestQuality, enabled = vm.busy == null, modifier = Modifier.fillMaxWidth().height(56.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Pink)) {
                Icon(Icons.Default.AutoAwesome, null); Spacer(Modifier.width(8.dp)); Text("أفضل جودة", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            }
            Text("40 Mbps + حدة خفيفة + MKM 1 — أفضل نتيجة في اختباراتنا.", color = Muted, fontSize = 13.sp)
            var advanced by rememberSaveable { mutableStateOf(false) }
            TextButton(onClick = { advanced = !advanced }) {
                Icon(if (advanced) Icons.Default.ExpandLess else Icons.Default.Tune, null); Spacer(Modifier.width(6.dp))
                Text(if (advanced) "إخفاء الإعدادات المتقدمة" else "إعدادات متقدمة")
            }
            if (advanced) {
                Text("معدل البت", fontWeight = FontWeight.Bold, color = Color.White)
                if ((vm.report?.video?.bitrateMbps ?: 0.0) > 40) Text("معدل بت مقطعك عالي على البث ويسبب التقطيع — اختر 35 أو أقل.", color = Warn, fontSize = 13.sp)
                Quality.entries.forEach { q ->
                    Row(Modifier.fillMaxWidth().clickable { vm.pickQuality(q) }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = vm.quality == q, onClick = { vm.pickQuality(q) }, enabled = !(q == Quality.ORIGINAL && vm.isOver4k))
                        Text(q.title, color = Color.White)
                    }
                }
                Text("تحسين الحدة", fontWeight = FontWeight.Bold, color = Color.White)
                val blocked = vm.sharpenBlocked
                Text(blocked ?: "يوضّح الحواف بدون ما يغيّر الألوان. «خفيف» أنسب لأغلب المقاطع.", color = if (blocked != null) Warn else Muted, fontSize = 13.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Sharpen.entries.forEach { sh ->
                        FilterChip(selected = vm.sharpen == sh, onClick = { vm.pickSharpen(sh) }, label = { Text(sh.title) },
                            enabled = blocked == null || sh == Sharpen.NONE)
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("تحسين الألوان", fontWeight = FontWeight.Bold, color = Color.White)
                        Text("للمقاطع الباهتة فقط — يرفع حيوية الألوان والتباين شوي", color = Muted, fontSize = 13.sp)
                    }
                    Switch(checked = vm.colorBoost, onCheckedChange = vm::toggleColor, enabled = vm.sharpenBlocked == null)
                }
                Button(onClick = vm::prepare, enabled = vm.busy == null, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.AutoFixHigh, null); Spacer(Modifier.width(8.dp)); Text("جهّز بهذه الإعدادات")
                }
            }
            Text("تقدر تطلع من التطبيق أثناء التجهيز — بيكمل ويجيك إشعار لما يخلص.", color = Muted, fontSize = 12.sp)
            vm.preparedReport?.let { r ->
                Banner("✅ الملف جاهز${vm.savedTo?.let { "\nمحفوظ في: $it" } ?: ""}", Good)
                ReportView(vm.prepared?.name ?: "", r)
                OutlinedButton(onClick = openCompare, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Compare, null); Spacer(Modifier.width(8.dp)); Text("قارن قبل وبعد")
                }
            }
        }

        if (vm.prepared != null) Section("ارفع عبر TikTok Studio", 3) {
            Text("يفتح موقع TikTok Studio داخل التطبيق، ولما تضغط «اختيار فيديو» يُرفق الملف المجهّز تلقائيًا. قبل النشر فعّل «Allow high-quality uploads» من More options.", color = Muted, fontSize = 13.sp)
            Button(onClick = openStudio, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.CloudUpload, null); Spacer(Modifier.width(8.dp)); Text("فتح TikTok Studio")
            }
        }

        Section("تحقق بعد النشر", 4) {
            Text("الصق رابط المنشور. التطبيق ينزّل النسخة اللي يعرضها TikTok فعليًا ويعدّ إطاراتها ويقارن بصمتها بملفك.", color = Muted, fontSize = 13.sp)
            OutlinedTextField(
                value = vm.link, onValueChange = { vm.link = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("https://www.tiktok.com/@…/video/…") },
                textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr),
            )
            Button(onClick = vm::verify, enabled = vm.busy == null && vm.link.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Verified, null); Spacer(Modifier.width(8.dp)); Text("افحص المنشور")
            }
            vm.results.forEach { ResultView(it) }
        }
        if (vm.history.isNotEmpty()) Section("سجل المقاطع", 5) {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            vm.history.forEach { h -> HistoryRow(h, onOpen = {
                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(h.link))) }
            }, onDelete = { vm.deleteHistory(h) }) }
        }
        Text("مجاني بالكامل · بدون خوادم · بدون علامة مائية", color = Muted, fontSize = 12.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
    }
}

private fun fmtTime(ms: Long) = "%d:%02d".format(ms / 60000, (ms / 1000) % 60)

@Composable
private fun SoundCard(vm: FrameViewModel) {
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::pickSound) }
    Column(Modifier.fillMaxWidth().background(Bg, RoundedCornerShape(12.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.MusicNote, null, tint = Accent); Spacer(Modifier.width(6.dp))
            Text("الصوت", fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.weight(1f))
            if (vm.soundUri != null) TextButton(onClick = vm::removeSound) { Text("إزالة", color = Pink) }
        }
        if (vm.soundUri == null) {
            Text("ركّب أغنية أو صوت من جوالك على المقطع بدون ما تقل جودة الفيديو. تقدر تختار ملف صوت، أو مقطع فيديو وياخذ صوته.", color = Muted, fontSize = 13.sp)
            OutlinedButton(onClick = { pick.launch(arrayOf("audio/*", "video/*")) }, enabled = vm.busy == null, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.LibraryMusic, null); Spacer(Modifier.width(8.dp)); Text("إضافة صوت")
            }
        } else {
            Text(vm.soundName, color = Color.White, fontSize = 13.sp, maxLines = 1)
            Text("الطول ${fmtTime(vm.soundDurMs)}", color = Muted, fontSize = 12.sp)
            if (vm.soundFromVideo) Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = vm.trimOutro, onCheckedChange = { vm.trimOutro = it })
                Text("قص خاتمة TikTok (آخر 4 ثواني)", color = Color.White, fontSize = 13.sp)
            }
            val maxStart = (vm.soundEndMs - 1000).coerceAtLeast(0)
            Text("يبدأ الصوت من: ${fmtTime(vm.soundStartMs)}", color = Color.White, fontSize = 13.sp)
            Slider(value = vm.soundStartMs.toFloat().coerceAtMost(maxStart.toFloat()), onValueChange = { vm.soundStartMs = it.toLong() },
                valueRange = 0f..maxOf(1f, maxStart.toFloat()))
            OutlinedButton(onClick = vm::togglePreview) {
                Icon(if (vm.previewing) Icons.Default.Stop else Icons.Default.PlayArrow, null); Spacer(Modifier.width(6.dp))
                Text(if (vm.previewing) "إيقاف" else "استمع 10 ثواني من هنا")
            }
            Text("ارتفاع الصوت الجديد: ${(vm.musicVol * 100).toInt()}%", color = Color.White, fontSize = 13.sp)
            Slider(value = vm.musicVol, onValueChange = { vm.musicVol = it }, valueRange = 0.1f..1.5f)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = vm.keepOriginal, onCheckedChange = { vm.keepOriginal = it }); Spacer(Modifier.width(8.dp))
                Text("خلّ صوت المقطع الأصلي معه", color = Color.White, fontSize = 13.sp)
            }
            if (vm.keepOriginal) {
                Text("ارتفاع صوت المقطع: ${(vm.originalVol * 100).toInt()}%", color = Color.White, fontSize = 13.sp)
                Slider(value = vm.originalVol, onValueChange = { vm.originalVol = it }, valueRange = 0f..1f)
            }
            Text("الصوت ينضبط على طول مقطعك ويختفي تدريجيًا في آخره.", color = Muted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun Banner(text: String, color: Color) {
    Card(colors = CardDefaults.cardColors(containerColor = color.copy(alpha = .12f)), modifier = Modifier.fillMaxWidth()) {
        Text(text, color = color, modifier = Modifier.padding(12.dp))
    }
}

@Composable
private fun Row2(label: String, value: String, color: Color = Color.White) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, color = Muted, modifier = Modifier.width(110.dp), fontSize = 14.sp)
        Text(value, color = color, fontSize = 14.sp)
    }
}

@Composable
private fun ReportView(name: String, r: FileReport) {
    Column(Modifier.fillMaxWidth().background(Bg, RoundedCornerShape(12.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        r.video?.let { v ->
            Row2("الدقة", "${v.width}×${v.height}", if (r.is4k) Good else Color.White)
            Row2("الإطارات", "%.2f إطار/ث (%d إطار)".format(v.fps, v.frames), if (v.fps >= 119.5) Good else Color.White)
            Row2("الترميز", v.profile)
            Row2("معدل البت", "%.1f Mbps".format(v.bitrateMbps), if (v.bitrateMbps > 20) Warn else Color.White)
            Row2("الألوان", v.color?.let { "${it.primariesName} / ${it.transferName}" + if (it.isHdr) " · HDR" else "" } ?: "غير موسوم")
        }
        r.audio?.let { a -> Row2("الصوت", "${a.codec} · ${a.sampleRate / 1000} kHz · %.0f kbps".format(a.bitrateKbps)) }
        Row2("الحجم", "%.1f MB".format(r.sizeBytes / 1048576.0))
        r.issues.forEach { Text("• $it", color = Warn, fontSize = 13.sp) }
    }
}

@Composable
private fun HistoryRow(h: HistoryItem, onOpen: () -> Unit, onDelete: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val (label, color) = when (h.verdict) {
        "PASS_IDENTICAL", "PASS" -> "✅ نجح" to Good
        "PARTIAL" -> "⚠️ جزئي" to Warn
        else -> "❌ انضغط" to Pink
    }
    val date = java.text.SimpleDateFormat("d/M  h:mm a", java.util.Locale("ar")).format(java.util.Date(h.time))
    Column(Modifier.fillMaxWidth().background(Bg, RoundedCornerShape(12.dp)).clickable { open = !open }.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = color, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(8.dp))
            Text("${h.width}×${h.height} · %.0f إطار · %.0f Mbps".format(h.fps, h.mbps), color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Text(date, color = Muted, fontSize = 11.sp)
        }
        if (h.settings.isNotEmpty()) Text("الإعدادات: ${h.settings}", color = Muted, fontSize = 12.sp)
        if (h.source.isNotEmpty()) Text(h.source, color = Muted, fontSize = 12.sp)
        if (open) {
            Text(h.details, color = Color.White, fontSize = 12.sp)
            Row {
                TextButton(onClick = onOpen) { Text("فتح المنشور") }
                TextButton(onClick = onDelete) { Text("حذف من السجل", color = Pink) }
            }
        }
    }
}

@Composable
private fun ResultView(r: VerificationResult) {
    val color = when (r.verdict) { Verdict.PASS_IDENTICAL, Verdict.PASS -> Good; Verdict.PARTIAL -> Warn; Verdict.FAIL -> Pink }
    Card(colors = CardDefaults.cardColors(containerColor = color.copy(alpha = .1f)), modifier = Modifier.fillMaxWidth()) {
        Text(r.toArabic(), color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(12.dp))
    }
}

/**
 * Desktop identity that matches the real engine version. TikTok's pages check that the user
 * agent, the client hints and navigator.platform agree; when they don't, some panels (like the
 * sounds list) never finish loading.
 */
private fun chromeMajor(): String = runCatching {
    android.webkit.WebView.getCurrentWebViewPackage()?.versionName?.substringBefore('.')
}.getOrNull()?.takeIf { it.all(Char::isDigit) } ?: "131"
private val DESKTOP_UA get() = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/${chromeMajor()}.0.0.0 Safari/537.36"

private fun applyDesktopIdentity(w: WebView, desktop: Boolean) {
    w.settings.userAgentString = if (desktop) DESKTOP_UA else null
    if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.USER_AGENT_METADATA)) {
        val meta = if (desktop) androidx.webkit.UserAgentMetadata.Builder()
            .setBrandVersionList(listOf(
                androidx.webkit.UserAgentMetadata.BrandVersion.Builder().setBrand("Google Chrome").setMajorVersion(chromeMajor()).setFullVersion("${chromeMajor()}.0.0.0").build(),
                androidx.webkit.UserAgentMetadata.BrandVersion.Builder().setBrand("Chromium").setMajorVersion(chromeMajor()).setFullVersion("${chromeMajor()}.0.0.0").build(),
                androidx.webkit.UserAgentMetadata.BrandVersion.Builder().setBrand("Not_A Brand").setMajorVersion("24").setFullVersion("24.0.0.0").build()))
            .setFullVersion("${chromeMajor()}.0.0.0").setPlatform("Windows").setPlatformVersion("15.0.0")
            .setArchitecture("x86").setBitness(64).setMobile(false).setModel("").build()
        else androidx.webkit.UserAgentMetadata.Builder().build()
        runCatching { androidx.webkit.WebSettingsCompat.setUserAgentMetadata(w.settings, meta) }
    }
}

private const val DESKTOP_JS = "try{Object.defineProperty(Navigator.prototype,'platform',{get:function(){return 'Win32'}});}catch(e){}"
/**
 * TikTok's desktop page declares a phone-width viewport, so the desktop layout is drawn huge.
 * This forces a real desktop-width viewport (and keeps forcing it as the single-page app
 * re-renders), so the whole page fits the screen and pinch-zoom works.
 */
private fun fitScript(width: Int) = """
(function(){
  window.__mkmW=$width;
  function fit(){
    var W=window.__mkmW||1280;
    var m=document.querySelector('meta[name=viewport]');
    if(!m){m=document.createElement('meta');m.name='viewport';(document.head||document.documentElement).appendChild(m);}
    var c='width='+W+', initial-scale='+(screen.width/W)+', minimum-scale=0.1, maximum-scale=5, user-scalable=yes';
    if(m.content!==c) m.content=c;
  }
  window.__mkmFitFn=fit; fit();
  if(!window.__mkmFit){window.__mkmFit=new MutationObserver(function(){window.__mkmFitFn();});window.__mkmFit.observe(document.documentElement,{childList:true,subtree:true});}
})();
""".trimIndent()

/** TikTok's caption box is a rich-text editor that the Android keyboard can't type into inside a WebView; insert the text the way a paste would. */
private fun captionScript(text: String): String {
    val js = buildString { append('"'); text.forEach { c -> when (c) { '"' -> append("\\\""); '\\' -> append("\\\\"); '\n' -> append("\\n"); '\r' -> {}; else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c) } }; append('"') }
    return """
(function(t){
  var e=document.querySelector('.public-DraftEditor-content')||document.querySelector('[contenteditable="true"]');
  if(!e) return 'none';
  e.focus();
  document.execCommand('selectAll',false,null);
  var ok=false; try{ ok=document.execCommand('insertText',false,t); }catch(x){}
  if(!ok){ var dt=new DataTransfer(); dt.setData('text/plain',t);
    e.dispatchEvent(new ClipboardEvent('paste',{clipboardData:dt,bubbles:true,cancelable:true})); }
  return 'ok';
})($js)
""".trimIndent()
}

private const val STUDIO = "https://www.tiktok.com/tiktokstudio/upload?from=webapp"

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StudioScreen(vm: FrameViewModel, close: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var web by remember { mutableStateOf<WebView?>(null) }
    var desktop by remember { mutableStateOf(true) }
    var pageWidth by remember { mutableIntStateOf(1280) }
    var showCaption by remember { mutableStateOf(false) }
    var caption by remember { mutableStateOf("") }
    var captionMsg by remember { mutableStateOf<String?>(null) }
    fun applyFit(w: WebView?) { if (desktop) w?.evaluateJavascript(fitScript(pageWidth), null) }
    var pending by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val fallbackPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        pending?.onReceiveValue(uri?.let { arrayOf(it) }); pending = null
    }
    BackHandler { if (web?.canGoBack() == true) web?.goBack() else close() }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        TopAppBar(
            title = { Text("TikTok Studio", fontSize = 17.sp) },
            navigationIcon = { IconButton(onClick = close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "رجوع") } },
            actions = {
                TextButton(onClick = { desktop = !desktop; web?.let { applyDesktopIdentity(it, desktop) }; web?.loadUrl(STUDIO) }) {
                    Text(if (desktop) "نسخة الجوال" else "نسخة الكمبيوتر")
                }
                if (desktop) {
                    IconButton(onClick = { pageWidth = (pageWidth + 160).coerceAtMost(1920); applyFit(web) }) { Icon(Icons.Default.ZoomOut, "تصغير") }
                    IconButton(onClick = { pageWidth = (pageWidth - 160).coerceAtLeast(800); applyFit(web) }) { Icon(Icons.Default.ZoomIn, "تكبير") }
                }
                IconButton(onClick = { showCaption = true }) { Icon(Icons.Default.EditNote, "الوصف") }
                IconButton(onClick = { web?.reload() }) { Icon(Icons.Default.Refresh, "تحديث") }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = CardBg),
        )
        captionMsg?.let { Text(it, color = Warn, fontSize = 12.sp, modifier = Modifier.fillMaxWidth().background(CardBg).padding(horizontal = 12.dp, vertical = 4.dp)) }
        if (showCaption) AlertDialog(
            onDismissRequest = { showCaption = false },
            title = { Text("الوصف") },
            text = {
                OutlinedTextField(value = caption, onValueChange = { caption = it }, minLines = 4, modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("اكتب الوصف والهاشتاقات هنا") })
            },
            confirmButton = {
                TextButton(onClick = {
                    showCaption = false
                    web?.evaluateJavascript(captionScript(caption)) { r ->
                        captionMsg = if (r.contains("ok")) null else "ما لقيت خانة الوصف — ارفع الفيديو أول وبعدين جرّب"
                    }
                }) { Text("حطه في TikTok") }
            },
            dismissButton = { TextButton(onClick = { showCaption = false }) { Text("إلغاء") } },
        )
        vm.prepared?.let {
            Text("للكتابة في الوصف استخدم زر ✎ فوق · عند «Select video» سيُرفق: ${it.name}", color = Accent, fontSize = 12.sp,
                modifier = Modifier.fillMaxWidth().background(CardBg).padding(horizontal = 12.dp, vertical = 6.dp))
        }
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            AndroidView(modifier = Modifier.fillMaxSize(), factory = { c ->
                WebView(c).apply {
                    isFocusable = true; isFocusableInTouchMode = true
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = true
                    settings.builtInZoomControls = true
                    settings.setSupportZoom(true)
                    settings.setSupportMultipleWindows(true)
                    settings.javaScriptCanOpenWindowsAutomatically = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.displayZoomControls = false
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.databaseEnabled = true
                    applyDesktopIdentity(this, true)
                    if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT))
                        runCatching { androidx.webkit.WebViewCompat.addDocumentStartJavaScript(this, DESKTOP_JS, setOf("https://www.tiktok.com", "https://*.tiktok.com")) }
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, url: String?) { applyFit(view) }
                        // Stay on the web: never hand off to the TikTok app (it would re-encode).
                        override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                            val s = req.url.scheme ?: return true
                            return s != "http" && s != "https"
                        }
                    }
                    val main = this
                    webChromeClient = object : WebChromeClient() {
                        // TikTok opens some panels in a new window: show them in the same view.
                        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message): Boolean {
                            val tmp = WebView(view.context)
                            tmp.webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                                    if (r.url.scheme == "http" || r.url.scheme == "https") main.loadUrl(r.url.toString())
                                    v.destroy(); return true
                                }
                            }
                            (resultMsg.obj as WebView.WebViewTransport).webView = tmp
                            resultMsg.sendToTarget(); return true
                        }
                        override fun onShowFileChooser(w: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                            pending?.onReceiveValue(null)
                            val f = vm.prepared
                            if (f != null && f.exists()) {
                                val uri = FileProvider.getUriForFile(ctx, "com.mkm.frame.files", f)
                                cb.onReceiveValue(arrayOf(uri))
                            } else { pending = cb; fallbackPicker.launch(arrayOf("video/*")) }
                            return true
                        }
                    }
                    loadUrl(STUDIO)
                    web = this
                }
            })
        }
    }
}
