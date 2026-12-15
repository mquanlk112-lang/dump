package com.mquan.perfboost

import android.content.Context
import android.content.pm.PackageManager
import java.io.File

/**
 * Applies a ColorOS `.theme` the same way the Theme Store does when the user taps "Áp dụng":
 * the package is handed to the store's exported `ThemeApplyService`, which holds the signature
 * permissions and drives `com.oplus.uxdesign` (the component that unpacks the modules into
 * `/data/theme` and swaps wallpaper / icons / lock screen).
 *
 * Only root or Shizuku's shell uid can start that service (a normal app is rejected), which is
 * exactly what [Shell] provides. Mirrors the chain documented for ColorOS 14-16:
 *   push to the store's files dir -> appops MANAGE_EXTERNAL_STORAGE ->
 *   `am startservice -n <store>/<service> --es THEME_PATH <path>` -> wait for
 *   `applied_default_theme_package_name` to become our UUID (2-4 min for a big theme).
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

    fun findStore(ctx: Context): Store? {
        val pm = ctx.packageManager
        for (pkg in CANDIDATES) {
            val info = try {
                pm.getPackageInfo(pkg, PackageManager.GET_SERVICES)
            } catch (t: Throwable) {
                null
            } ?: continue
            val svc = info.services?.firstOrNull { it.name.endsWith("ThemeApplyService") } ?: continue
            return Store(pkg, svc.name)
        }
        return null
    }

    fun available(): Boolean = Shell.rootAvailable() || Shell.shizukuGranted()

    fun apply(ctx: Context, theme: OppoTheme.Theme, asRoot: Boolean): List<String> {
        val out = mutableListOf<String>()
        fun log(s: String) { out += s }

        val store = findStore(ctx)
        if (store == null) {
            log("✗ Không tìm thấy Theme Store (com.heytap.themestore) trên máy — không áp dụng trực tiếp được")
            log("  Dùng nút \"Mở Theme Store\" để đưa file vào Theme Store thủ công.")
            return out
        }
        val src = File(theme.file)
        if (!src.exists()) return listOf("✗ Không còn file .theme")

        val extDir = ctx.getExternalFilesDir("apply") ?: ctx.cacheDir
        extDir.mkdirs()
        val local = File(extDir, "theme_${theme.uuid.ifBlank { "x" }}.theme")
        try {
            src.copyTo(local, overwrite = true)
        } catch (t: Throwable) {
            return listOf("✗ Không chuẩn bị được file: ${t.message}")
        }

        val remote = "/sdcard/Android/data/${store.pkg}/files/pb_${theme.uuid.ifBlank { "x" }}.theme"
        fun sh(cmd: String): Shell.Result = Shell.exec(cmd, asRoot)

        log("• Theme Store: ${store.pkg} / ${store.service}")
        log("• Chế độ: ${if (asRoot) "root" else "Shizuku (shell)"}")

        // 1) put the package where the store can read it
        val cp = sh("mkdir -p '/sdcard/Android/data/${store.pkg}/files' && cp '${local.absolutePath}' '$remote' && ls -l '$remote'")
        if (cp.code != 0 && !cp.out.contains("pb_")) {
            log("✗ Không chép được file vào ${store.pkg}: ${cp.out.take(160)}")
            return out
        }

        // 2) permissions + freezer state used by the working delivery chain
        sh("appops set ${store.pkg} MANAGE_EXTERNAL_STORAGE allow")
        val prevFreezer = sh("settings get global cached_apps_freezer").out.trim().ifBlank { "null" }
        sh("settings put global cached_apps_freezer disabled")
        sh("input keyevent KEYCODE_WAKEUP")

        // 3) deliver
        val start = sh("am startservice -n ${store.pkg}/${store.service} --es THEME_PATH '$remote'")
        log("• Đã gửi lệnh áp dụng: ${start.out.take(160).ifBlank { "ok" }}")

        // 4) wait for the store to finish (big themes take 1-3 minutes)
        var ok = false
        var last = ""
        val deadline = System.currentTimeMillis() + 180_000
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(3000)
            if (asRoot) unfreeze(store.pkg)
            val cur = sh("settings get global applied_default_theme_package_name").out.trim()
            if (cur.isNotBlank() && cur != "null") last = cur
            if (cur.equals(theme.uuid, true)) {
                ok = true
                break
            }
        }

        // 5) restore
        if (prevFreezer != "null") sh("settings put global cached_apps_freezer $prevFreezer")

        if (ok) {
            log("✓ Đã áp dụng theme (UUID ${theme.uuid})")
            log("• Nếu màn hình chính / khóa chưa đổi ngay: khóa rồi mở màn hình, hoặc khởi động lại launcher.")
        } else {
            log("✗ Theme Store chưa xác nhận (UUID hiện tại: ${last.ifBlank { "?" }})")
            log("• Có thể bị ROM chặn hoặc Theme Store bị đóng băng. Thử lại, hoặc dùng nút \"Mở Theme Store\".")
        }
        return out
    }

    private fun unfreeze(pkg: String) {
        val uid = Shell.exec("stat -c %u /data/data/$pkg", true).out.trim()
        if (uid.isNotEmpty() && uid.all { it.isDigit() }) {
            Shell.exec("echo 0 > /sys/fs/cgroup/apps/uid_$uid/cgroup.freeze", true)
        }
    }
}
