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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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

// ---------- palette (calm dark theme, one strong action per screen) ----------
val UiBg = Color(0xFF0D1117)
val UiCard = Color(0xFF161B22)
val UiCard2 = Color(0xFF1C2330)
val UiLine = Color(0x22FFFFFF)
val UiText = Color(0xFFE6EDF3)
val UiMuted = Color(0xFF8B949E)
val UiAccent = Color(0xFF2DD4BF)
val UiGood = Color(0xFF3FB950)
val UiWarn = Color(0xFFD29922)
val UiBad = Color(0xFFF85149)

const val STUDIO_URL = "https://www.tiktok.com/tiktokstudio/upload"

@Composable
private fun Chip(text: String, color: Color) {
    Text(text, color = color, fontSize = 12.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.background(color.copy(alpha = .16f), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 3.dp))
}

@Composable
private fun PrimaryButton(text: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(containerColor = UiAccent, contentColor = Color(0xFF04201C)),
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
fun HomeV2(vm: FrameViewModel, openHistory: () -> Unit) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::pick) }
    var sheet by remember { mutableStateOf<String?>(null) }
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize().background(UiBg).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("MKM Frame", color = UiText, fontSize = 24.sp, fontWeight = FontWeight.Black, modifier = Modifier.weight(1f))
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
                Column(Modifier.fillMaxWidth().height(380.dp).clip(RoundedCornerShape(20.dp)).background(UiCard)
                    .border(1.dp, UiLine, RoundedCornerShape(20.dp)).clickable { picker.launch(arrayOf("video/*")) },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Box(Modifier.size(84.dp).background(UiAccent.copy(alpha = .14f), CircleShape), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.VideoLibrary, null, tint = UiAccent, modifier = Modifier.size(40.dp))
                    }
                    Spacer(Modifier.height(16.dp))
                    Text("اختر فيديو", color = UiText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text("من الملفات أو المعرض", color = UiMuted, fontSize = 14.sp)
                }
                Text("ينرفع لتيك توك بدقة 4K ومعدل إطاراته الكامل، وكل المعالجة على جوالك.", color = UiMuted, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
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
                if (vm.isHdr) Notice("مقطعك HDR — بيبقى HDR بألوانه وإضاءته القوية.", UiWarn)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Tile(Icons.Default.MusicNote, "الصوت", if (vm.soundUri != null) vm.soundName else "الأصلي", Modifier.weight(1f)) { sheet = "sound" }
                    Tile(Icons.Default.ContentCut, "قص", if (vm.trimmed) "%.0f ث".format(vm.effectiveSec) else "كامل", Modifier.weight(1f)) { sheet = "trim" }
                    Tile(Icons.Default.Tune, "الجودة", vm.qualityLabel, Modifier.weight(1f)) { sheet = "quality" }
                }
            }
        }
        if (vm.report != null) Box(Modifier.padding(20.dp)) {
            PrimaryButton("جهّز للنشر", Icons.Default.AutoAwesome, enabled = vm.busy == null) { vm.prepare() }
        }
    }

    if (sheet != null) ModalBottomSheet(onDismissRequest = { vm.stopPreview(); sheet = null }, containerColor = UiCard) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (sheet) { "sound" -> SoundSheet(vm); "trim" -> TrimSheet(vm); else -> QualitySheet(vm) }
        }
    }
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
            Icon(if (vm.previewing) Icons.Default.Stop else Icons.Default.PlayArrow, "استماع", tint = Color(0xFF04201C))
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
@Composable
fun DoneV2(vm: FrameViewModel, openCompare: () -> Unit, openInApp: () -> Unit) {
    val ctx = LocalContext.current
    val r = vm.preparedReport
    BackHandler { vm.newVideo() }
    Column(Modifier.fillMaxSize().background(UiBg).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = vm::newVideo) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "فيديو جديد", tint = UiMuted) }
            Text("جاهز للنشر", color = UiText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth().background(UiGood.copy(alpha = .12f), RoundedCornerShape(16.dp)).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.CheckCircle, null, tint = UiGood, modifier = Modifier.size(32.dp)); Spacer(Modifier.width(12.dp))
                Column { Text("الفيديو جاهز", color = UiText, fontWeight = FontWeight.Bold); Text(vm.savedTo ?: "", color = UiMuted, fontSize = 12.sp) }
            }
            vm.error?.let { Notice(it, UiWarn) { vm.error = null } }
            r?.video?.let { v ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Stat("الدقة", "${v.width}×${v.height}", Modifier.weight(1f)); Stat("الإطارات", "%.0f / ث".format(v.fps), Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Stat("معدل البت", "%.0f Mbps".format(v.bitrateMbps), Modifier.weight(1f)); Stat("الحجم", "%.0f MB".format(r.sizeBytes / 1048576.0), Modifier.weight(1f))
                }
            }
            OutlinedButton(onClick = openCompare, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)) {
                Icon(Icons.Default.Compare, null, tint = UiText); Spacer(Modifier.width(8.dp)); Text("قارن قبل وبعد", color = UiText)
            }
            Spacer(Modifier.height(4.dp))
            Text("بعد النشر", color = UiText, fontWeight = FontWeight.Bold)
            Text("الصق رابط المنشور وأتحقق إن تيك توك يعرضه بجودته الكاملة.", color = UiMuted, fontSize = 13.sp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(value = vm.link, onValueChange = { vm.link = it }, singleLine = true, modifier = Modifier.weight(1f),
                    placeholder = { Text("رابط المنشور") }, textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr), shape = RoundedCornerShape(14.dp))
                IconButton(onClick = {
                    val cm = ctx.getSystemService(ClipboardManager::class.java)
                    cm.primaryClip?.getItemAt(0)?.text?.toString()?.let { vm.link = it }
                }) { Icon(Icons.Default.ContentPaste, "لصق", tint = UiAccent) }
            }
            OutlinedButton(onClick = vm::verify, enabled = vm.busy == null && vm.link.isNotBlank(), modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp)) {
                if (vm.busy != null && !vm.working) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)) }
                Text("تحقق من الجودة", color = UiAccent)
            }
            vm.results.firstOrNull()?.let { ResultCard(it) }
            TextButton(onClick = openInApp, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("أو الرفع من داخل التطبيق (بدون أصوات تيك توك)", color = UiMuted, fontSize = 12.sp) }
        }
        Column(Modifier.padding(20.dp)) {
            PrimaryButton("انشر في تيك توك عبر Chrome", Icons.Default.OpenInBrowser) {
                val i = Intent(Intent.ACTION_VIEW, Uri.parse(STUDIO_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { ctx.startActivity(Intent(i).setPackage("com.android.chrome")) }.onFailure { runCatching { ctx.startActivity(i) } }
            }
            Text("في Chrome فعّل «موقع سطح المكتب» من ⋮، واختر الملف من التنزيلات ← MKM Frame، وشغّل «تحميلات عالية الجودة».",
                color = UiMuted, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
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
fun HistoryV2(vm: FrameViewModel, close: () -> Unit) {
    val ctx = LocalContext.current
    BackHandler { close() }
    Column(Modifier.fillMaxSize().background(UiBg).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "رجوع", tint = UiMuted) }
            Text("السجل", color = UiText, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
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
            text = { Text("بيحذف المقاطع اللي جهّزها التطبيق من مجلد التنزيلات ← MKM Frame. مقاطعك الأصلية ما تنلمس، والمنشورة في تيك توك تبقى.", color = UiMuted) },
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
