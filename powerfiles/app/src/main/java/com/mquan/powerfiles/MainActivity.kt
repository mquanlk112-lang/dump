package com.mquan.powerfiles

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private data class UiColors(
    val bg: Color,
    val card: Color,
    val text: Color,
    val sub: Color,
    val accent: Color,
    val chip: Color,
    val divider: Color,
    val danger: Color,
    val warn: Color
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
    warn = Color(0xFFB26A00)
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
    warn = Color(0xFFFFB84D)
)

private val LocalUi = staticCompositionLocalOf { LightUi }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark = isSystemInDarkTheme()
            val ui = if (dark) DarkUi else LightUi
            MaterialTheme(
                colorScheme = if (dark) {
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
            ) {
                CompositionLocalProvider(LocalUi provides ui) {
                    Surface(Modifier.fillMaxSize(), color = ui.bg) {
                        AppRoot()
                    }
                }
            }
        }
    }
}

private data class Clip(val move: Boolean, val paths: List<String>)

private sealed interface Dlg {
    data class Logs(val lines: List<String>) : Dlg
    data class Menu(val entry: Fs.Entry) : Dlg
    data class Rename(val entry: Fs.Entry) : Dlg
    data class NewFolder(val dir: String) : Dlg
    data class Compress(val names: List<String>) : Dlg
    data class Extract(val archivePath: String, val defaultDest: String) : Dlg
    data class Props(val entry: Fs.Entry) : Dlg
    data class Perm(val entry: Fs.Entry) : Dlg
    data class Preview(val path: String) : Dlg
    data class GoTo(val current: String) : Dlg
    data class Locked(val entry: Fs.Entry) : Dlg
    data class Confirm(val title: String, val text: String, val action: () -> Unit) : Dlg
}

@Composable
private fun AppRoot() {
    val ctx = LocalContext.current
    val c = LocalUi.current
    val scope = rememberCoroutineScope()

    var path by remember { mutableStateOf(if (File("/sdcard").exists()) "/sdcard" else "/") }
    var list by remember { mutableStateOf<Fs.ListResult?>(null) }
    var loading by remember { mutableStateOf(false) }
    var tick by remember { mutableStateOf(0) }
    var privTick by remember { mutableStateOf(0) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var selectMode by remember { mutableStateOf(false) }
    var clip by remember { mutableStateOf<Clip?>(null) }
    var archivePath by remember { mutableStateOf<String?>(null) }
    var showPriv by remember { mutableStateOf(false) }
    var showTerm by remember { mutableStateOf(false) }
    var showApps by remember { mutableStateOf(false) }
    var dlg by remember { mutableStateOf<Dlg?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    var rootOk by remember { mutableStateOf(false) }
    var shizukuOk by remember { mutableStateOf(false) }
    var shizukuAlive by remember { mutableStateOf(false) }
    var shizukuUid by remember { mutableStateOf(-1) }
    var preferRoot by remember { mutableStateOf(Shell.preferRoot) }

    fun say(lines: List<String>) {
        val bad = lines.firstOrNull { it.startsWith("✗") }
        toast = bad ?: lines.lastOrNull() ?: ""
    }

    LaunchedEffect(toast) {
        if (toast != null) {
            delay(3200)
            toast = null
        }
    }

    LaunchedEffect(Unit) {
        rootOk = withContext(Dispatchers.IO) { Shell.rootAvailable() }
    }
    LaunchedEffect(privTick) {
        if (privTick > 0) rootOk = withContext(Dispatchers.IO) { Shell.rootAvailable(true) }
    }
    LaunchedEffect(Unit) {
        while (true) {
            val info = withContext(Dispatchers.IO) {
                val alive = Shell.shizukuAlive()
                val granted = Shell.shizukuGranted()
                val uid = if (granted) Shell.shizukuUid() else -1
                Triple(alive, granted, uid)
            }
            shizukuAlive = info.first
            shizukuOk = info.second
            shizukuUid = info.third
            delay(1500)
        }
    }

    LaunchedEffect(path, tick, privTick, rootOk, shizukuOk, shizukuUid) {
        loading = true
        val res = withContext(Dispatchers.IO) { Fs.list(path) }
        list = res
        loading = false
    }
    LaunchedEffect(path) {
        selected = emptySet()
        selectMode = false
    }

    fun openEntry(e: Fs.Entry) {
        if (e.isDir) {
            path = e.path
        } else if (Archive.isArchive(e.name)) {
            archivePath = e.path
        } else {
            dlg = Dlg.Preview(e.path)
        }
    }

    fun toggle(e: Fs.Entry) {
        selected = if (e.path in selected) selected - e.path else selected + e.path
        selectMode = selected.isNotEmpty()
    }

    fun doDelete(paths: List<String>) {
        scope.launch {
            val lines = withContext(Dispatchers.IO) {
                paths.map { p ->
                    if (Fs.delete(p)) "✓ Đã xoá ${p.substringAfterLast('/')}" else "✗ Không xoá được $p"
                }
            }
            say(lines)
            selected = emptySet()
            selectMode = false
            tick++
        }
    }

    fun doPaste(target: String) {
        val cl = clip ?: return
        scope.launch {
            val lines = withContext(Dispatchers.IO) {
                cl.paths.map { src ->
                    val name = src.substringAfterLast('/')
                    var dst = Fs.join(target, name)
                    var i = 1
                    while (File(dst).exists() || Fs.stat(dst) != null) {
                        dst = Fs.join(target, "$name ($i)")
                        i++
                    }
                    val ok = if (cl.move) Fs.move(src, dst) else Fs.copy(src, dst)
                    if (ok) (if (cl.move) "✓ Đã chuyển " else "✓ Đã chép ") + dst
                    else "✗ Không ${if (cl.move) "chuyển" else "chép"} được $src"
                }
            }
            if (cl.move) clip = null
            say(lines)
            selected = emptySet()
            selectMode = false
            tick++
        }
    }

    fun doExtract(archive: String, dest: String, only: String?) {
        scope.launch {
            val lines = mutableListOf<String>()
            withContext(Dispatchers.IO) {
                val local = Fs.localArchive(archive, ctx.cacheDir)
                if (local == null) {
                    lines += "✗ Không đọc được file nén $archive"
                } else {
                    Archive.extractTo(local, dest, ctx.cacheDir, only) { lines += it }
                }
            }
            say(lines)
            dlg = Dlg.Logs(lines.takeLast(30))
            tick++
        }
    }

    fun doCompress(names: List<String>, outName: String, gzip: Boolean) {
        scope.launch {
            val lines = mutableListOf<String>()
            withContext(Dispatchers.IO) {
                val base = File(path)
                val srcs = names.map { File(it) }
                val out = File(path, outName)
                if (out.exists()) {
                    lines += "✗ File $outName đã tồn tại"
                    return@withContext
                }
                val readable = srcs.all { it.canRead() }
                val err: String? = if (readable) {
                    if (gzip) {
                        Archive.createTarGz(srcs, base, out) { if (it.startsWith("+ ")) lines += it }
                    } else {
                        Archive.createZip(srcs, base, out) { if (it.startsWith("+ ")) lines += it }
                    }
                } else if (gzip && Shell.privileged()) {
                    val namesQ = names.joinToString(" ") { Fs.q(it.substringAfterLast('/')) }
                    val r = Shell.exec("cd ${Fs.q(path)} && tar -czf ${Fs.q(out.absolutePath)} $namesQ", Shell.useRoot())
                    if (r.code == 0) null else "Lỗi tar: ${r.out}"
                } else {
                    "Không đọc được file nguồn (cần Shizuku/Root, hoặc dùng đuôi .tar.gz)"
                }
                if (err != null) {
                    lines += "✗ $err"
                    out.delete()
                } else {
                    lines += "✓ Đã tạo $outName (${fmtSize(out.length())})"
                }
            }
            say(lines)
            selected = emptySet()
            selectMode = false
            tick++
        }
    }

    val useRootNow = preferRoot && rootOk
    val shizukuRootNow = shizukuOk && shizukuUid == 0
    val modeLabel = when {
        useRootNow -> "ROOT · uid 0"
        shizukuRootNow -> "ROOT (Shizuku) · uid 0"
        shizukuOk -> "SHIZUKU · uid 2000"
        else -> "APP"
    }
    val privNow = useRootNow || shizukuOk
    val effUid = when {
        useRootNow -> 0
        shizukuOk -> if (shizukuUid >= 0) shizukuUid else 2000
        else -> -1
    }

    BackHandler(enabled = archivePath != null || showPriv || showTerm || showApps) {
        when {
            archivePath != null -> {
                archivePath = null
                tick++
            }
            showTerm -> showTerm = false
            showPriv -> {
                showPriv = false
                tick++
            }
            showApps -> {
                showApps = false
                tick++
            }
        }
    }

    Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        when {
            archivePath != null -> ArchiveScreen(
                path = archivePath!!,
                onClose = {
                    archivePath = null
                    tick++
                },
                onResult = { lines ->
                    say(lines)
                    dlg = Dlg.Logs(lines.takeLast(30))
                },
                onChanged = { tick++ }
            )
            showPriv -> PrivilegeScreen(
                rootOk = rootOk,
                shizukuAlive = shizukuAlive,
                shizukuOk = shizukuOk,
                preferRoot = preferRoot,
                shizukuUid = shizukuUid,
                effUid = effUid,
                recheck = privTick,
                onPreferRoot = {
                    preferRoot = it
                    Shell.preferRoot = it
                    tick++
                },
                onRecheck = { privTick++ },
                onClose = {
                    showPriv = false
                    tick++
                },
                onTerminal = {
                    showPriv = false
                    showTerm = true
                }
            )
            showTerm -> TerminalScreen(onClose = { showTerm = false })
            showApps -> AppsScreen(
                onClose = {
                    showApps = false
                    tick++
                },
                onResult = { lines ->
                    say(lines)
                    dlg = Dlg.Logs(lines.takeLast(30))
                }
            )
            else -> BrowserScreen(
                path = path,
                list = list,
                loading = loading,
                selected = selected,
                selectMode = selectMode,
                clip = clip,
                modeLabel = modeLabel,
                modePriv = privNow,
                onPath = { path = it },
                onRefresh = { tick++ },
                onSelect = { toggle(it) },
                onOpen = { e ->
                    if (e.locked && !Shell.rootCapable() && !Virtual.isVirtual(e.path)) {
                        dlg = Dlg.Locked(e)
                    } else {
                        openEntry(e)
                    }
                },
                onMenu = { dlg = Dlg.Menu(it) },
                onClearSel = {
                    selected = emptySet()
                    selectMode = false
                },
                onCopy = {
                    val n = selected.size
                    clip = Clip(false, selected.toList())
                    selected = emptySet()
                    selectMode = false
                    toast = "Đã chép $n mục — mở thư mục đích rồi bấm Dán"
                },
                onMove = {
                    val n = selected.size
                    clip = Clip(true, selected.toList())
                    selected = emptySet()
                    selectMode = false
                    toast = "Đã chọn $n mục để chuyển — mở thư mục đích rồi bấm Dán"
                },
                onDelete = {
                    val names = selected.toList()
                    dlg = Dlg.Confirm(
                        "Xoá ${names.size} mục",
                        names.joinToString("\n") { it.substringAfterLast('/') },
                        { doDelete(names) }
                    )
                },
                onCompress = { dlg = Dlg.Compress(selected.toList()) },
                onPaste = { doPaste(path) },
                onClearClip = { clip = null },
                onPrivilege = { showPriv = true },
                onTerminal = { showTerm = true },
                onApps = { showApps = true },
                onNewFolder = { dlg = Dlg.NewFolder(path) },
                onGoTo = { dlg = Dlg.GoTo(path) }
            )
        }

        val t = toast
        if (t != null && dlg == null) {
            Box(Modifier.fillMaxSize().padding(bottom = 86.dp), contentAlignment = Alignment.BottomCenter) {
                Text(
                    t,
                    color = Color.White,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .padding(horizontal = 24.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color(0xCC222222))
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                )
            }
        }
    }

    when (val d = dlg) {
        null -> {}
        is Dlg.Logs -> LogsDialog(d.lines) { dlg = null }
        is Dlg.Menu -> {
            val e = d.entry
            val opts = buildList<Pair<String, () -> Unit>> {
                if (e.isDir) add("Mở thư mục" to {
                    path = e.path
                    dlg = null
                })
                if (Archive.isArchive(e.name)) {
                    add("Xem trong file nén" to {
                        archivePath = e.path
                        dlg = null
                    })
                    add("Giải nén…" to { dlg = Dlg.Extract(e.path, Fs.parent(e.path)) })
                }
                if (!e.isDir && !Archive.isArchive(e.name)) {
                    add("Xem trước" to { dlg = Dlg.Preview(e.path) })
                }
                add("Đổi tên" to { dlg = Dlg.Rename(e) })
                add("Quyền / chmod / chown" to { dlg = Dlg.Perm(e) })
                add("Thuộc tính" to { dlg = Dlg.Props(e) })
                add("Xoá" to {
                    dlg = Dlg.Confirm("Xoá ${e.name}", "Xoá hẳn ${e.path}?", { doDelete(listOf(e.path)) })
                })
            }
            MenuDialog(e.name, opts, setOf(opts.size - 1)) { dlg = null }
        }
        is Dlg.Rename -> InputDialog("Đổi tên", d.entry.name, confirm = "Lưu", onDismiss = { dlg = null }) { v ->
            val newName = v.trim()
            dlg = null
            if (newName.isNotEmpty() && newName != d.entry.name) {
                scope.launch {
                    val newPath = Fs.join(Fs.parent(d.entry.path), newName)
                    val ok = withContext(Dispatchers.IO) { Fs.rename(d.entry.path, newPath) }
                    say(listOf(if (ok) "✓ Đã đổi tên thành $newName" else "✗ Không đổi được tên"))
                    tick++
                }
            }
        }
        is Dlg.NewFolder -> InputDialog("Thư mục mới", "New folder", confirm = "Tạo", onDismiss = { dlg = null }) { v ->
            val n = v.trim()
            dlg = null
            if (n.isNotEmpty()) {
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { Fs.mkdirs(Fs.join(path, n)) }
                    say(listOf(if (ok) "✓ Đã tạo thư mục $n" else "✗ Không tạo được thư mục"))
                    tick++
                }
            }
        }
        is Dlg.Compress -> {
            val def = if (d.names.size == 1) d.names.first().substringAfterLast('/') + ".zip" else "archive.zip"
            InputDialog(
                "Nén ${d.names.size} mục",
                def,
                hint = ".zip hoặc .tar.gz",
                confirm = "Nén",
                onDismiss = { dlg = null }
            ) { v ->
                val name = v.trim()
                dlg = null
                if (name.isNotEmpty()) {
                    val gz = name.endsWith(".tar.gz", true) || name.endsWith(".tgz", true)
                    doCompress(d.names, name, gz)
                }
            }
        }
        is Dlg.Extract -> ExtractDialog(
            title = "Giải nén ${d.archivePath.substringAfterLast('/')}",
            defaultDest = d.defaultDest,
            onDismiss = { dlg = null },
            onConfirm = { dest ->
                dlg = null
                doExtract(d.archivePath, dest, null)
            }
        )
        is Dlg.Props -> PropsDialog(d.entry) { dlg = null }
        is Dlg.Perm -> PermDialog(d.entry, { dlg = null }) { lines ->
            say(lines)
            dlg = Dlg.Logs(lines)
            tick++
        }
        is Dlg.Preview -> PreviewDialog(d.path) { dlg = null }
        is Dlg.Locked -> LockedDialog(
            d.entry,
            onDismiss = { dlg = null },
            onRetry = {
                dlg = null
                tick++
            }
        )
        is Dlg.GoTo -> InputDialog("Đi tới đường dẫn", d.current, confirm = "Đi", onDismiss = { dlg = null }) { v ->
            val p = v.trim()
            dlg = null
            if (p.isNotEmpty()) path = p
        }
        is Dlg.Confirm -> AlertDialog(
            onDismissRequest = { dlg = null },
            containerColor = c.card,
            shape = RoundedCornerShape(22.dp),
            title = { Text(d.title, color = c.text, fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Text(d.text, color = c.sub, fontSize = 13.sp, maxLines = 12, overflow = TextOverflow.Ellipsis)
            },
            confirmButton = {
                TextButton(onClick = {
                    dlg = null
                    d.action()
                }) {
                    Text("Xoá", color = c.danger, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { dlg = null }) { Text("Huỷ", color = c.sub) }
            }
        )
    }
}

// ------------------------------------------------------------------ browser

@Composable
private fun Chip(text: String, active: Boolean = false, onClick: () -> Unit) {
    val c = LocalUi.current
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (active) c.accent else c.chip)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp)
    ) {
        Text(text, color = if (active) Color.White else c.text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun Btn(text: String, mod: Modifier = Modifier, danger: Boolean = false, onClick: () -> Unit) {
    val c = LocalUi.current
    Button(
        onClick = onClick,
        modifier = mod.height(42.dp),
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(horizontal = 4.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (danger) c.danger.copy(alpha = 0.15f) else c.chip,
            contentColor = if (danger) c.danger else c.text
        )
    ) {
        Text(text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun EntryRow(
    e: Fs.Entry,
    selected: Boolean,
    selectMode: Boolean,
    onClick: () -> Unit,
    onLong: () -> Unit
) {
    val c = LocalUi.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (selected) c.accent.copy(alpha = 0.15f) else Color.Transparent)
            .pointerInput(e.path, selectMode) {
                detectTapGestures(
                    onTap = { onClick() },
                    onLongPress = { onLong() }
                )
            }
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (selectMode) {
            Checkbox(checked = selected, onCheckedChange = { onClick() })
            Spacer(Modifier.width(4.dp))
        }
        Text(
            if (e.locked) "🔒" else if (e.isDir) "📁" else if (Archive.isArchive(e.name)) "🗜" else "📄",
            fontSize = 19.sp
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                e.name,
                color = c.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val meta = buildList {
                if (!e.isDir) add(fmtSize(e.size))
                if (e.isLink && e.linkTarget != null) add("→ ${e.linkTarget}")
                if (e.locked) add("cần Root")
                if (e.mode.length >= 10) add(e.permOctal)
                if (e.uid >= 0) add(ownerLabel(e.uid, e.gid))
                if (e.mtime > 0) add(fmtTime(e.mtime))
            }.joinToString(" · ")
            if (meta.isNotEmpty()) {
                Text(meta, color = c.sub, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Text(
            "⋮",
            color = c.sub,
            fontSize = 18.sp,
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .clickable { onLong() }
                .padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun BrowserScreen(
    path: String,
    list: Fs.ListResult?,
    loading: Boolean,
    selected: Set<String>,
    selectMode: Boolean,
    clip: Clip?,
    modeLabel: String,
    modePriv: Boolean,
    onPath: (String) -> Unit,
    onRefresh: () -> Unit,
    onSelect: (Fs.Entry) -> Unit,
    onOpen: (Fs.Entry) -> Unit,
    onMenu: (Fs.Entry) -> Unit,
    onClearSel: () -> Unit,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
    onCompress: () -> Unit,
    onPaste: () -> Unit,
    onClearClip: () -> Unit,
    onPrivilege: () -> Unit,
    onTerminal: () -> Unit,
    onApps: () -> Unit,
    onNewFolder: () -> Unit,
    onGoTo: () -> Unit
) {
    val c = LocalUi.current
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(
                onClick = { if (path != "/") onPath(Fs.parent(path)) },
                contentPadding = PaddingValues(6.dp)
            ) {
                Text("↑", fontSize = 20.sp, color = c.text)
            }
            Column(Modifier.weight(1f).clickable { onGoTo() }) {
                Text(
                    path,
                    color = c.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    if (loading) "Đang đọc…" else "${list?.entries?.size ?: 0} mục · chạm để nhập đường dẫn",
                    color = c.sub,
                    fontSize = 10.sp,
                    maxLines = 1
                )
            }
            Chip(modeLabel, active = modePriv, onClick = onPrivilege)
            Spacer(Modifier.width(4.dp))
            TextButton(onClick = onRefresh, contentPadding = PaddingValues(6.dp)) {
                Text("⟳", fontSize = 18.sp, color = c.sub)
            }
        }

        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("/sdcard", "/data", "/data/local/tmp", "/data/data", "/data/app", "/system").forEach { p ->
                Chip(p) { onPath(p) }
            }
        }
        Spacer(Modifier.height(6.dp))

        list?.note?.let { note ->
            Text(
                note,
                color = c.sub,
                fontSize = 10.sp,
                lineHeight = 14.sp,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)
            )
            Spacer(Modifier.height(4.dp))
        }

        if (clip != null) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(c.card)
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    (if (clip.move) "Chờ chuyển " else "Đã chép ") + "${clip.paths.size} mục",
                    color = c.sub,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f)
                )
                Chip("Dán vào đây", active = true) { onPaste() }
                Spacer(Modifier.width(6.dp))
                Chip("✕") { onClearClip() }
            }
            Spacer(Modifier.height(6.dp))
        }

        if (selectMode) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Đã chọn ${selected.size} mục",
                    color = c.text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Chip("Bỏ chọn") { onClearSel() }
            }
        }

        HorizontalDivider(color = c.divider)

        Box(Modifier.weight(1f).fillMaxWidth()) {
            val res = list
            when {
                res == null -> Text("Đang tải…", color = c.sub, modifier = Modifier.align(Alignment.Center))
                res.error != null -> Column(
                    Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("⚠ " + res.error, color = c.warn, fontSize = 13.sp)
                    Spacer(Modifier.height(6.dp))
                    Text("Cấp Shizuku hoặc Root để vào thư mục này", color = c.sub, fontSize = 12.sp)
                }
                res.entries.isEmpty() -> Text("Thư mục trống", color = c.sub, modifier = Modifier.align(Alignment.Center))
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    items(res.entries, key = { it.path }) { e ->
                        EntryRow(
                            e = e,
                            selected = e.path in selected,
                            selectMode = selectMode,
                            onClick = { if (selectMode) onSelect(e) else onOpen(e) },
                            onLong = { onMenu(e) }
                        )
                        HorizontalDivider(color = c.divider, thickness = 0.5.dp)
                    }
                }
            }
        }

        HorizontalDivider(color = c.divider)
        if (selectMode) {
            Row(
                Modifier.fillMaxWidth().padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Btn("Chép", Modifier.weight(1f), onClick = onCopy)
                Btn("Chuyển", Modifier.weight(1f), onClick = onMove)
                Btn("Nén", Modifier.weight(1f), onClick = onCompress)
                Btn("Xoá", Modifier.weight(1f), danger = true, onClick = onDelete)
            }
        } else {
            Row(
                Modifier.fillMaxWidth().padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Btn("＋ Thư mục", Modifier.weight(1f), onClick = onNewFolder)
                Btn("Terminal", Modifier.weight(1f), onClick = onTerminal)
                Btn("Ứng dụng", Modifier.weight(1f), onClick = onApps)
            }
        }
        Text(
            "dev tele: toibivosinh",
            color = c.sub,
            fontSize = 10.sp,
            modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
            textAlign = TextAlign.Center
        )
    }
}

// ------------------------------------------------------------------ archive viewer

@Composable
private fun ArchiveScreen(
    path: String,
    onClose: () -> Unit,
    onResult: (List<String>) -> Unit,
    onChanged: () -> Unit
) {
    val ctx = LocalContext.current
    val c = LocalUi.current
    val scope = rememberCoroutineScope()
    var local by remember { mutableStateOf<File?>(null) }
    var listing by remember { mutableStateOf<Archive.Listing?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var extractTarget by remember { mutableStateOf<String?>(null) }
    var pendingOnly by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(path) {
        loading = true
        val res = withContext(Dispatchers.IO) {
            val l = Fs.localArchive(path, ctx.cacheDir)
            if (l == null) {
                Triple(null, null, "Không đọc được file nén (cần Shizuku/Root)")
            } else {
                val ls = Archive.list(l)
                Triple(l, ls, ls.error)
            }
        }
        local = res.first
        listing = res.second
        error = res.third
        loading = false
    }

    fun startExtract(dest: String, only: String?) {
        val l = local ?: return
        extractTarget = null
        scope.launch {
            val lines = mutableListOf<String>()
            withContext(Dispatchers.IO) { Archive.extractTo(l, dest, ctx.cacheDir, only) { lines += it } }
            onResult(lines)
            onChanged()
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onClose, contentPadding = PaddingValues(6.dp)) {
                Text("←", fontSize = 20.sp, color = c.text)
            }
            Column(Modifier.weight(1f)) {
                Text(
                    path.substringAfterLast('/'),
                    color = c.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val l = listing
                Text(
                    if (loading) "Đang mở…" else if (l != null) "${l.format} · ${l.items.size} mục" else "Lỗi",
                    color = c.sub,
                    fontSize = 11.sp
                )
            }
            if (!loading && listing != null && listing!!.items.isNotEmpty()) {
                Chip("Giải nén tất cả", active = true) {
                    pendingOnly = null
                    extractTarget = Fs.parent(path)
                }
            }
        }
        HorizontalDivider(color = c.divider)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                loading -> Text("Đang đọc file nén…", color = c.sub, modifier = Modifier.align(Alignment.Center))
                error != null -> Text(
                    "⚠ $error",
                    color = c.warn,
                    fontSize = 13.sp,
                    modifier = Modifier.align(Alignment.Center).padding(24.dp)
                )
                else -> {
                    val items = listing?.items ?: emptyList()
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(items, key = { it.path }) { it ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        pendingOnly = it.path
                                        extractTarget = Fs.parent(path)
                                    }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(if (it.dir) "📁" else "📄", fontSize = 17.sp)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        it.path,
                                        color = c.text,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (!it.dir) Text(fmtSize(it.size), color = c.sub, fontSize = 11.sp)
                                }
                            }
                            HorizontalDivider(color = c.divider, thickness = 0.5.dp)
                        }
                    }
                }
            }
        }
    }

    val target = extractTarget
    if (target != null) {
        ExtractDialog(
            title = if (pendingOnly == null) "Giải nén tất cả" else "Giải nén ${pendingOnly!!.substringAfterLast('/')}",
            defaultDest = target,
            onDismiss = {
                extractTarget = null
                pendingOnly = null
            },
            onConfirm = { dest ->
                val only = pendingOnly
                startExtract(dest, only)
                pendingOnly = null
            }
        )
    }
}

// ------------------------------------------------------------------ privilege screen

@Composable
private fun PrivilegeScreen(
    rootOk: Boolean,
    shizukuAlive: Boolean,
    shizukuOk: Boolean,
    preferRoot: Boolean,
    shizukuUid: Int,
    effUid: Int,
    recheck: Int,
    onPreferRoot: (Boolean) -> Unit,
    onRecheck: () -> Unit,
    onClose: () -> Unit,
    onTerminal: () -> Unit
) {
    val ctx = LocalContext.current
    val c = LocalUi.current
    var caps by remember { mutableStateOf<List<Pair<String, Boolean>>?>(null) }
    var diag by remember { mutableStateOf<List<String>>(emptyList()) }
    val afa = Fs.isExternalStorageManager()

    LaunchedEffect(rootOk, shizukuOk, preferRoot, shizukuUid, recheck) {
        diag = withContext(Dispatchers.IO) { Shell.diagnostics() }
    }

    LaunchedEffect(rootOk, shizukuOk, preferRoot, recheck, afa) {
        caps = withContext(Dispatchers.IO) {
            if (!Shell.privileged()) return@withContext emptyList()
            val paths = listOf(
                "/sdcard", "/sdcard/Android/data", "/data/local/tmp", "/data/app",
                "/data/data", "/data/system", "/system"
            )
            val cmd = paths.joinToString("; ") {
                "if [ -r ${Fs.q(it)} ] && [ -x ${Fs.q(it)} ]; then echo 1; else echo 0; fi"
            }
            val r = Shell.exec(cmd, Shell.useRoot())
            val flags = r.out.lines().map { it.trim() }.filter { it == "0" || it == "1" }
            paths.mapIndexed { i, p -> p to (flags.getOrNull(i) == "1") }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onClose, contentPadding = PaddingValues(6.dp)) {
                Text("←", fontSize = 20.sp, color = c.text)
            }
            Column(Modifier.weight(1f)) {
                Text("Quyền hệ thống", color = c.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(
                    if (Shell.privileged()) "Đang chạy: ${Shell.modeLabel()} · uid $effUid" else "Chưa có Shizuku / Root",
                    color = c.sub,
                    fontSize = 11.sp
                )
            }
        }

        Column(Modifier.padding(horizontal = 12.dp)) {
            Card(
                colors = CardDefaults.cardColors(containerColor = c.card),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text("Shizuku — uid 2000 (không cần root)", color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        when {
                            !shizukuAlive -> "Chưa chạy Shizuku. Cài Shizuku, bật bằng Wireless Debugging hoặc Root rồi mở lại app."
                            shizukuOk && shizukuUid == 0 ->
                                "✓ Đã cấp quyền. Shizuku đang chạy bằng ROOT (uid 0) — app có toàn quyền: /data/data, /data/system, /system, chown."
                            shizukuOk ->
                                "✓ Đã cấp quyền. Shizuku chạy uid 2000 (shell): vào được /data/local/tmp, /data/app, Android/data, chạy pm/am/cmd — nhưng KHÔNG đọc được /data/data (SELinux chặn). Muốn đọc /data/data: cấp Root cho app, hoặc khởi động lại Shizuku bằng Root (uid 0) trong app Shizuku."
                            else -> "Shizuku đang chạy nhưng chưa cấp quyền cho PowerFiles."
                        },
                        color = if (shizukuOk) c.accent else c.sub,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                    if (shizukuAlive && !shizukuOk) {
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = { Shell.requestShizuku() },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = Color.White)
                        ) { Text("Cấp quyền Shizuku", fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            Card(
                colors = CardDefaults.cardColors(containerColor = c.card),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text("Root — uid 0 (su)", color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (rootOk) "✓ Có root. App đọc/ghi được /data/data mọi app, /data/system, /system, chown, sao lưu data app."
                        else "Không thấy su (hoặc chưa cấp quyền superuser). Khi có root app sẽ tự dùng uid 0.",
                        color = if (rootOk) c.accent else c.sub,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Ưu tiên Root khi có", color = c.text, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Switch(checked = preferRoot, onCheckedChange = onPreferRoot)
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            Card(
                colors = CardDefaults.cardColors(containerColor = c.card),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text("Quyền ghi bộ nhớ (All files access)", color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (afa) "✓ Đã bật" else "Chưa bật — cần để đọc/ghi /sdcard, Download, Android/data trực tiếp.",
                        color = if (afa) c.accent else c.sub,
                        fontSize = 12.sp
                    )
                    if (!afa) {
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = {
                                try {
                                    ctx.startActivity(
                                        Intent(
                                            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                            Uri.parse("package:" + ctx.packageName)
                                        )
                                    )
                                } catch (t: Throwable) {
                                    try {
                                        ctx.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                                    } catch (_: Throwable) {
                                    }
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = c.chip, contentColor = c.text)
                        ) { Text("Mở cài đặt", fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            Card(
                colors = CardDefaults.cardColors(containerColor = c.card),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text("Truy cập thực tế", color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    val cp = caps
                    if (!Shell.privileged()) {
                        Text("Chưa có Shizuku/Root — chỉ đọc được bộ nhớ app được phép.", color = c.sub, fontSize = 12.sp)
                    } else if (cp == null) {
                        Text("Đang kiểm tra…", color = c.sub, fontSize = 12.sp)
                    } else {
                        cp.forEach { (p, ok) ->
                            Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(if (ok) "✔" else "✘", color = if (ok) c.accent else c.danger, fontSize = 13.sp)
                                Spacer(Modifier.width(8.dp))
                                Text(p, color = c.text, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            Card(
                colors = CardDefaults.cardColors(containerColor = c.card),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text("Chẩn đoán", color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    if (diag.isEmpty()) {
                        Text("Đang kiểm tra…", color = c.sub, fontSize = 11.sp)
                    } else {
                        diag.forEach {
                            Text(
                                it,
                                color = c.text,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                lineHeight = 14.sp
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onTerminal,
                    modifier = Modifier.weight(1f).height(44.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = Color.White)
                ) { Text("Mở Terminal", fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                Button(
                    onClick = onRecheck,
                    modifier = Modifier.weight(1f).height(44.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.chip, contentColor = c.text)
                ) { Text("Kiểm tra lại", fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                "PowerFiles 1.0.1 · dev tele: toibivosinh",
                color = c.sub,
                fontSize = 10.sp,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

// ------------------------------------------------------------------ terminal

@Composable
private fun TerminalScreen(onClose: () -> Unit) {
    val c = LocalUi.current
    val scope = rememberCoroutineScope()
    var out by remember { mutableStateOf(listOf<String>()) }
    var cmd by remember { mutableStateOf("id") }
    var asRoot by remember { mutableStateOf(Shell.useRoot()) }
    var busy by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()

    fun run(command: String) {
        if (busy || command.isBlank()) return
        busy = true
        scope.launch {
            val useR = asRoot && Shell.rootAvailable()
            val r = withContext(Dispatchers.IO) { Shell.exec(command, useR) }
            out = (out + "${if (useR) "root" else "sh"}> $command\n" + r.out + if (r.code != 0) "\n[exit ${r.code}]" else "").takeLast(60)
            busy = false
        }
    }

    LaunchedEffect(out.size) {
        try {
            scroll.animateScrollTo(scroll.maxValue)
        } catch (_: Throwable) {
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onClose, contentPadding = PaddingValues(6.dp)) {
                Text("←", fontSize = 20.sp, color = c.text)
            }
            Text("Terminal", color = c.text, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (Shell.rootAvailable()) {
                Chip(if (asRoot) "ROOT uid 0" else "SHIZUKU uid ${Shell.effectiveUid()}", active = true) { asRoot = !asRoot }
            } else {
                Chip("SHIZUKU uid ${Shell.effectiveUid()}", active = Shell.shizukuGranted(), onClick = {})
            }
        }
        HorizontalDivider(color = c.divider)
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(12.dp)
        ) {
            if (out.isEmpty()) {
                Text(
                    "Chạy lệnh bằng Shizuku (uid 2000) hoặc Root (uid 0). Thử: id, ls -la /data/data, ls /data/local/tmp",
                    color = c.sub,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
            }
            out.forEach {
                Text(it, color = c.text, fontSize = 11.sp, fontFamily = FontFamily.Monospace, lineHeight = 15.sp)
            }
        }
        HorizontalDivider(color = c.divider)
        Row(
            Modifier.fillMaxWidth().padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = cmd,
                onValueChange = { cmd = it },
                singleLine = true,
                modifier = Modifier.weight(1f),
                textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp)
            )
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = { run(cmd) },
                enabled = !busy,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = Color.White)
            ) { Text("Chạy", fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp).padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("id", "ls -la /data/data", "ls -la /data/local/tmp", "df -h").forEach { q ->
                Chip(q) {
                    cmd = q
                    run(q)
                }
            }
        }
    }
}

// ------------------------------------------------------------------ app backup

@Composable
private fun AppsScreen(onClose: () -> Unit, onResult: (List<String>) -> Unit) {
    val c = LocalUi.current
    val scope = rememberCoroutineScope()
    var pkgs by remember { mutableStateOf<List<String>?>(null) }
    var sel by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        pkgs = withContext(Dispatchers.IO) { AppBackup.listPackages() }
    }

    fun runBackup(pkg: String, apk: Boolean, data: Boolean) {
        sel = null
        busy = true
        scope.launch {
            val lines = mutableListOf<String>()
            withContext(Dispatchers.IO) {
                if (apk) AppBackup.backupApk(pkg) { lines += it }
                if (data) AppBackup.backupData(pkg) { lines += it }
            }
            busy = false
            onResult(lines)
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onClose, contentPadding = PaddingValues(6.dp)) {
                Text("←", fontSize = 20.sp, color = c.text)
            }
            Column(Modifier.weight(1f)) {
                Text("Sao lưu ứng dụng", color = c.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(
                    "${pkgs?.size ?: 0} app · lưu vào ${AppBackup.DEST}" + if (busy) " · đang chạy…" else "",
                    color = c.sub,
                    fontSize = 11.sp
                )
            }
        }
        HorizontalDivider(color = c.divider)
        when {
            pkgs == null -> Text(
                "Đang tải danh sách app…",
                color = c.sub,
                modifier = Modifier.padding(20.dp)
            )
            pkgs!!.isEmpty() -> Text(
                "Không lấy được danh sách app (cần Shizuku/Root)",
                color = c.warn,
                modifier = Modifier.padding(20.dp)
            )
            else -> LazyColumn(Modifier.weight(1f)) {
                items(pkgs!!) { p ->
                    Column(
                        Modifier.fillMaxWidth().clickable { sel = p }.padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Text(p, color = c.text, fontSize = 13.sp)
                        Text("Chạm để sao lưu APK / data", color = c.sub, fontSize = 11.sp)
                    }
                    HorizontalDivider(color = c.divider, thickness = 0.5.dp)
                }
            }
        }
    }

    val s = sel
    if (s != null) {
        MenuDialog(
            s,
            listOf(
                "Sao lưu APK" to { runBackup(s, true, false) },
                "Sao lưu dữ liệu (cần Root)" to { runBackup(s, false, true) },
                "Sao lưu cả hai" to { runBackup(s, true, true) }
            )
        ) { sel = null }
    }
}

// ------------------------------------------------------------------ dialogs

@Composable
private fun LogsDialog(lines: List<String>, onDismiss: () -> Unit) {
    val c = LocalUi.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.card,
        shape = RoundedCornerShape(22.dp),
        title = { Text("Kết quả", color = c.text, fontSize = 16.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                lines.forEach {
                    Text(
                        it,
                        color = if (it.startsWith("✗")) c.danger else c.text,
                        fontSize = 12.sp,
                        lineHeight = 16.sp
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Đóng", color = c.accent) } }
    )
}

@Composable
private fun MenuDialog(
    title: String,
    options: List<Pair<String, () -> Unit>>,
    dangerIdx: Set<Int> = emptySet(),
    onDismiss: () -> Unit
) {
    val c = LocalUi.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.card,
        shape = RoundedCornerShape(22.dp),
        title = {
            Text(
                title,
                color = c.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                options.forEachIndexed { i, (label, action) ->
                    TextButton(onClick = { action() }, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            label,
                            color = if (i in dangerIdx) c.danger else c.text,
                            fontSize = 14.sp,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Đóng", color = c.sub) } }
    )
}

@Composable
private fun InputDialog(
    title: String,
    initial: String,
    hint: String = "",
    confirm: String = "OK",
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val c = LocalUi.current
    var v by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.card,
        shape = RoundedCornerShape(22.dp),
        title = { Text(title, color = c.text, fontSize = 16.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                OutlinedTextField(
                    value = v,
                    onValueChange = { v = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    label = { if (hint.isNotEmpty()) Text(hint, fontSize = 11.sp) }
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(v) }) {
                Text(confirm, color = c.accent, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Huỷ", color = c.sub) } }
    )
}

@Composable
private fun ExtractDialog(
    title: String,
    defaultDest: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val c = LocalUi.current
    var dest by remember { mutableStateOf(defaultDest) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.card,
        shape = RoundedCornerShape(22.dp),
        title = { Text(title, color = c.text, fontSize = 16.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text("Giải nén vào thư mục:", color = c.sub, fontSize = 12.sp)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = dest,
                    onValueChange = { dest = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "Thư mục chỉ Shizuku/Root ghi được (vd /data/local/tmp) vẫn giải nén trực tiếp được.",
                    color = c.sub,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(dest.trim().ifEmpty { defaultDest }) }) {
                Text("Giải nén", color = c.accent, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Huỷ", color = c.sub) } }
    )
}

@Composable
private fun PropsDialog(e: Fs.Entry, onDismiss: () -> Unit) {
    val c = LocalUi.current
    var full by remember { mutableStateOf<Fs.Entry?>(null) }
    LaunchedEffect(e.path) {
        full = withContext(Dispatchers.IO) { Fs.stat(e.path) ?: e }
    }
    val x = full ?: e
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.card,
        shape = RoundedCornerShape(22.dp),
        title = {
            Text(
                x.name,
                color = c.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        text = {
            Column {
                listOf(
                    "Đường dẫn: ${x.path}",
                    "Loại: " + when {
                        x.isDir -> "Thư mục"
                        x.isLink -> "Liên kết → ${x.linkTarget ?: "?"}"
                        else -> "File"
                    },
                    if (!x.isDir) "Kích thước: ${fmtSize(x.size)} (${x.size} bytes)" else "",
                    "Quyền: ${x.mode} (${x.permOctal})",
                    if (x.uid >= 0) "Chủ: ${ownerLabel(x.uid, x.gid)} (${x.uid}:${x.gid})" else "",
                    if (x.mtime > 0) "Sửa lần cuối: ${fmtTime(x.mtime)}" else ""
                ).filter { it.isNotBlank() }.forEach {
                    Text(it, color = c.text, fontSize = 12.sp, lineHeight = 18.sp)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Đóng", color = c.accent) } }
    )
}

@Composable
private fun PermDialog(e: Fs.Entry, onDismiss: () -> Unit, onDone: (List<String>) -> Unit) {
    val c = LocalUi.current
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf(e.permOctal.takeIf { it != "???" } ?: "644") }
    var owner by remember { mutableStateOf(if (e.uid >= 0) "${e.uid}:${e.gid}" else "0:0") }
    var rec by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.card,
        shape = RoundedCornerShape(22.dp),
        title = {
            Text(
                "Quyền: ${e.name}",
                color = c.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        text = {
            Column {
                Text("chmod (vd 644, 755, 600):", color = c.sub, fontSize = 11.sp)
                OutlinedTextField(
                    value = mode,
                    onValueChange = { mode = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Text("chown chủ:nhóm (chỉ Root, vd 0:0, 1000:1000):", color = c.sub, fontSize = 11.sp)
                OutlinedTextField(
                    value = owner,
                    onValueChange = { owner = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = rec, onCheckedChange = { rec = it })
                    Text("Áp dụng cho cả thư mục con", color = c.text, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                scope.launch {
                    val lines = mutableListOf<String>()
                    withContext(Dispatchers.IO) {
                        if (mode.isNotBlank()) {
                            if (Fs.chmod(e.path, mode.trim(), rec)) lines += "✓ chmod ${mode.trim()} ${e.path}"
                            else lines += "✗ chmod thất bại (cần Shizuku/Root)"
                        }
                        if (owner.isNotBlank()) {
                            if (Shell.rootCapable()) {
                                if (Fs.chown(e.path, owner.trim(), rec)) lines += "✓ chown ${owner.trim()} ${e.path}"
                                else lines += "✗ chown thất bại"
                            } else {
                                lines += "• Bỏ qua chown — cần Root (uid 0)"
                            }
                        }
                    }
                    onDismiss()
                    onDone(lines)
                }
            }) { Text("Áp dụng", color = c.accent, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Huỷ", color = c.sub) } }
    )
}

@Composable
private fun PreviewDialog(path: String, onDismiss: () -> Unit) {
    val c = LocalUi.current
    val name = path.substringAfterLast('/')
    var text by remember { mutableStateOf<String?>(null) }
    var image by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var info by remember { mutableStateOf("Đang đọc…") }

    LaunchedEffect(path) {
        val res = withContext(Dispatchers.IO) {
            val bytes = Fs.readBytes(path, 4 shl 20)
            if (bytes == null) {
                Triple(null, null, "Không đọc được file (cần Shizuku/Root)")
            } else {
                val low = name.lowercase()
                val isImg = low.endsWith(".png") || low.endsWith(".jpg") || low.endsWith(".jpeg") ||
                    low.endsWith(".webp") || low.endsWith(".gif") || low.endsWith(".bmp")
                if (isImg) {
                    val bmp = try {
                        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    } catch (t: Throwable) {
                        null
                    }
                    if (bmp != null) Triple(null, bmp, fmtSize(bytes.size.toLong()))
                    else Triple(null, null, "Không giải mã được ảnh")
                } else {
                    val printable = bytes.count { b ->
                        val v = b.toInt()
                        v == 9 || v == 10 || v == 13 || v in 32..126
                    } >= bytes.size * 0.85
                    if (printable) {
                        Triple(String(bytes, Charsets.UTF_8).take(20000), null, fmtSize(bytes.size.toLong()))
                    } else {
                        Triple(null, null, "File nhị phân — ${fmtSize(bytes.size.toLong())}, không xem dạng text")
                    }
                }
            }
        }
        text = res.first
        image = res.second
        info = res.third
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.card,
        shape = RoundedCornerShape(22.dp),
        title = {
            Text(
                name,
                color = c.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        text = {
            Column(Modifier.heightIn(max = 420.dp)) {
                val bmp = image
                val t = text
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                        contentScale = ContentScale.Fit
                    )
                } else if (t != null) {
                    Text(
                        t,
                        color = c.text,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.verticalScroll(rememberScrollState())
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(info, color = c.sub, fontSize = 11.sp)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Đóng", color = c.accent) } }
    )
}

@Composable
private fun LockedDialog(e: Fs.Entry, onDismiss: () -> Unit, onRetry: () -> Unit) {
    val ctx = LocalContext.current
    val c = LocalUi.current
    val uid = Shell.effectiveUid()
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.card,
        shape = RoundedCornerShape(22.dp),
        title = { Text("🔒 Cần quyền Root", color = c.text, fontSize = 16.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(e.path, color = c.text, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Quyền ${e.mode} (${e.permOctal})" +
                        (if (e.uid >= 0) " · chủ ${ownerLabel(e.uid, e.gid)} (${e.uid})" else ""),
                    color = c.sub,
                    fontSize = 11.sp
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Uid hiện tại: $uid. " + if (uid == 0) {
                        "Đã là root nhưng SELinux vẫn chặn đường dẫn này."
                    } else {
                        "Shizuku chạy uid 2000 nên bị DAC/SELinux chặn thư mục này — chỉ Root uid 0 đọc được."
                    },
                    color = c.sub,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Cách mở:\n" +
                        "• Máy đã root (Magisk/KernelSU/APatch): cấp quyền su cho PowerFiles rồi bấm \"Kiểm tra lại\" ở màn Quyền hệ thống.\n" +
                        "• Hoặc mở app Shizuku → khởi động lại bằng Root (Start via root) → Shizuku chạy uid 0, app tự dùng toàn quyền.",
                    color = c.sub,
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { onRetry() }) {
                    Text("Thử lại ngay", color = c.accent, fontWeight = FontWeight.SemiBold)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val ok = try {
                    val i = ctx.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                    if (i != null) {
                        ctx.startActivity(i)
                        true
                    } else {
                        false
                    }
                } catch (t: Throwable) {
                    false
                }
                if (ok) onDismiss()
            }) { Text("Mở Shizuku", color = c.accent) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Đóng", color = c.sub) } }
    )
}
