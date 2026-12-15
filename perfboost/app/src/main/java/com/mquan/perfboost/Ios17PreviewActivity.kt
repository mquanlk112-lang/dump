package com.mquan.perfboost

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Full-screen iOS 17 look-alike preview: lock screen (big clock, slide up, fingerprint),
 * home screen (squircle icons of the installed apps, liquid glass dock) and the control
 * centre. ColorOS does not let a normal app replace the real lock screen, control centre or
 * fingerprint animation, so this screen shows them; the wallpaper, live wallpaper, icons and
 * lock screen script are the real parts built by [Ios17].
 */
class Ios17PreviewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { Ios17Preview(onClose = { finish() }) }
    }
}

private enum class Stage { LOCK, HOME, CONTROL }

@Composable
private fun Ios17Preview(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val inter = rememberInter()
    var stage by remember { mutableStateOf(Stage.LOCK) }
    var fp by remember { mutableStateOf(false) }
    var drag by remember { mutableStateOf(0f) }
    var startY by remember { mutableStateOf(0f) }

    val now by produceState(initialValue = Date()) {
        while (true) {
            delay(10_000)
            value = Date()
        }
    }
    val time = remember(now) { SimpleDateFormat("HH:mm", Locale.US).format(now) }
    val date = remember(now) { SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(now) }
    val apps by produceState(initialValue = emptyList<Ios17.AppIcon>()) {
        value = withContext(Dispatchers.IO) { Ios17.launcherIcons(ctx, 132, 16) }
    }

    LaunchedEffect(fp) {
        if (fp) {
            delay(950)
            stage = Stage.HOME
            fp = false
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(stage) {
                if (stage != Stage.LOCK) return@pointerInput
                detectVerticalDragGestures(
                    onDragStart = { startY = it.y },
                    onDragEnd = {
                        if (drag < -150f) {
                            stage = Stage.HOME
                        }
                        drag = 0f
                    },
                    onDragCancel = { drag = 0f }
                ) { _, amount ->
                    drag = (drag + amount).coerceAtMost(0f)
                }
            }
    ) {
        IosBackground(Modifier.fillMaxSize())

        when (stage) {
            Stage.LOCK -> LockScreen(
                time = time, date = date, inter = inter,
                offsetY = drag, fp = fp,
                onFingerprint = { fp = true }
            )

            Stage.HOME -> Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(stage) {
                        detectVerticalDragGestures(
                            onDragStart = { startY = it.y },
                            onDragEnd = {
                                if (startY < 220f && drag > 90f) stage = Stage.CONTROL
                                drag = 0f
                            },
                            onDragCancel = { drag = 0f }
                        ) { _, amount ->
                            drag = (drag + amount).coerceAtLeast(0f)
                        }
                    }
            ) {
                HomeScreen(apps = apps, time = time, inter = inter)
            }

            Stage.CONTROL -> ControlCenter(inter = inter, onClose = { stage = Stage.HOME })
        }

        // close chip
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(10.dp)
                .size(30.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.14f))
                .clickable { onClose() },
            contentAlignment = Alignment.Center
        ) {
            Text("✕", color = Color.White.copy(alpha = 0.9f), fontSize = 13.sp, fontFamily = inter)
        }
    }
}

// ------------------------------------------------------------------ background

private class PreviewBlob(
    val x: Float, val y: Float, val r: Float,
    val color: Color, val phase: Float, val alpha: Float
)

private val PREVIEW_BLOBS = listOf(
    PreviewBlob(0.25f, 0.28f, 0.90f, Color(0xFF2E5BFF), 0.0f, 0.78f),
    PreviewBlob(0.84f, 0.30f, 0.78f, Color(0xFF7B3DFF), 1.7f, 0.66f),
    PreviewBlob(0.70f, 0.72f, 0.72f, Color(0xFFFF4F8B), 3.1f, 0.40f),
    PreviewBlob(0.12f, 0.78f, 0.76f, Color(0xFF1FB6FF), 4.4f, 0.46f),
    PreviewBlob(0.55f, 0.96f, 0.58f, Color(0xFFFF9F6B), 5.2f, 0.24f)
)

@Composable
private fun IosBackground(modifier: Modifier = Modifier) {
    val t by rememberInfiniteTransition(label = "bg").animateFloat(
        initialValue = 0f,
        targetValue = 6.2832f,
        animationSpec = infiniteRepeatable(tween(30000, easing = LinearEasing), RepeatMode.Restart),
        label = "t"
    )
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        drawRect(
            brush = Brush.verticalGradient(
                listOf(Color(0xFF040714), Color(0xFF0B1030), Color(0xFF1A0F3D)),
                startY = 0f, endY = h
            ),
            size = size
        )
        for (b in PREVIEW_BLOBS) {
            val cx = (b.x + 0.05f * sin(t + b.phase)) * w
            val cy = (b.y + 0.04f * cos(t * 0.8f + b.phase)) * h
            val rad = b.r * maxOf(w, h)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        b.color.copy(alpha = b.alpha),
                        b.color.copy(alpha = b.alpha * 0.55f),
                        b.color.copy(alpha = 0f)
                    ),
                    center = Offset(cx, cy),
                    radius = rad
                ),
                radius = rad,
                center = Offset(cx, cy)
            )
        }
    }
}

@Composable
private fun rememberInter(): FontFamily = remember {
    FontFamily(
        Font(R.font.inter_regular, FontWeight.Normal),
        Font(R.font.inter_medium, FontWeight.Medium),
        Font(R.font.inter_semibold, FontWeight.SemiBold),
        Font(R.font.inter_bold, FontWeight.Bold)
    )
}

// ------------------------------------------------------------------ lock screen

@Composable
private fun LockScreen(
    time: String, date: String, inter: FontFamily,
    offsetY: Float, fp: Boolean, onFingerprint: () -> Unit
) {
    Box(
        Modifier
            .fillMaxSize()
            .offset { IntOffset(0, offsetY.roundToInt()) }
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(top = 52.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                date,
                color = Color.White.copy(alpha = 0.92f),
                fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = inter
            )
            Text(
                time,
                color = Color.White,
                fontSize = 96.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = inter,
                letterSpacing = (-3).sp,
                lineHeight = 100.sp
            )
        }

        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(start = 34.dp, end = 34.dp, bottom = 42.dp)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            GlassCircle { Glyph("torch", Color.White, Modifier.size(24.dp)) }
            GlassCircle { Glyph("camera", Color.White, Modifier.size(24.dp)) }
        }

        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 34.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            FingerprintButton(active = fp, onClick = onFingerprint)
            Spacer(Modifier.height(10.dp))
            Text(
                "Vuốt lên hoặc chạm vân tay để mở khóa",
                color = Color.White.copy(alpha = 0.72f),
                fontSize = 12.sp,
                fontFamily = inter
            )
        }
    }
}

@Composable
private fun GlassCircle(content: @Composable () -> Unit) {
    Box(
        Modifier
            .size(52.dp)
            .clip(CircleShape)
            .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.26f), Color.White.copy(alpha = 0.10f))))
            .border(1.dp, Color.White.copy(alpha = 0.30f), CircleShape),
        contentAlignment = Alignment.Center
    ) { content() }
}

@Composable
private fun FingerprintButton(active: Boolean, onClick: () -> Unit) {
    val ring by rememberInfiniteTransition(label = "fp").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1500, easing = LinearEasing), RepeatMode.Restart),
        label = "ring"
    )
    val scale by animateFloatAsState(if (active) 1.1f else 1f, label = "fpScale")
    Box(
        Modifier
            .size(64.dp)
            .scale(scale)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.14f))
            .border(1.dp, Color.White.copy(alpha = 0.30f), CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.size(34.dp)) {
            val c = center
            val r = size.minDimension / 2f
            val sw = 2.2.dp.toPx()
            drawArc(
                Color.White.copy(alpha = 0.92f), -70f, 320f, false,
                topLeft = Offset(c.x - r * 0.62f, c.y - r * 0.82f),
                size = Size(r * 1.24f, r * 1.64f),
                style = Stroke(width = sw, cap = StrokeCap.Round)
            )
            drawArc(
                Color.White.copy(alpha = 0.85f), -60f, 300f, false,
                topLeft = Offset(c.x - r * 0.42f, c.y - r * 0.56f),
                size = Size(r * 0.84f, r * 1.12f),
                style = Stroke(width = sw, cap = StrokeCap.Round)
            )
            drawArc(
                Color.White.copy(alpha = 0.78f), -50f, 280f, false,
                topLeft = Offset(c.x - r * 0.22f, c.y - r * 0.32f),
                size = Size(r * 0.44f, r * 0.64f),
                style = Stroke(width = sw, cap = StrokeCap.Round)
            )
            if (active) {
                drawCircle(
                    color = Color.White.copy(alpha = (1f - ring) * 0.55f),
                    radius = r * (0.75f + ring * 0.9f),
                    style = Stroke(width = 2.dp.toPx())
                )
            }
        }
    }
}

// ------------------------------------------------------------------ home screen

@Composable
private fun HomeScreen(apps: List<Ios17.AppIcon>, time: String, inter: FontFamily) {
    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(top = 6.dp)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 26.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                time,
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = inter
            )
            Spacer(Modifier.weight(1f))
            Glyph("signal", Color.White, Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Glyph("wifi", Color.White, Modifier.size(17.dp))
            Spacer(Modifier.width(6.dp))
            Glyph("battery", Color.White, Modifier.size(25.dp))
        }

        Spacer(Modifier.height(18.dp))

        val rows = apps.take(16).chunked(4)
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            if (rows.isEmpty()) {
                repeat(2) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        repeat(4) {
                            Box(
                                Modifier
                                    .size(58.dp)
                                    .clip(RoundedCornerShape(13.dp))
                                    .background(Color.White.copy(alpha = 0.14f))
                            )
                        }
                    }
                }
            }
            for (row in rows) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    for (a in row) {
                        Column(
                            Modifier.width(74.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Image(
                                bitmap = a.bitmap.asImageBitmap(),
                                contentDescription = null,
                                modifier = Modifier.size(58.dp)
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                a.label,
                                color = Color.White,
                                fontSize = 11.sp,
                                fontFamily = inter,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.weight(1f))

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            repeat(2) { i ->
                Box(
                    Modifier
                        .padding(horizontal = 3.dp)
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = if (i == 0) 0.95f else 0.35f))
                )
            }
        }
        Spacer(Modifier.height(12.dp))

        val dock = apps.take(4)
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .height(88.dp)
                .clip(RoundedCornerShape(34.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = 0.24f), Color.White.copy(alpha = 0.10f))
                    )
                )
                .border(
                    1.dp,
                    Brush.linearGradient(
                        listOf(Color.White.copy(alpha = 0.55f), Color.White.copy(alpha = 0.08f))
                    ),
                    RoundedCornerShape(34.dp)
                )
                .padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (dock.isEmpty()) {
                repeat(4) {
                    Box(
                        Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(Color.White.copy(alpha = 0.16f))
                    )
                }
            }
            for (a in dock) {
                Image(
                    bitmap = a.bitmap.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier.size(56.dp)
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(18.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                Modifier
                    .width(132.dp)
                    .height(5.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color.White.copy(alpha = 0.75f))
            )
        }
        Spacer(Modifier.height(4.dp))
    }
}

// ------------------------------------------------------------------ control centre

@Composable
private fun ControlCenter(inter: FontFamily, onClose: () -> Unit) {
    var wifi by remember { mutableStateOf(true) }
    var bt by remember { mutableStateOf(true) }
    var plane by remember { mutableStateOf(false) }
    var data by remember { mutableStateOf(true) }
    var flash by remember { mutableStateOf(false) }
    var rot by remember { mutableStateOf(false) }
    var bright by remember { mutableStateOf(0.72f) }
    var vol by remember { mutableStateOf(0.45f) }
    var music by remember { mutableStateOf(false) }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.40f))
            .clickable { onClose() }
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(top = 16.dp, bottom = 8.dp)
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(158.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // connectivity
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(28.dp))
                        .background(Color.White.copy(alpha = 0.13f))
                        .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(28.dp))
                        .padding(12.dp)
                ) {
                    Column(
                        Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.SpaceEvenly
                    ) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            CcCircle("plane", plane, Color(Ios17.ORANGE)) { plane = !plane }
                            CcCircle("wifi", wifi, Color(Ios17.BLUE)) { wifi = !wifi }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            CcCircle("bt", bt, Color(Ios17.BLUE)) { bt = !bt }
                            CcCircle("signal", data, Color(Ios17.GREEN)) { data = !data }
                        }
                    }
                }
                // now playing
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(28.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0xFF3A1C71), Color(0xFFD76D77), Color(0xFFFFAF7B))
                            )
                        )
                        .padding(14.dp)
                ) {
                    Column(Modifier.fillMaxSize()) {
                        Text(
                            "Đang phát",
                            color = Color.White.copy(alpha = 0.82f),
                            fontSize = 11.sp,
                            fontFamily = inter
                        )
                        Text(
                            "iOS 17 Mix",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = inter
                        )
                        Spacer(Modifier.weight(1f))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.24f))
                                    .clickable { music = !music },
                                contentAlignment = Alignment.Center
                            ) {
                                Glyph(if (music) "pause" else "play", Color.White, Modifier.size(14.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Glyph("next", Color.White, Modifier.size(16.dp))
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            Row(
                Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CcCircle(
                            "rotate", rot, Color.White.copy(alpha = 0.22f),
                            Modifier.weight(1f).aspectRatio(1f)
                        ) { rot = !rot }
                        CcCircle(
                            "torch", flash, Color(Ios17.BLUE),
                            Modifier.weight(1f).aspectRatio(1f)
                        ) { flash = !flash }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CcTile("timer", "Hẹn giờ", Modifier.weight(1f))
                        CcTile("calc", "Máy tính", Modifier.weight(1f))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CcTile("camera", "Máy ảnh", Modifier.weight(1f))
                        CcTile("record", "Ghi màn hình", Modifier.weight(1f))
                    }
                }
                Row(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CcSlider(bright, { bright = it }, "sun", Modifier.weight(1f).fillMaxHeight())
                    CcSlider(vol, { vol = it }, "speaker", Modifier.weight(1f).fillMaxHeight())
                }
            }

            Spacer(Modifier.height(10.dp))
            Text(
                "Vuốt lên hoặc chạm ra ngoài để đóng",
                color = Color.White.copy(alpha = 0.65f),
                fontSize = 11.sp,
                fontFamily = inter,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun CcCircle(
    glyph: String, on: Boolean, onColor: Color,
    modifier: Modifier = Modifier, onClick: () -> Unit
) {
    Box(
        modifier
            .clip(CircleShape)
            .background(if (on) onColor else Color.White.copy(alpha = 0.16f))
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Glyph(glyph, Color.White, Modifier.size(22.dp))
    }
}

@Composable
private fun CcTile(glyph: String, label: String, modifier: Modifier = Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(22.dp))
            .background(Color.White.copy(alpha = 0.13f))
            .padding(10.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Glyph(glyph, Color.White, Modifier.size(20.dp))
        Spacer(Modifier.height(4.dp))
        Text(label, color = Color.White, fontSize = 10.sp, maxLines = 1)
    }
}

@Composable
private fun CcSlider(value: Float, onChange: (Float) -> Unit, glyph: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(RoundedCornerShape(28.dp))
            .background(Color.White.copy(alpha = 0.14f))
            .pointerInput(Unit) {
                val h = size.height.toFloat().coerceAtLeast(1f)
                detectVerticalDragGestures { change, _ ->
                    onChange((1f - change.position.y / h).coerceIn(0f, 1f))
                }
            }
            .pointerInput(Unit) {
                val h = size.height.toFloat().coerceAtLeast(1f)
                detectTapGestures { off ->
                    onChange((1f - off.y / h).coerceIn(0f, 1f))
                }
            }
    ) {
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(value.coerceIn(0.02f, 1f))
                .background(Color.White.copy(alpha = 0.92f))
        )
        Glyph(
            glyph,
            if (value > 0.5f) Color.Black.copy(alpha = 0.75f) else Color.White,
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 16.dp)
                .size(22.dp)
        )
    }
}

// ------------------------------------------------------------------ glyphs

@Composable
private fun Glyph(kind: String, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val sw = (minOf(w, h) * 0.11f).coerceAtLeast(1.2f)
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (kind) {
            "wifi" -> {
                drawArc(color, -135f, 90f, false, Offset(w * 0.06f, h * 0.10f), Size(w * 0.88f, h * 0.88f), style = stroke)
                drawArc(color, -135f, 90f, false, Offset(w * 0.24f, h * 0.34f), Size(w * 0.52f, h * 0.52f), style = stroke)
                drawCircle(color, radius = w * 0.08f, center = Offset(w * 0.5f, h * 0.86f))
            }
            "bt" -> {
                drawLine(color, Offset(w * 0.5f, h * 0.08f), Offset(w * 0.5f, h * 0.92f), sw, StrokeCap.Round)
                drawLine(color, Offset(w * 0.30f, h * 0.32f), Offset(w * 0.70f, h * 0.50f), sw, StrokeCap.Round)
                drawLine(color, Offset(w * 0.70f, h * 0.50f), Offset(w * 0.30f, h * 0.68f), sw, StrokeCap.Round)
            }
            "plane" -> {
                val p = Path().apply {
                    moveTo(w * 0.08f, h * 0.48f)
                    lineTo(w * 0.92f, h * 0.10f)
                    lineTo(w * 0.62f, h * 0.92f)
                    lineTo(w * 0.48f, h * 0.58f)
                    close()
                }
                drawPath(p, color)
            }
            "signal" -> {
                val base = h * 0.92f
                val xs = floatArrayOf(0.18f, 0.40f, 0.62f, 0.84f)
                val hs = floatArrayOf(0.30f, 0.46f, 0.62f, 0.80f)
                for (i in xs.indices) {
                    drawLine(
                        color,
                        Offset(w * xs[i], base),
                        Offset(w * xs[i], base - h * hs[i]),
                        sw * 1.4f,
                        StrokeCap.Round
                    )
                }
            }
            "battery" -> {
                drawRoundRect(
                    color, Offset(w * 0.04f, h * 0.22f), Size(w * 0.80f, h * 0.56f),
                    CornerRadius(h * 0.16f, h * 0.16f), style = Stroke(width = sw * 0.8f)
                )
                drawRoundRect(
                    color, Offset(w * 0.11f, h * 0.31f), Size(w * 0.56f, h * 0.38f),
                    CornerRadius(h * 0.10f, h * 0.10f)
                )
                drawLine(
                    color, Offset(w * 0.90f, h * 0.40f), Offset(w * 0.90f, h * 0.60f),
                    sw * 1.1f, StrokeCap.Round
                )
            }
            "torch" -> {
                val p = Path().apply {
                    moveTo(w * 0.30f, h * 0.10f)
                    lineTo(w * 0.70f, h * 0.10f)
                    lineTo(w * 0.60f, h * 0.42f)
                    lineTo(w * 0.60f, h * 0.92f)
                    lineTo(w * 0.40f, h * 0.92f)
                    lineTo(w * 0.40f, h * 0.42f)
                    close()
                }
                drawPath(p, color, style = stroke)
            }
            "camera" -> {
                drawRoundRect(
                    color, Offset(w * 0.08f, h * 0.28f), Size(w * 0.84f, h * 0.56f),
                    CornerRadius(h * 0.14f, h * 0.14f), style = stroke
                )
                drawCircle(color, radius = w * 0.14f, center = Offset(w * 0.5f, h * 0.56f), style = stroke)
                drawLine(color, Offset(w * 0.34f, h * 0.16f), Offset(w * 0.46f, h * 0.16f), sw, StrokeCap.Round)
            }
            "sun" -> {
                drawCircle(color, radius = w * 0.20f, center = Offset(w * 0.5f, h * 0.5f), style = stroke)
                for (i in 0 until 8) {
                    val a = Math.toRadians((i * 45).toDouble())
                    val cx = w * 0.5f
                    val cy = h * 0.5f
                    val r1 = w * 0.32f
                    val r2 = w * 0.44f
                    drawLine(
                        color,
                        Offset(cx + (cos(a) * r1).toFloat(), cy + (sin(a) * r1).toFloat()),
                        Offset(cx + (cos(a) * r2).toFloat(), cy + (sin(a) * r2).toFloat()),
                        sw, StrokeCap.Round
                    )
                }
            }
            "speaker" -> {
                val p = Path().apply {
                    moveTo(w * 0.12f, h * 0.38f)
                    lineTo(w * 0.30f, h * 0.38f)
                    lineTo(w * 0.52f, h * 0.18f)
                    lineTo(w * 0.52f, h * 0.82f)
                    lineTo(w * 0.30f, h * 0.62f)
                    lineTo(w * 0.12f, h * 0.62f)
                    close()
                }
                drawPath(p, color)
                drawArc(color, -50f, 100f, false, Offset(w * 0.42f, h * 0.30f), Size(w * 0.36f, h * 0.40f), style = stroke)
            }
            "rotate" -> {
                drawArc(color, -60f, 300f, false, Offset(w * 0.16f, h * 0.16f), Size(w * 0.68f, h * 0.68f), style = stroke)
                drawLine(color, Offset(w * 0.86f, h * 0.28f), Offset(w * 0.86f, h * 0.48f), sw, StrokeCap.Round)
                drawLine(color, Offset(w * 0.72f, h * 0.40f), Offset(w * 0.86f, h * 0.52f), sw, StrokeCap.Round)
            }
            "timer" -> {
                drawCircle(color, radius = w * 0.36f, center = Offset(w * 0.5f, h * 0.56f), style = stroke)
                drawLine(color, Offset(w * 0.5f, h * 0.56f), Offset(w * 0.5f, h * 0.36f), sw, StrokeCap.Round)
                drawLine(color, Offset(w * 0.5f, h * 0.56f), Offset(w * 0.64f, h * 0.64f), sw, StrokeCap.Round)
                drawLine(color, Offset(w * 0.40f, h * 0.10f), Offset(w * 0.60f, h * 0.10f), sw, StrokeCap.Round)
            }
            "calc" -> {
                drawRoundRect(
                    color, Offset(w * 0.18f, h * 0.08f), Size(w * 0.64f, h * 0.84f),
                    CornerRadius(h * 0.12f, h * 0.12f), style = stroke
                )
                for (i in 0 until 2) {
                    for (j in 0 until 2) {
                        drawCircle(
                            color, radius = w * 0.06f,
                            center = Offset(w * (0.36f + i * 0.28f), h * (0.48f + j * 0.22f))
                        )
                    }
                }
            }
            "record" -> {
                drawCircle(color, radius = w * 0.40f, center = Offset(w * 0.5f, h * 0.5f), style = stroke)
                drawCircle(color, radius = w * 0.18f, center = Offset(w * 0.5f, h * 0.5f))
            }
            "play" -> {
                val p = Path().apply {
                    moveTo(w * 0.24f, h * 0.14f)
                    lineTo(w * 0.86f, h * 0.50f)
                    lineTo(w * 0.24f, h * 0.86f)
                    close()
                }
                drawPath(p, color)
            }
            "pause" -> {
                drawRoundRect(color, Offset(w * 0.24f, h * 0.16f), Size(w * 0.18f, h * 0.68f), CornerRadius(sw, sw))
                drawRoundRect(color, Offset(w * 0.58f, h * 0.16f), Size(w * 0.18f, h * 0.68f), CornerRadius(sw, sw))
            }
            "next" -> {
                val p = Path().apply {
                    moveTo(w * 0.14f, h * 0.18f)
                    lineTo(w * 0.66f, h * 0.50f)
                    lineTo(w * 0.14f, h * 0.82f)
                    close()
                }
                drawPath(p, color)
                drawLine(color, Offset(w * 0.80f, h * 0.18f), Offset(w * 0.80f, h * 0.82f), sw * 1.4f, StrokeCap.Round)
            }
        }
    }
}
