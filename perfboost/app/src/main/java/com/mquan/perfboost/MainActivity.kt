package com.mquan.perfboost

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.view.Display
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private val Bg = Color(0xFF0B0F14)
private val CardBg = Color(0xFF141B24)
private val ChipBg = Color(0xFF1E2836)
private val Accent = Color(0xFF4ADE80)
private val Muted = Color(0xFF8291A6)
private val Danger = Color(0xFFF87171)
private val Warn = Color(0xFFFBBF24)
private val TextMain = Color(0xFFE8EEF6)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Accent,
                    background = Bg,
                    surface = CardBg,
                    onSurface = TextMain
                )
            ) {
                BoostScreen()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BoostScreen() {
    val ctx = LocalContext.current

    var root by remember { mutableStateOf(false) }
    var shizukuOn by remember { mutableStateOf(false) }
    var shizukuOk by remember { mutableStateOf(false) }
    var curHz by remember { mutableStateOf(0f) }
    var modes by remember { mutableStateOf(listOf<Int>()) }
    var selHz by remember { mutableStateOf<Int?>(null) }
    var anim by remember { mutableStateOf(false) }
    var cpuPerf by remember { mutableStateOf(false) }
    var gpuPerf by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var tick by remember { mutableStateOf(0) }
    var rootInfo by remember { mutableStateOf(RootBackend.Info()) }
    var tempTools by remember { mutableStateOf(listOf<String>()) }
    var showTempInfo by remember { mutableStateOf(false) }
    var logs by remember { mutableStateOf(listOf("Sẵn sàng. Chọn cấu hình rồi bấm Boost.")) }

    val scope = rememberCoroutineScope()

    fun addLog(lines: List<String>) {
        logs = (logs + lines).takeLast(80)
    }

    fun run(block: () -> List<String>) {
        if (busy) return
        busy = true
        scope.launch {
            val lines = withContext(Dispatchers.IO) { block() }
            addLog(lines)
            busy = false
            tick++
        }
    }

    // Display modes + current refresh rate
    LaunchedEffect(tick) {
        val dm = ctx.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val d: Display? = dm.getDisplay(Display.DEFAULT_DISPLAY)
        if (d != null) {
            curHz = d.mode?.refreshRate ?: 0f
            modes = d.supportedModes.map { (it.refreshRate + 0.5f).toInt() }.distinct().sorted()
        }
    }

    // Root backend detection (Magisk / KernelSU family / APatch / temp root) + Shizuku state
    LaunchedEffect(tick) {
        val (info, tools) = withContext(Dispatchers.IO) {
            val i = RootBackend.detect(refresh = tick > 0)
            i to RootBackend.findTempTools()
        }
        rootInfo = info
        tempTools = tools
        root = info.su
    }
    LaunchedEffect(Unit) {
        while (true) {
            shizukuOn = withContext(Dispatchers.IO) { Shell.shizukuAlive() }
            shizukuOk = withContext(Dispatchers.IO) { Shell.shizukuGranted() }
            delay(1200)
        }
    }

    val maxHz = modes.lastOrNull() ?: 60
    val hzOptions = (modes.ifEmpty { listOf(60, 90, 120, 144) }).filter { it >= 48 }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // ---------------- header
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Accent.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center
            ) {
                Text("⚡", fontSize = 22.sp)
            }
            Spacer(Modifier.width(12.dp))
            Column {
                Text("PerfBoost", color = TextMain, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(
                    "${Build.MANUFACTURER} ${Build.MODEL} • Android ${Build.VERSION.RELEASE}",
                    color = Muted,
                    fontSize = 11.sp
                )
            }
        }

        // ---------------- status
        Card(
            colors = CardDefaults.cardColors(containerColor = CardBg),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("Root", if (root) rootInfo.name else "Không", root, Modifier.weight(1f))
                    Pill("Shizuku", if (shizukuOk) "Đã cấp" else if (shizukuOn) "Chưa cấp" else "Tắt", shizukuOk, Modifier.weight(1f))
                    Pill("Hz hiện tại", "${curHz.roundToInt()} Hz", curHz > 0f, Modifier.weight(1f))
                }

                if (!shizukuOk) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (shizukuOn) "Shizuku đang chạy — cấp quyền để dùng không cần Root."
                            else "Chưa có Shizuku. Bật Shizuku bằng ADB / Wireless debugging.",
                            color = Muted,
                            fontSize = 11.sp,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        TextButton(
                            onClick = {
                                val ok = Shell.requestShizuku()
                                if (!ok) addLog(listOf("✗ Shizuku chưa chạy — hãy khởi động Shizuku trước"))
                            },
                            enabled = shizukuOn
                        ) {
                            Text("Cấp quyền", color = if (shizukuOn) Accent else Muted, fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        // ---------------- root backend
        RootCard(
            info = rootInfo,
            tempTools = tempTools,
            onGrant = {
                run {
                    val r = RootBackend.requestRootGrant()
                    if (r.code == 0 && r.out.contains("uid=0")) {
                        listOf("✓ Đã cấp quyền root (${r.out.trim().take(60)})")
                    } else {
                        listOf("✗ Chưa có quyền root — " + r.out.lineSequence().firstOrNull().orEmpty().take(80))
                    }
                }
            },
            onRefresh = {
                tick++
                addLog(listOf("• Đang kiểm tra lại root..."))
            },
            onOpen = { pkg ->
                run {
                    val ok = RootBackend.openManager(pkg)
                    listOf(
                        if (ok) "✓ Đã mở ${RootBackend.labelFor(pkg)}"
                        else "✗ Không mở được ${RootBackend.labelFor(pkg)}"
                    )
                }
            },
            onInfo = { showTempInfo = true }
        )

        // ---------------- refresh rate
        Card(
            colors = CardDefaults.cardColors(containerColor = CardBg),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Tần số quét", color = TextMain, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Text("Tối đa ${maxHz} Hz", color = Muted, fontSize = 11.sp)
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FilterChip(
                        selected = selHz == null,
                        onClick = {
                            selHz = null
                            run { BoostEngine.refresh(null, root) }
                        },
                        label = { Text("Auto", fontSize = 12.sp) },
                        colors = chipColors(selHz == null)
                    )
                    hzOptions.forEach { hz ->
                        FilterChip(
                            selected = selHz == hz,
                            onClick = {
                                selHz = hz
                                run { BoostEngine.refresh(hz, root) }
                            },
                            label = { Text("$hz Hz", fontSize = 12.sp) },
                            colors = chipColors(selHz == hz)
                        )
                    }
                }
                Text(
                    "Ghi trực tiếp peak_refresh_rate / min_refresh_rate qua shell (Shizuku hoặc Root).",
                    color = Muted,
                    fontSize = 10.sp
                )
            }
        }

        // ---------------- tweaks
        Card(
            colors = CardDefaults.cardColors(containerColor = CardBg),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(Modifier.padding(14.dp)) {
                Text("Tối ưu", color = TextMain, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Spacer(Modifier.height(4.dp))
                ToggleRow(
                    title = "Animation 0.5x",
                    sub = "Giảm scale animation hệ thống để cảm giác mượt hơn",
                    checked = anim,
                    enabled = !busy,
                    onChange = { on ->
                        anim = on
                        run { BoostEngine.animation(if (on) 0.5f else 1.0f, root) }
                    }
                )
                ToggleRow(
                    title = "CPU performance",
                    sub = if (root) "Đưa tất cả nhân CPU về governor performance + max freq" else "Cần Root (sysfs chỉ ghi được với uid 0)",
                    checked = cpuPerf,
                    enabled = !busy && root,
                    onChange = { on ->
                        cpuPerf = on
                        run { BoostEngine.cpu(on, root) }
                    }
                )
                ToggleRow(
                    title = "GPU performance",
                    sub = if (root) "Đưa GPU về governor performance (Adreno / MediaTek)" else "Cần Root (sysfs chỉ ghi được với uid 0)",
                    checked = gpuPerf,
                    enabled = !busy && root,
                    onChange = { on ->
                        gpuPerf = on
                        run { BoostEngine.gpu(on, root) }
                    }
                )
            }
        }

        // ---------------- actions
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = {
                    val target = selHz ?: maxHz
                    selHz = target
                    anim = true
                    cpuPerf = root
                    gpuPerf = root
                    run {
                        buildList {
                            add("— Boost toàn bộ —")
                            addAll(BoostEngine.refresh(target, root))
                            addAll(BoostEngine.animation(0.5f, root))
                            addAll(BoostEngine.cpu(true, root))
                            addAll(BoostEngine.gpu(true, root))
                            addAll(BoostEngine.cleanup(root))
                        }
                    }
                },
                enabled = !busy && (root || shizukuOk),
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Bg)
            ) {
                Text(if (busy) "Đang chạy..." else "Boost ngay", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }
            OutlinedButton(
                onClick = {
                    selHz = null
                    anim = false
                    cpuPerf = false
                    gpuPerf = false
                    run {
                        buildList {
                            add("— Khôi phục mặc định —")
                            addAll(BoostEngine.refresh(null, root))
                            addAll(BoostEngine.animation(1.0f, root))
                            addAll(BoostEngine.cpu(false, root))
                            addAll(BoostEngine.gpu(false, root))
                        }
                    }
                },
                enabled = !busy && (root || shizukuOk),
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("Khôi phục", fontSize = 14.sp)
            }
        }

        // ---------------- log
        Card(
            colors = CardDefaults.cardColors(containerColor = CardBg),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Nhật ký", color = TextMain, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { logs = emptyList() }) {
                        Text("Xoá", color = Muted, fontSize = 11.sp)
                    }
                }
                Text(
                    logs.joinToString("\n"),
                    color = Color(0xFFB8C4D6),
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }

        Spacer(Modifier.height(8.dp))
    }

    if (showTempInfo) {
        AlertDialog(
            onDismissRequest = { showTempInfo = false },
            containerColor = CardBg,
            title = { Text("Temp root là gì?", color = TextMain, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Temp root (root tạm thời) chỉ có hiệu lực đến lần reboot tiếp theo. Cách bật:\n\n" +
                        "1. Cài manager KernelSU / KernelSU-Next / SukiSU Ultra / APatch + tool temp root (Help Root, GhostLock, DirtyFrag...) hoặc dùng fastboot boot init_boot đã vá KernelSU.\n" +
                        "2. Chạy tool, chọn đúng chuỗi kernel của máy (xem dòng Kernel ở card trên), đợi nó báo xong.\n" +
                        "3. Quay lại PerfBoost → bấm \"Cấp quyền Root\" → cho phép trong hộp thoại manager → bấm Boost.\n\n" +
                        "Sau reboot su sẽ mất: chạy lại tool rồi cấp quyền lại. App không tự chiếm root — nó chỉ dùng su có sẵn và nhắc bạn từng bước.",
                    color = Color(0xFFC7D2E0),
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )
            },
            confirmButton = {
                TextButton(onClick = { showTempInfo = false }) {
                    Text("Đã hiểu", color = Accent)
                }
            }
        )
    }
}

@Composable
private fun chipColors(selected: Boolean) = FilterChipDefaults.filterChipColors(
    containerColor = ChipBg,
    labelColor = Color(0xFFC7D2E0),
    selectedContainerColor = Accent.copy(alpha = 0.18f),
    selectedLabelColor = Accent
)

@Composable
private fun Pill(label: String, value: String, ok: Boolean, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(ChipBg)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(if (ok) Accent else Danger)
        )
        Spacer(Modifier.width(7.dp))
        Column {
            Text(label, color = Muted, fontSize = 10.sp)
            Text(
                value,
                color = TextMain,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    sub: String,
    checked: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) TextMain else Muted, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(sub, color = Muted, fontSize = 10.sp, lineHeight = 14.sp)
        }
        Spacer(Modifier.width(10.dp))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Bg,
                checkedTrackColor = Accent,
                uncheckedThumbColor = Muted,
                uncheckedTrackColor = ChipBg,
                uncheckedBorderColor = Color.Transparent
            )
        )
    }
}

@Composable
private fun RootCard(
    info: RootBackend.Info,
    tempTools: List<String>,
    onGrant: () -> Unit,
    onRefresh: () -> Unit,
    onOpen: (String) -> Unit,
    onInfo: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = CardBg),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Root backend", color = Muted, fontSize = 10.sp)
                    Text(
                        if (info.su) listOf(info.name, info.version).filter { it.isNotBlank() }.joinToString(" · ")
                        else "Chưa có root — dùng Shizuku hoặc bật temp root",
                        color = TextMain,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(8.dp))
                Badge(
                    text = if (!info.su) "Không" else if (info.temporary) "Tạm thời" else "Bền",
                    color = if (!info.su) Danger else if (info.temporary) Warn else Accent
                )
            }

            if (info.kernel.isNotBlank()) {
                Text("Kernel ${info.kernel}", color = Muted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }

            if (!info.su) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = onGrant,
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Bg)
                    ) {
                        Text("Cấp quyền Root", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "Bấm để hiện hộp thoại superuser — chỉ hoạt động khi su / temp root đã được bật",
                        color = Muted,
                        fontSize = 10.sp,
                        lineHeight = 13.sp,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            tempTools.forEach { pkg ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Tool temp root: ${RootBackend.labelFor(pkg)}",
                        color = Color(0xFFC7D2E0),
                        fontSize = 11.sp,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    TextButton(onClick = { onOpen(pkg) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                        Text("Mở", color = Accent, fontSize = 11.sp)
                    }
                }
            }
            if (tempTools.isEmpty() && !info.su) {
                Text(
                    "Chưa thấy tool temp root nào (Help Root, GhostLock...) trên máy.",
                    color = Muted,
                    fontSize = 10.sp
                )
            }

            info.managers.forEach { pkg ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Quản lý: ${RootBackend.labelFor(pkg)}",
                        color = Color(0xFFC7D2E0),
                        fontSize = 11.sp,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    TextButton(onClick = { onOpen(pkg) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                        Text("Mở", color = Accent, fontSize = 11.sp)
                    }
                }
            }

            if (info.temporary) {
                Text(
                    "Temp root chỉ sống đến lần reboot tiếp theo. Sau khi khởi động lại, chạy lại công cụ temp root (Help Root / fastboot boot) rồi mở app để cấp lại quyền.",
                    color = Warn,
                    fontSize = 10.sp,
                    lineHeight = 14.sp
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onInfo, contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp)) {
                    Text("Temp root là gì?", color = Muted, fontSize = 11.sp)
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onRefresh, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                    Text("Kiểm tra lại", color = Accent, fontSize = 11.sp)
                }
            }
        }
    }
}

@Composable
private fun Badge(text: String, color: Color) {
    Text(
        text,
        color = color,
        fontSize = 10.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 8.dp, vertical = 4.dp)
    )
}
