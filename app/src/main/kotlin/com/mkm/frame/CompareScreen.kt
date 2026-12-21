package com.mkm.frame

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Same moment from the original and the prepared file, with a split slider and pinch zoom. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CompareScreen(vm: FrameViewModel, close: () -> Unit) {
    BackHandler { close() }
    var split by remember { mutableFloatStateOf(0.5f) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().navigationBarsPadding()) {
        TopAppBar(
            title = { Text(vm.compareTitle, fontSize = 17.sp) },
            navigationIcon = { IconButton(onClick = close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "رجوع") } },
            actions = { TextButton(onClick = { scale = 1f; offset = Offset.Zero }) { Text("إعادة الحجم") } },
        )
        val a = vm.compareBefore; val b = vm.compareAfter
        when {
            vm.compareError != null -> Text(vm.compareError!!, color = Color(0xFFF43F5E), modifier = Modifier.padding(16.dp))
            a == null || b == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) { CircularProgressIndicator(); Spacer(Modifier.height(8.dp)); Text("جاري استخراج نفس اللقطة من الملفين…", color = Color.White) }
            }
            else -> {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Box(
                        Modifier.weight(1f).fillMaxWidth().clipToBounds().pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                scale = (scale * zoom).coerceIn(1f, 8f)
                                offset = if (scale == 1f) Offset.Zero else offset + pan
                            }
                        },
                    ) {
                        val layer = Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y }
                        Image(a.asImageBitmap(), "الأصل", layer, contentScale = ContentScale.Fit)
                        // Prepared frame shown on the right side of the split line.
                        Box(Modifier.fillMaxSize().drawWithContent { clipRect(left = size.width * split) { this@drawWithContent.drawContent() } }) {
                            Image(b.asImageBitmap(), "بعد", layer, contentScale = ContentScale.Fit)
                        }
                        Text("الأصل", color = Color.White, modifier = Modifier.align(Alignment.TopStart).padding(10.dp).background(Color.Black.copy(alpha = .5f)).padding(6.dp))
                        Text(if (vm.compareTitle == "قبل وبعد") "بعد التجهيز" else "بالإعدادات", color = Color.White, modifier = Modifier.align(Alignment.TopEnd).padding(10.dp).background(Color.Black.copy(alpha = .5f)).padding(6.dp))
                    }
                    Slider(value = split, onValueChange = { split = it }, modifier = Modifier.padding(horizontal = 16.dp))
                }
                Text("حرّك الشريط للمقارنة، وكبّر بإصبعين على أي منطقة. ${vm.compareInfo}", color = Color(0xFF94A3B8), fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            }
        }
    }
}
