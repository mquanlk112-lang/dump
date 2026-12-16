package com.mquan.perfboost

import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.view.Display
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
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
import java.io.File
import kotlin.math.roundToInt

private data class UiColors(
    val bg: Color,
    val card: Color,
    val text: Color,
    val sub: Color,
    val accent: Color,
    val chip: Color,
    val divider: Color,
    val danger: Color,
    val warn: Color,
    val trackOff: Color
)

private val LightUi = UiColors(
    bg = Color(0xFFF3F3F3),
    card = Color(0xFFFFFFFF),
    text = Color(0xFF111111),
    sub = Color(0xFF7B7B7B),
    accent = Color(0xFF0381FE),
    chip = Color(0xFFEDEDED),
    divider = Color(0xFFF0F0F0),
    danger = Color(0xFFD93B3B),
    warn = Color(0xFFB26A00),
    trackOff = Color(0xFFD5D5D5)
)

private val DarkUi = UiColors(
    bg = Color(0xFF000000),
    card = Color(0xFF1A1A1A),
    text = Color(0xFFFFFFFF),
    sub = Color(0xFF9C9C9C),
    accent = Color(0xFF4C8DFF),
    chip = Color(0xFF2B2B2B),
    divider = Color(0xFF262626),
    danger = Color(0xFFFF6B6B),
    warn = Color(0xFFFFB84D),
    trackOff = Color(0xFF3D3D3D)
)

private val LocalUi = staticCompositionLocalOf { LightUi }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark = isSystemInDarkTheme()
            val ui = if (dark) DarkUi else LightUi
            val scheme = if (dark) {
                darkColorScheme(
                    primary = ui.accent,
                    background = ui.bg,
                    surface = ui.card,
                    onSurface = ui.text,
                    onBackground = ui.text,
                    surfaceVariant = ui.chip
                )
            } else {
                lightColorScheme(
                    primary = ui.accent,
                    background = ui.bg,
                    surface = ui.card,
                    onSurface = ui.text,
                    onBackground = ui.text,
                    surfaceVariant = ui.chip
                )
            }
            CompositionLocalProvider(LocalUi provides ui) {
                MaterialTheme(colorScheme = scheme) {
                    BoostScreen()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BoostScreen() {
    val ctx = LocalContext.current
    val c = LocalUi.current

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
    var overlays by remember { mutableStateOf(listOf<ThemeEngine.Overlay>()) }
    var installedOverlays by remember { mutableStateOf(setOf<String>()) }
    var miuiThemes by remember { mutableStateOf(listOf<MiuiTheme.Theme>()) }
    var selTheme by remember { mutableStateOf<String?>(null) }
    var wallpaperFor by remember { mutableStateOf<MiuiTheme.Theme?>(null) }
    var oppoThemes by remember { mutableStateOf(listOf<OppoTheme.Theme>()) }
    var selOppo by remember { mutableStateOf<String?>(null) }
    var oppoWallpaperFor by remember { mutableStateOf<OppoTheme.Theme?>(null) }
    var showTempInfo by remember { mutableStateOf(false) }
    var showThemeStoreReset by remember { mutableStateOf(false) }
    var logs by remember { mutableStateOf(listOf("Sẵn sàng. Chọn cấu hình rồi bấm Boost.")) }

    val scope = rememberCoroutineScope()

    val themePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !busy) {
            busy = true
            scope.launch {
                val (lines, themes, oppo) = withContext(Dispatchers.IO) {
                    val l = ThemeEngine.importAny(ctx, uri)
                    Triple(l, MiuiTheme.loadAll(ctx), OppoTheme.loadAll(ctx))
                }
                logs = (logs + lines).takeLast(80)
                miuiThemes = themes
                oppoThemes = oppo
                if (themes.isNotEmpty() && themes.none { it.localId == selTheme }) selTheme = themes.first().localId
                if (oppo.isNotEmpty()) selOppo = oppo.first().id
                busy = false
                tick++
            }
        }
    }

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
        overlays = withContext(Dispatchers.IO) { ThemeEngine.listOverlays() }
        installedOverlays = ThemeEngine.installedByApp(ctx)
        miuiThemes = withContext(Dispatchers.IO) { MiuiTheme.loadAll(ctx) }
        oppoThemes = withContext(Dispatchers.IO) { OppoTheme.loadAll(ctx) }
        if (oppoThemes.isNotEmpty() && oppoThemes.none { it.id == selOppo }) selOppo = oppoThemes.first().id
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
            .background(c.bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 18.dp, bottom = 24.dp)
    ) {
        // ---------------- title
        Text("PerfBoost", color = c.text, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Text(
            "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}",
            color = c.sub,
            fontSize = 13.sp
        )

        // ---------------- status
        Section("Trạng thái") {
            Card(
                colors = CardDefaults.cardColors(containerColor = c.card),
                shape = RoundedCornerShape(26.dp)
            ) {
                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    InfoRow(
                        "Root",
                        if (root) rootInfo.name + (if (rootInfo.temporary) " (tạm thời)" else "") else "Không"
                    )
                    RowDivider()
                    InfoRow(
                        "Shizuku",
                        if (shizukuOk) "Đã cấp quyền" else if (shizukuOn) "Chưa cấp quyền" else "Tắt"
                    )
                    RowDivider()
                    InfoRow("Tần số quét", "${curHz.roundToInt()} Hz")

                    if (!shizukuOk) {
                        RowDivider()
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                if (shizukuOn) "Shizuku đang chạy, chưa được cấp quyền."
                                else "Chưa có Shizuku. Bật bằng ADB hoặc Wireless debugging.",
                                color = c.sub,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = {
                                    val ok = Shell.requestShizuku()
                                    if (!ok) addLog(listOf("✗ Shizuku chưa chạy — hãy khởi động Shizuku trước"))
                                },
                                enabled = shizukuOn
                            ) {
                                Text("Cấp quyền", color = if (shizukuOn) c.accent else c.sub, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
        }

        // ---------------- root backend
        Section("Root") {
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
        }

        // ---------------- refresh rate
        Section("Tần số quét") {
            Card(
                colors = CardDefaults.cardColors(containerColor = c.card),
                shape = RoundedCornerShape(26.dp)
            ) {
                Column(Modifier.fillMaxWidth().padding(18.dp)) {
                    Text("Tối đa ${maxHz} Hz", color = c.sub, fontSize = 12.sp)
                    Spacer(Modifier.height(12.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        HzChip("Auto", selHz == null) {
                            selHz = null
                            run { BoostEngine.refresh(null, root) }
                        }
                        hzOptions.forEach { hz ->
                            HzChip("$hz Hz", selHz == hz) {
                                selHz = hz
                                run { BoostEngine.refresh(hz, root) }
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Ghi trực tiếp peak_refresh_rate / min_refresh_rate qua shell (Shizuku hoặc Root).",
                        color = c.sub,
                        fontSize = 12.sp,
                        lineHeight = 16.sp
                    )
                }
            }
        }

        // ---------------- tweaks
        Section("Tối ưu") {
            Card(
                colors = CardDefaults.cardColors(containerColor = c.card),
                shape = RoundedCornerShape(26.dp)
            ) {
                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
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
                    RowDivider()
                    ToggleRow(
                        title = "CPU performance",
                        sub = if (root) "Đưa tất cả nhân CPU về governor performance + max freq"
                        else "Cần Root (sysfs chỉ ghi được với uid 0)",
                        checked = cpuPerf,
                        enabled = !busy && root,
                        onChange = { on ->
                            cpuPerf = on
                            run { BoostEngine.cpu(on, root) }
                        }
                    )
                    RowDivider()
                    ToggleRow(
                        title = "GPU performance",
                        sub = if (root) "Đưa GPU về governor performance (Adreno / MediaTek)"
                        else "Cần Root (sysfs chỉ ghi được với uid 0)",
                        checked = gpuPerf,
                        enabled = !busy && root,
                        onChange = { on ->
                            gpuPerf = on
                            run { BoostEngine.gpu(on, root) }
                        }
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))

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
                modifier = Modifier.weight(1f).height(50.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = Color.White)
            ) {
                Text(if (busy) "Đang chạy..." else "Boost ngay", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            }
            Button(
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
                modifier = Modifier.weight(1f).height(50.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = c.chip, contentColor = c.text)
            ) {
                Text("Khôi phục", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            }
        }

        // ---------------- iOS 17 theme
        Section("iOS 17") {
            Ios17Card(
                busy = busy,
                root = root,
                onPreview = { ctx.startActivity(Intent(ctx, Ios17PreviewActivity::class.java)) },
                onBuild = { run { Ios17.buildTheme(ctx) } },
                onWallDark = { run { Ios17.applyWallpaper(ctx, true) } },
                onWallLight = { run { Ios17.applyWallpaper(ctx, false) } },
                onLive = { run { LiveWallpaper.setIos(ctx) } },
                onFont = { run { FontEngine.applyIos(ctx) } }
            )
        }

        // ---------------- Theme Store repair
        Section("Sửa Theme Store") {
            Card(
                colors = CardDefaults.cardColors(containerColor = c.card),
                shape = RoundedCornerShape(26.dp)
            ) {
                Column(Modifier.fillMaxWidth().padding(18.dp)) {
                    Text(
                        "Bản 2.2.3 sửa tận gốc hộp thoại \"unofficial source\": bản Theme Store cài ngoài v17 chỉ có base.apk, " +
                            "thiếu split động. PerfBoost cài đè bản factory đầy đủ cùng gói/chữ ký trong ROM, gỡ bản cập nhật hệ thống, " +
                            "rồi xóa dữ liệu Theme Store. App hệ thống com.oplus.themestore chỉ xóa được khi có Root; " +
                            "Shizuku sẽ báo rõ phần bỏ qua, không giả thành công.",
                        color = c.sub,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = { showThemeStoreReset = true },
                        enabled = !busy && (root || shizukuOk),
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = Color.White)
                    ) {
                        Text("Khôi phục Theme Store", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Lưu ý: thao tác thay APK Theme Store cài ngoài bằng bản factory trong ROM, đăng xuất và xóa theme đã tải. " +
                            "Không xóa ảnh, tin nhắn hay dữ liệu ứng dụng khác; file trong Download/PerfBoost được giữ lại. " +
                            "Nếu Shizuku không xóa được dữ liệu app hệ thống, log sẽ ghi rõ là bỏ qua — không báo đã reset xong.",
                        color = c.sub,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
            }
        }

        // ---------------- theme (RRO overlays)
        Section("Theme") {
            Card(
                colors = CardDefaults.cardColors(containerColor = c.card),
                shape = RoundedCornerShape(26.dp)
            ) {
                Column(Modifier.fillMaxWidth().padding(18.dp)) {
                    Text(
                        "Cài theme dạng file .apk (RRO overlay) hoặc .zip chứa nhiều overlay qua Shizuku — chạy trên ColorOS/OPPO, không cần root.",
                        color = c.sub,
                        fontSize = 12.sp,
                        lineHeight = 16.sp
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = { themePicker.launch(arrayOf("*/*")) },
                            enabled = !busy && (root || shizukuOk),
                            modifier = Modifier.weight(1f).height(46.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = Color.White)
                        ) {
                            Text("Chọn file theme", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        }
                        if (installedOverlays.isNotEmpty()) {
                            Button(
                                onClick = { run { ThemeEngine.uninstallAllInstalled(ctx) } },
                                enabled = !busy,
                                modifier = Modifier.height(46.dp),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = c.chip, contentColor = c.text)
                            ) {
                                Text("Gỡ đã cài", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }

                    if (overlays.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        overlays.forEach { ov ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        ov.pkg,
                                        color = c.text,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(if (ov.enabled) "Đang bật" else "Đang tắt", color = c.sub, fontSize = 11.sp)
                                }
                                Spacer(Modifier.width(10.dp))
                                Switch(
                                    checked = ov.enabled,
                                    onCheckedChange = { on ->
                                        run { listOf(ThemeEngine.setEnabled(ov.pkg, on)) }
                                    },
                                    enabled = !busy,
                                    colors = oneUiSwitchColors(c)
                                )
                            }
                        }
                    } else {
                        Spacer(Modifier.height(10.dp))
                        Text("Chưa có overlay nào của người dùng được cài.", color = c.sub, fontSize = 12.sp)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            OppoThemeCard(
                themes = oppoThemes,
                selected = selOppo,
                busy = busy,
                root = root,
                onPick = { themePicker.launch(arrayOf("*/*")) },
                onSelect = { selOppo = it },
                onApplyTheme = { t -> run { OppoTheme.openInThemeStore(ctx, t) } },
                onApplyNow = { t ->
                    run {
                        // root first (can unfreeze ColorOS's applyTheme cgroup), Shizuku as fallback
                        OppoTheme.applyFull(ctx, t, asRoot = Shell.rootAvailable())
                    }
                },
                canApply = root || shizukuOk,
                onWallpaper = { oppoWallpaperFor = it },
                onApplyFont = { t -> run { FontEngine.apply(ctx, t.title, File(t.font!!)) } },
                onExportIcons = { t -> run { listOf(OppoTheme.exportIcons(ctx, t)) } }
            )
            Spacer(Modifier.height(10.dp))
            MiuiThemeCard(
                themes = miuiThemes,
                selected = selTheme,
                busy = busy,
                root = root,
                onPick = { themePicker.launch(arrayOf("*/*")) },
                onSelect = { selTheme = it },
                onWallpaper = { wallpaperFor = it },
                onApplyFont = { t -> run { FontEngine.apply(ctx, t.title, File(t.font!!)) } },
                onExportIcons = { t -> run { listOf(MiuiTheme.exportIcons(ctx, t)) } }
            )
        }

        // ---------------- log
        Section("Nhật ký") {
            Card(
                colors = CardDefaults.cardColors(containerColor = c.card),
                shape = RoundedCornerShape(26.dp)
            ) {
                Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 10.dp, top = 6.dp, bottom = 16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { logs = emptyList() }) {
                            Text("Xoá", color = c.sub, fontSize = 13.sp)
                        }
                    }
                    Text(
                        if (logs.isEmpty()) "Chưa có log." else logs.joinToString("\n"),
                        color = if (logs.isEmpty()) c.sub else c.text,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(end = 8.dp)
                    )
                }
            }
        }
    }

    if (showTempInfo) {
        AlertDialog(
            onDismissRequest = { showTempInfo = false },
            containerColor = c.card,
            shape = RoundedCornerShape(26.dp),
            title = { Text("Temp root là gì?", color = c.text, fontSize = 18.sp, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Temp root (root tạm thời) chỉ có hiệu lực đến lần reboot tiếp theo. Cách bật:\n\n" +
                        "1. Cài manager KernelSU / KernelSU-Next / SukiSU Ultra / APatch + tool temp root (Help Root, GhostLock, DirtyFrag...) hoặc dùng fastboot boot init_boot đã vá KernelSU.\n" +
                        "2. Chạy tool, chọn đúng chuỗi kernel của máy (xem dòng Kernel ở card trên), đợi nó báo xong.\n" +
                        "3. Quay lại PerfBoost → bấm \"Cấp quyền Root\" → cho phép trong hộp thoại manager → bấm Boost.\n\n" +
                        "Sau reboot su sẽ mất: chạy lại tool rồi cấp quyền lại. App không tự chiếm root — nó chỉ dùng su có sẵn và nhắc bạn từng bước.",
                    color = c.sub,
                    fontSize = 14.sp,
                    lineHeight = 20.sp
                )
            },
            confirmButton = {
                TextButton(onClick = { showTempInfo = false }) {
                    Text("Đã hiểu", color = c.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }

    if (showThemeStoreReset) {
        AlertDialog(
            onDismissRequest = { showThemeStoreReset = false },
            containerColor = c.card,
            shape = RoundedCornerShape(26.dp),
            title = {
                Text("Khôi phục Theme Store?", color = c.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            },
            text = {
                Text(
                    "PerfBoost sẽ kiểm tra tất cả gói Theme Store trên máy và khôi phục như mới xóa sạch dữ liệu:\n\n" +
                        "• Nếu Theme Store cài ngoài trong /data thiếu split động (gây hộp thoại \"unofficial source\"), app cài đè bản factory đầy đủ cùng gói/chữ ký trong ROM — không cần gỡ bảo vệ.\n" +
                        "• Nếu ROM có Theme Store hệ thống khác và không có bản factory cùng gói, app gỡ bản cài ngoài khi có quyền.\n" +
                        "• Nếu Theme Store hệ thống bị cài đè bản cập nhật, app gỡ riêng bản cập nhật để quay về APK gốc.\n" +
                        "• Xóa dữ liệu và cache của các Theme Store không phải hệ thống ở mọi user, reset appops. Với app hệ thống (com.oplus.themestore), Shizuku bị ColorOS chặn nên chỉ Root mới xóa được — app sẽ ghi rõ là bỏ qua.\n" +
                        "• Mở lại Theme Store như lần đầu.\n\n" +
                        "Bạn sẽ mất phiên đăng nhập, cài đặt và theme đã tải trong Theme Store. Ảnh, tin nhắn, " +
                        "dữ liệu game, ứng dụng khác và file trong Download/PerfBoost không bị xóa.",
                    color = c.sub,
                    fontSize = 14.sp,
                    lineHeight = 20.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showThemeStoreReset = false
                        run { ThemeStoreRepair.reset(asRoot = Shell.rootAvailable(), context = ctx).logLines() }
                    }
                ) {
                    Text("Xác nhận sửa", color = c.danger, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showThemeStoreReset = false }) {
                    Text("Hủy", color = c.sub, fontSize = 14.sp)
                }
            }
        )
    }

    wallpaperFor?.let { theme ->
        WallpaperDialog(
            home = theme.wallpaper,
            lock = null,
            liveDay = theme.liveDay,
            onDismiss = { wallpaperFor = null },
            onLive = { run { LiveWallpaper.set(ctx, theme) } },
            onSet = { file, target -> run { MiuiTheme.setWallpaper(ctx, file, target) } },
            onPicker = { file -> run { listOf(MiuiTheme.openWallpaperPicker(ctx, file)) } }
        )
    }
    oppoWallpaperFor?.let { theme ->
        WallpaperDialog(
            home = theme.wallpaper,
            lock = theme.lockWallpaper,
            liveDay = null,
            onDismiss = { oppoWallpaperFor = null },
            onLive = null,
            onSet = { file, target -> run { Wallpapers.setWallpaper(ctx, file, target) } },
            onPicker = { file -> run { listOf(Wallpapers.openWallpaperPicker(ctx, file)) } }
        )
    }
}

@Composable
private fun WallpaperDialog(
    home: String?,
    lock: String?,
    liveDay: String?,
    onDismiss: () -> Unit,
    onLive: (() -> Unit)?,
    onSet: (File, Int) -> Unit,
    onPicker: (File) -> Unit
) {
    val c = LocalUi.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.card,
        shape = RoundedCornerShape(26.dp),
        title = { Text("Đặt hình nền", color = c.text, fontSize = 18.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                if (liveDay != null && onLive != null) {
                    TextButton(onClick = {
                        onDismiss()
                        onLive()
                    }) {
                        Text("Hình nền động (day/night + dock như gốc)", color = c.accent, fontSize = 15.sp)
                    }
                }
                if (home != null) {
                    TextButton(onClick = {
                        onDismiss()
                        onSet(File(home), 1)
                    }) {
                        Text("Màn hình chính", color = c.accent, fontSize = 15.sp)
                    }
                }
                if (lock != null) {
                    TextButton(onClick = {
                        onDismiss()
                        onSet(File(lock), 2)
                    }) {
                        Text("Màn hình khóa", color = c.accent, fontSize = 15.sp)
                    }
                }
                if (home != null) {
                    TextButton(onClick = {
                        onDismiss()
                        onSet(File(home), 0)
                    }) {
                        Text("Cả hai", color = c.accent, fontSize = 15.sp)
                    }
                }
                Text(
                    "Hình nền động cần ColorOS cho chọn WallpaperService của app (nếu không thấy, mở Cài đặt > Hình nền > Hình nền động > PerfBoost). ColorOS có ROM chặn đặt màn hình khóa trực tiếp — khi đó dùng dòng dưới.",
                    color = c.sub,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
                if (home != null) {
                    TextButton(onClick = {
                        onDismiss()
                        onPicker(File(home))
                    }) {
                        Text("Mở trình đặt hình nền của máy", color = c.accent, fontSize = 15.sp)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Hủy", color = c.sub, fontSize = 14.sp)
            }
        }
    )
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    val c = LocalUi.current
    Column(Modifier.padding(top = 18.dp)) {
        Text(
            title,
            color = c.sub,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(start = 8.dp)
        )
        Spacer(Modifier.height(6.dp))
        content()
    }
}

@Composable
private fun RowDivider() {
    val c = LocalUi.current
    HorizontalDivider(
        modifier = Modifier.padding(start = 18.dp, end = 18.dp),
        thickness = 1.dp,
        color = c.divider
    )
}

@Composable
private fun InfoRow(label: String, value: String) {
    val c = LocalUi.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = c.text, fontSize = 15.sp, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(12.dp))
        Text(
            value,
            color = c.sub,
            fontSize = 15.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun HzChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val c = LocalUi.current
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = if (selected) c.accent else c.chip
    ) {
        Box(
            modifier = Modifier.height(40.dp).padding(horizontal = 18.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text,
                color = if (selected) Color.White else c.text,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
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
    val c = LocalUi.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 18.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = if (enabled) c.text else c.sub,
                fontSize = 15.sp,
                fontWeight = FontWeight.Normal
            )
            Spacer(Modifier.height(2.dp))
            Text(sub, color = c.sub, fontSize = 12.sp, lineHeight = 16.sp)
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            enabled = enabled,
            colors = oneUiSwitchColors(c)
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
    val c = LocalUi.current
    Card(
        colors = CardDefaults.cardColors(containerColor = c.card),
        shape = RoundedCornerShape(26.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (info.su) info.name else "Chưa có root",
                        color = c.text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        when {
                            !info.su -> "Shizuku đủ cho Hz và Animation; CPU/GPU cần root"
                            info.version.isNotBlank() -> info.version
                            else -> "Đã có quyền root"
                        },
                        color = c.sub,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(10.dp))
                Badge(
                    text = if (!info.su) "Không" else if (info.temporary) "Tạm thời" else "Bền",
                    color = if (!info.su) c.danger else if (info.temporary) c.warn else c.accent
                )
            }

            if (info.kernel.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "Kernel ${info.kernel}",
                    color = c.sub,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (!info.su) {
                Spacer(Modifier.height(14.dp))
                Button(
                    onClick = onGrant,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = Color.White)
                ) {
                    Text("Cấp quyền Root", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Chỉ hoạt động khi su / temp root đã được bật (Help Root, fastboot boot...).",
                    color = c.sub,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }

            info.managers.forEach { pkg ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Quản lý: ${RootBackend.labelFor(pkg)}",
                        color = c.text,
                        fontSize = 14.sp,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    TextButton(onClick = { onOpen(pkg) }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Text("Mở", color = c.accent, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }

            tempTools.forEach { pkg ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Tool temp root: ${RootBackend.labelFor(pkg)}",
                        color = c.text,
                        fontSize = 14.sp,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    TextButton(onClick = { onOpen(pkg) }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Text("Mở", color = c.accent, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
            if (tempTools.isEmpty() && !info.su) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "Chưa thấy tool temp root nào (Help Root, GhostLock...) trên máy.",
                    color = c.sub,
                    fontSize = 12.sp
                )
            }

            if (info.temporary) {
                Spacer(Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(c.warn.copy(alpha = 0.12f))
                        .padding(12.dp)
                ) {
                    Text(
                        "Temp root chỉ sống đến lần reboot tiếp theo. Sau khi khởi động lại, chạy lại công cụ temp root rồi mở app để cấp lại quyền.",
                        color = c.warn,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = onInfo,
                    contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp)
                ) {
                    Text("Temp root là gì?", color = c.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = onRefresh,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                ) {
                    Text("Kiểm tra lại", color = c.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
private fun oneUiSwitchColors(c: UiColors) = SwitchDefaults.colors(
    checkedThumbColor = Color.White,
    checkedTrackColor = c.accent,
    checkedBorderColor = Color.Transparent,
    uncheckedThumbColor = Color.White,
    uncheckedTrackColor = c.trackOff,
    uncheckedBorderColor = Color.Transparent
)

@Composable
private fun Badge(text: String, color: Color) {
    Text(
        text,
        color = color,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 8.dp, vertical = 4.dp)
    )
}

@Composable
private fun Ios17Card(
    busy: Boolean,
    root: Boolean,
    onPreview: () -> Unit,
    onBuild: () -> Unit,
    onWallDark: () -> Unit,
    onWallLight: () -> Unit,
    onLive: () -> Unit,
    onFont: () -> Unit
) {
    val c = LocalUi.current
    Card(
        colors = CardDefaults.cardColors(containerColor = c.card),
        shape = RoundedCornerShape(26.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(18.dp)) {
            Text(
                "Theme iOS 17 cho ColorOS: hình nền gradient iOS 17 (tĩnh và động), theme .theme có khóa màn hình " +
                    "kiểu iOS 17 (đồng hồ lớn, ngày, vuốt lên mở khóa), icon squircle cho app đã cài, font Inter " +
                    "(bản mã nguồn mở thay cho SF Pro). ColorOS không cho app thường thay khóa màn hình / trung tâm " +
                    "điều khiển / vân tay hệ thống — bấm \"Xem trước\" để xem bản mô phỏng đầy đủ.",
                color = c.sub,
                fontSize = 12.sp,
                lineHeight = 16.sp
            )
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = onPreview,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = Color.White)
            ) {
                Text("Xem trước iOS 17 (khóa · trung tâm điều khiển · vân tay)", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = onBuild,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = c.chip, contentColor = c.text)
            ) {
                Text("Tạo theme iOS 17 (.theme)", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onWallDark,
                    enabled = !busy,
                    modifier = Modifier.weight(1f).height(42.dp),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.chip, contentColor = c.text)
                ) {
                    Text("Hình nền tối", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
                Button(
                    onClick = onWallLight,
                    enabled = !busy,
                    modifier = Modifier.weight(1f).height(42.dp),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.chip, contentColor = c.text)
                ) {
                    Text("Hình nền sáng", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onLive,
                    enabled = !busy,
                    modifier = Modifier.weight(1f).height(42.dp),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.chip, contentColor = c.text)
                ) {
                    Text("Hình nền động", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
                Button(
                    onClick = onFont,
                    enabled = !busy,
                    modifier = Modifier.weight(1f).height(42.dp),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.chip, contentColor = c.text)
                ) {
                    Text(
                        if (root) "Font iOS (Root)" else "Font iOS (cần Root)",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Sau khi tạo theme: dùng thẻ Theme OPPO bên dưới → \"Áp dụng ngay\" (Root/Shizuku) hoặc \"Mở Theme Store\" → Dùng thử / Áp dụng.",
                color = c.sub,
                fontSize = 11.sp,
                lineHeight = 15.sp
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OppoThemeCard(
    themes: List<OppoTheme.Theme>,
    selected: String?,
    busy: Boolean,
    root: Boolean,
    onPick: () -> Unit,
    onSelect: (String) -> Unit,
    onApplyTheme: (OppoTheme.Theme) -> Unit,
    onApplyNow: (OppoTheme.Theme) -> Unit,
    canApply: Boolean,
    onWallpaper: (OppoTheme.Theme) -> Unit,
    onApplyFont: (OppoTheme.Theme) -> Unit,
    onExportIcons: (OppoTheme.Theme) -> Unit
) {
    val c = LocalUi.current
    Card(
        colors = CardDefaults.cardColors(containerColor = c.card),
        shape = RoundedCornerShape(26.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(18.dp)) {
            Text(
                "Theme OPPO (.theme) làm riêng cho ColorOS — hoặc file .mtz của Xiaomi: app tự chuyển " +
                    "sang .theme OPPO (hình nền, khóa màn hình, icon, ảnh xem trước). " +
                    "\"Áp dụng ngay\" sửa themeInfo cho khớp máy (EditorVersion, UUID mới, khai báo đủ module) " +
                    "rồi gửi thẳng cho ThemeApplyService của Theme Store, sau đó đặt nốt hình nền khóa. " +
                    "ColorOS chỉ cho Root gọi thẳng service đó — Shizuku (shell) thiếu quyền hệ thống " +
                    "OPPO_COMPONENT_SAFE nên app sẽ tự mở file bằng Theme Store để mày bấm Áp dụng.",
                color = c.sub,
                fontSize = 12.sp,
                lineHeight = 16.sp
            )
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = onPick,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = c.chip, contentColor = c.text)
            ) {
                Text("Chọn file .theme / .mtz", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }

            if (themes.isEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text("Chưa nhập theme OPPO nào.", color = c.sub, fontSize = 12.sp)
                return@Column
            }

            Spacer(Modifier.height(12.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                themes.forEach { t ->
                    HzChip(t.title, t.id == selected) { onSelect(t.id) }
                }
            }

            val theme = themes.firstOrNull { it.id == selected } ?: themes.first()
            Spacer(Modifier.height(14.dp))
            Text(
                theme.title,
                color = c.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                listOf(
                    theme.author,
                    theme.version.takeIf { it.isNotBlank() }?.let { "v$it" },
                    theme.source
                ).filter { !it.isNullOrBlank() }.joinToString(" · "),
                color = c.sub,
                fontSize = 11.sp
            )

            if (theme.previews.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    theme.previews.take(3).forEach { p ->
                        ThemeThumb(p, Modifier.width(78.dp).height(158.dp))
                    }
                }
            }

            if (theme.desc.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    theme.desc,
                    color = c.sub,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    maxLines = 5,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.height(10.dp))
            Text(
                "Có trong theme: " + theme.components.take(10).joinToString(", ") { codeLabel(it) } +
                    if (theme.components.size > 10) "…" else "",
                color = c.sub,
                fontSize = 11.sp,
                lineHeight = 15.sp
            )
            if (theme.resolutions.isNotEmpty()) {
                Text(
                    "Độ phân giải: " + theme.resolutions.joinToString(", "),
                    color = c.sub,
                    fontSize = 11.sp
                )
            }

            Spacer(Modifier.height(12.dp))
            if (canApply) {
                Button(
                    onClick = { onApplyNow(theme) },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().height(44.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = Color.White)
                ) {
                    Text(
                        if (root) "Áp dụng ngay (Root)" else "Áp dụng ngay (Shizuku → mở Theme Store)",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
                Spacer(Modifier.height(8.dp))
            }
            Button(
                onClick = { onApplyTheme(theme) },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().height(44.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = c.chip, contentColor = c.text)
            ) {
                Text("Mở Theme Store (áp dụng cả theme)", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }

            if (theme.wallpaper != null || theme.lockWallpaper != null || theme.font != null || theme.icons != null) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (theme.wallpaper != null || theme.lockWallpaper != null) {
                        Button(
                            onClick = { onWallpaper(theme) },
                            enabled = !busy,
                            modifier = Modifier.weight(1f).height(42.dp),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = c.chip, contentColor = c.text)
                        ) {
                            Text("Hình nền", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (theme.font != null) {
                        Button(
                            onClick = { onApplyFont(theme) },
                            enabled = !busy,
                            modifier = Modifier.weight(1f).height(42.dp),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = c.chip, contentColor = c.text)
                        ) {
                            Text(if (root) "Áp dụng font" else "Lưu font", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (theme.icons != null) {
                        Button(
                            onClick = { onExportIcons(theme) },
                            enabled = !busy,
                            modifier = Modifier.weight(1f).height(42.dp),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = c.chip, contentColor = c.text)
                        ) {
                            Text("Lưu icon", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MiuiThemeCard(
    themes: List<MiuiTheme.Theme>,
    selected: String?,
    busy: Boolean,
    root: Boolean,
    onPick: () -> Unit,
    onSelect: (String) -> Unit,
    onWallpaper: (MiuiTheme.Theme) -> Unit,
    onApplyFont: (MiuiTheme.Theme) -> Unit,
    onExportIcons: (MiuiTheme.Theme) -> Unit
) {
    val c = LocalUi.current
    Card(
        colors = CardDefaults.cardColors(containerColor = c.card),
        shape = RoundedCornerShape(26.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(18.dp)) {
            Text(
                "Theme Xiaomi/HyperOS: file .mtz hoặc bản sao lưu Theme Manager (.zip/.bak). " +
                    "Trên ColorOS dùng được: hình nền (đặt trực tiếp hoặc qua trình đặt hình nền của máy), " +
                    "hình nền động (day/night + dock kính mờ chạy bằng WallpaperService của app), " +
                    "font (cần root — app tạo module Magisk/KernelSU), icon pack (xuất .zip). " +
                    "Khóa màn hình MAML, status bar, widget chỉ chạy trên HyperOS.",
                color = c.sub,
                fontSize = 12.sp,
                lineHeight = 16.sp
            )
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = onPick,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = c.chip, contentColor = c.text)
            ) {
                Text("Chọn file .mtz / backup Xiaomi", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }

            if (themes.isEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text("Chưa nhập theme Xiaomi nào.", color = c.sub, fontSize = 12.sp)
                return@Column
            }

            Spacer(Modifier.height(12.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                themes.forEach { t ->
                    HzChip(t.title, t.localId == selected) { onSelect(t.localId) }
                }
            }

            val theme = themes.firstOrNull { it.localId == selected } ?: themes.first()
            Spacer(Modifier.height(14.dp))
            Text(
                theme.title,
                color = c.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                listOf(theme.author, theme.source).filter { it.isNotBlank() }.joinToString(" · "),
                color = c.sub,
                fontSize = 11.sp
            )

            if (theme.previews.isNotEmpty()) {
                val picks = buildList {
                    listOf("lockscreen", "launcher", "icons").forEach { key ->
                        theme.previews.firstOrNull { it.contains(key, true) }?.let { add(it) }
                    }
                    theme.previews.forEach { if (size < 3 && it !in this) add(it) }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    picks.take(3).forEach { p ->
                        ThemeThumb(p, Modifier.width(78.dp).height(158.dp))
                    }
                }
            }

            if (theme.desc.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    theme.desc,
                    color = c.sub,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    maxLines = 5,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.height(10.dp))
            Text(
                "Có trong theme: " + theme.codes.take(10).joinToString(", ") { codeLabel(it) },
                color = c.sub,
                fontSize = 11.sp,
                lineHeight = 15.sp
            )

            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (theme.wallpaper != null) {
                    Button(
                        onClick = { onWallpaper(theme) },
                        enabled = !busy,
                        modifier = Modifier.weight(1f).height(42.dp),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = Color.White)
                    ) {
                        Text("Đặt hình nền", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                if (theme.font != null) {
                    Button(
                        onClick = { onApplyFont(theme) },
                        enabled = !busy,
                        modifier = Modifier.weight(1f).height(42.dp),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = c.chip, contentColor = c.text)
                    ) {
                        Text(if (root) "Áp dụng font" else "Lưu font", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                if (theme.icons != null) {
                    Button(
                        onClick = { onExportIcons(theme) },
                        enabled = !busy,
                        modifier = Modifier.weight(1f).height(42.dp),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = c.chip, contentColor = c.text)
                    ) {
                        Text("Lưu icon", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

private fun codeLabel(code: String): String = when (code) {
    "wallpaper" -> "hình nền"
    "miwallpaper" -> "hình nền động"
    "icons" -> "icon"
    "fonts" -> "font"
    "lockstyle" -> "khóa MAML"
    "lockscreen" -> "khóa màn hình"
    "statusbar" -> "status bar"
    "launcher" -> "launcher"
    "framework" -> "màu hệ thống"
    "clock_2x4" -> "widget đồng hồ"
    "tools" -> "script theme"
    "assets" -> "asset hệ thống"
    "com.oppo.launcher" -> "launcher"
    "com.android.systemui" -> "system UI"
    "picture" -> "ảnh xem trước"
    "theme-widget" -> "widget"
    else -> if (code.startsWith("com.")) code.removePrefix("com.") else code
}

@Composable
private fun ThemeThumb(path: String, modifier: Modifier = Modifier) {
    val bmp = remember(path) { MiuiTheme.decode(File(path), 360) }
    if (bmp != null) {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = null,
            modifier = modifier.clip(RoundedCornerShape(12.dp)),
            contentScale = ContentScale.Crop
        )
    }
}
