package com.mquan.perfboost

import android.content.Context
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Applies a Xiaomi theme font on a non-Xiaomi phone.
 *
 * Android 12+ does not let an app change the system font: FontManagerService only accepts
 * vendor-signed fonts (`cmd font update <font> <signature>`) and the shell uid has no
 * UPDATE_FONTS permission, so ColorOS has no app-reachable API for it either.
 *
 * What does work is a Magisk / KernelSU / APatch module that overlays the files listed by
 * /system/etc/fonts.xml for the "sans-serif" families. The app builds that module from the
 * theme font and installs it through the root manager when root is available; without root it
 * only saves the .ttf and explains why.
 */
object FontEngine {

    data class Plan(val files: List<String>, val skipped: List<String>)

    private val FAMILY_RE =
        Regex("<family[^>]*name=\"sans-serif\"[^>]*>(.*?)</family>", RegexOption.DOT_MATCHES_ALL)
    private val FONT_RE = Regex("<font[^>]*>\\s*([^<\\s]+\\.(?:ttf|otf|ttc))", RegexOption.IGNORE_CASE)

    /** Font files referenced by the "sans-serif" families of a fonts.xml. Pure function. */
    fun plan(xml: String): Plan {
        val all = LinkedHashSet<String>()
        FAMILY_RE.findAll(xml).forEach { m ->
            FONT_RE.findAll(m.groupValues[1]).forEach { f -> all += f.groupValues[1].trim() }
        }
        val files = all.filter { it.endsWith(".ttf", true) || it.endsWith(".otf", true) }
        val skipped = all.filter { it.endsWith(".ttc", true) }
        return Plan(files, skipped)
    }

    /** /system/etc/fonts.xml is world readable on most builds; shell is only the fallback. */
    fun systemFontsXml(): String {
        val direct = runCatching { File("/system/etc/fonts.xml").readText() }.getOrNull()
        if (!direct.isNullOrBlank() && direct.contains("<famil")) return direct
        val r = Shell.exec("cat /system/etc/fonts.xml 2>/dev/null", root = Shell.rootAvailable())
        return if (r.out.contains("<famil")) r.out else ""
    }

    /** Builds a root-manager module zip that replaces every sans-serif font file with [fontFile]. */
    fun buildModule(dir: File, title: String, fontFile: File, plan: Plan): File? {
        if (plan.files.isEmpty()) return null
        dir.mkdirs()
        val zip = File(dir, "PerfBoostFont.zip")
        return try {
            val bytes = fontFile.readBytes()
            ZipOutputStream(zip.outputStream().buffered()).use { zos ->
                zos.setLevel(1)
                zos.putNextEntry(ZipEntry("module.prop"))
                zos.write(
                    """
                    id=perfboost_font
                    name=PerfBoost font: ${title.replace('\n', ' ').take(60)}
                    version=1.0
                    versionCode=1
                    author=PerfBoost
                    description=Font from a Xiaomi theme, installed by PerfBoost
                    """.trimIndent().toByteArray()
                )
                zos.closeEntry()
                plan.files.forEach { name ->
                    zos.putNextEntry(ZipEntry("system/fonts/$name"))
                    zos.write(bytes)
                    zos.closeEntry()
                }
            }
            zip
        } catch (t: Throwable) {
            null
        }
    }

    fun apply(ctx: Context, title: String, fontFile: File): List<String> {
        val logs = mutableListOf<String>()
        val root = Shell.rootAvailable()
        val ttf = MiuiTheme.safeName(title) + "_font.ttf"

        if (!root) {
            logs += "✗ Chưa có root: ColorOS không cho app đổi font hệ thống."
            logs += "• Android 12+ chỉ nhận font do hãng ký (cmd font update cần file chữ ký) nên app thường bó tay."
            logs += "• Đã lưu font để dùng với Theme Store (font DIY) hoặc khi có root:"
            logs += MiuiTheme.export(ctx, fontFile, ttf, "font/ttf")
            return logs
        }

        val plan = plan(systemFontsXml())
        if (plan.files.isEmpty()) {
            logs += "✗ Không đọc được /system/etc/fonts.xml — không biết file font nào cần thay"
            logs += MiuiTheme.export(ctx, fontFile, ttf, "font/ttf")
            return logs
        }
        logs += "• Font hệ thống sẽ thay: ${plan.files.joinToString(", ")}"
        if (plan.skipped.isNotEmpty()) {
            logs += "• Bỏ qua ${plan.skipped.joinToString(", ")} (.ttc — font Xiaomi là .ttf)"
        }

        val zip = buildModule(File(ctx.cacheDir, "fontmod"), title, fontFile, plan)
        if (zip == null) {
            logs += "✗ Không tạo được module font"
            return logs
        }
        logs += "• Đã tạo module ${(zip.length() / 1024 / 1024).coerceAtLeast(1)} MB"

        installModule(ctx, title, zip, logs)
        return logs
    }

    /** Shared module installer: push the zip, hand it to the root manager, export a copy. */
    private fun installModule(ctx: Context, title: String, zip: File, logs: MutableList<String>) {
        val remote = "/data/local/tmp/perfboost_font.zip"
        val push = Shell.execWithInput("cat > $remote", zip.readBytes(), root = true)
        val path = if (push.code == 0) remote else zip.absolutePath

        var installed = false
        val managers = listOf(
            "KernelSU/SukiSU" to "ksud module install $path",
            "Magisk" to "magisk --install-module $path",
            "APatch" to "apd module install $path"
        )
        for ((name, cmd) in managers) {
            val r = Shell.exec(cmd, root = true)
            val text = r.out.trim()
            val bad = r.code != 0 || text.contains("not found", true) ||
                text.contains("inaccessible", true) || text.contains("unknown", true)
            if (!bad) {
                logs += "✓ Đã cài module font qua $name"
                installed = true
                break
            }
            logs += "• $name: ${text.lineSequence().firstOrNull()?.take(90).orEmpty().ifBlank { "exit ${r.code}" }}"
        }

        logs += MiuiTheme.export(ctx, zip, MiuiTheme.safeName(title) + "_font_module.zip", "application/zip")
        if (installed) {
            logs += "✓ Khởi động lại máy để font có hiệu lực."
            if (RootBackend.detect().temporary) {
                logs += "• Đang là temp root: module chỉ chạy nếu root còn sau reboot — cần root bền mới giữ được font."
            }
        } else {
            logs += "• Chưa cài tự động được — mở manager (Magisk/KernelSU/APatch) → Modules → cài file vừa lưu rồi reboot."
        }
    }

    // ---------------------------------------------------------------- iOS 17 font (Inter)

    private fun pickWeight(
        name: String, regular: ByteArray, medium: ByteArray, semibold: ByteArray, bold: ByteArray
    ): ByteArray {
        val n = name.lowercase()
        return when {
            n.contains("black") || n.contains("heavy") || n.contains("extrabold") -> bold
            n.contains("semibold") || n.contains("demibold") -> semibold
            n.contains("bold") -> bold
            n.contains("medium") -> medium
            else -> regular
        }
    }

    /** Module that maps every sans-serif font file to the matching Inter weight (SF Pro stand-in). */
    fun buildIosModule(
        dir: File, plan: Plan,
        regular: ByteArray, medium: ByteArray, semibold: ByteArray, bold: ByteArray
    ): File? {
        if (plan.files.isEmpty()) return null
        dir.mkdirs()
        val zip = File(dir, "PerfBoostIosFont.zip")
        return try {
            ZipOutputStream(zip.outputStream().buffered()).use { zos ->
                zos.setLevel(1)
                zos.putNextEntry(ZipEntry("module.prop"))
                zos.write(
                    """
                    id=perfboost_font_ios
                    name=iOS 17 font (Inter)
                    version=1.0
                    versionCode=1
                    author=PerfBoost
                    description=Inter (SIL OFL) as an iOS/SF Pro style system font, installed by PerfBoost
                    """.trimIndent().toByteArray()
                )
                zos.closeEntry()
                plan.files.forEach { name ->
                    zos.putNextEntry(ZipEntry("system/fonts/$name"))
                    zos.write(pickWeight(name, regular, medium, semibold, bold))
                    zos.closeEntry()
                }
            }
            zip
        } catch (t: Throwable) {
            null
        }
    }

    private fun raw(ctx: Context, id: Int): ByteArray? = try {
        ctx.resources.openRawResource(id).use { it.readBytes() }
    } catch (t: Throwable) {
        null
    }

    /** Installs the bundled Inter font as the system sans-serif font (needs root). */
    fun applyIos(ctx: Context): List<String> {
        val logs = mutableListOf<String>()
        if (!Shell.rootAvailable()) {
            logs += "✗ Chưa có root: ColorOS không cho app đổi font hệ thống."
            logs += "• Font iOS 17 (Inter — bản mã nguồn mở thay cho SF Pro) đã có sẵn trong app; cần root bền (Magisk/KernelSU/APatch) để cài qua module."
            return logs
        }
        val plan = plan(systemFontsXml())
        if (plan.files.isEmpty()) {
            logs += "✗ Không đọc được /system/etc/fonts.xml — không biết file font nào cần thay"
            return logs
        }
        val regular = raw(ctx, R.font.inter_regular)
        val medium = raw(ctx, R.font.inter_medium)
        val semibold = raw(ctx, R.font.inter_semibold)
        val bold = raw(ctx, R.font.inter_bold)
        if (regular == null || medium == null || semibold == null || bold == null) {
            logs += "✗ Thiếu font trong APK"
            return logs
        }
        val zip = buildIosModule(File(ctx.cacheDir, "fontmod"), plan, regular, medium, semibold, bold)
        if (zip == null) {
            logs += "✗ Không tạo được module font"
            return logs
        }
        logs += "• Font hệ thống sẽ thay: ${plan.files.joinToString(", ")}"
        logs += "• Module Inter: ${(zip.length() / 1024).coerceAtLeast(1)} KB"
        installModule(ctx, "iOS 17 font", zip, logs)
        return logs
    }
}
