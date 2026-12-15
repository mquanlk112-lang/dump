package com.mquan.perfboost

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileInputStream
import java.util.zip.ZipFile

/**
 * File based theming.
 *
 * 1. Android RRO overlays (ColorOS/OPPO, Android 11+): install the overlay APK with
 *    `pm install -S` and enable it with `cmd overlay enable` (Shizuku or root).
 * 2. Xiaomi HyperOS / MIUI themes (.mtz or a Theme Manager backup): handed over to [MiuiTheme].
 */
object ThemeEngine {

    data class Overlay(val pkg: String, val enabled: Boolean)

    private const val PREFS = "perfboost"
    private const val KEY = "overlays"

    fun installedByApp(ctx: Context): Set<String> =
        ctx.getSharedPreferences(PREFS, 0).getStringSet(KEY, emptySet())?.toSet() ?: emptySet()

    private fun saveInstalled(ctx: Context, pkgs: Set<String>) {
        ctx.getSharedPreferences(PREFS, 0).edit().putStringSet(KEY, pkgs).apply()
    }

    private fun useRoot(): Boolean = Shell.rootAvailable()

    /** Third-party overlays installed on the device, with their enabled state. */
    fun listOverlays(): List<Overlay> {
        val root = useRoot()
        if (!root && !Shell.shizukuGranted()) return emptyList()

        val thirdParty = Shell.exec("pm list packages -3", root).out.lines()
            .map { it.removePrefix("package:").trim() }
            .filter { it.isNotEmpty() }
            .toSet()

        val r = Shell.exec("cmd overlay list --user 0", root)
        val out = mutableListOf<Overlay>()
        for (raw in r.out.lines()) {
            val line = raw.trim()
            val enabled: Boolean
            val pkg: String
            when {
                line.startsWith("[x]") -> {
                    enabled = true
                    pkg = line.removePrefix("[x]").trim()
                }
                line.startsWith("[ ]") -> {
                    enabled = false
                    pkg = line.removePrefix("[ ]").trim()
                }
                else -> continue
            }
            if (pkg in thirdParty) out += Overlay(pkg, enabled)
        }
        return out.distinctBy { it.pkg }
    }

    fun setEnabled(pkg: String, enable: Boolean): String {
        val verb = if (enable) "enable" else "disable"
        val r = Shell.exec("cmd overlay $verb --user 0 $pkg", useRoot())
        return if (r.code == 0 && !r.out.contains("Error", true)) {
            "✓ $verb $pkg"
        } else {
            "✗ $verb $pkg — ${r.out.take(120)}"
        }
    }

    fun uninstall(pkg: String): String {
        val r = Shell.exec("pm uninstall --user 0 $pkg", useRoot())
        return if (r.out.contains("Success")) "✓ Đã gỡ $pkg" else "✗ Gỡ $pkg — ${r.out.take(120)}"
    }

    fun uninstallAllInstalled(ctx: Context): List<String> {
        val set = installedByApp(ctx)
        if (set.isEmpty()) return listOf("• Chưa có theme nào do app cài")
        val logs = set.map { uninstall(it) }.toMutableList()
        saveInstalled(ctx, emptySet())
        return logs
    }

    /**
     * Entry point for every theme file the user picks:
     * - RRO overlay .apk, or .zip containing overlay .apk files,
     * - Xiaomi theme .mtz (zip with description.xml),
     * - Xiaomi Theme Manager backup (.bak, or .zip wrapping a .bak).
     */
    fun importAny(ctx: Context, uri: Uri): List<String> {
        val tmp = File(ctx.cacheDir, "theme_import.bin")
        try {
            ctx.contentResolver.openInputStream(uri)?.use { ins ->
                tmp.outputStream().use { outs -> ins.copyTo(outs) }
            } ?: return listOf("✗ Không đọc được file")
        } catch (t: Throwable) {
            return listOf("✗ Không đọc được file: ${t.message}")
        }

        val head = ByteArray(8)
        FileInputStream(tmp).use { it.read(head) }
        val magic = String(head, 0, minOf(8, head.size), Charsets.ISO_8859_1)

        val logs = try {
            when {
                magic.startsWith("MIUI") -> MiuiTheme.importBackup(ctx, tmp)
                magic.startsWith("PK") -> classifyZip(ctx, tmp)
                else -> listOf("✗ Không nhận dạng được file theme (cần .apk RRO, .mtz, backup Theme Manager hoặc .theme OPPO)")
            }
        } catch (t: Throwable) {
            listOf("✗ Lỗi khi đọc file: ${t.message}")
        }
        tmp.delete()
        return logs
    }

    private fun classifyZip(ctx: Context, file: File): List<String> {
        val names = try {
            ZipFile(file).use { zip -> zip.entries().asSequence().map { it.name }.toList() }
        } catch (t: Throwable) {
            return listOf("✗ File zip lỗi: ${t.message}")
        }

        // OPPO ColorOS theme package (.theme): themeInfo.xml at the root, or the OPPO
        // lockstyle / picture folders that only exist in OPPO themes.
        if (names.any { it.equals("themeInfo.xml", true) } ||
            names.any { it == "lockscreen/lockstyle" } ||
            names.any { it.startsWith("picture/res/") }
        ) {
            return OppoTheme.importTheme(ctx, file)
        }

        // Xiaomi theme package: read it as a Xiaomi theme *and* convert it into a ColorOS
        // theme (.theme) so its wallpaper / lock screen / icons can be applied like a native
        // OPPO theme.
        if ("description.xml" in names) {
            val logs = MiuiTheme.importMtz(ctx, file).toMutableList()
            logs += MtzToOppo.convertAndImport(ctx, file)
            return logs
        }

        // Xiaomi Theme Manager backup inside a zip (what the Theme Manager "backup" share produces)
        val bak = names.firstOrNull { it.endsWith(".bak", true) || it.endsWith(".bak.bak", true) }
        if (bak != null && names.none { it.endsWith(".apk", true) }) {
            val out = File(ctx.cacheDir, "miui_backup.bak")
            try {
                ZipFile(file).use { zip ->
                    zip.getInputStream(zip.getEntry(bak)).use { ins ->
                        out.outputStream().use { outs -> ins.copyTo(outs) }
                    }
                }
            } catch (t: Throwable) {
                out.delete()
                return listOf("✗ Không giải nén được backup: ${t.message}")
            }
            val logs = MiuiTheme.importBackup(ctx, out)
            out.delete()
            return logs
        }

        // RRO overlay apk or pack of apks
        return importRro(ctx, file, names)
    }

    private fun importRro(ctx: Context, file: File, names: List<String>): List<String> {
        val root = useRoot()
        if (!root && !Shell.shizukuGranted()) return listOf("✗ Cần Shizuku (đã cấp quyền) hoặc Root để cài overlay")

        val apks = mutableListOf<File>()
        if ("AndroidManifest.xml" in names) {
            apks += file
        } else {
            val nested = names.filter { it.endsWith(".apk", true) }
            if (nested.isEmpty()) {
                return listOf(
                    "✗ File không phải overlay APK, .mtz, .theme OPPO hay backup Xiaomi",
                    "  (cần .apk RRO, .zip chứa .apk, .mtz, .theme hoặc backup Theme Manager)"
                )
            }
            val dir = File(ctx.cacheDir, "theme_pack").apply {
                deleteRecursively()
                mkdirs()
            }
            ZipFile(file).use { zip ->
                nested.take(20).forEachIndexed { i, name ->
                    val out = File(dir, "o$i.apk")
                    zip.getInputStream(zip.getEntry(name)!!).use { ins ->
                        out.outputStream().use { outs -> ins.copyTo(outs) }
                    }
                    apks += out
                }
            }
        }

        val logs = mutableListOf<String>()
        val installed = installedByApp(ctx).toMutableSet()
        for (apk in apks) {
            val pkg = ctx.packageManager.getPackageArchiveInfo(apk.absolutePath, 0)?.packageName
            if (pkg == null) {
                logs += "✗ Không đọc được package trong ${apk.name}"
                continue
            }
            val bytes = apk.readBytes()
            val r = Shell.execWithInput("pm install -r -t -S ${bytes.size}", bytes, root)
            if (!r.out.contains("Success")) {
                val reason = r.out.lineSequence().lastOrNull { it.isNotBlank() }.orEmpty().take(100)
                logs += "✗ Cài $pkg thất bại — $reason"
                continue
            }
            installed += pkg
            logs += "✓ Đã cài $pkg"

            val en = Shell.exec("cmd overlay enable --user 0 $pkg", root)
            if (en.code == 0 && !en.out.contains("Error", true)) {
                logs += "✓ Đã bật overlay $pkg"
            } else {
                logs += "✗ Không bật được $pkg — ${en.out.take(120)}"
            }
        }

        saveInstalled(ctx, installed)
        logs += "• Xong. Một số overlay cần reboot mới có hiệu lực."
        return logs
    }
}
