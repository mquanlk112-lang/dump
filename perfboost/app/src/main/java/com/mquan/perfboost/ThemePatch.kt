package com.mquan.perfboost

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Last-mile fix-up of an OPPO `.theme` right before it is handed to ColorOS.
 *
 * ColorOS's `ThemeApplyService` is picky in ways the Theme Store UI is not (see the reverse
 * engineering notes that ship with the community tools):
 *
 *  - `EditorVersion` must equal `ro.oplus.theme.version` of the running ROM, otherwise the
 *    service stops with `ThemeOSVersion is diff` and nothing happens;
 *  - `<packageInfo>` is the *only* source of modules the service unzips. A module that exists in
 *    the zip but is not declared there is silently skipped (and even removes the previously
 *    applied one), so declarations are rebuilt from the real zip entries;
 *  - modules are named `<name>_<version>` when the version is not `001` (e.g. `icons` vs
 *    `com.android.contacts_003`), and the version has to match the declaration;
 *  - `IsGlobalTheme` is part of the package contract: native ColorOS themes that only ship
 *    wallpaper / lock screen / icons use `0`, full themes that also replace SystemUI, launcher
 *    or system apps use `1`. Forcing `1` on a partial theme makes ColorOS expect modules that
 *    are not in the zip, which is one of the reasons an imported theme can end up applying
 *    only its wallpaper. The value is therefore preserved (and defaults to `0`);
 *  - the system treats `applied_default_theme_package_name == UUID` as "already applied", so a
 *    fresh UUID is needed every time the same theme is re-applied.
 */
object ThemePatch {

    data class Result(
        val file: File,
        val uuid: String,
        val editorVersion: String,
        val modules: Map<String, List<String>>,
        val entries: Int
    )

    private val VER_RE = Regex("^(.*)_(\\d{2,3})$")
    private val SKIP_PREFIX = listOf("picture/", "previews/", "descriptions/", "resources/")

    /** Modules that are really inside the zip, derived from the entry names. */
    fun modulesOf(entries: List<String>): Map<String, List<String>> {
        val out = sortedMapOf<String, MutableSet<String>>()
        for (raw in entries) {
            val n = raw.trimStart('/')
            if (n.isBlank() || n.endsWith("/")) continue
            if (n.equals("themeInfo.xml", true) || n.equals("themeinfo.xml", true)) continue
            if (SKIP_PREFIX.any { n.startsWith(it, true) }) continue
            val top = n.substringBefore('/')
            val m = VER_RE.matchEntire(top)
            val base = m?.groupValues?.get(1) ?: top
            val ver = m?.groupValues?.get(2) ?: "001"
            out.getOrPut(base) { sortedSetOf() }.add(ver)
        }
        return out.mapValues { it.value.toList() }
    }

    /** Packages already declared in `themeInfo.xml`. */
    fun declaredOf(xml: String): Map<String, List<String>> {
        val out = linkedMapOf<String, List<String>>()
        val re = Regex("<package\\b[^>]*\\bname=\"([^\"]+)\"[^>]*>")
        for (m in re.findAll(xml)) {
            val tag = m.value
            val name = m.groupValues[1]
            val ver = Regex("\\bversion=\"([^\"]+)\"").find(tag)?.groupValues?.get(1)
            val versions = ver?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.ifEmpty { listOf("001") }
                ?: listOf("001")
            out[name] = versions
        }
        return out
    }

    /** Rewrites `<packageInfo>` so every module in the zip is declared with its real version. */
    fun align(xml: String, entries: List<String>): String {
        // Never keep declarations for modules that are not present in the archive.
        // Stale packageInfo entries can make ThemeApplyService try to unpack missing modules.
        val actual = modulesOf(entries).toMutableMap()
        if (entries.any { it.trimStart('/').startsWith("picture/", ignoreCase = true) }) {
            // "picture" is a real Theme Store module, although it is not parsed as a resource module.
            actual["picture"] = declaredOf(xml)["picture"] ?: listOf("001")
        }
        val merged = actual.mapValues { it.value.toMutableSet() }

        val block = buildString {
            append("  <packageInfo>\n")
            for (name in merged.keys.sorted()) {
                val vers = merged[name]!!.sorted().joinToString(",")
                append("    <package name=\"").append(esc(name)).append("\" version=\"").append(vers).append("\"/>\n")
            }
            append("  </packageInfo>")
        }

        val re = Regex("[ \\t]*<packageInfo>.*?</packageInfo>", RegexOption.DOT_MATCHES_ALL)
        if (re.containsMatchIn(xml)) return re.replaceFirst(xml, Regex.escapeReplacement(block))
        val selfClosing = Regex("[ \\t]*<packageInfo\\s*/>")
        if (selfClosing.containsMatchIn(xml)) return selfClosing.replaceFirst(xml, Regex.escapeReplacement(block))
        val idx = xml.lastIndexOf("</")
        return if (idx > 0) xml.substring(0, idx) + block + "\n" + xml.substring(idx) else xml
    }

    /**
     * `1` only for full themes that carry app/system modules (`com.*`, launcher, systemui…);
     * wallpaper/lockscreen/icons/picture-only packages are partial themes and use `0`, like the
     * native ColorOS packages that ship just those modules.
     */
    fun inferIsGlobalTheme(modules: Collection<String>): String {
        val global = modules.any { name ->
            val base = name.trim()
            base.startsWith("com.", true) ||
                base.lowercase() in setOf("systemui", "launcher", "com.android.systemui", "com.oppo.launcher")
        }
        return if (global) "1" else "0"
    }

    /** Sets the fields the ThemeApplyService validates. */
    fun patchInfo(
        xml: String, uuid: String, editorVersion: String, dw: Int, dh: Int, now: String
    ): String {
        var s = xml
        s = setTag(s, "UUID", uuid)
        s = setTag(s, "PackageName", uuid)
        if (editorVersion.isNotBlank()) s = setTag(s, "EditorVersion", editorVersion)
        s = setTag(s, "LastModifyTime", now)
        // Preserve the package's own IsGlobalTheme; only infer one when it is missing/invalid.
        // Forcing 1 on a partial (wallpaper/lock/icons) package mismatches the native contract.
        val existingGlobal = tag(s, "IsGlobalTheme")
        val globalTheme = if (existingGlobal == "1" || existingGlobal == "0") existingGlobal
            else inferIsGlobalTheme(declaredOf(s).keys)
        s = setTag(s, "IsGlobalTheme", globalTheme)
        if (tag(s, "VersionName").isBlank()) s = setTag(s, "VersionName", "1.0.0")
        if (tag(s, "VersionCode").isBlank()) s = setTag(s, "VersionCode", "1")
        if (tag(s, "StandardVersion").isBlank()) s = setTag(s, "StandardVersion", "1")
        if (tag(s, "AutoGenerate").isBlank()) s = setTag(s, "AutoGenerate", "0")

        val long = maxOf(dw, dh)
        val short = minOf(dw, dh)
        val wanted = listOf("$long*$short", "1920*1080", "960*540").distinct()
        val have = Regex("<resolution>([^<]*)</resolution>").findAll(s)
            .map { it.groupValues[1].trim() }.toMutableList()
        val missing = wanted.filter { w -> have.none { it == w } }
        if (missing.isNotEmpty()) {
            if (have.isEmpty()) {
                val block = "  <resolutionInfo>\n" + missing.joinToString("") { "    <resolution>$it</resolution>\n" } + "  </resolutionInfo>"
                s = if (Regex("<resolutionInfo\\s*/>").containsMatchIn(s)) {
                    Regex("<resolutionInfo\\s*/>").replaceFirst(s, Regex.escapeReplacement(block))
                } else {
                    val idx = s.lastIndexOf("</OplusSmartPhoneThemeInfo>")
                    if (idx > 0) s.substring(0, idx) + block + "\n" + s.substring(idx) else s
                }
            } else {
                val extra = missing.joinToString("") { "    <resolution>$it</resolution>\n" }
                s = s.replaceFirst(Regex("</resolutionInfo>"), Regex.escapeReplacement(extra + "  </resolutionInfo>"))
            }
        }
        return s
    }

    /** Copies [src] to [dst] with a patched `themeInfo.xml`. Returns null when [src] is not a theme. */
    fun patch(
        src: File, dst: File, uuid: String, editorVersion: String, dw: Int, dh: Int, now: String
    ): Result? {
        val zip = try {
            ZipFile(src)
        } catch (t: Throwable) {
            return null
        }
        zip.use { z ->
            val all = z.entries().asSequence().toList()
            val infoEntry = all.firstOrNull { !it.isDirectory && it.name == "themeInfo.xml" }
                ?: all.firstOrNull { !it.isDirectory && it.name.equals("themeInfo.xml", true) }
                ?: return null
            val names = all.filter { !it.isDirectory }.map { it.name }
            val modules = modulesOf(names)
            val raw = z.getInputStream(infoEntry).use { it.readBytes().toString(Charsets.UTF_8) }
            val xml = patchInfo(align(raw, names), uuid, editorVersion, dw, dh, now)
            if (!wellFormed(xml)) return null

            dst.parentFile?.mkdirs()
            try {
                ZipOutputStream(dst.outputStream().buffered()).use { zo ->
                    for (e in all) {
                        if (e.isDirectory) {
                            zo.putNextEntry(ZipEntry(e.name))
                            zo.closeEntry()
                            continue
                        }
                        zo.putNextEntry(ZipEntry(e.name))
                        if (e == infoEntry) {
                            zo.write(xml.toByteArray(Charsets.UTF_8))
                        } else {
                            z.getInputStream(e).use { it.copyTo(zo, 1 shl 15) }
                        }
                        zo.closeEntry()
                    }
                }
            } catch (t: Throwable) {
                runCatching { dst.delete() }
                return null
            }
            return Result(dst, uuid, editorVersion, modules, names.size)
        }
    }

    // ---------------------------------------------------------------- helpers

    fun wellFormed(xml: String): Boolean = try {
        javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(xml.byteInputStream(Charsets.UTF_8))
        true
    } catch (t: Throwable) {
        false
    }

    private fun tag(xml: String, name: String): String =
        Regex("<$name(?:\\s[^>]*)?>(.*?)</$name>", RegexOption.DOT_MATCHES_ALL).find(xml)
            ?.groupValues?.get(1)?.trim() ?: ""

    private fun setTag(xml: String, name: String, value: String): String {
        val v = esc(value)
        val re = Regex("<$name>.*?</$name>", RegexOption.DOT_MATCHES_ALL)
        if (re.containsMatchIn(xml)) return re.replaceFirst(xml, Regex.escapeReplacement("<$name>$v</$name>"))
        val empty = Regex("<$name\\s*/>")
        if (empty.containsMatchIn(xml)) return empty.replaceFirst(xml, Regex.escapeReplacement("<$name>$v</$name>"))
        val idx = xml.lastIndexOf("</OplusSmartPhoneThemeInfo>")
        return if (idx > 0) xml.substring(0, idx) + "  <$name>$v</$name>\n" + xml.substring(idx) else xml
    }

    private fun esc(s: String): String = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;")
}
