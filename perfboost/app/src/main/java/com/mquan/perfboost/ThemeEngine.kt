package com.mquan.perfboost

import android.content.Context
import android.net.Uri
import java.io.File
import java.util.zip.ZipFile

/**
 * File based theming through Android RRO overlays.
 * Works on ColorOS/OPPO (and any Android 11+) with Shizuku or root:
 * install the overlay APK with `pm install -S`, then enable it with `cmd overlay enable`.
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
     * Imports a user picked theme file:
     * - an RRO overlay .apk, or
     * - a .zip/.theme pack containing one or more overlay .apk files.
     */
    fun importTheme(ctx: Context, uri: Uri): List<String> {
        val logs = mutableListOf<String>()
        val root = useRoot()
        if (!root && !Shell.shizukuGranted()) return listOf("✗ Cần Shizuku (đã cấp quyền) hoặc Root")

        val tmp = File(ctx.cacheDir, "theme_import.bin")
        try {
            ctx.contentResolver.openInputStream(uri)?.use { ins ->
                tmp.outputStream().use { outs -> ins.copyTo(outs) }
            } ?: return listOf("✗ Không đọc được file")
        } catch (t: Throwable) {
            return listOf("✗ Không đọc được file: ${t.message}")
        }

        val apks = mutableListOf<File>()
        try {
            ZipFile(tmp).use { zip ->
                val names = zip.entries().asSequence().map { it.name }.toList()
                if ("AndroidManifest.xml" in names) {
                    apks += tmp
                } else {
                    val nested = names.filter { it.endsWith(".apk", true) }
                    if (nested.isEmpty()) {
                        tmp.delete()
                        return listOf(
                            "✗ File không phải overlay APK và cũng không chứa .apk nào",
                            "  (.mtz của MIUI/HyperOS không dùng được trên ColorOS — cần .apk RRO hoặc .zip chứa .apk)"
                        )
                    }
                    val dir = File(ctx.cacheDir, "theme_pack").apply {
                        deleteRecursively()
                        mkdirs()
                    }
                    nested.take(20).forEachIndexed { i, name ->
                        val out = File(dir, "o$i.apk")
                        zip.getInputStream(zip.getEntry(name)!!).use { ins ->
                            out.outputStream().use { outs -> ins.copyTo(outs) }
                        }
                        apks += out
                    }
                }
            }
        } catch (t: Throwable) {
            tmp.delete()
            return listOf("✗ File lỗi: ${t.message}")
        }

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
        tmp.delete()
        return logs
    }
}
