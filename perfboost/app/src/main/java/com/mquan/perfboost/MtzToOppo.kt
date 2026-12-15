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
 * `themeInfo.xml` is written like a real ColorOS partial theme (wallpaper + lock screen +
 * icons + previews only): `IsGlobalTheme=0`, `EditorVersion` from `ro.oplus.theme.version`,
 * `packageInfo` listing every module, and `<resolutionInfo>` with the device resolution.
 * [ThemeApply] re-checks these fields once more right before delivering the package to the
 * Theme Store (and must deliver it from a Theme Store internal path — see ThemeApply).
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

    /**
     * Swipe-up unlocker exactly as native ColorOS lockstyles ship it (`/data/theme/lock/lockstyle`
     * on a stock theme): a bare `<Unlocker name="unlocker">` whose EndPoint follows the finger
     * only while the upward drag passes the threshold, parked at -1 otherwise.
     */
    internal const val NATIVE_UNLOCKER =
        "\t<Unlocker name=\"unlocker\">\n" +
            "\t\t<StartPoint h=\"1\" w=\"1\" x=\"#touch_begin_x\" y=\"#touch_begin_y\"/>\n" +
            "\t\t<EndPoint h=\"1\" w=\"1\" x=\"ifelse(gt(-#unlocker.move_y,250),#touch_x,-1)\" " +
            "y=\"ifelse(gt(-#unlocker.move_y,250),#touch_y,-1)\"/>\n" +
            "\t</Unlocker>\n"

    /** MIUI package name (lowercase) -> ColorOS package name(s) that should reuse the same icon. */
    internal val ICON_ALIASES: Map<String, List<String>> = mapOf(
        "com.android.calendar" to listOf("com.coloros.calendar", "com.android.calendar"),
        "com.xiaomi.calendar" to listOf("com.coloros.calendar"),
        "com.android.deskclock" to listOf("com.coloros.alarmclock", "com.android.deskclock"),
        "com.miui.gallery" to listOf("com.coloros.gallery3d"),
        "com.android.gallery3d" to listOf("com.coloros.gallery3d", "com.android.gallery3d"),
        "com.miui.notes" to listOf("com.coloros.note"),
        "com.miui.video" to listOf("com.coloros.video"),
        "com.miui.videoplayer" to listOf("com.coloros.video"),
        "com.miui.weather2" to listOf("com.coloros.weather2"),
        "com.miui.weather" to listOf("com.coloros.weather2"),
        "com.android.browser" to listOf("com.heytap.browser"),
        "com.mi.globalbrowser" to listOf("com.heytap.browser"),
        "com.miui.calculator" to listOf("com.coloros.calculator"),
        "com.android.fileexplorer" to listOf("com.coloros.filemanager"),
        "com.mi.android.globalfileexplorer" to listOf("com.coloros.filemanager"),
        "com.android.camera" to listOf("com.oplus.camera"),
        "com.miui.camera" to listOf("com.oplus.camera"),
        "com.xiaomi.misettings" to listOf("com.android.settings"),
        "com.miui.securitycenter" to listOf("com.coloros.safecenter")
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
     * `allApps.xml` index the ColorOS launcher reads. Native ColorOS icon packages map system
     * apps through named drawables (`ic_launcher_settings.png` -> `com.android.settings`, and
     * `ic_launcher_clock.png` / `ic_launcher_calender.png` for the dynamic clock/calendar) and
     * third-party apps through `<package>.png` files, so this builder emits both forms:
     *
     *  - static icons prefer `res/drawable-xxhdpi/<package>.png`, then loose `<package>.png`,
     *    then `fancy_icons/<package>/h.png` (never the individual calendar/clock artwork files,
     *    which used to win the dedup race and replace the real icon with a day-number tile);
     *  - known MIUI packages are aliased to their ColorOS counterparts (e.g. the Xiaomi desk
     *    clock becomes `com.coloros.alarmclock`);
     *  - MIUI fancy clock/calendar artwork is re-hosted under OPPO's `ic_launcher_*` fancy
     *    folders with a manifest the ColorOS fancy-icon engine understands.
     */
    private fun buildIconsZip(src: File, out: File, notes: MutableList<String>): Boolean {
        var count = 0
        var fancyMapped = 0
        // package -> drawable name for the named (ic_launcher_*) entries, emitted first in allApps.xml
        val namedApps = linkedMapOf<String, String>()
        // package -> "<package>.png" entries
        val pkgApps = linkedMapOf<String, String>()
        val writtenEntries = hashSetOf<String>()

        val zip = try {
            ZipFile(src)
        } catch (t: Throwable) {
            notes += "• Icon: file icons không phải ZIP hợp lệ — bỏ qua module icons"
            out.delete()
            return false
        }
        try {
            val entries = zip.entries().asSequence().filter { !it.isDirectory }.toList()
            fun entryBytes(e: ZipEntry, max: Int = 8 * 1024 * 1024): ByteArray? {
                val bos = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                zip.getInputStream(e).use { ins ->
                    while (true) {
                        val r = ins.read(buf)
                        if (r < 0) break
                        total += r
                        if (total > max) return null
                        bos.write(buf, 0, r)
                    }
                }
                return bos.toByteArray()
            }
            fun norm(e: ZipEntry): String = e.name.replace('\\', '/').trimStart('/')

            ZipOutputStream(out.outputStream().buffered()).use { zo ->
                fun writeOnce(target: String, data: ByteArray): Boolean {
                    if (!writtenEntries.add(target)) return false
                    putBytes(zo, target, data)
                    return true
                }
                fun writeStaticForPackage(pkg: String, data: ByteArray) {
                    // ColorOS aliases first, source package kept as a harmless extra file/entry
                    // (other ROM builds name the same system app differently).
                    val destinations = ((ICON_ALIASES[pkg.lowercase()] ?: listOf(pkg)) + pkg).distinct()
                    var wrote = false
                    for (dest in destinations) {
                        if (writeOnce("res/drawable-xxhdpi/$dest.png", data)) wrote = true
                        if (dest !in namedApps) pkgApps[dest] = "$dest.png"
                    }
                    if (wrote) count++
                }
                fun isFancyPath(n: String): Boolean =
                    n.split('/').any { it.equals("fancy_icons", true) }

                // Pass 1: res/ icons (the real static set in MIUI packs).
                // Pass 2: loose <package>.png entries.
                // Pass 3: fancy_icons/<package>/h.png single-image folders.
                val sorted = entries.sortedWith(compareBy(
                    { e: ZipEntry ->
                        val n = norm(e)
                        when {
                            n.startsWith("res/", true) -> 0
                            !isFancyPath(n) -> 1
                            else -> 2
                        }
                    },
                    { e: ZipEntry -> norm(e).lowercase() }
                ))
                for (e in sorted) {
                    val n = norm(e)
                    if (!n.endsWith(".png", true)) continue
                    val base = n.substringAfterLast('/')
                    if (base.startsWith(".") || n.contains("__MACOSX", true) ||
                        n.split('/').any { it == ".." } || n.isBlank()) continue
                    if (isFancyPath(n) && !base.equals("h.png", true)) continue
                    val pkg = packageForIconPath(n) ?: continue
                    if (isActivityIconPackage(pkg)) continue
                    val data = entryBytes(e) ?: continue
                    writeStaticForPackage(pkg, data)
                }

                // Pass 4: dynamic clock / calendar, re-hosted under OPPO fancy icon names.
                fun fancyEntry(prefix: String, fileName: String): ZipEntry? =
                    entries.firstOrNull {
                        val n = norm(it)
                        // top level of the fancy folder only — den440/den480 subfolders hold
                        // density variants that must not shadow the base artwork
                        n.startsWith(prefix, true) &&
                            n.substringBeforeLast('/').equals(prefix.trimEnd('/'), true) &&
                            n.substringAfterLast('/').equals(fileName, true)
                    }
                fun staticBytesFor(pkgNames: List<String>): ByteArray? {
                    for (candidate in pkgNames) {
                        val e = entries.firstOrNull {
                            norm(it).equals("res/drawable-xxhdpi/$candidate.png", true)
                        } ?: entries.firstOrNull {
                            norm(it).substringAfterLast('/').equals("$candidate.png", true) &&
                                !isFancyPath(norm(it))
                        }
                        if (e != null) entryBytes(e)?.let { return it }
                    }
                    return null
                }

                // -- clock: bg + hour/minute hands -> fancy_icons/ic_launcher_clock
                val clockPrefixes = listOf(
                    "fancy_icons/com.android.deskclock/", "fancy_icons/com.oplus.alarmclock/",
                    "fancy_icons/com.coloros.alarmclock/"
                )
                var clockBg: ByteArray? = null
                var clockHour: ByteArray? = null
                var clockMinute: ByteArray? = null
                for (p in clockPrefixes) {
                    if (clockBg == null) clockBg = fancyEntry(p, "bg.png")?.let { entryBytes(it) }
                        ?: fancyEntry(p, "clock_bg.png")?.let { entryBytes(it) }
                    if (clockHour == null) clockHour = fancyEntry(p, "hour.png")?.let { entryBytes(it) }
                    if (clockMinute == null) clockMinute = fancyEntry(p, "minute.png")?.let { entryBytes(it) }
                }
                if (clockBg != null && clockHour != null && clockMinute != null) {
                    val dir = "fancy_icons/ic_launcher_clock/images/drawable-xxhdpi"
                    writeOnce("fancy_icons/ic_launcher_clock/manifest.xml", OPO_CLOCK_MANIFEST.toByteArray(Charsets.UTF_8))
                    writeOnce("$dir/clock_day_bg.png", clockBg)
                    writeOnce("$dir/clock_day_hour.png", clockHour)
                    writeOnce("$dir/clock_day_minute.png", clockMinute)
                    writeOnce("$dir/dynamic_clock_icon.png", clockBg)
                    namedApps["com.coloros.alarmclock"] = "ic_launcher_clock.png"
                    namedApps["com.android.deskclock"] = "ic_launcher_clock.png"
                    pkgApps.remove("com.coloros.alarmclock")
                    pkgApps.remove("com.android.deskclock")
                    val statik = staticBytesFor(listOf("com.android.deskclock", "com.coloros.alarmclock"))
                        ?: clockBg
                    writeOnce("res/drawable-xxhdpi/ic_launcher_clock.png", statik)
                    fancyMapped++
                }

                // -- calendar: Calendar_1..31 tiles driven by a srcExp image ->
                //    fancy_icons/ic_launcher_calender (OPPO's spelling)
                val calPrefixes = listOf(
                    "fancy_icons/com.android.calendar/", "fancy_icons/com.xiaomi.calendar/",
                    "fancy_icons/com.coloros.calendar/"
                )
                val calTiles = LinkedHashMap<String, ByteArray>()
                var calManifest: String? = null
                for (p in calPrefixes) {
                    for (e in entries) {
                        val n = norm(e)
                        if (!n.startsWith(p, true)) continue
                        val base = n.substringAfterLast('/')
                        if (base.equals("manifest.xml", true) && calManifest == null) {
                            calManifest = entryBytes(e, 256 * 1024)?.toString(Charsets.UTF_8)
                        }
                        // Only the top level of the fancy folder; den*/ subfolders are denser copies.
                        if (n.count { it == '/' } != p.trimEnd('/').count { it == '/' } + 1) continue
                        val m = Regex("^Calendar_(\\d{1,2})\\.png$", RegexOption.IGNORE_CASE)
                            .matchEntire(base) ?: continue
                        val day = m.groupValues[1].toIntOrNull() ?: continue
                        if (day !in 1..31) continue
                        if (calTiles.containsKey("Calendar_$day.png")) continue
                        entryBytes(e)?.let { calTiles["Calendar_$day.png"] = it }
                    }
                    if (calTiles.isNotEmpty()) break
                }
                if (calTiles.isNotEmpty()) {
                    val dir = "fancy_icons/ic_launcher_calender/images/drawable-xxhdpi"
                    writeOnce(
                        "fancy_icons/ic_launcher_calender/manifest.xml",
                        oppoCalendarManifest(calManifest).toByteArray(Charsets.UTF_8)
                    )
                    for ((name, data) in calTiles) writeOnce("$dir/$name", data)
                    namedApps["com.coloros.calendar"] = "ic_launcher_calender.png"
                    namedApps["com.android.calendar"] = "ic_launcher_calender.png"
                    pkgApps.remove("com.coloros.calendar")
                    pkgApps.remove("com.android.calendar")
                    val statik = staticBytesFor(listOf("com.android.calendar", "com.coloros.calendar", "com.xiaomi.calendar"))
                        ?: calTiles.values.first()
                    writeOnce("res/drawable-xxhdpi/ic_launcher_calender.png", statik)
                    fancyMapped++
                }

                if (pkgApps.isNotEmpty() || namedApps.isNotEmpty()) {
                    val apps = StringBuilder()
                    for ((pkg, iconName) in namedApps) {
                        apps.append("  <icon name=\"").append(esc(iconName))
                            .append("\" package=\"").append(esc(pkg)).append("\"/>\n")
                    }
                    for ((pkg, iconName) in pkgApps) {
                        if (pkg in namedApps) continue
                        apps.append("  <icon name=\"").append(esc(iconName))
                            .append("\" package=\"").append(esc(pkg)).append("\"/>\n")
                    }
                    val xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<iconinfo>\n$apps</iconinfo>\n"
                    putBytes(zo, "allApps.xml", xml.toByteArray(Charsets.UTF_8))
                }
            }
        } finally {
            runCatching { zip.close() }
        }
        if (count == 0 && fancyMapped == 0) {
            out.delete()
            return false
        }
        val mapped = pkgApps.size + namedApps.size
        notes += "• Icon: $count PNG từ icon pack MIUI" +
            (if (mapped > 0) " · allApps.xml map $mapped app" else " · không tìm thấy tên package để map icon") +
            (if (fancyMapped > 0) " · gồm icon đồng hồ/lịch động" else "")
        return true
    }

    /** Activity/provider class icons (dialer pad, call log…) are not launcher packages. */
    private fun isActivityIconPackage(pkg: String): Boolean {
        val low = pkg.lowercase()
        return low.contains(".activities.") || low.startsWith("com.android.providers.") ||
            low.endsWith(".calllogprovider") || low.endsWith(".twelvekeydialer")
    }

    /** Native-style OPPO fancy clock manifest (bg + rotating hour/minute hands). */
    private val OPO_CLOCK_MANIFEST = """<?xml version="1.0" encoding="utf-8"?>
<Icon version="1" frameRate="0" width="240" height="240" screenWidth="1080" useVariableUpdater="DateTime.Minute">
	<Var name="icon_width" expression="240" type="int" const="true"/>
	<Var name="icon_height" expression="240" type="int" const="true"/>
	<Var name="icon_aspect_ratio" expression="1.0*#icon_width/#icon_height" type="float" const="true"/>
	<Var name="hour_angle_raw" expression="#hour12*30+#minute/2"/>
	<Var name="minute_angle_raw" expression="#minute*6"/>
	<Group>
		<Image w="#icon_width" h="#icon_height" x="#icon_width/2" y="#icon_height/2" align="center" alignV="center" src="clock_day_bg.png"/>
		<Image w="#icon_width" h="#icon_height" x="#icon_width/2" y="#icon_height/2" align="center" alignV="center" angle="#minute_angle_raw" centerX="#icon_width/2" centerY="#icon_height/2" src="clock_day_minute.png"/>
		<Image w="#icon_width" h="#icon_height" x="#icon_width/2" y="#icon_height/2" align="center" alignV="center" angle="#hour_angle_raw" centerX="#icon_width/2" centerY="#icon_height/2" src="clock_day_hour.png"/>
	</Group>
</Icon>
"""

    /**
     * OPPO fancy calendar manifest driven by the MIUI day tiles (`Calendar_<date>.png`), reusing
     * the weekday label styling (position/size/color/format) of the source manifest when present.
     * MIUI-only attributes (fontFamily of a MiUI font…) are dropped.
     */
    private fun oppoCalendarManifest(sourceXml: String?): String {
        var x = "120"; var y = "58"; var size = "39"; var color = "#ff0081ff"; var format = "E"
        if (sourceXml != null) {
            val dt = Regex("<DateTime\\b[^>]*>", RegexOption.IGNORE_CASE).find(sourceXml)?.value
            if (dt != null) {
                x = attr(dt, "x") ?: x
                y = attr(dt, "y") ?: y
                size = attr(dt, "size") ?: size
                color = attr(dt, "color") ?: color
                format = attr(dt, "format") ?: format
            }
        }
        return """<?xml version="1.0" encoding="utf-8"?>
<Icon version="1" frameRate="0" width="240" height="240" screenWidth="1080" useVariableUpdater="DateTime.Day">
	<Image x="0" y="0" srcExp="'Calendar_'+#date+'.png'"/>
	<DateTime x="${esc(x)}" y="${esc(y)}" align="center" alignV="center" color="${esc(color)}" size="${esc(size)}" format="${esc(format)}"/>
</Icon>
"""
    }

    /** MIUI packs commonly store icons as res/.../<package>.png or fancy_icons/<package>/h.png. */
    internal fun packageForIconPath(path: String): String? {
        val parts = path.replace('\\', '/').trim('/').split('/')
        val fancyIndex = parts.indexOfFirst { it.equals("fancy_icons", true) }
        val candidate = when {
            fancyIndex >= 0 && fancyIndex + 2 < parts.size &&
                parts.last().equals("h.png", true) -> parts[fancyIndex + 1]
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

        // ColorOS <Text> takes its string from text=; MIUI scripts love format= on Text
        // (format is only valid on <DateTime>). MIUI fontFamily names do not exist on ColorOS.
        s = fixTextFormat(s)
        s = s.replace(Regex("\\sfontFamily\\s*=\\s*\"[^\"]*\""), "")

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
            val close = Regex("</Lockscreen\\s*>", RegexOption.IGNORE_CASE).find(s) ?: return null
            val idx = close.range.first
            s = s.substring(0, idx) + NATIVE_UNLOCKER + s.substring(idx)
        }
        return if (ThemePatch.wellFormed(s)) s else null
    }

    /** Rewrites `format=` to `text=` inside `<Text>` tags only; drops format when text already exists. */
    internal fun fixTextFormat(xml: String): String =
        Regex("<Text\\b[^>]*>", RegexOption.IGNORE_CASE).replace(xml) { m ->
            val tag = m.value
            if (!Regex("\\bformat\\s*=", RegexOption.IGNORE_CASE).containsMatchIn(tag)) {
                tag
            } else if (Regex("\\btext\\s*=", RegexOption.IGNORE_CASE).containsMatchIn(tag)) {
                tag.replace(Regex("\\sformat\\s*=\\s*\"[^\"]*\""), "")
            } else {
                tag.replace(Regex("\\bformat\\s*="), "text=")
            }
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
            val re = Regex("<DateTime\\b[^>]*?(?:/>|>)", RegexOption.IGNORE_CASE)
            // Expressions may only reference the screen-size variables ColorOS provides; a MIUI
            // clock positioned/sized from #hour/#date/... expressions would render nowhere.
            val foreignVar = Regex("#(?!screen_width|screen_height)[a-z][a-z0-9_]*", RegexOption.IGNORE_CASE)
            for (m in re.findAll(manifest)) {
                val tag = m.value
                val format = attr(tag, "format") ?: continue
                if (format.isBlank()) continue
                val x = attr(tag, "x") ?: "#screen_width/2"
                val y = attr(tag, "y") ?: continue
                if (foreignVar.containsMatchIn(x) || foreignVar.containsMatchIn(y)) continue
                val size = attr(tag, "size") ?: "60"
                val color = attr(tag, "color") ?: "#ffffff"
                val align = attr(tag, "align") ?: "center"
                clocks += "<DateTime x=\"${esc(x)}\" y=\"${esc(y)}\" align=\"${esc(align)}\" alignV=\"center\" " +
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
            for (c in clocks) append("\t").append(c).append("\n")
            append("\t<Text x=\"#screen_width/2\" y=\"#screen_height-180\" align=\"center\" alignV=\"center\" size=\"32\" color=\"#ccffffff\" text=\"Vuốt lên để mở khóa\"/>\n")
            append(NATIVE_UNLOCKER)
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
        append("  <IsGlobalTheme>").append(ThemePatch.inferIsGlobalTheme(modules)).append("</IsGlobalTheme>\n")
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
