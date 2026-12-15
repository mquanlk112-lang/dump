package com.mquan.perfboost

/**
 * Repairs the installed OPPO/ColorOS Theme Store without touching other applications.
 *
 * If the detected package is a system app with a sideloaded/update APK, Android's
 * uninstall-system-updates command restores the ROM-bundled APK. Its user data is then cleared.
 * If it is not a system app, only that package's user data is cleared; we never remove its APK.
 */
object ThemeStoreRepair {

    data class StoreInfo(
        val packageName: String,
        val isSystemApp: Boolean,
        val paths: List<String>
    )

    private val CANDIDATES = listOf(
        "com.heytap.themestore",
        "com.oplus.themestore",
        "com.nearme.themestore",
        "com.oppo.themestore",
        "com.coloros.themestore"
    )

    private val SYSTEM_PREFIXES = listOf(
        "/system/",
        "/system_ext/",
        "/product/",
        "/vendor/",
        "/odm/",
        "/apex/"
    )

    private fun parsePaths(output: String): List<String> =
        output.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("package:") }
            .map { it.removePrefix("package:").trim() }
            .filter { it.isNotEmpty() }
            .toList()

    private fun isSystemPath(path: String): Boolean =
        SYSTEM_PREFIXES.any { path.startsWith(it) }

    fun inspect(asRoot: Boolean): StoreInfo? {
        for (pkg in CANDIDATES) {
            val paths = parsePaths(Shell.exec("pm path $pkg 2>/dev/null", asRoot).out)
            if (paths.isEmpty()) continue

            val systemList = Shell.exec(
                "pm list packages -s 2>/dev/null | grep -Fx 'package:$pkg'",
                asRoot
            )
            val isSystem = systemList.code == 0 ||
                systemList.out.lineSequence().any { it.trim() == "package:$pkg" } ||
                paths.any(::isSystemPath)

            return StoreInfo(pkg, isSystem, paths)
        }
        return null
    }

    fun reset(asRoot: Boolean): List<String> {
        val logs = mutableListOf<String>()
        fun log(message: String) { logs += message }

        if (!Shell.rootAvailable() && !Shell.shizukuGranted()) {
            return listOf("✗ Cần Root hoặc Shizuku để sửa dữ liệu Theme Store.")
        }

        val store = inspect(asRoot)
            ?: return listOf("✗ Không tìm thấy gói Theme Store OPPO/ColorOS được hỗ trợ.")

        val pkg = store.packageName
        val currentUser = Shell.exec("am get-current-user 2>/dev/null", asRoot)
            .out.trim().toIntOrNull() ?: 0

        log("• Đã tìm thấy: $pkg")
        log("• User Android: $currentUser")
        log("• Loại ứng dụng: " + if (store.isSystemApp) "ứng dụng hệ thống trong ROM" else "ứng dụng cài riêng")
        log("• APK hiện tại: ${store.paths.firstOrNull()?.take(180) ?: "không rõ"}")

        Shell.exec("am force-stop $pkg 2>/dev/null", asRoot)

        if (store.isSystemApp) {
            val help = Shell.exec(
                "cmd package help 2>/dev/null | grep -F 'uninstall-system-updates'",
                asRoot
            )
            if (help.code == 0 && help.out.contains("uninstall-system-updates")) {
                val rollback = Shell.exec("cmd package uninstall-system-updates $pkg", asRoot)
                val afterPaths = parsePaths(Shell.exec("pm path $pkg 2>/dev/null", asRoot).out)
                val restored = afterPaths.any(::isSystemPath)

                if (rollback.code == 0 && restored) {
                    log("✓ Đã gỡ bản cập nhật và đưa Theme Store về APK gốc của ROM.")
                } else if (rollback.code == 0) {
                    log("• Đã gửi lệnh hoàn tác cập nhật, nhưng Package Manager chưa xác nhận APK gốc trong ROM.")
                    if (rollback.out.isNotBlank()) log("  ${rollback.out.take(180)}")
                } else {
                    log("⚠ Không hoàn tác được bản cập nhật hệ thống: ${rollback.out.take(180)}")
                }
            } else {
                log("⚠ ROM này không cung cấp lệnh hoàn tác cập nhật hệ thống; chỉ có thể xóa dữ liệu.")
            }
        } else {
            log("• Gói này không phải ứng dụng hệ thống: PerfBoost không tự gỡ APK hay cài một bản khác.")
        }

        val clear = Shell.exec("pm clear --user $currentUser $pkg", asRoot)
        val clearOk = clear.code == 0 && clear.out.contains("Success", ignoreCase = true)
        if (clearOk) {
            log("✓ Đã xóa dữ liệu và cache của riêng $pkg.")
        } else {
            log("✗ Không xóa được dữ liệu Theme Store: ${clear.out.take(220).ifBlank { "exit=${clear.code}" }}")
            return logs
        }

        val finalPaths = parsePaths(Shell.exec("pm path $pkg 2>/dev/null", asRoot).out)
        if (store.isSystemApp && finalPaths.any(::isSystemPath)) {
            log("✓ Đường dẫn APK hiện tại thuộc phân vùng ROM.")
        } else if (store.isSystemApp) {
            log("⚠ APK hiện tại vẫn chưa xác nhận là bản nằm trong ROM; kiểm tra log ở trên.")
        }

        val launch = Shell.exec(
            "monkey -p $pkg -c android.intent.category.LAUNCHER 1 2>/dev/null",
            asRoot
        )
        if (launch.code == 0) {
            log("✓ Đã mở Theme Store để khởi tạo dữ liệu như lần đầu.")
        } else {
            log("• Đã reset xong; mở Theme Store thủ công để chạy thiết lập ban đầu.")
        }

        log("• Chỉ dữ liệu Theme Store được xóa. Ảnh, tin nhắn, tài khoản và dữ liệu ứng dụng khác không bị xóa.")
        return logs
    }
}
