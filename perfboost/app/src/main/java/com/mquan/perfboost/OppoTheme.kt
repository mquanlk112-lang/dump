package com.mquan.perfboost

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/**
 * OPPO ColorOS themes — the `.theme` packages made for the OPPO Theme Store (by OPPO's theme
 * editor or by third-party OPPO theme designers).
 *
 * A `.theme` is a zip:
 *  - `themeInfo.xml` (or `description.xml`): author, summary, description, version, package list;
 *  - `picture/res/drawable-xxhdpi-<H>x<W>/preview_*.png`: previews per screen resolution;
 *  - `wallpaper` (nested zip): `oppo_default_wallpaper` + `oppo_default_keyguard_wallpaper`;
 *  - `lockscreen/lockstyle` (nested zip): `advance/manifest.xml` + `advance/bg*.jpg`;
 *  - `icons` (nested zip): launcher icons; `fonts` (nested zip): TTF/OTF;
 *  - one nested zip per themed app (`com.android.systemui`, `com.oppo.launcher`, ...).
 *
 * The lockscreen script (`lockstyle`), status bar and launcher resources only run inside
 * ColorOS's own theme engine, so the whole theme is applied through the Theme Store
 * ("Dùng thử" / trial on the preview screen). PerfBoost extracts the parts that can also be
 * used directly: wallpapers (home + lock screen), font, icon pack and previews.
 */
object OppoTheme {

    data class Theme(
        val id: String,
        val title: String,
        val author: String,
        val desc: String,
        val version: String,
        val uuid: String,
        val source: String,
        val dir: String,
        val file: String,
        val previews: List<String>,
        val wallpaper: String?,
        val lockWallpaper: String?,
        val font: String?,
        val icons: String?,
        val components: List<String>,
        val resolutions: List<String>,
        val size: Long,
        val lockStyle: Boolean
    )

    private const val PREFS = "perfboost"
    private const val KEY = "oppo_themes"

    private const val ACTION_PREVIEW = "com.oplus.themestore.action.PREVIEW_THEME"
    private const val ACTION_PREVIEW_OLD = "oppo.intent.action.OPPO_PREVIEW_THEME"
    private const val DETAIL_ACTIVITY = "com.nearme.themespace.activities.ThemeDetailActivity"
    private val STORE_PACKAGES = listOf("com.heytap.themestore", "com.nearme.themestore", "com.oplus.themestore")

    // ---------------------------------------------------------------- storage

    fun loadAll(ctx: Context): List<Theme> {
        val raw = ctx.getSharedPreferences(PREFS, 0).getString(KEY, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { parseTheme(arr.optJSONObject(it)) }
        } catch (t: Throwable) {
            emptyList()
        }
    }

    private fun parseTheme(o: JSONObject?): Theme? {
        if (o == null) return null
        val dir = o.optString("dir")
        if (dir.isBlank() || !File(dir).exists()) return null
        fun list(name: String): List<String> {
            val a = o.optJSONArray(name) ?: return emptyList()
            return (0 until a.length()).map { a.optString(it) }
        }
        return Theme(
            id = o.optString("id"),
            title = o.optString("title"),
            author = o.optString("author"),
            desc = o.optString("desc"),
            version = o.optString("version"),
            uuid = o.optString("uuid"),
            source = o.optString("source"),
            dir = dir,
            file = o.optString("file"),
            previews = list("previews").filter { File(it).exists() },
            wallpaper = o.optString("wallpaper").takeIf { it.isNotBlank() && File(it).exists() },
            lockWallpaper = o.optString("lockWallpaper").takeIf { it.isNotBlank() && File(it).exists() },
            font = o.optString("font").takeIf { it.isNotBlank() && File(it).exists() },
            icons = o.optString("icons").takeIf { it.isNotBlank() && File(it).exists() },
            components = list("components"),
            resolutions = list("resolutions"),
            size = o.optLong("size"),
            lockStyle = o.optBoolean("lockStyle")
        )
    }

    private fun saveAll(ctx: Context, list: List<Theme>) {
        val arr = JSONArray()
        list.forEach { t ->
            arr.put(
                JSONObject()
                    .put("id", t.id)
                    .put("title", t.title)
                    .put("author", t.author)
                    .put("desc", t.desc)
                    .put("version", t.version)
                    .put("uuid", t.uuid)
                    .put("source", t.source)
                    .put("dir", t.dir)
                    .put("file", t.file)
                    .put("previews", JSONArray(t.previews))
                    .put("wallpaper", t.wallpaper ?: "")
                    .put("lockWallpaper", t.lockWallpaper ?: "")
                    .put("font", t.font ?: "")
                    .put("icons", t.icons ?: "")
                    .put("components", JSONArray(t.components))
                    .put("resolutions", JSONArray(t.resolutions))
                    .put("size", t.size)
                    .put("lockStyle", t.lockStyle)
            )
        }
        ctx.getSharedPreferences(PREFS, 0).edit().putString(KEY, arr.toString()).apply()
    }

    fun clearAll(ctx: Context) {
        loadAll(ctx).forEach { runCatching { File(it.dir).deleteRecursively() } }
        File(ctx.filesDir, "oppo").deleteRecursively()
        ctx.getSharedPreferences(PREFS, 0).edit().remove(KEY).apply()
    }

    // ---------------------------------------------------------------- import

    fun importTheme(ctx: Context, file: File, source: String = "OPPO .theme"): List<String> {
        val dm = ctx.resources.displayMetrics
        val dw = maxOf(dm.widthPixels, dm.heightPixels).coerceAtLeast(1)
        val dh = minOf(dm.widthPixels, dm.heightPixels).coerceAtLeast(1)
        val logs = mutableListOf<String>()

        clearAll(ctx)
        val id = "oppo" + file.length().toString(16)
        val dir = File(ctx.filesDir, "oppo/$id").apply { mkdirs() }
        val stored = File(dir, "theme.theme")
        try {
            file.copyTo(stored, overwrite = true)
        } catch (t: Throwable) {
            return listOf("✗ Không sao chép được file .theme: ${t.message}")
        }

        val theme = extract(stored, dir, dw, dh, logs, source) ?: return logs
        saveAll(ctx, listOf(theme))

        logs += "✓ Đã nhập theme OPPO: ${theme.title}" +
            (if (theme.author.isNotBlank()) " — ${theme.author}" else "") +
            (if (theme.version.isNotBlank()) " (v${theme.version})" else "")
        val has = buildList {
            if (theme.wallpaper != null) add("hình nền")
            if (theme.lockWallpaper != null) add("hình nền khóa")
            if (theme.lockStyle) add("khóa màn hình OPPO")
            if (theme.font != null) add("font")
            if (theme.icons != null) add("icon")
        }
        logs += "• " + if (has.isEmpty()) "chỉ có thành phần hệ thống (status bar, launcher, widget...)"
        else has.joinToString(", ")
        logs += "• Áp dụng cả theme: bấm \"Áp dụng ngay\" (Root/Shizuku) hoặc \"Mở Theme Store\" rồi chọn Dùng thử / Áp dụng."
        return logs
    }

    /** Applies the whole `.theme` through ColorOS's ThemeApplyService (needs root or Shizuku). */
    fun applyFull(ctx: Context, theme: Theme, asRoot: Boolean): List<String> =
        ThemeApply.apply(ctx, theme, asRoot)

    /** Pure parsing part: reads a `.theme` file into [dir]. Returns null and fills [logs] on error. */
    internal fun extract(file: File, dir: File, dw: Int, dh: Int, logs: MutableList<String>, source: String = "OPPO .theme"): Theme? {
        val zip = try {
            ZipFile(file)
        } catch (t: Throwable) {
            logs += "✗ Không mở được file .theme: ${t.message}"
            return null
        }
        zip.use { z ->
            val entries = z.entries().asSequence().filter { !it.isDirectory }.toList()
            val byName = entries.associateBy { it.name }
            val infoEntry = byName["themeInfo.xml"] ?: byName["ThemeInfo.xml"] ?: byName["description.xml"]
            if (infoEntry == null) {
                logs += "✗ File không phải theme OPPO (.theme) — thiếu themeInfo.xml"
                return null
            }

            val info = z.getInputStream(infoEntry).use { readText(it, 1 shl 20) }
            val title = tag(info, "Summary").ifBlank { tag(info, "Name") }.ifBlank { tag(info, "Title") }
                .ifBlank { file.nameWithoutExtension }
            val author = tag(info, "Author")
            val desc = tag(info, "Description").ifBlank { tag(info, "Summary") }
            val version = listOf(tag(info, "VersionName"), tag(info, "VersionCode"))
                .filter { it.isNotBlank() }.joinToString(".")
            val uuid = tag(info, "UUID").ifBlank { tag(info, "PackageName") }
            val declared = allTags(info, "package", "name")
            val components = declared.ifEmpty { entries.map { it.name.substringBefore('/') }.distinct() }
            val resolutions = allTags(info, "resolution")

            // ---- previews (picture/res/drawable-*): pick the folder matching this screen
            val pics = entries.filter { it.name.startsWith("picture/", true) && isImageName(it.name) }
            val previews = mutableListOf<String>()
            val wanted = listOf("preview_lock", "preview_launcher", "preview_home", "preview_menu", "preview_set", "thumbnail")
            for (key in wanted) {
                val hit = pics.filter { it.name.substringAfterLast('/').startsWith(key, true) }
                    .minByOrNull { resScore(it.name, dw, dh) } ?: continue
                val out = File(dir, "previews/${key}_${previews.size}.${ext(hit.name)}")
                out.parentFile?.mkdirs()
                z.getInputStream(hit).use { ins -> out.outputStream().use { ins.copyTo(it) } }
                if (previews.size < 3) previews += out.absolutePath
            }
            if (previews.isEmpty()) {
                pics.minByOrNull { resScore(it.name, dw, dh) }?.let { e ->
                    val out = File(dir, "previews/preview.${ext(e.name)}")
                    out.parentFile?.mkdirs()
                    z.getInputStream(e).use { ins -> out.outputStream().use { ins.copyTo(it) } }
                    previews += out.absolutePath
                }
            }

            // ---- wallpaper + keyguard wallpaper
            var wallpaper: File? = null
            var lockWallpaper: File? = null
            byName["wallpaper"]?.let { e ->
                val res = extractWallpapers(z, e, dir, dw, dh)
                wallpaper = res.first
                lockWallpaper = res.second
            }
            if (wallpaper == null) {
                // Some older packages store the wallpaper as a plain image named "wallpaper".
                val raw = byName.entries.firstOrNull { it.key.equals("wallpaper", true) && isImageName(it.key) }
                if (raw != null) {
                    val out = File(dir, "wallpaper.${ext(raw.key)}")
                    z.getInputStream(raw.value).use { ins -> out.outputStream().use { ins.copyTo(it) } }
                    wallpaper = out
                }
            }

            // ---- lockscreen: background of lockstyle/advance
            var lockStyle = false
            byName["lockscreen/lockstyle"]?.let { e ->
                val res = extractLockStyle(z, e, dir, dw, dh)
                lockStyle = res.first
                if (lockWallpaper == null) lockWallpaper = res.second
            }

            // ---- font + icon pack
            val font = (byName["fonts"] ?: byName["font"])?.let { extractFont(z, it, dir) }
            val icons = byName["icons"]?.let { e ->
                val out = File(dir, "icons.zip")
                z.getInputStream(e).use { ins -> out.outputStream().use { ins.copyTo(it) } }
                out
            }

            return Theme(
                id = dir.name,
                title = title,
                author = author,
                desc = desc,
                version = version,
                uuid = uuid,
                source = source,
                dir = dir.absolutePath,
                file = file.absolutePath,
                previews = previews,
                wallpaper = wallpaper?.absolutePath,
                lockWallpaper = lockWallpaper?.absolutePath,
                font = font?.absolutePath,
                icons = icons?.absolutePath,
                components = components,
                resolutions = resolutions,
                size = entries.sumOf { if (it.size > 0) it.size else 0L },
                lockStyle = lockStyle
            )
        }
    }

    // ---------------------------------------------------------------- extraction helpers

    private fun readText(ins: InputStream, limit: Int): String {
        val buf = ins.readBytes()
        return if (buf.size > limit) String(buf, 0, limit, Charsets.UTF_8) else String(buf, Charsets.UTF_8)
    }

    private fun tag(xml: String, name: String): String {
        val m = Regex("<$name(?:\\s[^>]*)?>(.*?)</$name>", RegexOption.DOT_MATCHES_ALL).find(xml) ?: return ""
        return m.groupValues[1].replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "").trim()
    }

    private fun allTags(xml: String, name: String, attr: String? = null): List<String> {
        if (attr == null) {
            return Regex("<$name(?:\\s[^>]*)?>(.*?)</$name>", RegexOption.DOT_MATCHES_ALL).findAll(xml)
                .map { it.groupValues[1].trim() }.filter { it.isNotEmpty() }.toList()
        }
        val re = Regex("<$name\\b[^>]*\\b$attr=\"([^\"]+)\"")
        return re.findAll(xml).map { it.groupValues[1].trim() }.filter { it.isNotEmpty() }.toList()
    }

    private fun isImageName(name: String): Boolean {
        val n = name.lowercase()
        return n.endsWith(".png") || n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".webp")
    }

    private fun ext(name: String): String = when {
        name.endsWith(".png", true) -> "png"
        name.endsWith(".webp", true) -> "webp"
        else -> "jpg"
    }

    /** Distance between the resolution folder in [path] (…-2400x1080/…) and the screen. */
    private fun resScore(path: String, dw: Int, dh: Int): Long {
        val m = Regex("-(\\d+)x(\\d+)/").find(path) ?: return Long.MAX_VALUE / 4
        val a = m.groupValues[1].toLongOrNull() ?: return Long.MAX_VALUE / 4
        val b = m.groupValues[2].toLongOrNull() ?: return Long.MAX_VALUE / 4
        val area = maxOf(a, b) * minOf(a, b)
        return kotlin.math.abs(area - dw.toLong() * dh)
    }

    /** Opens a nested zip entry of a `.theme` package. */
    private fun openNested(z: ZipFile, entry: ZipEntry): ZipInputStream =
        ZipInputStream(BufferedInputStream(z.getInputStream(entry), 1 shl 16))

    private fun extractWallpapers(z: ZipFile, entry: ZipEntry, dir: File, dw: Int, dh: Int): Pair<File?, File?> {
        var home: Pair<String, Long>? = null
        var lock: Pair<String, Long>? = null
        val data = HashMap<String, ByteArray>() // keep only the two best images (small)
        try {
            openNested(z, entry).use { zin ->
                while (true) {
                    val e = zin.nextEntry ?: break
                    if (e.isDirectory || !isImageName(e.name)) continue
                    val score = resScore(e.name, dw, dh)
                    val isLock = e.name.contains("keyguard", true) || e.name.contains("lock", true)
                    if (isLock) {
                        if (lock == null || score < lock!!.second) {
                            lock = e.name to score
                            data["lock"] = readLimited(zin, 24 * 1024 * 1024)
                        }
                    } else {
                        if (home == null || score < home!!.second) {
                            home = e.name to score
                            data["home"] = readLimited(zin, 24 * 1024 * 1024)
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            // fall through with what we have
        }
        val homeFile = home?.let { (name, _) ->
            val out = File(dir, "wallpaper.${ext(name)}")
            data["home"]?.let { out.writeBytes(it) }
            out
        }
        val lockFile = lock?.let { (name, _) ->
            val out = File(dir, "lock_wallpaper.${ext(name)}")
            data["lock"]?.let { out.writeBytes(it) }
            out
        }
        return homeFile to lockFile
    }

    private fun readLimited(ins: InputStream, max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(1 shl 15)
        var total = 0
        while (true) {
            val r = ins.read(buf)
            if (r < 0) break
            total += r
            if (total > max) break
            out.write(buf, 0, r)
        }
        return out.toByteArray()
    }

    /** Returns (hasManifest, lockBackground). */
    private fun extractLockStyle(z: ZipFile, entry: ZipEntry, dir: File, dw: Int, dh: Int): Pair<Boolean, File?> {
        val g = gcd(dw, dh)
        // OPPO names the lockscreen background after the screen ratio, long side first (2400x1080 -> 20x9).
        val ratio = "${maxOf(dw, dh) / g}x${minOf(dw, dh) / g}"
        var hasManifest = false
        val candidates = mutableListOf<String>()
        val blobs = HashMap<String, ByteArray>()
        try {
            openNested(z, entry).use { zin ->
                while (true) {
                    val e = zin.nextEntry ?: break
                    if (e.isDirectory) continue
                    val name = e.name
                    if (name.endsWith("advance/manifest.xml", true)) {
                        hasManifest = true
                        continue
                    }
                    if (!isImageName(name)) continue
                    val base = name.substringAfterLast('/').lowercase()
                    if (!base.startsWith("bg")) continue
                    candidates += name
                    if (blobs.size < 24) blobs[name] = readLimited(zin, 16 * 1024 * 1024)
                }
            }
        } catch (t: Throwable) {
            // ignore broken lockstyle
        }
        val pick = candidates.firstOrNull { it.contains("bg_$ratio.", true) }
            ?: candidates.firstOrNull { it.substringAfterLast('/').equals("bg.jpg", true) || it.substringAfterLast('/').equals("bg.png", true) }
            ?: candidates.minByOrNull { resScore(it, dw, dh) }
        val out = pick?.let { name ->
            val file = File(dir, "lock_bg.${ext(name)}")
            blobs[name]?.let { file.writeBytes(it) }
            file
        }
        return hasManifest to out
    }

    private fun extractFont(z: ZipFile, entry: ZipEntry, dir: File): File? {
        try {
            openNested(z, entry).use { zin ->
                while (true) {
                    val e = zin.nextEntry ?: break
                    if (e.isDirectory) continue
                    val n = e.name.lowercase()
                    if (!(n.endsWith(".ttf") || n.endsWith(".otf") || n.endsWith(".ttc"))) continue
                    val out = File(dir, "font.ttf")
                    out.outputStream().use { os ->
                        val buf = ByteArray(1 shl 16)
                        while (true) {
                            val r = zin.read(buf)
                            if (r < 0) break
                            os.write(buf, 0, r)
                        }
                    }
                    return out
                }
            }
        } catch (t: Throwable) {
            // ignore
        }
        return null
    }

    private fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

    // ---------------------------------------------------------------- actions

    /**
     * Hands the `.theme` file to ColorOS's Theme Store: the store shows its own preview page
     * with the "Dùng thử" (trial) / "Áp dụng" button, which is the only way to apply the
     * lockscreen script, status bar, launcher and system UI parts of an OPPO theme.
     */
    fun openInThemeStore(ctx: Context, theme: Theme): List<String> {
        val out = mutableListOf<String>()
        val src = File(theme.file)
        if (!src.exists()) return listOf("✗ Không còn file .theme gốc — nhập lại theme")

        val name = Wallpapers.safeName(theme.title) + ".theme"
        val uri = Wallpapers.saveToDownloads(ctx, src, name, "application/octet-stream")
        val publicPath = File(
            File(Environment.getExternalStorageDirectory(), Environment.DIRECTORY_DOWNLOADS),
            "PerfBoost/$name"
        ).absolutePath

        val extras = android.os.Bundle().apply {
            putString("themePath", publicPath)
            putString("theme_path", publicPath)
            putString("filePath", publicPath)
            putString("path", publicPath)
            putString("zipPath", publicPath)
            putString("themeName", theme.title)
            putString("themeId", theme.uuid)
            if (uri != null) {
                putParcelable(Intent.EXTRA_STREAM, uri)
                putString(Intent.EXTRA_TEXT, uri.toString())
            }
        }

        // 1) Theme Store's own "preview theme" activity, exported for the file manager.
        for (pkg in STORE_PACKAGES) {
            for (action in listOf(ACTION_PREVIEW, ACTION_PREVIEW_OLD)) {
                val i = Intent(action).setPackage(pkg)
                i.putExtras(extras)
                if (start(ctx, i)) {
                    out += "✓ Đã mở Theme Store — bấm Dùng thử / Áp dụng để dùng cả theme"
                    return out
                }
            }
        }

        // 2) Same activity by explicit component, with the content URI as data.
        for (pkg in STORE_PACKAGES) {
            val i = Intent(ACTION_PREVIEW).setClassName(pkg, DETAIL_ACTIVITY)
            i.putExtras(extras)
            if (uri != null) i.setDataAndType(uri, "application/octet-stream")
            if (start(ctx, i)) {
                out += "✓ Đã mở Theme Store — bấm Dùng thử / Áp dụng để dùng cả theme"
                return out
            }
        }

        // 3) Generic "open with" on the exported file.
        if (uri != null) {
            for (mime in listOf("application/octet-stream", "*/*")) {
                for (pkg in STORE_PACKAGES) {
                    val i = Intent(Intent.ACTION_VIEW).setPackage(pkg).setDataAndType(uri, mime)
                    if (start(ctx, i)) {
                        out += "✓ Đã gửi file .theme sang Theme Store"
                        return out
                    }
                }
            }
            val chooser = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "*/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (start(ctx, Intent.createChooser(chooser, "Mở .theme bằng Theme Store"))) {
                out += "✓ Đã mở hộp thoại chọn ứng dụng — chọn Theme Store (主题商店)"
                return out
            }
        }

        out += "• Không gọi được Theme Store trực tiếp. File đã lưu ở Download/PerfBoost/$name"
        out += "  Mở File Manager → Download/PerfBoost → chạm file .theme → chọn Theme Store → Dùng thử"
        return out
    }

    private fun start(ctx: Context, intent: Intent): Boolean = try {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (intent.resolveActivity(ctx.packageManager) == null) false else {
            ctx.startActivity(intent)
            true
        }
    } catch (t: Throwable) {
        false
    }

    fun exportFont(ctx: Context, theme: Theme): String {
        val src = theme.font?.let { File(it) } ?: return "✗ Theme này không có font"
        return Wallpapers.export(ctx, src, "${Wallpapers.safeName(theme.title)}_font.ttf", "font/ttf")
    }

    fun exportIcons(ctx: Context, theme: Theme): String {
        val src = theme.icons?.let { File(it) } ?: return "✗ Theme này không có icon pack"
        return Wallpapers.export(ctx, src, "${Wallpapers.safeName(theme.title)}_icons.zip", "application/zip")
    }
}
