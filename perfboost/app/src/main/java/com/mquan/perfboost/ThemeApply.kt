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
 * (signature level). A normal app is rejected, but root and Shizuku's shell uid (2000) both pass
 * that check — so the whole chain is:
 *
 *   patch themeInfo.xml (EditorVersion = ro.oplus.theme.version, fresh UUID, module
 *   declarations rebuilt from the real zip entries, IsGlobalTheme = 1)
 *     -> stream the package to /data/local/tmp, copy to /sdcard/Download/PerfBoost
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
    private const val WAIT_MS = 240_000L

    fun available(): Boolean = Shell.rootAvailable() || Shell.shizukuGranted()

    fun findStore(asRoot: Boolean): Store? {
        for (pkg in CANDIDATES) {
            val dump = Shell.exec("dumpsys package $pkg 2>/dev/null | grep -i 'ThemeApplyService' | head -n 12", asRoot).out
            val component = Regex("${'$'}{Regex.escape(pkg)}/[A-Za-z0-9_.$]+ThemeApplyService")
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
        val work = File(ctx.cacheDir, "apply").apply { mkdirs() }
        val patched = File(work, "pb_${uuid.take(8)}.theme")
        val res = ThemePatch.patch(src, patched, uuid, editor, dw, dh, now)
        if (res == null) {
            log("✗ Không đọc/sửa được themeInfo.xml trong file .theme")
            return out
        }
        log("• Đã sửa themeInfo.xml: UUID ${uuid.take(8)}… · ${res.modules.size} module (${res.modules.keys.take(8).joinToString(", ")}${if (res.modules.size > 8) "…" else ""})")
        if (cur.isNotBlank() && cur != "null") log("• UUID đang áp dụng: ${cur.take(8)}… → đổi UUID mới để ColorOS không bỏ qua")

        // 2) stream to a shell-readable place, then into Download/PerfBoost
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
            runCatching { patched.delete() }
            return out
        }
        val name = "${Wallpapers.safeName(theme.title)}_${uuid.take(6)}.theme"
        val dest = "/sdcard/Download/PerfBoost/$name"
        val cpCmd = "mkdir -p '/sdcard/Download/PerfBoost' && cp '$tmp' '$dest' && chmod 644 '$dest' && rm -f '$tmp' && echo OK"
        var cp = sh(cpCmd)
        if (!cp.out.contains("OK") && asRoot && Shell.shizukuGranted()) {
            // some root namespaces cannot see /sdcard (FUSE) — let the shell uid copy it instead
            cp = Shell.exec(cpCmd, false)
        }
        if (!cp.out.contains("OK")) {
            log("✗ Không chép được vào Download/PerfBoost: ${cp.out.take(160)}")
            runCatching { patched.delete() }
            return out
        }
        runCatching { patched.delete() }
        log("• Đã đưa file vào Download/PerfBoost/$name (${bytes.size / 1024} KB)")

        // 3) permissions + freezer + wake. Always restore the previous global setting,
        // including early returns and exceptions during ThemeApplyService execution.
        sh("appops set ${'undefined'} MANAGE_EXTERNAL_STORAGE allow")
        val prevFreezer = sh("settings get global cached_apps_freezer").out.trim()
        var ok = false
        var last = ""
        try {
            sh("settings put global cached_apps_freezer disabled")
            sh("input keyevent KEYCODE_WAKEUP")
            sh("am force-stop ${'undefined'}")
            sh("logcat -c 2>/dev/null")
            Thread.sleep(800)

            // 4) Deliver the package. A non-zero shell exit is a failed start, not an accepted apply.
            val start = sh("am startservice -n ${'undefined'} --es THEME_PATH '$dest'")
            val startText = start.out.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.take(2).joinToString(" | ")
            if (start.code != 0 || startText.contains("Error", true) ||
                startText.contains("Exception", true) || startText.contains("not found", true)) {
                log("✗ Theme Store từ chối lệnh áp dụng: ${'$'}{startText.take(200).ifBlank { "exit=${'$'}{start.code}" }}")
                return out
            }
            log("• Đã gửi lệnh áp dụng${'$'}{if (startText.isNotBlank()) ": ${'$'}{startText.take(120)}" else ""}")

            // 5) Wait for ColorOS to finish (large themes may take several minutes).
            val uid = sh("stat -c %u /data/data/${'undefined'} 2>/dev/null").out.trim()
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
                        log("• Theme Store báo lệch EditorVersion: ${'$'}{tail.lineSequence().last().trim().take(140)}")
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
