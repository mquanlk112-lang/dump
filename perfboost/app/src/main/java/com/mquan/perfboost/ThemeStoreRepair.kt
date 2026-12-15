package com.mquan.perfboost

import android.os.Build

/**
 * Repairs the installed OPPO/ColorOS Theme Store without touching other applications.
 *
 * Installing the Chinese Theme Store on top of an international ROM leaves the phone in a state
 * the system refuses to run: on launch the store shows "This app was installed from an unofficial
 * source. Please install it from the app store." and every apply request dies with
 * `Requires permission oppo.permission.OPPO_COMPONENT_SAFE`.
 *
 * A factory reset fixes it because `/data` is wiped and the sideloaded update in `/data/app`
 * disappears, so ColorOS falls back to the APK on the system image. [reset] does the same thing
 * without losing anything else:
 *
 *   am force-stop <pkg>                      kill the broken process
 *   cmd package uninstall-system-updates     drop the update in /data/app, back to the ROM copy
 *   pm clear --user <u> <pkg>                wipe data + cache (same as a reset for this app)
 *   pm install-existing --user <u> <pkg>     re-enable the factory APK if it disappeared
 *   pm clear --user <u> <pkg>                start clean again
 *   appops set <pkg> MANAGE_EXTERNAL_STORAGE allow
 *   monkey -p <pkg> -c LAUNCHER 1            open it once, then check logcat for the guard dialog
 *
 * If the package is not a system app (no ROM copy), only its data is cleared — PerfBoost never
 * removes an APK that cannot be restored.
 */
object ThemeStoreRepair {

    data class StoreInfo(
        val packageName: String,
        val isSystemApp: Boolean,
        val paths: List<String>,
        val versionName: String = "",
        val versionCode: String = "",
        val flags: String = ""
    ) {
        /** True when the APK that actually runs is an update in /data/app, not the ROM one. */
        val updated: Boolean
            get() = flags.contains("UPDATED_SYSTEM_APP") || paths.any { it.startsWith("/data/app") }

        val label: String
            get() = when {
                updated -> "bản cài đè trong /data/app"
                isSystemApp -> "bản gốc trên phân vùng ROM"
                else -> "app cài ngoài (không có bản gốc trong ROM)"
            }
    }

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
            val isSystem = systemList.out.lineSequence().any { it.trim() == "package:$pkg" } ||
                paths.any(::isSystemPath)

            val dump = Shell.exec("dumpsys package $pkg 2>/dev/null", asRoot).out
            val meta = parseDumpsys(pkg, dump, isSystem)

            return StoreInfo(
                packageName = pkg,
                isSystemApp = isSystem,
                paths = paths,
                versionName = meta?.versionName.orEmpty(),
                versionCode = meta?.versionCode.orEmpty(),
                flags = meta?.flags.orEmpty()
            )
        }
        return null
    }

    /** Reads `dumpsys package <pkg>` — split out so it can be unit tested on the JVM. */
    internal fun parseDumpsys(pkg: String, dumpsys: String, system: Boolean): StoreInfo? {
        if (!dumpsys.contains("Package [$pkg]")) return null
        val versionName = field(dumpsys, "versionName")
        val versionCode = field(dumpsys, "versionCode").substringBefore(' ')
        val codePath = field(dumpsys, "codePath")
        val flags = Regex("(?m)^\\s*flags=\\[([^\\]]*)]").find(dumpsys)?.groupValues?.get(1)?.trim().orEmpty()
        return StoreInfo(
            packageName = pkg,
            isSystemApp = system,
            paths = if (codePath.isBlank()) emptyList() else listOf(codePath),
            versionName = versionName,
            versionCode = versionCode,
            flags = flags
        )
    }

    private fun field(dumpsys: String, name: String): String =
        Regex("(?m)^\\s*" + Regex.escape(name) + "=(.+)$").find(dumpsys)?.groupValues?.get(1)?.trim().orEmpty()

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

        val rom = Shell.exec("getprop ro.build.version.oplusrom", asRoot).out.trim().ifBlank { "?" }
        val region = listOf("ro.oplus.region", "ro.build.oplus_region", "ro.oplus.regionmark")
            .map { Shell.exec("getprop $it", asRoot).out.trim() }
            .firstOrNull { it.isNotBlank() } ?: "?"

        log("• Máy ${Build.MODEL} · ROM $rom · vùng $region")
        log("• Đã tìm thấy: $pkg")
        log("• User Android: $currentUser")
        log("• Phiên bản: v${store.versionName.ifBlank { "?" }} (${store.versionCode.ifBlank { "?" }}) — ${store.label}")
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

        // Some ROMs drop the package from the user when the update is removed — bring it back.
        val installed = parsePaths(Shell.exec("pm path $pkg 2>/dev/null", asRoot).out).isNotEmpty()
        if (!installed) {
            val ex = Shell.exec("pm install-existing --user $currentUser $pkg", asRoot)
            if (ex.out.contains("installed for user", true)) log("✓ Đã bật lại bản Theme Store gốc trong ROM.")
            else log("⚠ Theme Store không còn cài trên user $currentUser — cài lại từ App Market.")
        }

        val clear = Shell.exec("pm clear --user $currentUser $pkg", asRoot)
        val clearOk = clear.code == 0 && clear.out.contains("Success", ignoreCase = true)
        if (clearOk) {
            log("✓ Đã xóa dữ liệu và cache của riêng $pkg.")
        } else {
            log("✗ Không xóa được dữ liệu Theme Store: ${clear.out.take(220).ifBlank { "exit=${clear.code}" }}")
            return logs
        }
        // second pass: the rollback may have written defaults again while clearing
        Shell.exec("pm clear --user $currentUser $pkg", asRoot)
        Shell.exec("appops set $pkg MANAGE_EXTERNAL_STORAGE allow", asRoot)

        val finalPaths = parsePaths(Shell.exec("pm path $pkg 2>/dev/null", asRoot).out)
        if (store.isSystemApp && finalPaths.any(::isSystemPath)) {
            log("✓ Đường dẫn APK hiện tại thuộc phân vùng ROM: ${finalPaths.first().take(120)}")
        } else if (store.isSystemApp) {
            log("⚠ APK hiện tại vẫn chưa xác nhận là bản nằm trong ROM (${finalPaths.firstOrNull()?.take(120) ?: "?"}).")
        }

        Shell.exec("logcat -c 2>/dev/null", asRoot)
        val launch = Shell.exec(
            "monkey -p $pkg -c android.intent.category.LAUNCHER 1 2>/dev/null",
            asRoot
        )
        if (launch.code == 0) {
            log("✓ Đã mở Theme Store để khởi tạo dữ liệu như lần đầu.")
            Thread.sleep(3500)
            val bad = Shell.exec(
                "logcat -d -t 500 2>/dev/null | grep -iE 'unofficial source|非官方|OPPO_COMPONENT_SAFE' | tail -n 3",
                asRoot
            ).out.trim()
            if (bad.isNotBlank()) {
                log("⚠ Vẫn còn dấu hiệu bị chặn:")
                bad.lineSequence().take(3).forEach { log("    ${it.trim().take(150)}") }
                log("  → Nếu hộp thoại vẫn hiện: Cài đặt → Ứng dụng → Theme Store → Gỡ cập nhật; nếu vẫn lỗi thì gỡ hẳn app rồi cài lại từ App Market (đừng cài bản CN nữa).")
            } else {
                log("• Không thấy dấu hiệu chặn trong log — xem màn hình còn hộp thoại \"unofficial source\" không.")
            }
        } else {
            log("• Đã reset xong; mở Theme Store thủ công để chạy thiết lập ban đầu.")
        }

        log("• Chỉ dữ liệu Theme Store được xóa. Ảnh, tin nhắn, tài khoản và dữ liệu ứng dụng khác không bị xóa.")
        return logs
    }
}
