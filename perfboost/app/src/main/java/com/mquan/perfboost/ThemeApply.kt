package com.mquan.perfboost

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Applies a ColorOS `.theme` the way the Theme Store's own "Áp dụng" button does.
 *
 * The Theme Store exports `ThemeApplyService` with `oppo.permission.OPPO_COMPONENT_SAFE`
 * (signature level). A normal app and Shizuku's shell uid (2000) are rejected; only root can call
 * it directly. With Shizuku the patched file is handed to the store UI instead, so the store
 * applies it as its own request. The full chain is:
 *
 *   patch themeInfo.xml (EditorVersion = ro.oplus.theme.version, fresh UUID, module
 *   declarations rebuilt from the real zip entries, IsGlobalTheme preserved/inferred)
 *     -> stream the package to /data/local/tmp, then copy it into a Theme Store internal
 *        directory (`theme_bak/customized_theme` or `media/themeInner`): the store's
 *        lockstyle branch (`tf.b(path)`) only runs for those prefixes, so delivering from
 *        /sdcard applies the wallpaper but silently drops the lock screen — the classic
 *        "chỉ đổi mỗi hình nền" symptom. Falls back to /sdcard/Download/PerfBoost (plus a
 *        root-only direct copy of lockstyle/icons into /data/theme) when no internal
 *        directory is writable.
 *     -> appops set <store> MANAGE_EXTERNAL_STORAGE allow
 *     -> settings put global cached_apps_freezer disabled (ColorOS freezes :applyTheme)
 *     -> am startservice -n <store>/<ThemeApplyService> --es THEME_PATH <path>
 *     -> poll `applied_default_theme_package_name` until it equals the new UUID
 *        (unfreezing the store's cgroup on the way when we have root)
 *     -> restore the freezer setting, set the lock screen wallpaper separately
 *
 * ColorOS 12+ only pushes the desktop wallpaper from `wallpaper/oppo_default_wallpaper`; the
 * `oppo_default_keyguard_wallpaper` inside the same module is ignored by that path, which is why
 * the lock wallpaper is applied with [Wallpapers.setWallpaper] afterwards.
 */
object ThemeApply {

    data class Store(val pkg: String, val service: String)

    private val CANDIDATES = listOf(
        "com.heytap.themestore",
        "com.oplus.themestore",
        "com.nearme.themestore",
        "com.oppo.themestore",
        "com.coloros.themestore"
    )

    private const val DEFAULT_SERVICE = "com.nearme.themespace.services.ThemeApplyService"

    /** Texts the store prints when the component permission is missing. */
    private val DENIED = listOf("OPPO_COMPONENT_SAFE", "Requires permission", "SecurityException", "Permission Denial")
    private const val WAIT_MS = 240_000L

    fun available(): Boolean = Shell.rootAvailable() || Shell.shizukuGranted()

    fun findStore(asRoot: Boolean): Store? {
        for (pkg in CANDIDATES) {
            val dump = Shell.exec("dumpsys package $pkg 2>/dev/null | grep -i 'ThemeApplyService' | head -n 12", asRoot).out
            val component = Regex("${Regex.escape(pkg)}/[A-Za-z0-9_.$]+ThemeApplyService")
                .find(dump)?.value
            if (component != null) return Store(pkg, component)

            // Some ROM dumps show only the fully qualified service class, not its flattened component.
            val serviceClass = Regex("(?:[A-Za-z0-9_]+\\.)*ThemeApplyService")
                .find(dump)?.value
            if (serviceClass != null) return Store(pkg, "$pkg/$serviceClass")
        }
        return null
    }

    fun apply(ctx: Context, theme: OppoTheme.Theme, asRoot: Boolean): List<String> {
        val out = mutableListOf<String>()
        fun log(s: String) { out += s }
        fun sh(cmd: String): Shell.Result = Shell.exec(cmd, asRoot)

        if (!Shell.rootAvailable() && !Shell.shizukuGranted()) {
            log("✗ Cần Root hoặc Shizuku để áp dụng cả theme — chưa có quyền nào")
            log("  Dùng \"Mở Theme Store\" để nhập file bằng Theme Store (thủ công).")
            return out
        }
        val store = findStore(asRoot)
        if (store == null) {
            log("✗ Không tìm thấy Theme Store / ThemeApplyService trên máy này")
            log("  Thử \"Mở Theme Store\" để nhập file .theme bằng tay.")
            return out
        }
        val src = File(theme.file)
        if (!src.exists()) return listOf("✗ Không còn file .theme gốc — nhập lại theme")

        val dm = ctx.resources.displayMetrics
        val dw = maxOf(dm.widthPixels, dm.heightPixels).coerceAtLeast(1)
        val dh = minOf(dm.widthPixels, dm.heightPixels).coerceAtLeast(1)

        val editor = sh("getprop ro.oplus.theme.version").out.trim()
            .takeIf { it.matches(Regex("\\d{4,6}")) } ?: ""
        val cur = sh("settings get global applied_default_theme_package_name").out.trim()
        val uuid = MtzToOppo.newUuid()
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

        log("• Theme Store: ${store.pkg} · ${store.service.substringAfter('/')}")
        log("• Chế độ: ${if (asRoot) "root" else "Shizuku (shell)"} · máy ${dw}x$dh · EditorVersion ${editor.ifBlank { "?" }}")

        // 1) patch themeInfo.xml (EditorVersion, UUID, module declarations, IsGlobalTheme)
        val work = File(ctx.cacheDir, "apply").apply {
            mkdirs()
            listFiles()?.forEach { it.delete() }
        }
        val patched = File(work, "pb_${uuid.take(8)}.theme")
        val res = ThemePatch.patch(src, patched, uuid, editor, dw, dh, now)
        if (res == null) {
            log("✗ Không đọc/sửa được themeInfo.xml trong file .theme")
            return out
        }
        log("• Đã sửa themeInfo.xml: UUID ${uuid.take(8)}… · ${res.modules.size} module (${res.modules.keys.take(8).joinToString(", ")}${if (res.modules.size > 8) "…" else ""})")
        if (cur.isNotBlank() && cur != "null") log("• UUID đang áp dụng: ${cur.take(8)}… → đổi UUID mới để ColorOS không bỏ qua")

        // 2) stream to a shell-readable place, then deliver from a path the Theme Store accepts
        //    for the lockstyle branch (see the class doc): an internal theme directory first,
        //    /sdcard/Download/PerfBoost only as a fallback.
        val tmp = "/data/local/tmp/pb_${uuid.take(8)}.theme"
        val bytes = try {
            patched.readBytes()
        } catch (t: Throwable) {
            log("✗ Không đọc được file đã sửa: ${t.message}")
            return out
        }
        val push = Shell.execWithInput("cat > $tmp", bytes, asRoot)
        val size = sh("stat -c %s '$tmp' 2>/dev/null").out.trim().toLongOrNull() ?: -1L
        if (push.code != 0 || size != bytes.size.toLong()) {
            log("✗ Không chép được theme vào máy (${push.out.take(120).ifBlank { "size=$size" }})")
            return out
        }
        val name = "${Wallpapers.safeName(theme.title)}_${uuid.take(6)}.theme"
        val internalName = "pb_${uuid.take(8)}.theme"
        var dest = ""
        var deliveredInternal = false
        for (dir in themeStoreInternalDirs()) {
            val target = "$dir/$internalName"
            val r = sh("mkdir -p '$dir' 2>/dev/null && chmod 755 '$dir' 2>/dev/null; " +
                "cp '$tmp' '$target' && chmod 644 '$target' && stat -c %s '$target' 2>/dev/null")
            val sz = r.out.trim().lineSequence().map { it.trim() }.lastOrNull()?.toLongOrNull()
            if (r.code == 0 && sz == bytes.size.toLong()) {
                dest = target
                deliveredInternal = true
                break
            }
        }
        if (!deliveredInternal) {
            val sdDest = "/sdcard/Download/PerfBoost/$name"
            val cpCmd = "mkdir -p '/sdcard/Download/PerfBoost' && cp '$tmp' '$sdDest' && chmod 644 '$sdDest' && echo OK"
            var cp = sh(cpCmd)
            if (!cp.out.contains("OK") && asRoot && Shell.shizukuGranted()) {
                // some root namespaces cannot see /sdcard (FUSE) — let the shell uid copy it instead
                cp = Shell.exec(cpCmd, false)
            }
            if (!cp.out.contains("OK")) {
                log("✗ Không chép được vào Download/PerfBoost: ${cp.out.take(160)}")
                return out
            }
            dest = sdDest
            log("• Không ghi được vào thư mục nội bộ của Theme Store — dùng Download/PerfBoost/$name. " +
                "Lưu ý: Theme Store bỏ qua khóa màn hình với đường dẫn này (chỉ còn hình nền)" +
                if (asRoot) "; app sẽ chép lockstyle/icons thẳng vào /data/theme sau khi áp."
                else "; hãy nhập theme bằng Theme Store (\"Mở Theme Store\") để áp cả khóa màn hình.")
        } else {
            log("• Đã đưa file vào $dest (${bytes.size / 1024} KB) — khóa màn hình sẽ được áp cùng lúc")
        }
        sh("rm -f '$tmp' 2>/dev/null")

        // 3) permissions + freezer + wake. Always restore the previous global setting,
        // including early returns and exceptions during ThemeApplyService execution.
        sh("appops set ${store.pkg} MANAGE_EXTERNAL_STORAGE allow")
        val prevFreezer = sh("settings get global cached_apps_freezer").out.trim()
        var ok = false
        var last = ""
        try {
            sh("settings put global cached_apps_freezer disabled")
            sh("input keyevent KEYCODE_WAKEUP")
            sh("am force-stop ${store.pkg}")
            sh("logcat -c 2>/dev/null")
            Thread.sleep(800)

            // 4) Deliver the package. A non-zero shell exit is a failed start, not an accepted apply.
            fun deliver(root: Boolean): Shell.Result =
                Shell.exec("am startservice -n ${store.service} --es THEME_PATH '$dest'", root)
            fun refused(r: Shell.Result, text: String): Boolean =
                r.code != 0 || text.contains("Error", true) ||
                    text.contains("Exception", true) || text.contains("not found", true)
            fun textOf(r: Shell.Result): String = r.out.lineSequence()
                .map { it.trim() }.filter { it.isNotEmpty() }.take(2).joinToString(" | ")

            var start = deliver(asRoot)
            var startText = textOf(start)
            if (refused(start, startText) && !asRoot && Shell.rootAvailable()) {
                // uid 0 passes the OPPO_COMPONENT_SAFE component permission, shell (2000) does not
                start = deliver(true)
                startText = textOf(start)
            }
            if (refused(start, startText)) {
                log("✗ Theme Store từ chối lệnh áp dụng: ${startText.take(200).ifBlank { "exit=${start.code}" }}")
                if (DENIED.any { startText.contains(it, true) }) {
                    log("• Đây là chặn quyền của ColorOS: Shizuku chạy bằng shell (uid 2000) không được cấp " +
                        "oppo.permission.OPPO_COMPONENT_SAFE — chỉ Root mới gửi thẳng được vào ThemeApplyService.")
                    log("• Cách không cần root: để Theme Store tự nhập file rồi bấm Nhập / Áp dụng:")
                    OppoTheme.handOver(ctx, patched, name, store.pkg).forEach { log(it) }
                }
                return out
            }
            log("• Đã gửi lệnh áp dụng${if (startText.isNotBlank()) ": ${startText.take(120)}" else ""}")

            // 5) Wait for ColorOS to finish (large themes may take several minutes).
            val uid = sh("stat -c %u /data/data/${store.pkg} 2>/dev/null").out.trim()
            val deadline = System.currentTimeMillis() + WAIT_MS
            var tick = 0
            while (System.currentTimeMillis() < deadline) {
                Thread.sleep(4000)
                tick++
                if (asRoot && uid.isNotEmpty() && uid.all { it.isDigit() }) unfreeze(uid)
                val curNow = sh("settings get global applied_default_theme_package_name").out.trim()
                if (curNow.isNotBlank() && curNow != "null") last = curNow
                if (curNow.equals(uuid, true)) {
                    ok = true
                    break
                }
                if (tick % 3 == 0) {
                    val tail = sh("logcat -d -t 300 2>/dev/null | grep -E 'apply success|ThemeOSVersion is diff|applyThemeByPath' | tail -n 2").out
                    if (tail.contains("apply success")) {
                        ok = true
                        break
                    }
                    if (tail.contains("ThemeOSVersion is diff")) {
                        log("• Theme Store báo lệch EditorVersion: ${tail.lineSequence().last().trim().take(140)}")
                        break
                    }
                }
                if (tick == 5) log("• ColorOS đang xử lý theme… (chờ tối đa ${WAIT_MS / 1000}s, giữ màn hình sáng)")
            }
        } finally {
            restoreFreezer(asRoot, prevFreezer)
        }

        if (ok) {
            log("✓ ColorOS đã áp dụng theme (UUID ${uuid.take(8)}…)")
            if (!deliveredInternal && asRoot) {
                // The /sdcard path skipped the store's lockstyle branch; with root we can place
                // the lockstyle/icons modules where Keyguard/launcher actually read them.
                copyModulesDirectToDataTheme(patched).forEach { log(it) }
            }
            // ColorOS 12+ only sets the desktop wallpaper; push the keyguard image separately.
            val lock = theme.lockWallpaper?.let { File(it) }
            if (lock != null && lock.exists()) {
                log("• Đặt nốt hình nền khóa màn hình từ theme")
                Wallpapers.setWallpaper(ctx, lock, 2).forEach { log(it) }
            }
            log("• Khóa/mở màn hình hoặc khởi động lại launcher nếu icon chưa đổi ngay.")
        } else {
            log("✗ Theme Store chưa xác nhận (UUID hiện tại: ${last.take(8).ifBlank { "?" }}…)")
            val diag = sh(
                "logcat -d -t 500 2>/dev/null | grep -E 'ApplyColorThemeFromOS12|ThemeApplyService|ThemeOSVersion|uxdesign|OPPO_COMPONENT_SAFE' | tail -n 8"
            ).out.trim()
            if (diag.isNotBlank()) {
                log("• Log Theme Store:")
                diag.lineSequence().take(8).forEach { log("    ${it.trim().take(160)}") }
            } else {
                log("• Không đọc được log. Thử lại khi màn hình đang sáng, hoặc dùng \"Mở Theme Store\".")
            }
        }
        return out
    }

    /**
     * Directories whose paths pass the Theme Store's `tf.b()` gate for the lockstyle branch:
     * `<custom>/theme_bak/customized_theme/`, `/data/theme_bak/customized_theme/`, and
     * `<product>/media/themeInner/` (custom/product resolved the same way `PathUtils.i()/j()`
     * do on ColorOS, with the usual literal fallbacks).
     */
    private fun themeStoreInternalDirs(): List<String> {
        fun oplusDir(method: String): String? = try {
            val m = android.os.Environment::class.java.getMethod(method)
            (m.invoke(null) as? java.io.File)?.absolutePath
        } catch (t: Throwable) {
            null
        }
        val custom = oplusDir("getOplusCustomDirectory")
        val product = oplusDir("getOplusProductDirectory")
        return listOfNotNull(
            custom?.let { "$it/theme_bak/customized_theme" },
            "/data/theme_bak/customized_theme",
            product?.let { "$it/media/themeInner" },
            "/my_company/theme_bak/customized_theme",
            "/my_product/media/themeInner"
        ).distinct()
    }

    /** Root-only fallback: copy lockstyle/icons from the patched package straight into /data/theme. */
    private fun copyModulesDirectToDataTheme(patched: File): List<String> {
        val out = mutableListOf<String>()
        val targets = listOf(
            "lockscreen/lockstyle" to "/data/theme/lock/lockstyle",
            "icons" to "/data/theme/icons"
        )
        try {
            java.util.zip.ZipFile(patched).use { z ->
                for ((entryName, target) in targets) {
                    val e = z.getEntry(entryName) ?: continue
                    if (e.size < 0 || e.size > 64L * 1024 * 1024) {
                        out += "• Bỏ qua chép thẳng $entryName (quá lớn)"
                        continue
                    }
                    val data = z.getInputStream(e).use { it.readBytes() }
                    val dir = target.substringBeforeLast('/')
                    Shell.exec("mkdir -p '$dir' && chmod 755 '$dir' 2>/dev/null", true)
                    val r = Shell.execWithInput("cat > '$target'", data, true)
                    Shell.exec("chmod 644 '$target' 2>/dev/null", true)
                    val sz = Shell.exec("stat -c %s '$target' 2>/dev/null", true).out.trim().toLongOrNull()
                    val label = entryName.substringAfterLast('/')
                    out += if (r.code == 0 && sz == data.size.toLong()) {
                        "✓ Đã chép thẳng $label vào $target"
                    } else {
                        "✗ Chép thẳng $target lỗi (size=$sz)"
                    }
                }
            }
        } catch (t: Throwable) {
            out += "✗ Chép thẳng module vào /data/theme lỗi: ${t.message}"
        }
        return out
    }

    private fun restoreFreezer(asRoot: Boolean, prev: String) {
        if (prev.isBlank() || prev == "null") Shell.exec("settings delete global cached_apps_freezer", asRoot)
        else Shell.exec("settings put global cached_apps_freezer $prev", asRoot)
    }

    /** ColorOS's own freezer (OplusHansManager) ignores the global switch and traps :applyTheme. */
    private fun unfreeze(uid: String) {
        Shell.exec(
            "echo 0 > /sys/fs/cgroup/apps/uid_$uid/cgroup.freeze 2>/dev/null; " +
                "for f in /sys/fs/cgroup/apps/uid_$uid/pid_*/cgroup.freeze; do [ -f \"\$f\" ] && echo 0 > \"\$f\"; done",
            true
        )
    }
}
