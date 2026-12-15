package com.mquan.perfboost

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Turns a Xiaomi theme (.mtz) into an OPPO ColorOS theme (.theme) so it can be applied by the
 * ColorOS theme engine ("full" apply: wallpaper, lock screen, icons, previews).
 *
 * What maps 1:1 between the two formats:
 *  - `wallpaper/default_wallpaper.*` + `default_lock_wallpaper.*` -> `wallpaper` zip
 *    (`oppo_default_wallpaper` / `oppo_default_keyguard_wallpaper`).
 *  - `icons` zip -> `icons` zip (`res/drawable-xxhdpi/<package>.png`, same naming as MIUI).
 *  - `preview/` images -> `picture/res/drawable-*` (`preview_lock`, `preview_launcher`, ...).
 *  - `lockscreen` (MAML `advance/` tree) -> `lockscreen/lockstyle`. Simple MIUI manifests are
 *    portable as-is; complex ones (binder commands, config.xml, animation graphs) are replaced
 *    by a clean ColorOS lock screen built from the theme's lock wallpaper + clock + slide unlock.
 *
 * Everything that is MIUI-only (status bar / launcher / system app resources, MAML widgets,
 * MIUI binder commands) has no ColorOS equivalent and is skipped.
 */
object MtzToOppo {

    data class Result(
        val file: File,
        val uuid: String,
        val title: String,
        val modules: List<String>,
        val notes: List<String>
    )

    /** Ratio folder names ColorOS uses under `advance/` (long side first, reduced). */
    private val RATIOS = listOf("16x9", "2x1", "11x5", "13x6", "19x9", "20x9", "67x30", "301x135", "403x180")

    private val MIUI_ONLY = listOf(
        "BinderCommand", "ExternalCommands", "config.xml", "DataCommand", "SensorCommand",
        "<WebView", "<Video", "<Maml", "version=\"2\"", "version='2'"
    )

    // ---------------------------------------------------------------- entry point

    /** Converts [mtz] and imports the result as an OPPO theme. Used right after an .mtz import. */
    fun convertAndImport(ctx: Context, mtz: File): List<String> {
        val dm = ctx.resources.displayMetrics
        val dw = maxOf(dm.widthPixels, dm.heightPixels).coerceAtLeast(1)
        val dh = minOf(dm.widthPixels, dm.heightPixels).coerceAtLeast(1)
        val editor = Shell.runLocal(arrayOf("getprop", "ro.oplus.theme.version"), 3000)
            .out.trim().ifBlank { "16000" }
        val outDir = File(ctx.filesDir, "convert").apply { mkdirs() }
        val logs = mutableListOf<String>()
        val res = convert(mtz, outDir, dw, dh, editor, logs) { bytes ->
            try {
                val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@convert null
                val out = java.io.ByteArrayOutputStream()
                val ok = bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                bmp.recycle()
                if (ok) out.toByteArray() else null
            } catch (t: Throwable) {
                null
            }
        } ?: return logs
        logs += "• Đã tạo theme OPPO từ .mtz: ${res.file.name} (${res.modules.joinToString(", ")})"
        logs += OppoTheme.importTheme(ctx, res.file, "MTZ → OPPO")
        return logs
    }

    /**
     * Pure JVM conversion (no Android APIs) so it can be unit tested.
     * Returns null when the .mtz has nothing ColorOS can use.
     */
    fun convert(
        src: File,
        outDir: File,
        dw: Int,
        dh: Int,
        editorVersion: String,
        logs: MutableList<String>,
        toPng: ((ByteArray) -> ByteArray?)? = null
    ): Result? {
        val zip = try {
            ZipFile(src)
        } catch (t: Throwable) {
            logs += "✗ Không mở được .mtz để chuyển sang OPPO: ${t.message}"
            return null
        }
        val work = File(outDir, "work_${System.currentTimeMillis().toString(16)}").apply { mkdirs() }
        try {
            zip.use { z ->
                val entries = z.entries().asSequence().filter { !it.isDirectory }.toList()
                val byName = entries.associateBy { it.name }

                val desc = byName.entries.firstOrNull { it.key.equals("description.xml", true) }
                    ?.let { readBytes(z, it.value, 512 * 1024)?.toString(Charsets.UTF_8) } ?: ""
                val title = tag(desc, "title").ifBlank { tag(tag(desc, "titles"), "title") }
                    .ifBlank { src.nameWithoutExtension }
                val author = tag(desc, "author").ifBlank { tag(desc, "designer") }
                val descText = tag(desc, "description")

                // ---- wallpaper (home + lock)
                var home: Pair<String, ByteArray>? = null
                var lock: Pair<String, ByteArray>? = null
                val wallFolder = entries.filter { it.name.startsWith("wallpaper/", true) && isImage(it.name) }
                for (e in wallFolder) {
                    val b = readBytes(z, e, 24 * 1024 * 1024) ?: continue
                    val isLock = e.name.contains("lock", true) || e.name.contains("keyguard", true)
                    if (isLock) {
                        if (lock == null || e.name.contains("default", true)) lock = e.name to b
                    } else {
                        if (home == null || e.name.contains("default", true)) home = e.name to b
                    }
                }
                // `wallpaper` can also be a nested zip (older / repacked themes)
                byName["wallpaper"]?.let { e ->
                    if (!isImage(e.name)) {
                        streamNestedImages(z, e, work, "wall")?.forEach { (n, f) ->
                            val b = f.readBytes()
                            val isLock = n.contains("lock", true) || n.contains("keyguard", true)
                            if (isLock) { if (lock == null) lock = n to b }
                            else if (home == null) home = n to b
                        }
                    }
                }

                // ---- icons / lockscreen nested zips
                val iconsTmp = nestedSource(z, entries, "icons", File(work, "icons_src.zip"))
                val lockTmp = nestedSource(z, entries, "lockscreen", File(work, "lock_src.zip"))

                // ---- previews
                val previews = LinkedHashMap<String, ByteArray>() // target name -> bytes
                var thumb: ByteArray? = null
                for (e in entries) {
                    if (!e.name.startsWith("preview/", true) || !isImage(e.name)) continue
                    val b = readBytes(z, e, 8 * 1024 * 1024) ?: continue
                    if (thumb == null) thumb = b
                    val low = e.name.lowercase()
                    val key = when {
                        low.contains("clock") -> null
                        low.contains("lockscreen") || low.contains("lock_") || low.contains("_lock") -> "preview_lock"
                        low.contains("launcher") || low.contains("home") -> "preview_launcher"
                        low.contains("icons") -> "preview_menu"
                        low.contains("statusbar") || low.contains("status_bar") -> "preview_set"
                        low.contains("contact") || low.contains("dial") -> "preview_dial"
                        low.contains("mms") || low.contains("sms") || low.contains("msg") -> "preview_msg"
                        else -> null
                    } ?: continue
                    if (!previews.containsKey(key)) previews[key] = b
                }

                val notes = mutableListOf<String>()
                val modules = mutableListOf<String>()

                // ---- build nested packages
                val wallpaperZip = File(work, "wallpaper.zip")
                val hasWall = home != null || lock != null
                if (hasWall) {
                    val h = home ?: lock!!
                    val l = lock ?: h
                    writeWallpaperZip(wallpaperZip, h, l, "${dw}x${dh}")
                    modules += "wallpaper"
                }

                val iconsZip = File(work, "icons.zip")
                val hasIcons = iconsTmp != null && buildIconsZip(iconsTmp, iconsZip, notes)
                if (hasIcons) modules += "icons"

                val lockZip = File(work, "lockstyle.zip")
                val lockBg = lock ?: home
                val hasLock = buildLockstyle(lockTmp, lockZip, lockBg, dw, dh, notes)
                if (hasLock) modules += "lockscreen"

                if (previews.isNotEmpty() || thumb != null) modules += "picture"
                modules.sort()

                if (modules.isEmpty() || modules == listOf("picture")) {
                    logs += "• .mtz này chỉ có phần MIUI (status bar / launcher / widget) hoặc font/ảnh xem trước — không có gì để tạo theme OPPO"
                    return null
                }

                val uuid = newUuid()
                val out = File(outDir, "mtz_${uuid.take(8)}.theme")
                val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

                ZipOutputStream(out.outputStream().buffered()).use { zo ->
                    zo.putNextEntry(ZipEntry("themeInfo.xml"))
                    zo.write(
                        themeInfoXml(title, author, descText, uuid, editorVersion, modules, dw, dh, now)
                            .toByteArray(Charsets.UTF_8)
                    )
                    zo.closeEntry()

                    if (hasWall) addFile(zo, "wallpaper", wallpaperZip)
                    if (hasIcons) addFile(zo, "icons", iconsZip)
                    if (hasLock) addFile(zo, "lockscreen/lockstyle", lockZip)

                    if (modules.contains("picture")) {
                        val folder = "picture/res/drawable-xxhdpi-${dw}x${dh}"
                        for ((k, raw) in previews) {
                            val v = toPng?.invoke(raw) ?: raw
                            putBytes(zo, "$folder/$k.png", v)
                            putBytes(zo, "picture/res/drawable-xxhdpi/$k.png", v)
                        }
                        val tRaw = thumb ?: previews.values.first()
                        val t = toPng?.invoke(tRaw) ?: tRaw
                        putBytes(zo, "$folder/thumbnail.png", t)
                        putBytes(zo, "picture/res/drawable-xxhdpi/thumbnail.png", t)
                    }
                }

                val skipped = entries.map { it.name.substringBefore('/') }.distinct().filter {
                    it == "com.android.systemui" || it == "com.miui.home" || it == "com.android.settings" ||
                        it == "com.android.contacts" || it == "com.android.mms" || it == "framework-miui-res" ||
                        it == "framework-res" || it == "miui.systemui.plugin" || it.startsWith("clock_") || it == "aod"
                }
                if (skipped.isNotEmpty()) {
                    notes += "• Bỏ qua phần chỉ chạy trên MIUI (status bar, launcher, app hệ thống, widget): " +
                        skipped.take(6).joinToString(", ") + if (skipped.size > 6) "…" else ""
                }
                logs += "✓ Đã chuyển .mtz → theme OPPO: $title" + (if (author.isNotBlank()) " — $author" else "")
                logs += notes

                return Result(out, uuid, title, modules, notes)
            }
        } catch (t: Throwable) {
            logs += "✗ Lỗi khi chuyển .mtz sang theme OPPO: ${t.message}"
            return null
        } finally {
            runCatching { work.deleteRecursively() }
        }
    }

    // ---------------------------------------------------------------- package builders

    private fun writeWallpaperZip(out: File, home: Pair<String, ByteArray>, lock: Pair<String, ByteArray>, res: String) {
        ZipOutputStream(out.outputStream().buffered()).use { zo ->
            val hExt = ext(home.first)
            putBytes(zo, "res/drawable-xxhdpi-$res/oppo_default_wallpaper.$hExt", home.second)
            putBytes(zo, "res/drawable-xxhdpi/oppo_default_wallpaper.$hExt", home.second)
            val lExt = ext(lock.first)
            putBytes(zo, "res/drawable-xxhdpi-$res/oppo_default_keyguard_wallpaper.$lExt", lock.second)
            putBytes(zo, "res/drawable-xxhdpi/oppo_default_keyguard_wallpaper.$lExt", lock.second)
        }
    }

    /** Copies the PNGs of a MIUI icon pack into an OPPO icon package. */
    private fun buildIconsZip(src: File, out: File, notes: MutableList<String>): Boolean {
        var count = 0
        ZipOutputStream(out.outputStream().buffered()).use { zo ->
            ZipInputStream(src.inputStream().buffered()).use { zin ->
                while (true) {
                    val e = zin.nextEntry ?: break
                    if (e.isDirectory) continue
                    val n = e.name.replace('\\', '/')
                    val base = n.substringAfterLast('/')
                    if (!n.lowercase().endsWith(".png")) continue
                    if (!n.startsWith("res/", true)) continue
                    if (base.startsWith(".") || n.contains("__MACOSX")) continue
                    val data = zin.readBytes()
                    putBytes(zo, n, data)
                    count++
                }
            }
        }
        if (count == 0) {
            out.delete()
            return false
        }
        notes += "• Icon: $count icon PNG từ icon pack MIUI"
        return true
    }

    /**
     * Builds `lockscreen/lockstyle`. Uses the theme's own MAML when it only relies on commands
     * ColorOS's engine understands, otherwise generates a ColorOS lock screen (wallpaper +
     * clock + slide up to unlock) from the theme's lock wallpaper.
     */
    private fun buildLockstyle(lockTmp: File?, out: File, fallbackBg: Pair<String, ByteArray>?, dw: Int, dh: Int, notes: MutableList<String>): Boolean {
        var zf: ZipFile? = null
        try {
            zf = try {
                lockTmp?.let { ZipFile(it) }
            } catch (t: Throwable) {
                null
            }

            var manifest: String? = null
            if (zf != null) {
                val m = zf.entries().asSequence().firstOrNull {
                    !it.isDirectory && it.name.equals("advance/manifest.xml", true)
                }
                if (m != null) manifest = readBytes(zf, m, 4 * 1024 * 1024)?.toString(Charsets.UTF_8)
            }

            // A MAML lockscreen we can hand over untouched: no MIUI-only commands, and the
            // wallpaper it references must exist next to the manifest.
            val bgSrc = manifest?.let {
                Regex("<Wallpaper[^>]*src\\s*=\\s*\"([^\"]+)\"", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1)
            }
            val portable = zf != null && manifest != null && bgSrc != null &&
                MIUI_ONLY.none { manifest.contains(it, true) } &&
                (zf.getEntry("advance/$bgSrc") != null || zf.getEntry("advance/${bgSrc.substringAfterLast('/')}") != null)

            val srcZip = zf
            if (portable && srcZip != null && manifest != null) {
                ZipOutputStream(out.outputStream().buffered()).use { zo ->
                    for (e in srcZip.entries()) {
                        if (e.isDirectory) continue
                        if (e.name.equals("advance/manifest.xml", true)) continue
                        if (e.name.equals("advance", true)) continue
                        zo.putNextEntry(ZipEntry(e.name))
                        srcZip.getInputStream(e).use { it.copyTo(zo) }
                        zo.closeEntry()
                    }
                    putBytes(zo, "advance/manifest.xml", manifest.toByteArray(Charsets.UTF_8))
                    for (r in ratiosFor(dw, dh)) {
                        putBytes(zo, "advance/$r/manifest.xml", manifest.toByteArray(Charsets.UTF_8))
                    }
                }
                notes += "• Khóa màn hình: giữ nguyên MAML gốc của theme (tương thích engine ColorOS)"
                return true
            }

            // Generated ColorOS lock screen.
            var bg = fallbackBg
            if (bg == null && zf != null) {
                for (n in listOf("advance/bg.jpg", "advance/bg.png", "advance/bg.jpeg")) {
                    val e = zf.getEntry(n) ?: continue
                    val b = readBytes(zf, e, 24 * 1024 * 1024) ?: continue
                    bg = n to b
                    break
                }
            }
            if (bg == null) {
                notes += "• Khóa màn hình: theme không có nền khóa — bỏ qua phần lockstyle"
                return false
            }
            val bgName = "bg.${ext(bg.first)}"
            val m = lockscreenManifest(bgName, System.currentTimeMillis() / 1000)
            ZipOutputStream(out.outputStream().buffered()).use { zo ->
                putBytes(zo, "advance/$bgName", bg.second)
                putBytes(zo, "advance/manifest.xml", m.toByteArray(Charsets.UTF_8))
                for (r in ratiosFor(dw, dh)) {
                    putBytes(zo, "advance/$r/manifest.xml", m.toByteArray(Charsets.UTF_8))
                }
            }
            notes += "• Khóa màn hình: dựng bản ColorOS (nền theme + đồng hồ + kéo lên mở khóa) — MAML động của MIUI không chạy trên engine OPPO"
            return true
        } catch (t: Throwable) {
            notes += "• Khóa màn hình: lỗi khi dựng lockstyle (${t.message})"
            return false
        } finally {
            runCatching { zf?.close() }
        }
    }

    internal fun ratiosFor(dw: Int, dh: Int): List<String> {
        val g = gcd(maxOf(dw, dh), minOf(dw, dh))
        val own = "${maxOf(dw, dh) / g}x${minOf(dw, dh) / g}"
        return (listOf(own) + RATIOS).distinct()
    }

    private fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

    /** ColorOS lock screen in the same dialect as the stock OPPO themes (see `lockscreen/lockstyle`). */
    private fun lockscreenManifest(bgName: String, id: Long): String = """<?xml version="1.0" encoding="utf-8"?>
<Lockscreen version="1" frameRate="60" displayDesktop="true" vibrate="false" screenWidth="1080" id="$id">
  <Wallpaper src="$bgName"/>
  <Var name="sw" expression="#screen_width"/>
  <Var name="sh" expression="#screen_height"/>
  <Var name="move" expression="#touch_begin_y-#touch_y"/>
  <Var name="UnlockDown" expression="0"/>
  <Var name="UnlockValue" const="true" expression="300"/>
  <Text x="#sw/2" align="center" y="#sh-200-ifelse(gt(#move,1),#move,0)" color="#ffffff" size="30" alpha="220-(#move*0.5)" text="Kéo lên để mở khóa"/>
  <Button w="#sw" h="#sh" visibility="eq(#noticeDown,0)">
    <Triggers>
      <Trigger action="down">
        <VariableCommand name="UnlockDown" expression="1"/>
      </Trigger>
      <Trigger action="up">
        <VariableCommand name="UnlockDown" expression="ge(#touch_begin_y-#touch_y,#UnlockValue)"/>
        <ExternCommand command="unlock" condition="ge(#touch_begin_y-#touch_y,#UnlockValue)"/>
      </Trigger>
    </Triggers>
  </Button>
  <Group x="80" y="300">
    <DateTime x="20" y="0" formatExp="ifelse(#time_format,'HH','hh')" size="140" color="#ffffff"/>
    <DateTime x="20" y="150" format="mm" size="140" color="#ffffff"/>
    <DateTime x="0" y="350" format="EEE, MMM d" size="40" color="#ffffff"/>
  </Group>
</Lockscreen>
"""

    internal fun themeInfoXml(
        title: String, author: String, desc: String, uuid: String, editorVersion: String,
        modules: List<String>, dw: Int, dh: Int, now: String
    ): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"utf-8\" standalone=\"yes\"?>\n")
        append("<OplusSmartPhoneThemeInfo>\n")
        append("  <Author>").append(esc(author)).append("</Author>\n")
        append("  <Summary>").append(esc(title)).append("</Summary>\n")
        append("  <Description>").append(esc(desc)).append("</Description>\n")
        append("  <EditorVersion>").append(esc(editorVersion)).append("</EditorVersion>\n")
        append("  <LastModifyTime>").append(now).append("</LastModifyTime>\n")
        append("  <IsGlobalTheme>0</IsGlobalTheme>\n")
        append("  <UUID>").append(uuid).append("</UUID>\n")
        append("  <PackageName>").append(uuid).append("</PackageName>\n")
        append("  <StandardVersion>1</StandardVersion>\n")
        append("  <VersionName>1</VersionName>\n")
        append("  <VersionCode>1</VersionCode>\n")
        append("  <disableLockPictorial>1</disableLockPictorial>\n")
        append("  <enableLauncherApplyEffect>1</enableLauncherApplyEffect>\n")
        append("  <packageInfo>\n")
        for (m in modules) append("    <package name=\"").append(m).append("\" version=\"001\"/>\n")
        append("  </packageInfo>\n")
        append("  <resolutionInfo>\n")
        append("    <resolution>").append(maxOf(dw, dh)).append("*").append(minOf(dw, dh)).append("</resolution>\n")
        append("  </resolutionInfo>\n")
        append("</OplusSmartPhoneThemeInfo>\n")
    }

    // ---------------------------------------------------------------- helpers

    private fun nestedSource(z: ZipFile, entries: List<ZipEntry>, name: String, tmp: File): File? {
        val direct = entries.firstOrNull { it.name == name }
        if (direct != null) {
            z.getInputStream(direct).use { ins -> tmp.outputStream().use { ins.copyTo(it) } }
            return tmp
        }
        val inner = entries.filter { it.name.startsWith("$name/") }
        if (inner.isEmpty()) return null
        ZipOutputStream(tmp.outputStream().buffered()).use { zo ->
            for (e in inner) {
                if (e.isDirectory) continue
                zo.putNextEntry(ZipEntry(e.name.removePrefix("$name/")))
                z.getInputStream(e).use { it.copyTo(zo) }
                zo.closeEntry()
            }
        }
        return tmp
    }

    private fun streamNestedImages(z: ZipFile, entry: ZipEntry, work: File, prefix: String): List<Pair<String, File>>? {
        val out = mutableListOf<Pair<String, File>>()
        try {
            ZipInputStream(z.getInputStream(entry).buffered()).use { zin ->
                while (true) {
                    val e = zin.nextEntry ?: break
                    if (e.isDirectory || !isImage(e.name)) continue
                    val f = File(work, "${prefix}_${out.size}.${ext(e.name)}")
                    f.outputStream().use { os -> zin.copyTo(os) }
                    out += e.name to f
                }
            }
        } catch (t: Throwable) {
            return if (out.isEmpty()) null else out
        }
        return out.ifEmpty { null }
    }

    private fun addFile(zo: ZipOutputStream, name: String, file: File) {
        zo.putNextEntry(ZipEntry(name))
        file.inputStream().buffered().use { it.copyTo(zo) }
        zo.closeEntry()
    }

    private fun putBytes(zo: ZipOutputStream, name: String, data: ByteArray) {
        zo.putNextEntry(ZipEntry(name))
        zo.write(data)
        zo.closeEntry()
    }

    private fun readBytes(z: ZipFile, e: ZipEntry, max: Int): ByteArray? {
        return try {
            z.getInputStream(e).use { ins ->
                val bos = ByteArrayOutputStream()
                val buf = ByteArray(1 shl 15)
                var total = 0
                while (true) {
                    val r = ins.read(buf)
                    if (r < 0) break
                    total += r
                    if (total > max) return null
                    bos.write(buf, 0, r)
                }
                bos.toByteArray()
            }
        } catch (t: Throwable) {
            null
        }
    }

    private fun isImage(name: String): Boolean {
        val n = name.lowercase()
        return n.endsWith(".png") || n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".webp")
    }

    private fun ext(name: String): String = when {
        name.endsWith(".png", true) -> "png"
        name.endsWith(".webp", true) -> "webp"
        else -> "jpg"
    }

    private fun clean(s: String): String =
        s.replace(Regex("<!\\[CDATA\\[(.*?)]]>", RegexOption.DOT_MATCHES_ALL)) { it.groupValues[1] }
            .replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
            .trim()

    private fun tag(xml: String, name: String): String =
        Regex("<$name(?:\\s[^>]*)?>(.*?)</$name>", RegexOption.DOT_MATCHES_ALL).find(xml)
            ?.let { clean(it.groupValues[1]) } ?: ""

    private fun esc(s: String): String = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;")

    internal fun newUuid(): String {
        val b = ByteArray(16)
        SecureRandom().nextBytes(b)
        return b.joinToString("") { String.format("%02X", it) }
    }
}
