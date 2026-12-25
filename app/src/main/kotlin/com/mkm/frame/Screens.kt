package com.mkm.frame

import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ManageSearch
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

// ---------- palette (calm dark theme or a clean light one, one strong action per screen) ----------
object ThemeState { var dark by mutableStateOf(true) }
private fun pick(dark: Long, light: Long) = Color(if (ThemeState.dark) dark else light)
val UiBg: Color get() = pick(0xFF0D1117, 0xFFF6F8FA)
val UiCard: Color get() = pick(0xFF161B22, 0xFFFFFFFF)
val UiCard2: Color get() = pick(0xFF1C2330, 0xFFEEF2F6)
val UiLine: Color get() = pick(0x22FFFFFF, 0x1F000000)
val UiText: Color get() = pick(0xFFE6EDF3, 0xFF1F2328)
val UiMuted: Color get() = pick(0xFF8B949E, 0xFF656D76)
val UiAccent: Color get() = pick(0xFF2DD4BF, 0xFF0F9F8F)
val UiOnAccent: Color get() = pick(0xFF04201C, 0xFFFFFFFF)
val UiGood: Color get() = pick(0xFF3FB950, 0xFF1A7F37)
val UiWarn: Color get() = pick(0xFFD29922, 0xFF9A6700)
val UiBad: Color get() = pick(0xFFF85149, 0xFFCF222E)

const val STUDIO_URL = "https://www.tiktok.com/tiktokstudio/upload"

@Composable
private fun Chip(text: String, color: Color) {
    Text(text, color = color, fontSize = 12.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.background(color.copy(alpha = .16f), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 3.dp))
}

@Composable
private fun PrimaryButton(text: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(containerColor = UiAccent, contentColor = UiOnAccent),
        modifier = Modifier.fillMaxWidth().height(58.dp)) {
        Icon(icon, null); Spacer(Modifier.width(10.dp)); Text(text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Tile(icon: ImageVector, title: String, value: String, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(UiCard2).clickable(onClick = onClick).padding(14.dp)) {
        Icon(icon, null, tint = UiAccent)
        Spacer(Modifier.height(8.dp))
        Text(title, color = UiText, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        Text(value, color = UiMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun Notice(text: String, color: Color, onClose: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().background(color.copy(alpha = .12f), RoundedCornerShape(12.dp)).padding(12.dp), verticalAlignment = Alignment.Top) {
        Text(text, color = color, fontSize = 13.sp, modifier = Modifier.weight(1f))
        if (onClose != null) Icon(Icons.Default.Close, "إغلاق", tint = color, modifier = Modifier.size(18.dp).clickable { onClose() })
    }
}

// =============================== HOME ===============================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeV2(vm: FrameViewModel, openHistory: () -> Unit, openInspect: () -> Unit, openCompare: () -> Unit) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::pick) }
    val multi = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { list -> if (list.isNotEmpty()) vm.prepareBatch(list) }
    var sheet by remember { mutableStateOf<String?>(null) }
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize().background(UiBg).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("TokPure", color = UiText, fontSize = 24.sp, fontWeight = FontWeight.Black, modifier = Modifier.weight(1f))
            IconButton(onClick = { vm.setDark(!ThemeState.dark) }) { Icon(if (ThemeState.dark) Icons.Default.LightMode else Icons.Default.DarkMode, "الوضع", tint = UiMuted) }
            IconButton(onClick = openInspect) { Icon(Icons.AutoMirrored.Filled.ManageSearch, "افحص منشور", tint = UiMuted) }
            IconButton(onClick = openHistory) { Icon(Icons.Default.History, "السجل", tint = UiMuted) }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            vm.update?.let { u ->
                Column(Modifier.fillMaxWidth().background(UiAccent.copy(alpha = .12f), RoundedCornerShape(14.dp)).padding(14.dp)) {
                    Text("تحديث جديد ${u.version}", color = UiAccent, fontWeight = FontWeight.Bold)
                    if (u.notes.isNotBlank()) Text(u.notes.take(300), color = UiText, fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { vm.downloadUpdate(ctx) }, enabled = !vm.updateDownloading) { Text(if (vm.updateDownloading) "جاري التنزيل…" else "تحديث الآن", color = UiAccent) }
                }
            }
            vm.error?.let { Notice(it, UiBad) { vm.error = null } }

            val r = vm.report
            if (vm.sourceUri == null || (r == null && vm.busy == null)) {
                // Empty state: one big, obvious action.
                Column(Modifier.fillMaxWidth().height(340.dp).clip(RoundedCornerShape(20.dp)).background(UiCard)
                    .border(1.dp, UiLine, RoundedCornerShape(20.dp)).clickable { picker.launch(arrayOf("video/*")) },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Box(Modifier.size(84.dp).background(UiAccent.copy(alpha = .14f), CircleShape), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.VideoLibrary, null, tint = UiAccent, modifier = Modifier.size(40.dp))
                    }
                    Spacer(Modifier.height(16.dp))
                    Text("اختر فيديو", color = UiText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text("من الملفات أو المعرض", color = UiMuted, fontSize = 14.sp)
                }
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(UiCard).clickable { multi.launch(arrayOf("video/*")) }.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.VideoLibrary, null, tint = UiAccent); Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("جهّز عدة مقاطع", color = UiText, fontWeight = FontWeight.Bold)
                        Text("اختر أكثر من مقطع، ويتجهزون ورا بعض بآخر إعداداتك", color = UiMuted, fontSize = 12.sp)
                    }
                }
                Text("ينرفع لتيك توك بدقة 4K، وكل المعالجة على جوالك.\nوتقدر من المعرض: مشاركة ← «TokPure · جهّز بأفضل جودة».", color = UiMuted, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            } else {
                // Video card
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(UiCard)) {
                    Box(Modifier.fillMaxWidth().height(300.dp).background(Color.Black)) {
                        vm.thumb?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                            ?: CircularProgressIndicator(Modifier.align(Alignment.Center), color = UiAccent)
                        Row(Modifier.align(Alignment.BottomStart).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            r?.video?.let { v ->
                                val long = maxOf(v.width, v.height)
                                Chip(if (long >= 7680) "8K" else if (long >= 3840) "4K" else "${minOf(v.width, v.height)}p", UiGood)
                                Chip("${Math.round(v.fps)} إطار", UiAccent)
                                Chip("${Math.round(v.bitrateMbps)} Mbps", if (v.bitrateMbps > 40) UiWarn else UiMuted)
                                if (vm.isHdr) Chip("HDR", UiWarn)
                            }
                        }
                    }
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(vm.sourceName, color = UiText, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text((if (vm.trimmed) "%.0f ث من %.0f ث (مقصوص)" .format(vm.effectiveSec, vm.durationSec) else "%.0f ث".format(vm.durationSec)) +
                                " · %.0f MB".format((r?.sizeBytes ?: 0) / 1048576.0), color = UiMuted, fontSize = 12.sp)
                        }
                        TextButton(onClick = { picker.launch(arrayOf("video/*")) }) { Text("تغيير", color = UiAccent) }
                    }
                }
                if (vm.isOver4k) Notice("مقطعك 8K — بيتحول إلى 4K أحدّ من تصوير 4K العادي.", UiAccent)
                if (vm.isHdr) Notice("مقطعك HDR — بيبقى HDR بألوانه وإضاءته القوية (إلا إذا شغّلت تحسينات الصورة أو النص).", UiWarn)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Tile(Icons.Default.Tune, "الجودة", vm.qualityLabel, Modifier.weight(1f)) { sheet = "quality" }
                    Tile(Icons.Default.AutoFixHigh, "تحسين الصورة", vm.extrasLabel, Modifier.weight(1f)) { sheet = "picture" }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Tile(Icons.Default.MusicNote, "الصوت", soundLabel(vm), Modifier.weight(1f)) { sheet = "sound" }
                    Tile(Icons.Default.ContentCut, "قص", if (vm.trimmed) "%.0f ث".format(vm.effectiveSec) else "كامل", Modifier.weight(1f)) { sheet = "trim" }
                    Tile(Icons.Default.TextFields, "نص", vm.overlayText.ifBlank { "بدون" }, Modifier.weight(1f)) { sheet = "text" }
                }
                if (vm.quality != Quality.ORIGINAL || vm.videoFxOn) {
                    OutlinedButton(onClick = { vm.preview3(openCompare) }, enabled = !vm.previewing3 && vm.busy == null,
                        modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp)) {
                        if (vm.previewing3) {
                            CircularProgressIndicator(progress = { vm.previewProgress }, modifier = Modifier.size(20.dp), color = UiAccent, strokeWidth = 2.5.dp)
                            Spacer(Modifier.width(10.dp)); Text("جاري تجهيز المعاينة… ${(vm.previewProgress * 100).toInt()}%", color = UiText)
                        } else {
                            Icon(Icons.Default.Preview, null, tint = UiAccent); Spacer(Modifier.width(8.dp)); Text("معاينة 3 ثواني قبل التجهيز", color = UiText)
                        }
                    }
                }
            }
        }
        if (vm.report != null) Box(Modifier.padding(20.dp)) {
            PrimaryButton("جهّز للنشر", Icons.Default.AutoAwesome, enabled = vm.busy == null && !vm.previewing3) { vm.prepare() }
        }
    }

    if (sheet != null) ModalBottomSheet(onDismissRequest = { vm.stopPreview(); sheet = null }, containerColor = UiCard) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (sheet) { "sound" -> SoundSheet(vm); "trim" -> TrimSheet(vm); "picture" -> PictureSheet(vm); "text" -> TextSheet(vm); else -> QualitySheet(vm) }
        }
    }
}

private fun soundLabel(vm: FrameViewModel): String = when {
    vm.soundUri != null -> vm.soundName
    vm.audioClean && vm.audioNormalize -> "منظّف وموحّد"
    vm.audioClean -> "منظّف"
    vm.audioNormalize -> "موحّد"
    else -> "الأصلي"
}

@Composable
private fun Toggle(title: String, desc: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(UiCard2).clickable(enabled = enabled) { onChange(!checked) }.padding(14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) UiText else UiMuted, fontWeight = FontWeight.Bold)
            Text(desc, color = UiMuted, fontSize = 12.sp)
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
private fun PictureSheet(vm: FrameViewModel) {
    Text("تحسين الصورة", color = UiText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    Text("شغّل اللي تحتاجه بس — كل خيار يطوّل التجهيز شوي.", color = UiMuted, fontSize = 12.sp)
    Toggle("تثبيت المقطع (تجريبي)", "يخفف الاهتزاز وأنت ماشي أو في السيارة. يكبّر الصورة 8% عشان يخفي الأطراف، ويقرأ المقطع مرتين", vm.stabilize) { vm.setVideoFx(stab = it) }
    Toggle("تحسين الإضاءة تلقائيًا", "يفتّح الأماكن الغامقة حسب المقطع، والسماء والأماكن الساطعة ما تنحرق", vm.autoLight) { vm.setVideoFx(light = it) }
    Toggle("إزالة التشويش", "ينعّم الحبيبات في مقاطع الليل والإضاءة الضعيفة ويحافظ على الحواف", vm.denoise) { vm.setVideoFx(dn = it) }
    if (vm.isHdr && vm.videoFxOn) Notice("مع هالتحسينات المقطع يتحول من HDR لألوان عادية.", UiWarn)
    Text("جرّب «معاينة 3 ثواني» في الصفحة الرئيسية قبل التجهيز الكامل.", color = UiMuted, fontSize = 12.sp)
}

@Composable
private fun TextSheet(vm: FrameViewModel) {
    Text("نص على المقطع", color = UiText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    Text("ينكتب على الفيديو نفسه بجودة 4K — بدون محرر تيك توك اللي يقلل الجودة.", color = UiMuted, fontSize = 12.sp)
    OutlinedTextField(value = vm.overlayText, onValueChange = vm::setText, modifier = Modifier.fillMaxWidth(), placeholder = { Text("مثلاً: جولة الرياض 🌆") },
        shape = RoundedCornerShape(14.dp), maxLines = 3)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        TextPos.entries.forEach { p -> FilterChip(selected = vm.textPos == p, onClick = { vm.textPos = p }, label = { Text(p.title) }) }
    }
    Text("الحجم", color = UiText, fontSize = 13.sp)
    Slider(value = vm.textSize, onValueChange = { vm.textSize = it }, valueRange = 0.6f..1.8f)
    val base = vm.thumb
    if (base != null && vm.overlayText.isNotBlank()) {
        val shown = remember(base, vm.overlayText, vm.textPos, vm.textSize) {
            val bm = base.copy(android.graphics.Bitmap.Config.ARGB_8888, true)
            val ov = TextOverlay.render(vm.overlayText.trim(), vm.textPos, bm.width * 2, bm.height * 2, vm.textSize)
            android.graphics.Canvas(bm).drawBitmap(ov, null, android.graphics.Rect(0, 0, bm.width, bm.height), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
            bm
        }
        Image(shown.asImageBitmap(), null, Modifier.fillMaxWidth().height(320.dp).clip(RoundedCornerShape(12.dp)).background(Color.Black), contentScale = ContentScale.Fit)
    }
    if (vm.overlayText.isNotBlank()) TextButton(onClick = { vm.setText("") }) { Text("إزالة النص", color = UiBad) }
}

@Composable
private fun Choice(title: String, desc: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
        .border(if (selected) 2.dp else 1.dp, if (selected) UiAccent else UiLine, RoundedCornerShape(14.dp))
        .clickable(enabled = enabled, onClick = onClick).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) UiText else UiMuted, fontWeight = FontWeight.Bold)
            Text(desc, color = UiMuted, fontSize = 12.sp)
        }
        if (selected) Icon(Icons.Default.CheckCircle, null, tint = UiAccent)
    }
}

@Composable
private fun QualitySheet(vm: FrameViewModel) {
    Text("الجودة", color = UiText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    val best = vm.qualityLabel == "أفضل جودة"
    Choice("أفضل جودة (موصى به)", "40 Mbps + حدة خفيفة — أفضل نتيجة في اختباراتنا، بدون تقطيع", best) { vm.presetBest() }
    Choice("1080p فائق الحدة", "يصغّر 4K إلى 1080p أحدّ وأنظف · 25 Mbps — أخف على النت، وكل الإطارات", vm.quality == Quality.HD1080) { vm.preset1080() }
    Choice("الأصل بدون ضغط", if (vm.isOver4k) "غير متاح لمقاطع 8K" else "بدون أي تعديل — قد يقطّع إذا كان معدل البت عالي", vm.quality == Quality.ORIGINAL, enabled = !vm.isOver4k) { vm.presetOriginal() }
    if (vm.canSmooth && vm.quality != Quality.ORIGINAL) {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("تشغيل ناعم · 60 إطار", color = UiText, fontWeight = FontWeight.Bold)
                Text("المقطع 120 إطار: يحوله 60 عشان ما يمشي بطيء في تيك توك. الحدة 4K كاملة", color = UiMuted, fontSize = 12.sp)
            }
            Switch(checked = vm.smooth60, onCheckedChange = { vm.pickSmooth60(it) })
        }
    }
    var adv by remember { mutableStateOf(!best && vm.quality != Quality.ORIGINAL && vm.quality != Quality.HD1080) }
    TextButton(onClick = { adv = !adv }) { Icon(if (adv) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, tint = UiMuted); Text(" مخصص", color = UiMuted) }
    if (adv) {
        Text("معدل البت", color = UiText, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Quality.entries.filter { it != Quality.ORIGINAL && it != Quality.HD1080 }.forEach { q ->
                FilterChip(selected = vm.quality == q, onClick = { vm.pickQuality(q) }, label = { Text("${q.mbps}") })
            }
        }
        Text("الحدة", color = UiText, fontWeight = FontWeight.Bold)
        vm.sharpenBlocked?.let { Text(it, color = UiWarn, fontSize = 12.sp) }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Sharpen.entries.forEach { sh -> FilterChip(selected = vm.sharpen == sh, onClick = { vm.pickSharpen(sh) }, label = { Text(sh.title) }, enabled = vm.sharpenBlocked == null || sh == Sharpen.NONE) }
        }
        Text("طريقة الرفع", color = UiText, fontWeight = FontWeight.Bold)
        listOf(Method.MKM1, Method.MKM2).forEach { m -> Choice(m.title, m.desc, vm.method == m) { vm.method = m } }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text("تحسين الألوان", color = UiText, fontWeight = FontWeight.Bold); Text("للمقاطع الباهتة فقط", color = UiMuted, fontSize = 12.sp) }
            Switch(checked = vm.colorBoost, onCheckedChange = vm::toggleColor, enabled = vm.sharpenBlocked == null)
        }
    }
}

private fun fmt(ms: Long) = "%d:%02d".format(ms / 60000, (ms / 1000) % 60)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TrimSheet(vm: FrameViewModel) {
    val total = (vm.durationSec * 1000).toLong().coerceAtLeast(1000)
    var range by remember { mutableStateOf(vm.trimStartMs.toFloat()..(if (vm.trimEndMs > 0) vm.trimEndMs else total).toFloat()) }
    var a by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var b by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    LaunchedEffect(range.start) { delay(250); a = vm.frameAt(range.start.toLong()) }
    LaunchedEffect(range.endInclusive) { delay(250); b = vm.frameAt(range.endInclusive.toLong()) }
    Text("قص المقطع", color = UiText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf("البداية" to a, "النهاية" to b).forEach { (label, bm) ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().height(170.dp).clip(RoundedCornerShape(12.dp)).background(Color.Black), contentAlignment = Alignment.Center) {
                    bm?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) } ?: CircularProgressIndicator(Modifier.size(24.dp), color = UiAccent)
                }
                Text(label, color = UiMuted, fontSize = 12.sp)
            }
        }
    }
    RangeSlider(value = range, onValueChange = { range = it }, valueRange = 0f..total.toFloat(), onValueChangeFinished = {
        vm.trimStartMs = range.start.toLong(); vm.trimEndMs = if (range.endInclusive >= total - 50) 0 else range.endInclusive.toLong()
    })
    Text("من ${fmt(range.start.toLong())} إلى ${fmt(range.endInclusive.toLong())} · المدة ${fmt((range.endInclusive - range.start).toLong())}", color = UiText, fontSize = 14.sp)
    Text(if (vm.quality == Quality.ORIGINAL) "مع «الأصل بدون ضغط» القص يبدأ من أقرب نقطة مفتاحية قبل اختيارك (أقل من ثانية غالبًا)." else "القص دقيق بالإطار.", color = UiMuted, fontSize = 12.sp)
    if (vm.trimmed) TextButton(onClick = { vm.resetTrim(); range = 0f..total.toFloat() }) { Text("إلغاء القص", color = UiBad) }
}

@Composable
private fun SoundSheet(vm: FrameViewModel) {
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::pickSound) }
    Text("الصوت", color = UiText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    Text("الفيديو ما ينلمس — يتغير مسار الصوت فقط.", color = UiMuted, fontSize = 12.sp)
    Toggle("تنظيف صوت الريح والضجة", if (vm.hasAudio) "يشيل هدير الريح وصوت السيارة والمكيف، والكلام يبقى واضح" else "المقطع ما فيه صوت",
        vm.audioClean, enabled = vm.hasAudio) { vm.audioClean = it }
    Toggle("توحيد مستوى الصوت", "كل مقاطعك تطلع بنفس العلو — لا عالي مزعج ولا واطي", vm.audioNormalize, enabled = vm.hasAudio || vm.soundUri != null) { vm.audioNormalize = it }
    HorizontalDivider(color = UiLine)
    if (vm.soundUri == null) {
        Choice("صوت المقطع الأصلي", "بدون تغيير", true) {}
        OutlinedButton(onClick = { pick.launch(arrayOf("audio/*", "video/*")) }, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)) {
            Icon(Icons.Default.LibraryMusic, null, tint = UiAccent); Spacer(Modifier.width(8.dp)); Text("اختر أغنية أو صوت", color = UiAccent)
        }
        Text("تقدر تختار ملف صوت، أو مقطع فيديو وياخذ صوته (مثل مقطع حفظته من تيك توك).", color = UiMuted, fontSize = 12.sp)
        return
    }
    Row(Modifier.fillMaxWidth().background(UiCard2, RoundedCornerShape(14.dp)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = vm::togglePreview, modifier = Modifier.background(UiAccent, CircleShape)) {
            Icon(if (vm.previewing) Icons.Default.Stop else Icons.Default.PlayArrow, "استماع", tint = UiOnAccent)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(vm.soundName, color = UiText, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("يبدأ من ${fmt(vm.soundStartMs)} · الطول ${fmt(vm.soundDurMs)}", color = UiMuted, fontSize = 12.sp)
        }
        IconButton(onClick = vm::removeSound) { Icon(Icons.Default.Delete, "إزالة", tint = UiBad) }
    }
    val maxStart = (vm.soundEndMs - 1000).coerceAtLeast(0)
    Text("نقطة البداية", color = UiText, fontWeight = FontWeight.Bold)
    Slider(value = vm.soundStartMs.toFloat().coerceAtMost(maxStart.toFloat()), onValueChange = { vm.soundStartMs = it.toLong() }, valueRange = 0f..maxOf(1f, maxStart.toFloat()))
    val songLeft = (vm.soundEndMs - vm.soundStartMs) / 1000.0
    if (vm.durationSec > 0 && songLeft < vm.durationSec - 0.5)
        Text("من هالنقطة يغطي الصوت %.0f ث من أصل %.0f ث — آخر المقطع بيكون بدون صوت.".format(songLeft, vm.durationSec), color = UiWarn, fontSize = 12.sp)
    if (vm.soundFromVideo) Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = vm.trimOutro, onCheckedChange = { vm.trimOutro = it }); Text("قص خاتمة تيك توك (آخر 4 ثواني)", color = UiText, fontSize = 13.sp)
    }
    Text("ارتفاع الأغنية ${(vm.musicVol * 100).toInt()}%", color = UiText, fontSize = 13.sp)
    Slider(value = vm.musicVol, onValueChange = { vm.musicVol = it }, valueRange = 0.1f..1.5f)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("خلّ صوت المقطع معها", color = UiText, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(checked = vm.keepOriginal, onCheckedChange = { vm.keepOriginal = it })
    }
    if (vm.keepOriginal) {
        Text("ارتفاع صوت المقطع ${(vm.originalVol * 100).toInt()}%", color = UiText, fontSize = 13.sp)
        Slider(value = vm.originalVol, onValueChange = { vm.originalVol = it }, valueRange = 0f..1f)
    }
}

// =============================== WORKING ===============================
@Composable
fun WorkingV2(vm: FrameViewModel) {
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1000); tick++ } }
    val p = vm.progress ?: 0f
    val shown by animateFloatAsState(p, label = "p")
    Column(Modifier.fillMaxSize().background(UiBg).statusBarsPadding().navigationBarsPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(contentAlignment = Alignment.Center) {
            CircularProgressIndicator(progress = { 1f }, modifier = Modifier.size(190.dp), color = UiCard2, strokeWidth = 14.dp)
            CircularProgressIndicator(progress = { shown }, modifier = Modifier.size(190.dp), color = UiAccent, strokeWidth = 14.dp, strokeCap = StrokeCap.Round)
            Text("${(shown * 100).toInt()}%", color = UiText, fontSize = 40.sp, fontWeight = FontWeight.Black)
        }
        Spacer(Modifier.height(24.dp))
        if (vm.batchTotal > 1) Text("مقطع ${vm.batchIndex} من ${vm.batchTotal}", color = UiAccent, fontWeight = FontWeight.Bold)
        Text(vm.stageText, color = UiText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        tick.let { vm.etaSec }?.let { s -> Text(if (s < 60) "باقي أقل من دقيقة" else "باقي تقريبًا ${(s + 30) / 60} دقيقة", color = UiMuted) }
        Text("تقدر تطلع من التطبيق — بيجيك إشعار لما يخلص", color = UiMuted, fontSize = 13.sp)
        Spacer(Modifier.height(28.dp))
        Column(Modifier.fillMaxWidth().background(UiCard, RoundedCornerShape(16.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            vm.stages.forEach { s ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    when (s.state) {
                        2 -> Icon(Icons.Default.CheckCircle, null, tint = UiGood, modifier = Modifier.size(22.dp))
                        1 -> CircularProgressIndicator(Modifier.size(20.dp), color = UiAccent, strokeWidth = 2.5.dp)
                        else -> Icon(Icons.Default.RadioButtonUnchecked, null, tint = UiMuted, modifier = Modifier.size(22.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(s.title, color = if (s.state == 0) UiMuted else UiText)
                }
            }
        }
    }
}

// =============================== DONE ===============================
fun openStudio(ctx: android.content.Context) {
    val i = Intent(Intent.ACTION_VIEW, Uri.parse(STUDIO_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { ctx.startActivity(Intent(i).setPackage("com.android.chrome")) }.onFailure { runCatching { ctx.startActivity(i) } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DoneV2(vm: FrameViewModel, openCompare: () -> Unit, openInApp: () -> Unit) {
    val ctx = LocalContext.current
    val r = vm.preparedReport
    val src = vm.report
    var sheet by remember { mutableStateOf<String?>(null) }
    BackHandler { vm.newVideo() }
    Column(Modifier.fillMaxSize().background(UiBg).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = vm::newVideo) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "فيديو جديد", tint = UiMuted) }
            Text("جاهز للنشر", color = UiText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // Result card: big numbers, before → after
            Column(Modifier.fillMaxWidth().background(UiCard, RoundedCornerShape(20.dp)).padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(44.dp).background(UiGood.copy(alpha = .15f), CircleShape), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.CheckCircle, null, tint = UiGood, modifier = Modifier.size(28.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("الفيديو جاهز", color = UiText, fontWeight = FontWeight.Black, fontSize = 18.sp)
                        Text(vm.savedTo ?: "", color = UiMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                r?.video?.let { v ->
                    val sv = src?.video
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        BigStat("الدقة", if (minOf(v.width, v.height) >= 2160) "4K" else "${minOf(v.width, v.height)}p", "${v.width}×${v.height}", Modifier.weight(1f))
                        BigStat("الإطارات", "%.0f".format(v.fps), sv?.let { "الأصل %.0f".format(it.fps) } ?: "", Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        BigStat("معدل البت", "%.0f".format(v.bitrateMbps), sv?.let { "Mbps · الأصل %.0f".format(it.bitrateMbps) } ?: "Mbps", Modifier.weight(1f))
                        BigStat("الحجم", "%.0f".format(r.sizeBytes / 1048576.0), src?.let { "MB · الأصل %.0f".format(it.sizeBytes / 1048576.0) } ?: "MB", Modifier.weight(1f))
                    }
                }
                if (vm.preparedSettings.isNotBlank()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    vm.preparedSettings.split(" · ").forEach { Chip(it, UiAccent) }
                }
            }
            vm.error?.let { Notice(it, UiWarn) { vm.error = null } }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = openCompare, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(14.dp)) {
                    Icon(Icons.Default.Compare, null, tint = UiText); Spacer(Modifier.width(6.dp)); Text("قبل وبعد", color = UiText)
                }
                OutlinedButton(onClick = { sheet = "cover" }, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(14.dp)) {
                    Icon(Icons.Default.Image, null, tint = UiText); Spacer(Modifier.width(6.dp)); Text("الغلاف", color = UiText)
                }
            }
            Spacer(Modifier.height(2.dp))
            Text("بعد النشر", color = UiText, fontWeight = FontWeight.Bold)
            Text("انسخ رابط المنشور من تيك توك وارجع هنا — أفحصه لحالي. أو الصقه بنفسك:", color = UiMuted, fontSize = 13.sp)
            vm.autoNote?.let { Notice(it, UiAccent) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(value = vm.link, onValueChange = { vm.link = it }, singleLine = true, modifier = Modifier.weight(1f),
                    placeholder = { Text("رابط المنشور") }, textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr), shape = RoundedCornerShape(14.dp))
                IconButton(onClick = {
                    val cm = ctx.getSystemService(ClipboardManager::class.java)
                    cm.primaryClip?.getItemAt(0)?.text?.toString()?.let { vm.link = it }
                }) { Icon(Icons.Default.ContentPaste, "لصق", tint = UiAccent) }
            }
            OutlinedButton(onClick = { vm.verify() }, enabled = vm.busy == null && vm.link.isNotBlank(), modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp)) {
                if (vm.busy != null && !vm.working) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)) }
                Text("تحقق من الجودة", color = UiAccent)
            }
            vm.results.firstOrNull()?.let { ResultCard(it) }
            TextButton(onClick = openInApp, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("أو الرفع من داخل التطبيق (بدون أصوات تيك توك)", color = UiMuted, fontSize = 12.sp) }
        }
        Column(Modifier.padding(20.dp)) {
            PrimaryButton("انشر في تيك توك", Icons.AutoMirrored.Filled.Send) { sheet = "publish" }
        }
    }
    if (sheet != null) ModalBottomSheet(onDismissRequest = { sheet = null }, containerColor = UiCard) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (sheet == "cover") CoverSheet(vm) else PublishSheet(vm) { sheet = null }
        }
    }
}

@Composable
private fun BigStat(label: String, value: String, sub: String, modifier: Modifier) {
    Column(modifier.background(UiCard2, RoundedCornerShape(14.dp)).padding(14.dp)) {
        Text(label, color = UiMuted, fontSize = 12.sp)
        Text(value, color = UiText, fontSize = 28.sp, fontWeight = FontWeight.Black)
        if (sub.isNotEmpty()) Text(sub, color = UiMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PublishSheet(vm: FrameViewModel, done: () -> Unit) {
    val ctx = LocalContext.current
    Text("انشر في تيك توك", color = UiText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    Text("الوصف", color = UiText, fontWeight = FontWeight.Bold)
    OutlinedTextField(value = vm.caption, onValueChange = { vm.caption = it; vm.saveCaption() }, modifier = Modifier.fillMaxWidth(),
        placeholder = { Text("اكتب وصف المقطع والهاشتاقات") }, shape = RoundedCornerShape(14.dp), minLines = 2, maxLines = 5)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("قوالبك", color = UiMuted, fontSize = 13.sp, modifier = Modifier.weight(1f))
        TextButton(onClick = vm::addTemplate, enabled = vm.caption.isNotBlank()) { Text("احفظ الوصف كقالب", color = UiAccent, fontSize = 13.sp) }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        vm.templates.forEach { t ->
            InputChip(selected = false, onClick = { vm.useTemplate(t) }, label = { Text(t, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp)) },
                trailingIcon = { Icon(Icons.Default.Close, "حذف", Modifier.size(16.dp).clickable { vm.removeTemplate(t) }) })
        }
    }
    Spacer(Modifier.height(4.dp))
    Text("في الاستوديو:", color = UiText, fontWeight = FontWeight.Bold)
    Step(1, "من ⋮ في Chrome فعّل «موقع سطح المكتب»، واختر الملف من التنزيلات ← TokPure")
    Step(2, "الصق الوصف (منسوخ جاهز)")
    Step(3, "شغّل «تحميلات عالية الجودة» واختر «الجميع»")
    Step(4, "انتظر لين «فحص المحتوى» يصير ✓، بعدين اضغط «نشر»")
    Step(5, "انسخ رابط المنشور وارجع هنا — أفحصه لحالي")
    PrimaryButton("انسخ الوصف وافتح الاستوديو", Icons.Default.OpenInBrowser) {
        if (vm.caption.isNotBlank()) ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("الوصف", vm.caption))
        openStudio(ctx); done()
    }
}

@Composable
private fun Step(n: Int, text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Box(Modifier.size(24.dp).background(UiAccent.copy(alpha = .15f), CircleShape), contentAlignment = Alignment.Center) { Text("$n", color = UiAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
        Spacer(Modifier.width(10.dp)); Text(text, color = UiText, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun CoverSheet(vm: FrameViewModel) {
    val total = vm.preparedDurationMs.coerceAtLeast(1000)
    var at by remember { mutableStateOf(total / 3f) }
    var title by remember { mutableStateOf(vm.overlayText) }
    var pos by remember { mutableStateOf(TextPos.MIDDLE) }
    var frame by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    LaunchedEffect(at) { delay(200); frame = vm.preparedFrameAt(at.toLong()) }
    Text("الغلاف", color = UiText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    Text("اختر أحلى لقطة وأضف عنوان. ينحفظ صورة في الاستوديو ← TokPure، وفي تيك توك: «تعديل الغلاف» ← «رفع».", color = UiMuted, fontSize = 12.sp)
    Box(Modifier.fillMaxWidth().height(340.dp).clip(RoundedCornerShape(12.dp)).background(Color.Black), contentAlignment = Alignment.Center) {
        val f = frame
        if (f == null) CircularProgressIndicator(color = UiAccent) else {
            val shown = remember(f, title, pos) {
                if (title.isBlank()) f else f.copy(android.graphics.Bitmap.Config.ARGB_8888, true).also { bm ->
                    val ov = TextOverlay.render(title.trim(), pos, bm.width * 2, bm.height * 2, 1.25f)
                    android.graphics.Canvas(bm).drawBitmap(ov, null, android.graphics.Rect(0, 0, bm.width, bm.height), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
                }
            }
            Image(shown.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
    }
    Slider(value = at, onValueChange = { at = it }, valueRange = 0f..total.toFloat())
    OutlinedTextField(value = title, onValueChange = { title = it.take(80) }, modifier = Modifier.fillMaxWidth(), placeholder = { Text("عنوان الغلاف (اختياري)") }, shape = RoundedCornerShape(14.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { TextPos.entries.forEach { p -> FilterChip(selected = pos == p, onClick = { pos = p }, label = { Text(p.title) }) } }
    PrimaryButton("احفظ الغلاف", Icons.Default.Save) { vm.saveCover(at.toLong(), title, pos) }
    vm.coverSaved?.let { Notice("✅ انحفظ في $it", UiGood) }
}

// =============================== BATCH DONE ===============================
@Composable
fun BatchDoneScreen(vm: FrameViewModel) {
    val ctx = LocalContext.current
    BackHandler { vm.newVideo() }
    Column(Modifier.fillMaxSize().background(UiBg).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = vm::newVideo) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "رجوع", tint = UiMuted) }
            Text("جهزت ${vm.batchDone.size} مقاطع", color = UiText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            vm.error?.let { Notice(it, UiWarn) { vm.error = null } }
            Text("كلها في التنزيلات ← TokPure. انشرها واحد واحد من الاستوديو.", color = UiMuted, fontSize = 13.sp)
            vm.batchDone.forEach { f ->
                Row(Modifier.fillMaxWidth().background(UiCard, RoundedCornerShape(14.dp)).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.CheckCircle, null, tint = UiGood); Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(f.name, color = UiText, fontSize = 14.sp)
                        Text("%.0f MB".format(f.length() / 1048576.0), color = UiMuted, fontSize = 12.sp)
                    }
                }
            }
        }
        Column(Modifier.padding(20.dp)) { PrimaryButton("افتح الاستوديو", Icons.Default.OpenInBrowser) { openStudio(ctx) } }
    }
}

// =============================== CHECK ANY POST ===============================
@Composable
fun InspectScreen(vm: FrameViewModel, close: () -> Unit) {
    val ctx = LocalContext.current
    DisposableEffect(Unit) { vm.inspecting = true; onDispose { vm.inspecting = false } }
    BackHandler { close() }
    Column(Modifier.fillMaxSize().background(UiBg).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "رجوع", tint = UiMuted) }
            Text("افحص أي منشور", color = UiText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("الصق رابط أي مقطع عاجبك في تيك توك، وأقول لك جودته الحقيقية والطريقة اللي استخدمها.", color = UiMuted, fontSize = 13.sp)
            vm.error?.let { Notice(it, UiBad) { vm.error = null } }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(value = vm.inspectLink, onValueChange = { vm.inspectLink = it }, singleLine = true, modifier = Modifier.weight(1f),
                    placeholder = { Text("رابط المنشور") }, textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr), shape = RoundedCornerShape(14.dp))
                IconButton(onClick = {
                    ctx.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()?.let { vm.inspectLink = it }
                }) { Icon(Icons.Default.ContentPaste, "لصق", tint = UiAccent) }
            }
            PrimaryButton(if (vm.inspectBusy) "جاري الفحص…" else "افحص", Icons.AutoMirrored.Filled.ManageSearch, enabled = !vm.inspectBusy && vm.inspectLink.isNotBlank()) { vm.inspect() }
            vm.inspectResult?.let { r ->
                val v = r.served?.video
                Column(Modifier.fillMaxWidth().background(UiCard, RoundedCornerShape(20.dp)).padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("@${r.post.author}", color = UiText, fontWeight = FontWeight.Bold)
                    val orig = r.post.servedAsOriginal
                    Notice(if (orig) "تيك توك يعرض ملفه الأصلي بدون ضغط ✅" else "تيك توك ضغط المقطع بإعداداته", if (orig) UiGood else UiWarn)
                    if (v != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            BigStat("الدقة", if (minOf(v.width, v.height) >= 2160) "4K" else "${minOf(v.width, v.height)}p", "${v.width}×${v.height}", Modifier.weight(1f))
                            BigStat("الإطارات", "%.0f".format(v.fps), "في الثانية", Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            BigStat("معدل البت", "%.1f".format(v.bitrateMbps), "Mbps", Modifier.weight(1f))
                            BigStat("الترميز", if (v.codec.startsWith("hv") || v.codec.startsWith("hev")) "HEVC" else if (v.codec.startsWith("avc")) "H.264" else v.codec,
                                listOfNotNull(v.color?.takeIf { it.isHdr }?.transferName?.let { "HDR $it" }, "Dolby Vision".takeIf { v.dolbyVision }).joinToString(" · ").ifEmpty { "ألوان عادية" }, Modifier.weight(1f))
                        }
                    }
                    r.method?.let { m ->
                        Column(Modifier.fillMaxWidth().background(UiCard2, RoundedCornerShape(14.dp)).padding(14.dp)) {
                            Text("الطريقة", color = UiMuted, fontSize = 12.sp)
                            Text(m.title, color = if (m.key == "none") UiText else UiAccent, fontWeight = FontWeight.Bold)
                            Text(m.detail, color = UiMuted, fontSize = 12.sp)
                        }
                    }
                    var open by remember(r) { mutableStateOf(false) }
                    TextButton(onClick = { open = !open }) { Text(if (open) "إخفاء التفاصيل" else "كل التفاصيل", color = UiMuted) }
                    if (open) Text(r.lines.joinToString("\n"), color = UiMuted, fontSize = 12.sp)
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    Column(modifier.background(UiCard, RoundedCornerShape(14.dp)).padding(14.dp)) {
        Text(label, color = UiMuted, fontSize = 12.sp); Text(value, color = UiText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun ResultCard(r: com.mkm.frame.engine.VerificationResult) {
    val (label, color) = when (r.verdict) {
        com.mkm.frame.engine.Verdict.PASS_IDENTICAL, com.mkm.frame.engine.Verdict.PASS -> "تيك توك يعرضه بجودته الكاملة" to UiGood
        com.mkm.frame.engine.Verdict.PARTIAL -> "جودة جزئية" to UiWarn
        com.mkm.frame.engine.Verdict.FAIL -> "تيك توك ضغط المقطع" to UiBad
    }
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().background(color.copy(alpha = .1f), RoundedCornerShape(16.dp)).clickable { open = !open }.padding(16.dp)) {
        Text(label, color = color, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        r.served?.video?.let { v -> Text("${v.width}×${v.height} · %.0f إطار/ث · %.0f Mbps".format(v.fps, v.bitrateMbps), color = UiText, fontSize = 13.sp) }
        if (open) Text(r.lines.joinToString("\n"), color = UiMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
        else Text("اضغط للتفاصيل", color = UiMuted, fontSize = 11.sp)
    }
}

// =============================== HISTORY ===============================
@Composable
fun HistoryV2(vm: FrameViewModel, openInspect: () -> Unit, close: () -> Unit) {
    val ctx = LocalContext.current
    BackHandler { close() }
    Column(Modifier.fillMaxSize().background(UiBg).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "رجوع", tint = UiMuted) }
            Text("منشوراتك", color = UiText, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton(onClick = openInspect) { Icon(Icons.AutoMirrored.Filled.ManageSearch, "افحص منشور", tint = UiMuted) }
        }
        if (vm.history.isNotEmpty()) {
            val total = vm.history.size
            val good = vm.history.count { it.verdict.startsWith("PASS") || it.encodedType == "original" }
            Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp).fillMaxWidth().background(UiCard, RoundedCornerShape(14.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("$good", color = UiGood, fontSize = 30.sp, fontWeight = FontWeight.Black)
                    Text(" من $total منشور انعرض بجودته الأصلية", color = UiText, fontSize = 14.sp, modifier = Modifier.padding(bottom = 5.dp))
                }
                val stats = vm.historyStats
                if (stats.isNotEmpty()) {
                    Text("أنجح الإعدادات", color = UiMuted, fontSize = 12.sp)
                    stats.forEach { st ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(st.settings, color = UiText, fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${st.good}/${st.total}", color = if (st.good == st.total) UiGood else UiWarn, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
        LaunchedEffect(Unit) { vm.refreshStorage() }
        var confirm by remember { mutableStateOf(false) }
        vm.storage?.takeIf { it.count > 0 }?.let { st ->
            Row(Modifier.padding(horizontal = 20.dp, vertical = 6.dp).fillMaxWidth().background(UiCard, RoundedCornerShape(14.dp)).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Storage, null, tint = UiMuted); Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("الملفات المجهّزة", color = UiText, fontSize = 14.sp)
                    Text("${st.count} ملف · %.0f MB في التنزيلات".format(st.bytes / 1048576.0), color = UiMuted, fontSize = 12.sp)
                }
                TextButton(onClick = { confirm = true }) { Text("تنظيف", color = UiAccent) }
            }
        }
        if (confirm) AlertDialog(onDismissRequest = { confirm = false }, containerColor = UiCard,
            title = { Text("حذف الملفات المجهّزة؟", color = UiText) },
            text = { Text("بيحذف المقاطع اللي جهّزها التطبيق من مجلد التنزيلات ← TokPure. مقاطعك الأصلية ما تنلمس، والمنشورة في تيك توك تبقى.", color = UiMuted) },
            confirmButton = { TextButton(onClick = { confirm = false; vm.cleanStorage() }) { Text("حذف", color = UiBad) } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("إلغاء") } })
        if (vm.history.isEmpty()) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("ما فيه فحوصات للحين.\nبعد ما تنشر، افحص الرابط ويطلع هنا.", color = UiMuted, textAlign = TextAlign.Center)
        } else Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            vm.history.forEach { h ->
                val good = h.verdict.startsWith("PASS")
                var open by remember(h.time) { mutableStateOf(false) }
                Column(Modifier.fillMaxWidth().background(UiCard, RoundedCornerShape(14.dp)).clickable { open = !open }.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (good) Icons.Default.CheckCircle else if (h.verdict == "PARTIAL") Icons.Default.Error else Icons.Default.Cancel, null,
                            tint = if (good) UiGood else if (h.verdict == "PARTIAL") UiWarn else UiBad)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("${h.width}×${h.height} · %.0f إطار · %.0f Mbps".format(h.fps, h.mbps), color = UiText, fontSize = 14.sp)
                            Text(java.text.SimpleDateFormat("d/M · h:mm a", java.util.Locale("ar")).format(java.util.Date(h.time)) +
                                (if (h.settings.isNotEmpty()) " · ${h.settings}" else ""), color = UiMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (open) {
                        Text(h.details, color = UiMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
                        Row {
                            TextButton(onClick = { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(h.link))) } }) { Text("فتح المنشور", color = UiAccent) }
                            TextButton(onClick = { vm.deleteHistory(h) }) { Text("حذف", color = UiBad) }
                        }
                    }
                }
            }
        }
    }
}
