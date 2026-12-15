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
 *  - `icons` zip -> `icons` zip (`res/drawable-xxhdpi/<package>.png` + `allApps.xml` index,
 *    the same layout real ColorOS themes ship).
 *  - `preview/` images -> `picture/res/drawable-*` (`preview_lock`, `preview_menu`,
 *    `preview_play`, `preview_third`, `thumbnail` — the four slots the Theme Store shows).
 *  - `lockscreen` (MAML `advance/` tree) -> `lockscreen/lockstyle`. ColorOS and MIUI share the
 *    MAML dialect, so scripts using only common elements are ported as-is (wallpaper src fixed,
 *    `<Unlocker>` added when missing); scripts needing MIUI-only providers / v2 tags fall back to
 *    a clean ColorOS lock screen rebuilt from the theme's own lock wallpaper and clock elements.
 *
 * `themeInfo.xml` is written like a real ColorOS 16/17 global theme: `IsGlobalTheme=1`,
 * `EditorVersion` from `ro.oplus.theme.version`, `packageInfo` listing every module, and
 * `<resolutionInfo>` with the device resolution. [ThemeApply] re-checks these fields once more
 * right before delivering the package to the Theme Store.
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
        "BinderCommand", "config.xml", "DataCommand", "SensorCommand",
        "<WebView", "<Video", "<Maml", "version=\"2\"", "version='2'"
    )

    // ---------------------------------------------------------------- entry point

    /** Converts [mtz] and imports the result as an OPPO theme. Used right after an .mtz import. */
    fun convertAndImport(ctx: Context, mtz: File): List<String> {
        val dm = ctx.resources.displayMetrics
        val dw = maxOf(dm.widthPixels, dm.heightPixels).coerceAtLeast(1)
        val dh = minOf(dm.widthPixels, dm.heightPixels).coerceAtLeast(1)
        val editor = Shell.runLocal(arrayOf("getprop", "ro.oplus.theme.version"), 3000)
            .out.trim().ifBlank { "17000" }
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

                val desc = entries.firstOrNull { it.name.equals("description.xml", true) }
                    ?.let { readBytes(z, it, 512 * 1024)?.toString(Charsets.UTF_8) } ?: ""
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
                entries.firstOrNull { it.name.equals("wallpaper", true) || it.name.equals("wallpaper.zip", true) }?.let { e ->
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
                    // ColorOS Theme Store only shows four preview slots: lock / menu / play / third.
                    val key = when {
                        low.contains("clock") && !low.contains("lockscreen") -> null
                        low.contains("lockscreen") || low.contains("lock_") || low.contains("_lock") -> "preview_lock"
                        low.contains("launcher") || low.contains("home") || low.contains("desktop") -> "preview_menu"
                        low.contains("music") || low.contains("play") || low.contains("video") ||
                            low.contains("statusbar") || low.contains("status_bar") || low.contains("systemui") -> "preview_play"
                        low.contains("icons") || low.contains("contact") || low.contains("dial") ||
                            low.contains("mms") || low.contains("sms") || low.contains("msg") ||
                            low.contains("setting") || low.contains("third") -> "preview_third"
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
                    if (hasLock) {
                        putBytes(zo, "lockscreen/", ByteArray(0))
                        addFile(zo, "lockscreen/lockstyle", lockZip)
                    }

                    if (modules.contains("picture")) {
                        val folder = "picture/res/drawable-xxhdpi-${dw}x${dh}"
                        putBytes(zo, "picture/", ByteArray(0))
                        putBytes(zo, "picture/res/", ByteArray(0))
                        putBytes(zo, "$folder/", ByteArray(0))
                        putBytes(zo, "picture/res/drawable-xxhdpi/", ByteArray(0))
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

    /**
     * Copies the PNGs of a MIUI icon pack into an OPPO icon package and writes the
     * `allApps.xml` index the ColorOS launcher reads (`<icon name="pkg.png" package="pkg"/>`).
     */
    private fun buildIconsZip(src: File, out: File, notes: MutableList<String>): Boolean {
        var count = 0
        val mappedPackages = linkedSetOf<String>()
        val writtenEntries = hashSetOf<String>()
        val apps = StringBuilder()
        ZipOutputStream(out.outputStream().buffered()).use { zo ->
            ZipInputStream(src.inputStream().buffered()).use { zin ->
                while (true) {
                    val e = zin.nextEntry ?: break
                    if (e.isDirectory) continue
                    val n = e.name.replace('\\', '/').trimStart('/')
                    val parts = n.split('/')
                    val base = parts.lastOrNull().orEmpty()
                    if (!n.endsWith(".png", true)) continue
                    if (base.startsWith(".") || n.contains("__MACOSX", true) ||
                        parts.any { it == ".." } || n.isBlank()) continue

                    val pkg = packageForIconPath(n)
                    val target = when {
                        pkg != null -> "res/drawable-xxhdpi/$pkg.png"
                        n.startsWith("res/", true) -> n
                        else -> "res/drawable-xxhdpi/$base"
                    }
                    if (!writtenEntries.add(target)) continue

                    val data = readZipEntryBounded(zin, 8 * 1024 * 1024) ?: continue
                    putBytes(zo, target, data)
                    count++
                    if (pkg != null && mappedPackages.add(pkg)) {
                        apps.append("  <icon name=\"").append(esc("$pkg.png"))
                            .append("\" package=\"").append(esc(pkg)).append("\"/>\n")
                    }
                }
            }
            if (mappedPackages.isNotEmpty()) {
                val xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<iconinfo>\n$apps</iconinfo>\n"
                putBytes(zo, "allApps.xml", xml.toByteArray(Charsets.UTF_8))
            }
        }
        if (count == 0) {
            out.delete()
            return false
        }
        notes += "• Icon: $count PNG từ icon pack MIUI" +
            if (mappedPackages.isNotEmpty()) " · allApps.xml map ${mappedPackages.size} app" else " · không tìm thấy tên package để map icon"
        return true
    }

    /** MIUI packs commonly store icons as res/.../<package>.png or fancy_icons/<package>/h.png. */
    internal fun packageForIconPath(path: String): String? {
        val parts = path.replace('\\', '/').trim('/').split('/')
        val fancyIndex = parts.indexOfFirst { it.equals("fancy_icons", true) }
        val candidate = when {
            fancyIndex >= 0 && fancyIndex + 1 < parts.lastIndex -> parts[fancyIndex + 1]
            parts.size >= 2 && parts.last().equals("h.png", true) &&
                parts[parts.lastIndex - 1].contains('.') -> parts[parts.lastIndex - 1]
            else -> parts.last().substringBeforeLast('.', "")
        }
        return candidate.takeIf {
            it.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+"))
        }
    }

    private fun readZipEntryBounded(input: ZipInputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) return null
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    /**
     * Builds `lockscreen/lockstyle` for ColorOS.
     *
     * ColorOS and MIUI both use the MAML dialect, so a MIUI lock screen script is ported as-is
     * when it only relies on shared elements (Var, Image, Text, DateTime, Group, Button,
     * Triggers, animations...). Scripts that need MIUI-only providers (weather / steps) or MIUI
     * v2 tags fall back to a clean ColorOS lock screen rebuilt from the theme's own lock
     * wallpaper and clock elements.
     */
    private fun buildLockstyle(
        lockTmp: File?, out: File, fallbackBg: Pair<String, ByteArray>?, dw: Int, dh: Int, notes: MutableList<String>
    ): Boolean {
        var zf: ZipFile? = null
        try {
            zf = try {
                lockTmp?.let { ZipFile(it) }
            } catch (t: Throwable) {
                null
            }
            val entries = zf?.entries()?.asSequence()?.filter { !it.isDirectory }?.toList().orEmpty()
            val manifestEntry = entries.firstOrNull {
                it.name.equals("advance/manifest.xml", true) || it.name.equals("manifest.xml", true)
            }
            val prefix = if (manifestEntry?.name?.startsWith("advance/", true) == true) "advance/" else ""
            val manifest = manifestEntry?.let { readBytes(zf!!, it, 4 * 1024 * 1024)?.toString(Charsets.UTF_8) }

            // Lock screen background: advance/bg*, then any lock-ish image, then the theme's lock wallpaper.
            val imgs = entries.filter { isImage(it.name) }
            val bgEntry = imgs.firstOrNull { it.name.substringAfterLast('/').startsWith("bg", true) }
                ?: imgs.firstOrNull { it.name.contains("lock", true) || it.name.contains("keyguard", true) }
                ?: imgs.firstOrNull { it.name.substringAfterLast('/').startsWith("bj", true) }
            var bgBytes: ByteArray? = bgEntry?.let { readBytes(zf!!, it, 24 * 1024 * 1024) }
            var bgExt = bgEntry?.let { ext(it.name) } ?: "jpg"
            if (bgBytes == null && fallbackBg != null) {
                bgBytes = fallbackBg.second
                bgExt = ext(fallbackBg.first)
            }
            if (bgBytes == null) {
                notes += "• Khóa màn hình: theme không có nền khóa — bỏ qua phần lockstyle"
                return false
            }
            val bgName = "bg.$bgExt"

            val assets = entries.map { it.name.substringAfterLast('/') }.toSet()
            val ported = manifest?.let { portMaml(it, bgName, assets) }
            val finalManifest: String
            val keepAssets: Boolean
            if (ported != null) {
                finalManifest = ported
                keepAssets = true
                notes += "• Khóa màn hình: giữ MAML của theme (đã kiểm tra cú pháp ColorOS, bổ sung Unlocker nếu thiếu)"
            } else {
                finalManifest = generatedLockscreen(manifest, bgName)
                keepAssets = false
                notes += "• Khóa màn hình: dựng bản ColorOS từ nền + đồng hồ của theme (MAML MIUI dùng thành phần engine OPPO không có)"
            }

            ZipOutputStream(out.outputStream().buffered()).use { zo ->
                putBytes(zo, "advance/", ByteArray(0))
                if (keepAssets && zf != null) {
                    for (e in entries) {
                        val n = e.name.removePrefix(prefix)
                        if (n.equals("manifest.xml", true)) continue
                        if (n.contains("..")) continue
                        val target = if (n.startsWith("advance/", true)) n else "advance/$n"
                        if (target == "advance/$bgName") continue
                        zo.putNextEntry(ZipEntry(target))
                        zf.getInputStream(e).use { it.copyTo(zo, 1 shl 15) }
                        zo.closeEntry()
                    }
                }
                putBytes(zo, "advance/$bgName", bgBytes)
                putBytes(zo, "advance/manifest.xml", finalManifest.toByteArray(Charsets.UTF_8))
                for (r in ratiosFor(dw, dh)) {
                    putBytes(zo, "advance/$r/manifest.xml", finalManifest.toByteArray(Charsets.UTF_8))
                }
            }
            return true
        } catch (t: Throwable) {
            notes += "• Khóa màn hình: lỗi khi dựng lockstyle (${t.message})"
            return false
        } finally {
            runCatching { zf?.close() }
        }
    }

    /**
     * Ports a MIUI lock screen manifest to ColorOS MAML. Returns null when the script uses
     * MIUI-only pieces (providers, binder commands, v2 tags) or is not well-formed XML.
     */
    internal fun portMaml(manifest: String, bgName: String, assets: Set<String>): String? {
        var s = manifest.trim()
        if (!s.contains("<Lockscreen", true)) return null
        if (MIUI_ONLY.any { s.contains(it, true) }) return null
        if (s.contains("ContentProviderBinder", true)) return null
        if (!ThemePatch.wellFormed(s)) return null

        s = ensureRootAttr(s, "displayDesktop", "true")
        s = ensureRootAttr(s, "screenWidth", "1080")

        val wp = Regex("<Wallpaper\\b[^>]*>", RegexOption.IGNORE_CASE).find(s)
        if (wp == null) {
            val insert = "<Wallpaper x=\"#screen_width/2\" y=\"#screen_height/2\" alignV=\"center\" align=\"center\" " +
                "w=\"#screen_width\" h=\"#screen_height+30\" src=\"$bgName\"/>"
            val root = Regex("<Lockscreen\\b[^>]*>", RegexOption.IGNORE_CASE).find(s) ?: return null
            s = s.substring(0, root.range.last + 1) + "\n\t" + insert + s.substring(root.range.last + 1)
        } else {
            val tagText = wp.value
            val src = attr(tagText, "src")
            val tagNew = when {
                src == null -> tagText.replaceFirst(">", " src=\"$bgName\">")
                src !in assets && src != bgName -> tagText.replaceFirst(src, bgName)
                else -> tagText
            }
            if (tagNew != tagText) s = s.replaceFirst(tagText, tagNew)
        }

        // ColorOS unlocks through <Unlocker>; a Button + ExternCommand("unlock") is not enough.
        if (!s.contains("<Unlocker", true)) {
            val idx = s.lastIndexOf("</Lockscreen>")
            if (idx < 0) return null
            val unlock = "\t<Var name=\"unlock_pan\" expression=\"ifelse(ge(#touch_begin_y-#touch_y,200),1,0)\"/>\n" +
                "\t<Unlocker name=\"unlocker\" alwaysShow=\"true\" bounceInitSpeed=\"2000\" bounceAccelation=\"1500\">\n" +
                "\t\t<StartPoint x=\"#touch_begin_x\" y=\"#touch_begin_y\" w=\"1\" h=\"1\"><NormalState></NormalState></StartPoint>\n" +
                "\t\t<EndPoint x=\"#touch_x\" y=\"ifelse(#unlock_pan,#touch_y,-100)\" w=\"1\" h=\"1\"></EndPoint>\n" +
                "\t</Unlocker>\n"
            s = s.substring(0, idx) + unlock + s.substring(idx)
        }
        return if (ThemePatch.wellFormed(s)) s else null
    }

    private fun ensureRootAttr(xml: String, attr: String, value: String): String {
        val m = Regex("<Lockscreen\\b[^>]*>", RegexOption.IGNORE_CASE).find(xml) ?: return xml
        val tag = m.value
        if (Regex("\\b$attr\\s*=").containsMatchIn(tag)) return xml
        val newTag = if (tag.endsWith("/>")) tag.dropLast(2) + " $attr=\"$value\"/>"
        else tag.dropLast(1) + " $attr=\"$value\">"
        return xml.replaceFirst(tag, newTag)
    }

    private fun attr(tag: String, name: String): String? =
        Regex("\\b$name=\"([^\"]*)\"").find(tag)?.groupValues?.get(1)

    /**
     * Clean ColorOS lock screen (wallpaper + the clock/date elements found in the MIUI script +
     * swipe-up Unlocker) used when the MIUI script itself cannot run on OPPO's engine.
     */
    internal fun generatedLockscreen(manifest: String?, bgName: String): String {
        val clocks = mutableListOf<String>()
        if (manifest != null) {
            val re = Regex("<DateTime\\b[^>]*/>", RegexOption.IGNORE_CASE)
            for (m in re.findAll(manifest)) {
                val tag = m.value
                val format = attr(tag, "format") ?: continue
                if (format.isBlank()) continue
                val x = attr(tag, "x") ?: "#screen_width/2"
                val y = attr(tag, "y") ?: continue
                val size = attr(tag, "size") ?: "60"
                val color = attr(tag, "color") ?: "#ffffff"
                clocks += "<DateTime x=\"${esc(x)}\" y=\"${esc(y)}\" align=\"center\" alignV=\"center\" " +
                    "size=\"${esc(size)}\" color=\"${esc(color)}\" format=\"${esc(format)}\" alpha=\"255\"/>"
                if (clocks.size >= 4) break
            }
        }
        if (clocks.isEmpty()) {
            clocks += "<DateTime x=\"#screen_width/2\" y=\"420\" align=\"center\" alignV=\"center\" size=\"200\" color=\"#ffffff\" format=\"HH:mm\" alpha=\"255\"/>"
            clocks += "<DateTime x=\"#screen_width/2\" y=\"640\" align=\"center\" alignV=\"center\" size=\"48\" color=\"#ffffff\" format=\"EEE, d MMMM\" alpha=\"220\"/>"
        }
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
            append("<Lockscreen displayDesktop=\"true\" frameRate=\"60\" screenWidth=\"1080\" showSysWallpaper=\"false\" version=\"1\">\n")
            append("\t<Wallpaper x=\"#screen_width/2\" y=\"#screen_height/2\" alignV=\"center\" align=\"center\" w=\"#screen_width\" h=\"#screen_height+30\" src=\"$bgName\"/>\n")
            append("\t<Var name=\"unlock_pan\" expression=\"ifelse(ge(#touch_begin_y-#touch_y,200),1,0)\"/>\n")
            for (c in clocks) append("\t").append(c).append("\n")
            append("\t<Text x=\"#screen_width/2\" y=\"#screen_height-180\" align=\"center\" alignV=\"center\" size=\"32\" color=\"#ccffffff\" format=\"Vuốt lên để mở khóa\"/>\n")
            append("\t<Unlocker name=\"unlocker\" alwaysShow=\"true\" bounceInitSpeed=\"2000\" bounceAccelation=\"1500\">\n")
            append("\t\t<StartPoint x=\"#touch_begin_x\" y=\"#touch_begin_y\" w=\"1\" h=\"1\"><NormalState></NormalState></StartPoint>\n")
            append("\t\t<EndPoint x=\"#touch_x\" y=\"ifelse(#unlock_pan,#touch_y,-100)\" w=\"1\" h=\"1\"></EndPoint>\n")
            append("\t</Unlocker>\n")
            append("</Lockscreen>\n")
        }
    }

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
        append("  <IsGlobalTheme>1</IsGlobalTheme>\n")
        append("  <UUID>").append(uuid).append("</UUID>\n")
        append("  <PackageName>").append(uuid).append("</PackageName>\n")
        append("  <StandardVersion>1</StandardVersion>\n")
        append("  <VersionName>1.0.0</VersionName>\n")
        append("  <VersionCode>1</VersionCode>\n")
        append("  <disableLockPictorial>1</disableLockPictorial>\n")
        append("  <enableLauncherApplyEffect>1</enableLauncherApplyEffect>\n")
        append("  <packageInfo>\n")
        for (m in modules) append("    <package name=\"").append(m).append("\" version=\"001\"/>\n")
        append("  </packageInfo>\n")
        append("  <resolutionInfo>\n")
        val resolutions = listOf(
            "${maxOf(dw, dh)}*${minOf(dw, dh)}", "1920*1080", "960*540"
        ).distinct()
        for (r in resolutions) append("    <resolution>").append(r).append("</resolution>\n")
        append("  </resolutionInfo>\n")
        append("  <AutoGenerate>0</AutoGenerate>\n")
        append("</OplusSmartPhoneThemeInfo>\n")
    }

    internal fun ratiosFor(dw: Int, dh: Int): List<String> {
        val g = gcd(maxOf(dw, dh), minOf(dw, dh))
        val own = "${maxOf(dw, dh) / g}x${minOf(dw, dh) / g}"
        return (listOf(own) + RATIOS).distinct()
    }

    private fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

    // ---------------------------------------------------------------- helpers

    private fun nestedSource(z: ZipFile, entries: List<ZipEntry>, name: String, tmp: File): File? {
        val direct = entries.firstOrNull {
            it.name.equals(name, ignoreCase = true) || it.name.equals("$name.zip", ignoreCase = true)
        }
        if (direct != null) {
            z.getInputStream(direct).use { ins -> tmp.outputStream().use { ins.copyTo(it) } }
            return tmp
        }
        val prefix = "$name/"
        val inner = entries.filter { it.name.startsWith(prefix, ignoreCase = true) }
        if (inner.isEmpty()) return null
        ZipOutputStream(tmp.outputStream().buffered()).use { zo ->
            val written = HashSet<String>()
            for (e in inner) {
                if (e.isDirectory) continue
                val relative = e.name.substring(prefix.length).replace('\\', '/')
                if (relative.isBlank() || relative.split('/').any { it == ".." } || relative.startsWith("/")) continue
                if (!written.add(relative)) continue
                zo.putNextEntry(ZipEntry(relative))
                z.getInputStream(e).use { it.copyTo(zo) }
                zo.closeEntry()
            }
        }
        return tmp.takeIf { it.length() > 0L }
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
