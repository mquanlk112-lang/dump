package com.mquan.perfboost

import android.app.WallpaperManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.ZipFile

/**
 * Xiaomi HyperOS / MIUI themes.
 *
 * Reads either a Theme Manager backup ("MIUI BACKUP" + Android Backup tar, what the Theme
 * Manager exports as .bak / .zip) or an .mtz package, and keeps the parts that are usable on a
 * non-Xiaomi phone: wallpaper, font (TTF/OTF), icon pack (PNG) and the preview images.
 *
 * The MAML lock screen, status bar, system UI and clock widgets are MIUI engine resources and
 * have no equivalent on ColorOS, so they are only listed, never applied.
 */
object MiuiTheme {

    data class Theme(
        val localId: String,
        val title: String,
        val author: String,
        val desc: String,
        val source: String,
        val dir: String,
        val previews: List<String>,
        val wallpaper: String?,
        val font: String?,
        val icons: String?,
        val codes: List<String>,
        val size: Long,
        val liveDay: String? = null,
        val liveNight: String? = null,
        val dock: Boolean = false
    )

    private const val PREFS = "perfboost"
    private const val KEY = "miui_themes"

    private val WANTED_CODES = setOf("wallpaper", "miwallpaper", "fonts", "icons")
    private val CONTENT_RE = Regex("/content/([^/]+)/([0-9a-fA-F-]{36})\\.mrc$")
    private val PREVIEW_RE = Regex("/preview/theme/([0-9a-fA-F-]{36})/(.+)$")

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
        val prev = o.optJSONArray("previews") ?: JSONArray()
        return Theme(
            localId = o.optString("localId"),
            title = o.optString("title"),
            author = o.optString("author"),
            desc = o.optString("desc"),
            source = o.optString("source"),
            dir = dir,
            previews = (0 until prev.length()).map { prev.optString(it) }.filter { File(it).exists() },
            wallpaper = o.optString("wallpaper").takeIf { it.isNotBlank() && File(it).exists() },
            font = o.optString("font").takeIf { it.isNotBlank() && File(it).exists() },
            icons = o.optString("icons").takeIf { it.isNotBlank() && File(it).exists() },
            codes = o.optJSONArray("codes")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList(),
            size = o.optLong("size"),
            liveDay = o.optString("liveDay").takeIf { it.isNotBlank() && File(it).exists() },
            liveNight = o.optString("liveNight").takeIf { it.isNotBlank() && File(it).exists() },
            dock = o.optBoolean("dock")
        )
    }

    private fun saveAll(ctx: Context, list: List<Theme>) {
        val arr = JSONArray()
        list.forEach { t ->
            arr.put(
                JSONObject()
                    .put("localId", t.localId)
                    .put("title", t.title)
                    .put("author", t.author)
                    .put("desc", t.desc)
                    .put("source", t.source)
                    .put("dir", t.dir)
                    .put("previews", JSONArray(t.previews))
                    .put("wallpaper", t.wallpaper ?: "")
                    .put("font", t.font ?: "")
                    .put("icons", t.icons ?: "")
                    .put("codes", JSONArray(t.codes))
                    .put("size", t.size)
                    .put("liveDay", t.liveDay ?: "")
                    .put("liveNight", t.liveNight ?: "")
                    .put("dock", t.dock)
            )
        }
        ctx.getSharedPreferences(PREFS, 0).edit().putString(KEY, arr.toString()).apply()
    }

    fun clearAll(ctx: Context) {
        val old = loadAll(ctx)
        old.forEach { runCatching { File(it.dir).deleteRecursively() } }
        File(ctx.filesDir, "miui").deleteRecursively()
        ctx.getSharedPreferences(PREFS, 0).edit().remove(KEY).apply()
    }

    // ---------------------------------------------------------------- tar

    private class Entry(val name: String, val size: Long, val type: Char)

    private class Tar(private val ins: InputStream) {
        fun next(): Entry? {
            val h = ByteArray(512)
            var off = 0
            while (off < 512) {
                val r = ins.read(h, off, 512 - off)
                if (r < 0) break
                off += r
            }
            if (off < 512) return null
            if (h.all { it == 0.toByte() }) return null
            var name = String(h, 0, 100, Charsets.UTF_8).substringBefore('\u0000').trim()
            val prefix = String(h, 345, 155, Charsets.UTF_8).substringBefore('\u0000').trim()
            if (prefix.isNotEmpty()) name = "$prefix/$name"
            return Entry(name, size(h, 124, 12), h[156].toInt().toChar())
        }

        fun readBytes(e: Entry): ByteArray {
            val out = ByteArray(e.size.coerceIn(0, 8L * 1024 * 1024).toInt())
            var got = 0
            while (got < out.size) {
                val r = ins.read(out, got, out.size - got)
                if (r < 0) break
                got += r
            }
            var left = e.size - out.size
            skip(left)
            skipPad(e.size)
            return if (got == out.size) out else out.copyOf(got)
        }

        fun copyTo(e: Entry, out: File) {
            out.parentFile?.mkdirs()
            FileOutputStream(out).use { fos ->
                val buf = ByteArray(1 shl 16)
                var left = e.size
                while (left > 0) {
                    val r = ins.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (r < 0) break
                    fos.write(buf, 0, r)
                    left -= r
                }
            }
            skipPad(e.size)
        }

        fun skip(e: Entry) {
            skip(e.size)
            skipPad(e.size)
        }

        private fun skipPad(size: Long) {
            val pad = ((512 - (size % 512)) % 512).toInt()
            if (pad > 0) skip(pad.toLong())
        }

        private fun skip(n0: Long) {
            var left = n0
            val buf = ByteArray(1 shl 16)
            while (left > 0) {
                val r = ins.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (r < 0) break
                left -= r
            }
        }

        private fun size(h: ByteArray, off: Int, len: Int): Long {
            if (h[off].toInt() and 0x80 != 0) {
                var v = 0L
                for (i in 1 until len) v = (v shl 8) or (h[off + i].toLong() and 0xff)
                return v
            }
            val s = String(h, off, len).substringBefore('\u0000').trim()
            return s.toLongOrNull(8) ?: 0L
        }
    }

    private fun readLine(ins: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = ins.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString().trimEnd('\r')
            if (sb.length > 512) return sb.toString()
            sb.append(b.toChar())
        }
    }

    /** Opens the tar payload of a MIUI backup, skipping the "MIUI BACKUP" and "ANDROID BACKUP" headers. */
    private fun openBackup(file: File): InputStream? {
        val raw = BufferedInputStream(FileInputStream(file), 1 shl 16)
        val first = readLine(raw)
        if (first == null || !first.startsWith("MIUI")) {
            raw.close()
            return null
        }
        var guard = 0
        while (guard++ < 12) {
            val l = readLine(raw) ?: break
            if (l.startsWith("ANDROID BACKUP")) {
                readLine(raw) // version
                val compressed = readLine(raw)?.trim()?.toIntOrNull() ?: 0
                val enc = readLine(raw)?.trim() ?: "none"
                if (enc != "none") {
                    raw.close()
                    return null
                }
                return if (compressed == 1) GZIPInputStream(raw) else raw
            }
        }
        raw.close()
        return null
    }

    // ---------------------------------------------------------------- import: backup

    private fun localized(o: JSONObject?): String {
        if (o == null) return ""
        val fb = o.optString("fallback")
        if (fb.isNotBlank()) return fb
        val it = o.keys()
        while (it.hasNext()) {
            val v = o.optString(it.next())
            if (v.isNotBlank()) return v
        }
        return ""
    }

    private fun subsOf(meta: JSONObject): List<Pair<String, String>> {
        val arr = meta.optJSONArray("subResources") ?: return emptyList()
        val out = mutableListOf<Pair<String, String>>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val code = o.optString("resourceCode")
            val id = o.optString("localId")
            if (code.isNotEmpty() && id.isNotEmpty()) out += code to id
        }
        return out
    }

    fun importBackup(ctx: Context, file: File): List<String> {
        clearAll(ctx)
        val logs = mutableListOf<String>()
        val themes = extractBackup(file, File(ctx.filesDir, "miui").apply { mkdirs() }, logs)
        if (themes.isNotEmpty()) saveAll(ctx, themes)
        return logs
    }

    /** Pure parsing part: no Android APIs, so it can be unit tested on a desktop JVM. */
    internal fun extractBackup(file: File, base: File, logs: MutableList<String>): List<Theme> {
        // pass 1: theme metadata + which theme is currently applied
        val metas = LinkedHashMap<String, JSONObject>()
        var usingName: String? = null
        openBackup(file)?.use { ins ->
            val tar = Tar(ins)
            while (true) {
                val e = tar.next() ?: break
                val n = e.name
                when {
                    n.contains("/meta/theme/") && n.endsWith(".mrm") -> {
                        val json = runCatching { JSONObject(String(tar.readBytes(e), Charsets.UTF_8)) }.getOrNull()
                        if (json != null) {
                            val id = json.optString("localId").ifBlank { n.substringAfterLast('/').removeSuffix(".mrm") }
                            metas[id] = json
                        }
                    }
                    n.endsWith("selected_theme_components.xml") -> {
                        val s = String(tar.readBytes(e), Charsets.UTF_8)
                        usingName = Regex("LAST_USING_THEME_NAME\"[^>]*>([^<]+)<").find(s)?.groupValues?.get(1)
                    }
                    else -> tar.skip(e)
                }
            }
        } ?: run {
            logs += "✗ Không đọc được header MIUI BACKUP (file .bak hỏng hoặc bị mã hóa)"
            return emptyList()
        }

        if (metas.isEmpty()) {
            logs += "✗ Không tìm thấy theme nào trong bản sao lưu (cần backup của Theme Manager)"
            return emptyList()
        }

        val picked = metas.values.sortedByDescending { it.optLong("size") }.take(8)

        // map of component "code|localId" -> theme localId, to route content files
        val compOwner = HashMap<String, String>()
        val themeDir = HashMap<String, File>()
        for (meta in picked) {
            val id = meta.optString("localId")
            themeDir[id] = File(base, id).apply { mkdirs() }
            subsOf(meta).filter { it.first in WANTED_CODES }.forEach { (code, cid) ->
                compOwner["$code|$cid"] = id
            }
        }

        // pass 2: previews + the few usable components
        val prevCount = HashMap<String, Int>()
        openBackup(file)?.use { ins ->
            val tar = Tar(ins)
            while (true) {
                val e = tar.next() ?: break
                val n = e.name
                val pv = PREVIEW_RE.find(n)
                val ct = CONTENT_RE.find(n)
                when {
                    pv != null && pv.groupValues[1] in themeDir -> {
                        val id = pv.groupValues[1]
                        val name = pv.groupValues[2].substringAfterLast('/')
                        if (name.endsWith(".jpg", true) || name.endsWith(".png", true) || name.endsWith(".webp", true)) {
                            val c = prevCount[id] ?: 0
                            if (c < 20) {
                                tar.copyTo(e, File(themeDir[id]!!, "previews/$name"))
                                prevCount[id] = c + 1
                            } else tar.skip(e)
                        } else tar.skip(e)
                    }
                    ct != null -> {
                        val code = ct.groupValues[1]
                        val cid = ct.groupValues[2]
                        val owner = compOwner["$code|$cid"]
                        if (owner != null) {
                            tar.copyTo(e, File(themeDir[owner]!!, "raw_$code.bin"))
                        } else tar.skip(e)
                    }
                    else -> tar.skip(e)
                }
            }
        }

        val themes = mutableListOf<Theme>()
        for (meta in picked) {
            val id = meta.optString("localId")
            val dir = themeDir[id] ?: continue
            val live = postLive(dir)
            val wallpaper = postWallpaper(dir, live.day)
            val font = postFont(dir)
            val icons = postIcons(dir)
            val previews = File(dir, "previews").listFiles()
                ?.filter { it.isFile }
                ?.sortedWith(compareBy({ previewRank(it.name) }, { it.name }))
                ?.map { it.absolutePath }
                ?: emptyList()
            val title = localized(meta.optJSONObject("titles")).ifBlank { id.take(8) }
            themes += Theme(
                localId = id,
                title = title,
                author = localized(meta.optJSONObject("authors")).ifBlank { localized(meta.optJSONObject("designers")) },
                desc = localized(meta.optJSONObject("descriptions")),
                source = "HyperOS backup",
                dir = dir.absolutePath,
                previews = previews,
                wallpaper = wallpaper,
                font = font,
                icons = icons,
                codes = subsOf(meta).map { it.first }.distinct(),
                size = meta.optLong("size"),
                liveDay = live.day,
                liveNight = live.night,
                dock = live.dock
            )
        }

        logs += "✓ Đã nhập ${themes.size} theme từ bản sao lưu HyperOS"
        if (!usingName.isNullOrBlank()) logs += "• Theme đang dùng trên máy Xiaomi: $usingName"
        themes.forEach { t ->
            val has = buildList {
                if (t.wallpaper != null) add("hình nền")
                if (t.font != null) add("font")
                if (t.icons != null) add("icon")
            }
            logs += "• ${t.title}: ${if (has.isEmpty()) "chỉ có thành phần MIUI (không dùng được trên ColorOS)" else has.joinToString(", ")}"
        }
        logs += "• Khóa màn hình MAML / status bar / widget chỉ chạy trên HyperOS — không áp được trên ColorOS."
        return themes
    }

    private fun previewRank(name: String): Int = when {
        name.contains("lockscreen", true) -> 0
        name.contains("launcher", true) -> 1
        name.contains("miwallpaper", true) -> 2
        name.contains("icons", true) -> 3
        name.contains("wallpaper", true) -> 4
        else -> 5
    }

    // ---------------------------------------------------------------- post process

    private fun isImage(f: File): Boolean {
        val b = ByteArray(4)
        FileInputStream(f).use { if (it.read(b) < 4) return false }
        val b0 = b[0].toInt() and 0xff
        val b1 = b[1].toInt() and 0xff
        return (b0 == 0xFF && b1 == 0xD8) ||
            (b0 == 0x89 && b1 == 'P'.code) ||
            (b0 == 'R'.code && b1 == 'I'.code)
    }

    private fun isPng(f: File): Boolean {
        val b = ByteArray(4)
        FileInputStream(f).use { if (it.read(b) < 4) return false }
        return (b[0].toInt() and 0xff) == 0x89 && b[1].toInt() == 'P'.code
    }

    private fun isFont(f: File): Boolean {
        val b = ByteArray(4)
        FileInputStream(f).use { if (it.read(b) < 4) return false }
        val tag = String(b, Charsets.ISO_8859_1)
        return tag == "OTTO" || tag == "ttcf" || (b[0].toInt() == 0 && b[1].toInt() == 1 && b[2].toInt() == 0 && b[3].toInt() == 0)
    }

    private fun isZip(f: File): Boolean {
        val b = ByteArray(4)
        FileInputStream(f).use { if (it.read(b) < 4) return false }
        return b[0].toInt() == 'P'.code && b[1].toInt() == 'K'.code
    }

    internal data class Live(val day: String?, val night: String?, val dock: Boolean)

    /** Pulls the day / night pictures and the glass-dock flag out of a MIUI miwallpaper archive. */
    private fun postLive(dir: File): Live {
        val raw = File(dir, "raw_miwallpaper.bin")
        if (!raw.exists()) return Live(null, null, false)
        var day: File? = null
        var night: File? = null
        var dock = false
        if (isZip(raw)) {
            try {
                ZipFile(raw).use { zip ->
                    for (e in zip.entries()) {
                        if (e.isDirectory) continue
                        val n = e.name.lowercase()
                        when {
                            n.endsWith(".xml") -> {
                                val s = zip.getInputStream(e).use { it.readBytes().toString(Charsets.UTF_8) }
                                if (s.contains("blur=", true) && s.contains("cornerRadius", true)) dock = true
                            }
                            n.endsWith(".jpg") || n.endsWith(".png") || n.endsWith(".webp") -> {
                                val isNight = n.contains("night")
                                if ((isNight && night == null) || (!isNight && day == null)) {
                                    val ext = n.substringAfterLast('.')
                                    val out = File(dir, if (isNight) "live_night.$ext" else "live_day.$ext")
                                    zip.getInputStream(e).use { ins -> out.outputStream().use { ins.copyTo(it) } }
                                    if (isNight) night = out else day = out
                                }
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
            }
        }
        raw.delete()
        if (day == null && night != null) day = night
        if (night == null && day != null) night = day
        return Live(day?.absolutePath, night?.absolutePath, dock)
    }

    private fun postWallpaper(dir: File, liveDay: String?): String? {
        val raw = File(dir, "raw_wallpaper.bin")
        var out: File? = null
        if (raw.exists()) {
            if (isImage(raw)) {
                out = File(dir, if (isPng(raw)) "wallpaper.png" else "wallpaper.jpg")
                raw.copyTo(out, overwrite = true)
            } else if (isZip(raw)) {
                out = extractFirstImage(raw, dir, "wallpaper")
            }
            raw.delete()
        }
        return out?.absolutePath ?: liveDay
    }

    private fun extractFirstImage(zipFile: File, dir: File, base: String): File? {
        return try {
            ZipFile(zipFile).use { zip ->
                val entries = zip.entries().asSequence()
                    .filter { !it.isDirectory && (it.name.endsWith(".jpg", true) || it.name.endsWith(".png", true) || it.name.endsWith(".jpeg", true)) }
                    .toList()
                // prefer the day portrait wallpaper, otherwise the biggest image
                val best = entries.firstOrNull { it.name.contains("day", true) }
                    ?: entries.maxByOrNull { it.size }
                    ?: return null
                val ext = if (best.name.endsWith(".png", true)) "png" else "jpg"
                val out = File(dir, "$base.$ext")
                zip.getInputStream(best).use { ins -> out.outputStream().use { ins.copyTo(it) } }
                out
            }
        } catch (t: Throwable) {
            null
        }
    }

    private fun postFont(dir: File): String? {
        val raw = File(dir, "raw_fonts.bin")
        if (!raw.exists()) return null
        if (!isFont(raw)) {
            raw.delete()
            return null
        }
        val out = File(dir, "font.ttf")
        raw.renameTo(out)
        return out.absolutePath
    }

    private fun postIcons(dir: File): String? {
        val raw = File(dir, "raw_icons.bin")
        if (!raw.exists()) return null
        if (!isZip(raw)) {
            raw.delete()
            return null
        }
        val out = File(dir, "icons.zip")
        raw.renameTo(out)
        return out.absolutePath
    }

    // ---------------------------------------------------------------- import: mtz

    private fun tag(xml: String, name: String): String {
        val m = Regex("<$name[^>]*>(.*?)</$name>", RegexOption.DOT_MATCHES_ALL).find(xml) ?: return ""
        return m.groupValues[1].trim()
    }

    fun importMtz(ctx: Context, file: File): List<String> {
        val logs = mutableListOf<String>()
        val zip = try {
            ZipFile(file)
        } catch (t: Throwable) {
            return listOf("✗ Không mở được file .mtz: ${t.message}")
        }
        zip.use { z ->
            val names = z.entries().asSequence().map { it.name }.toList()
            if (names.none { it.equals("description.xml", true) }) {
                return listOf("✗ File .mtz không có description.xml")
            }
            val descXml = z.getEntry(names.first { it.equals("description.xml", true) })?.let {
                z.getInputStream(it).use { s -> s.readBytes().toString(Charsets.UTF_8) }
            } ?: ""
            val title = tag(descXml, "title").ifBlank { file.nameWithoutExtension }
            val author = tag(descXml, "author").ifBlank { tag(descXml, "designer") }
            val desc = tag(descXml, "description")

            clearAll(ctx)
            val id = "mtz" + file.length().toString(16)
            val dir = File(ctx.filesDir, "miui/$id").apply { mkdirs() }

            var wallpaper: File? = null
            var font: File? = null
            var icons: File? = null
            var liveDay: File? = null
            var liveNight: File? = null
            val previews = mutableListOf<String>()
            var total = 0L

            for (name in names) {
                val e = z.getEntry(name) ?: continue
                if (e.isDirectory) continue
                total += e.size
                val low = name.lowercase()
                val base = low.substringAfterLast('/')
                when {
                    low.contains("preview") && (base.endsWith(".jpg") || base.endsWith(".png") || base.endsWith(".webp")) -> {
                        if (previews.size < 12) {
                            val out = File(dir, "previews/${base}")
                            out.parentFile?.mkdirs()
                            z.getInputStream(e).use { ins -> out.outputStream().use { ins.copyTo(it) } }
                            previews += out.absolutePath
                        }
                    }
                    (low.startsWith("wallpaper/") || low == "wallpaper") && (base.endsWith(".jpg") || base.endsWith(".png")) -> {
                        if (wallpaper == null || base.contains("default") || base.contains("home")) {
                            val out = File(dir, "wallpaper.${if (base.endsWith(".png")) "png" else "jpg"}")
                            z.getInputStream(e).use { ins -> out.outputStream().use { ins.copyTo(it) } }
                            wallpaper = out
                        }
                    }
                    (low.startsWith("miwallpaper/") || low.startsWith("livewallpaper/")) &&
                        (base.endsWith(".jpg") || base.endsWith(".png")) -> {
                        val isNight = base.contains("night")
                        if ((isNight && liveNight == null) || (!isNight && liveDay == null)) {
                            val out = File(dir, if (isNight) "live_night.${base.substringAfterLast('.')}" else "live_day.${base.substringAfterLast('.')}")
                            z.getInputStream(e).use { ins -> out.outputStream().use { ins.copyTo(it) } }
                            if (isNight) liveNight = out else liveDay = out
                        }
                    }
                    (low.startsWith("fonts/") || low.startsWith("font/")) && (base.endsWith(".ttf") || base.endsWith(".otf") || base.endsWith(".ttc")) -> {
                        if (font == null) {
                            val out = File(dir, "font.ttf")
                            z.getInputStream(e).use { ins -> out.outputStream().use { ins.copyTo(it) } }
                            font = out
                        }
                    }
                    (low == "icons" || low.startsWith("icons/")) && (base == "icons" || base.endsWith(".zip")) -> {
                        if (icons == null) {
                            val out = File(dir, "icons.zip")
                            z.getInputStream(e).use { ins -> out.outputStream().use { ins.copyTo(it) } }
                            icons = out
                        }
                    }
                }
            }

            val codes = buildList {
                add("lockscreen")
                if (wallpaper != null) add("wallpaper")
                if (font != null) add("fonts")
                if (icons != null) add("icons")
            }
            val theme = Theme(
                localId = id,
                title = title,
                author = author,
                desc = desc,
                source = "MTZ",
                dir = dir.absolutePath,
                previews = previews,
                wallpaper = wallpaper?.absolutePath,
                font = font?.absolutePath,
                icons = icons?.absolutePath,
                codes = codes,
                size = total,
                liveDay = liveDay?.absolutePath,
                liveNight = (liveNight ?: liveDay)?.absolutePath,
                dock = false
            )
            saveAll(ctx, listOf(theme))
            logs += "✓ Đã nhập theme .mtz: $title${if (author.isNotBlank()) " — $author" else ""}"
            logs += "• ${listOfNotNull("hình nền".takeIf { wallpaper != null }, "font".takeIf { font != null }, "icon".takeIf { icons != null }).ifEmpty { listOf("không có phần nào dùng được trên ColorOS") }.joinToString(", ")}"
            logs += "• Khóa màn hình MAML / status bar / widget chỉ chạy trên HyperOS — không áp được trên ColorOS."
        }
        return logs
    }

    // ---------------------------------------------------------------- actions

    /** target: 1 = home, 2 = lock, other = both. Each screen is applied on its own so a
     *  ROM blocking the lock screen (ColorOS) still gets the home screen set. */
    fun setWallpaper(ctx: Context, file: File, target: Int): List<String> {
        val out = mutableListOf<String>()
        val bmp: Bitmap = try {
            decode(file, 2160)
        } catch (t: Throwable) {
            null
        } ?: return listOf("✗ Không đọc được ảnh hình nền")

        val wm = WallpaperManager.getInstance(ctx)
        val allowed = runCatching { wm.isSetWallpaperAllowed }.getOrDefault(true)
        if (!allowed) {
            out += "• ROM không cho app đặt hình nền trực tiếp — mở trình đặt hình nền của hệ thống"
            out += openWallpaperPicker(ctx, file)
            return out
        }

        if (target != 2) out += trySet(wm, bmp, WallpaperManager.FLAG_SYSTEM, "màn hình chính")
        if (target != 1) {
            val lock = trySet(wm, bmp, WallpaperManager.FLAG_LOCK, "màn hình khóa")
            out += lock
            if (lock.startsWith("✗")) {
                out += "• Dùng \"Mở trình đặt hình nền của máy\" trong hộp thoại để đặt màn hình khóa bằng ứng dụng hệ thống"
            }
        }
        return out
    }

    private fun trySet(wm: WallpaperManager, bmp: Bitmap, flag: Int, label: String): String =
        try {
            wm.setBitmap(bmp, null, true, flag)
            "✓ Đã đặt hình nền $label"
        } catch (t: Throwable) {
            "✗ Không đặt được $label: ${t.message ?: t.javaClass.simpleName}"
        }

    /** Hands the image to the system "set as wallpaper" screen — the fallback that works when
     *  the ROM refuses WallpaperManager calls from a normal app. */
    fun openWallpaperPicker(ctx: Context, file: File): String {
        return try {
            val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file)
            val i = Intent(Intent.ACTION_ATTACH_DATA).apply {
                setDataAndType(uri, "image/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra("mimeType", "image/*")
            }
            ctx.startActivity(Intent.createChooser(i, "Đặt hình nền").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "✓ Đã mở trình đặt hình nền — chọn Màn hình chính / Khóa / Cả hai"
        } catch (t: Throwable) {
            "✗ Không mở được trình đặt hình nền: ${t.message ?: t.javaClass.simpleName}"
        }
    }

    fun exportFont(ctx: Context, theme: Theme): String {
        val src = theme.font?.let { File(it) } ?: return "✗ Theme này không có font"
        return export(ctx, src, "${safeName(theme.title)}_font.ttf", "font/ttf")
    }

    fun exportIcons(ctx: Context, theme: Theme): String {
        val src = theme.icons?.let { File(it) } ?: return "✗ Theme này không có icon pack"
        return export(ctx, src, "${safeName(theme.title)}_icons.zip", "application/zip")
    }

    fun safeName(s: String): String =
        s.replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_").trim('_').ifBlank { "theme" }.take(40)

    fun export(ctx: Context, src: File, name: String, mime: String): String {
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/PerfBoost")
                }
                val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: return "✗ Không tạo được file trong Download"
                ctx.contentResolver.openOutputStream(uri)?.use { out ->
                    src.inputStream().use { it.copyTo(out) }
                } ?: return "✗ Không ghi được file trong Download"
                "✓ Đã lưu Download/PerfBoost/$name"
            } else {
                val dir = File(ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "PerfBoost").apply { mkdirs() }
                val out = File(dir, name)
                src.inputStream().use { ins -> out.outputStream().use { ins.copyTo(it) } }
                "✓ Đã lưu ${out.absolutePath}"
            }
        } catch (t: Throwable) {
            "✗ Xuất file thất bại: ${t.message}"
        }
    }

    fun decode(file: File, maxW: Int = 540): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > maxW * 2) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }
}
