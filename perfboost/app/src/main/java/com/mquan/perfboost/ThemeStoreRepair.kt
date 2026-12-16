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
 *   pm uninstall --user <u> <sideloaded>     remove a separate Theme Store APK installed in /data
 *   pm install-existing --user <u> <pkg>     re-enable the factory APK if it disappeared
 *   pm clear --user <u> <pkg>                wipe data + cache for every Android user
 *   rm -rf /data/user/<u>/<pkg> ...          root: remove any leftover CE/DE/external dirs
 *   appops reset / allow storage             reset per-app ops, then allow reading Download
 *   monkey -p <pkg> -c LAUNCHER 1            open it once, then check logcat for the guard dialog
 *
 * If there is no factory Theme Store in the ROM, a sideloaded APK is left in place (only its data
 * is cleared) — PerfBoost never removes an APK that cannot be restored.
 */
object ThemeStoreRepair {

    data class StoreInfo(
        val packageName: String,
        val isSystemApp: Boolean,
        val paths: List<String>,
        val versionName: String = "",
        val versionCode: String = "",
        val flags: String = "",
        val installer: String = ""
    ) {
        /** True when the APK that actually runs is an update in /data/app, not the ROM one. */
        val updated: Boolean
            get() = flags.contains("UPDATED_SYSTEM_APP") ||
                (isSystemApp && paths.any { it.startsWith("/data/app") })

        val label: String
            get() = when {
                updated -> "bản cài đè trong /data/app"
                isSystemApp -> "bản gốc trên phân vùng ROM"
                paths.any { it.startsWith("/data/app") } -> "app cài ngoài trong /data/app"
                else -> "app cài ngoài (không có bản gốc trong ROM)"
            }
    }

    /** What [reset] will do with the stores it found. Split out so it can be unit tested. */
    data class ResetPlan(
        val system: List<StoreInfo>,
        val dataOnly: List<StoreInfo>,
        /** Sideloaded stores that can be removed because a factory store exists to fall back to. */
        val remove: List<StoreInfo>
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

    /** Finds every installed Theme Store candidate (there can be a ROM one and a sideloaded one). */
    fun inspectAll(asRoot: Boolean): List<StoreInfo> {
        val found = mutableListOf<StoreInfo>()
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
            found += if (meta != null) {
                meta.copy(
                    isSystemApp = isSystem,
                    paths = if (meta.paths.isNotEmpty()) meta.paths else paths
                )
            } else {
                StoreInfo(packageName = pkg, isSystemApp = isSystem, paths = paths)
            }
        }
        return found
    }

    fun inspect(asRoot: Boolean): StoreInfo? = inspectAll(asRoot).firstOrNull()

    /** Reads `dumpsys package <pkg>` — split out so it can be unit tested on the JVM. */
    internal fun parseDumpsys(pkg: String, dumpsys: String, system: Boolean): StoreInfo? {
        if (!dumpsys.contains("Package [$pkg]")) return null
        val versionName = field(dumpsys, "versionName")
        val versionCode = field(dumpsys, "versionCode").substringBefore(' ')
        val codePath = field(dumpsys, "codePath")
        val flags = Regex("(?m)^\\s*flags=\\[([^\\]]*)]").find(dumpsys)?.groupValues?.get(1)?.trim().orEmpty()
        val installer = field(dumpsys, "installerPackageName")
        return StoreInfo(
            packageName = pkg,
            isSystemApp = system,
            paths = if (codePath.isBlank()) emptyList() else listOf(codePath),
            versionName = versionName,
            versionCode = versionCode,
            flags = flags,
            installer = installer
        )
    }

    private fun field(dumpsys: String, name: String): String =
        Regex("(?m)^\\s*" + Regex.escape(name) + "=(.+)$").find(dumpsys)?.groupValues?.get(1)?.trim().orEmpty()

    internal fun parseUsers(output: String): List<Int> =
        Regex("UserInfo\\{(\\d+):").findAll(output)
            .map { it.groupValues[1].toInt() }
            .distinct()
            .toList()

    internal fun plan(infos: List<StoreInfo>): ResetPlan {
        val system = infos.filter { it.isSystemApp }
        val dataOnly = infos.filterNot { it.isSystemApp }
        return ResetPlan(
            system = system,
            dataOnly = dataOnly,
            remove = if (system.isNotEmpty()) dataOnly else emptyList()
        )
    }

    private fun pathsOf(pkg: String, asRoot: Boolean): List<String> =
        parsePaths(Shell.exec("pm path $pkg 2>/dev/null", asRoot).out)

    fun reset(asRoot: Boolean): List<String> {
        val logs = mutableListOf<String>()
        fun log(message: String) { logs += message }

        if (!Shell.rootAvailable() && !Shell.shizukuGranted()) {
            return listOf("✗ Cần Root hoặc Shizuku để sửa dữ liệu Theme Store.")
        }

        val stores = inspectAll(asRoot)
        if (stores.isEmpty()) {
            return listOf("✗ Không tìm thấy gói Theme Store OPPO/ColorOS được hỗ trợ.")
        }
        val resetPlan = plan(stores)

        val currentUser = Shell.exec("am get-current-user 2>/dev/null", asRoot)
            .out.trim().toIntOrNull() ?: 0
        val users = (
            parseUsers(Shell.exec("pm list users 2>/dev/null", asRoot).out) + currentUser
            ).distinct()

        val rom = Shell.exec("getprop ro.build.version.oplusrom", asRoot).out.trim().ifBlank { "?" }
        val region = listOf("ro.oplus.region", "ro.build.oplus_region", "ro.oplus.regionmark")
            .map { Shell.exec("getprop $it", asRoot).out.trim() }
            .firstOrNull { it.isNotBlank() } ?: "?"

        log("• Máy ${Build.MODEL} · ROM $rom · vùng $region · user $currentUser")
        for (store in stores) {
            val extra = if (store.installer.isNotBlank()) " · installer ${store.installer}" else ""
            log(
                "• ${store.packageName}: v${store.versionName.ifBlank { "?" }} " +
                    "(${store.versionCode.ifBlank { "?" }}) — ${store.label}$extra"
            )
            log("  APK: ${store.paths.firstOrNull()?.take(180) ?: "không rõ"}")
        }

        // 1) Kill every Theme Store process first.
        for (store in stores) {
            val pkg = store.packageName
            for (u in users) Shell.exec("am force-stop --user $u $pkg 2>/dev/null", asRoot)
            Shell.exec("am force-stop $pkg 2>/dev/null", asRoot)
        }

        // 2) Remove a separate Theme Store APK installed in /data when the ROM has a factory one.
        for (store in resetPlan.remove) {
            val pkg = store.packageName
            log("• Gỡ Theme Store cài ngoài $pkg để quay về bản trong ROM…")
            val targets = if (asRoot) users else listOf(currentUser)
            var anySuccess = false
            for (u in targets) {
                val r = Shell.exec("pm uninstall --user $u $pkg", asRoot)
                if (r.out.contains("Success", ignoreCase = true)) anySuccess = true
                else if (r.out.isNotBlank()) log("  • user $u: ${r.out.take(160)}")
            }
            val still = pathsOf(pkg, asRoot)
            if (still.isEmpty()) {
                log("✓ Đã gỡ hẳn $pkg khỏi máy — chỉ còn Theme Store gốc của ROM.")
            } else if (anySuccess) {
                log("⚠ Đã gỡ $pkg cho user hiện tại nhưng APK vẫn còn: ${still.first().take(140)}")
            } else {
                log("⚠ Chưa gỡ được $pkg (${still.first().take(140)}). Thử lại sau khi reboot.")
            }
        }
        for (store in resetPlan.dataOnly) {
            if (resetPlan.remove.contains(store)) continue
            log("• Không có Theme Store gốc trong ROM để quay về — giữ lại ${store.packageName}, chỉ xóa dữ liệu.")
        }

        // 3) Roll back updates of every system Theme Store to the APK on the ROM partition.
        for (store in resetPlan.system) {
            val pkg = store.packageName
            if (!store.updated) {
                log("✓ $pkg đang chạy đúng APK gốc trong ROM.")
            } else {
                var rolledBack = false
                val help = Shell.exec(
                    "cmd package help 2>/dev/null | grep -F 'uninstall-system-updates'",
                    asRoot
                )
                if (help.code == 0 && help.out.contains("uninstall-system-updates")) {
                    var rollback = Shell.exec(
                        "cmd package uninstall-system-updates --user $currentUser $pkg",
                        asRoot
                    )
                    if (rollback.code != 0) {
                        rollback = Shell.exec("cmd package uninstall-system-updates $pkg", asRoot)
                    }
                    val after = pathsOf(pkg, asRoot)
                    if (after.any(::isSystemPath)) {
                        rolledBack = true
                        log("✓ Đã gỡ bản cập nhật và đưa $pkg về APK gốc của ROM.")
                    } else {
                        log("⚠ Lệnh hoàn tác cập nhật chưa đưa $pkg về phân vùng ROM: ${after.firstOrNull()?.take(140) ?: "?"}")
                        if (rollback.out.isNotBlank()) log("  ${rollback.out.take(180)}")
                    }
                } else {
                    log("⚠ ROM này không cung cấp lệnh hoàn tác cập nhật hệ thống; thử cách 2.")
                }

                if (!rolledBack) {
                    // Standard debloat fallback: uninstalling the update for the user restores the
                    // factory APK; install-existing brings it back if Package Manager removed it.
                    val r = Shell.exec("pm uninstall --user $currentUser $pkg", asRoot)
                    var after = pathsOf(pkg, asRoot)
                    if (after.isEmpty()) {
                        val ex = Shell.exec("pm install-existing --user $currentUser $pkg", asRoot)
                        if (ex.out.contains("installed for user", ignoreCase = true)) {
                            log("• Đã bật lại $pkg sau khi gỡ bản cập nhật.")
                        }
                        after = pathsOf(pkg, asRoot)
                    }
                    if (after.any(::isSystemPath)) {
                        rolledBack = true
                        log("✓ Đã gỡ bản cập nhật bằng pm uninstall và quay về APK gốc của ROM.")
                    } else {
                        log("⚠ Vẫn chưa xác nhận được APK gốc của $pkg.")
                        val detail = r.out.trim().ifBlank { "exit=${r.code}" }
                        log("  ${detail.take(200)}")
                        if (after.isNotEmpty()) log("  APK hiện tại: ${after.first().take(140)}")
                    }
                }
            }

            if (pathsOf(pkg, asRoot).isEmpty()) {
                val ex = Shell.exec("pm install-existing --user $currentUser $pkg", asRoot)
                if (ex.out.contains("installed for user", ignoreCase = true)) {
                    log("✓ Đã bật lại bản Theme Store gốc trong ROM.")
                } else {
                    log("⚠ $pkg không còn cài trên user $currentUser — cài lại từ App Market.")
                }
            }
            Shell.exec("pm enable --user $currentUser $pkg 2>/dev/null", asRoot)
        }

        // 4) Wipe data + cache for every Theme Store user, then remove root-only leftovers.
        val clearTargets = (resetPlan.system + resetPlan.dataOnly.filter { pathsOf(it.packageName, asRoot).isNotEmpty() })
            .distinctBy { it.packageName }
        if (clearTargets.isEmpty()) {
            log("⚠ Không còn Theme Store nào để xóa dữ liệu sau khi gỡ bản cài ngoài.")
        }
        var anyCleared = false
        for (store in clearTargets) {
            val pkg = store.packageName
            var currentOk = false
            for (u in users) {
                Shell.exec("am force-stop --user $u $pkg 2>/dev/null", asRoot)
                val clear = Shell.exec("pm clear --user $u $pkg", asRoot)
                val ok = clear.code == 0 && clear.out.contains("Success", ignoreCase = true)
                if (ok) {
                    log("✓ Đã xóa dữ liệu và cache của $pkg (user $u).")
                    if (u == currentUser) currentOk = true
                } else if (u == currentUser) {
                    log("✗ Không xóa được dữ liệu $pkg (user $u): ${clear.out.take(220).ifBlank { "exit=${clear.code}" }}")
                }
            }
            // second pass for the active user: rollback/clear may have recreated default files
            if (currentOk) {
                Shell.exec("pm clear --user $currentUser $pkg", asRoot)
                anyCleared = true
            }

            // External app dirs on shared storage (Download is a different dir and is kept).
            Shell.exec(
                "rm -rf /sdcard/Android/data/$pkg /sdcard/Android/media/$pkg " +
                    "/storage/emulated/0/Android/data/$pkg /storage/emulated/0/Android/media/$pkg 2>/dev/null",
                asRoot
            )

            if (asRoot) {
                val dirs = buildList {
                    for (u in users) {
                        add("/data/user/$u/$pkg")
                        add("/data/user_de/$u/$pkg")
                        add("/data/media/$u/Android/data/$pkg")
                        add("/data/media/$u/Android/media/$pkg")
                    }
                    add("/data/data/$pkg")
                    add("/data/user_de/0/$pkg")
                    add("/data/misc/profiles/cur/$currentUser/$pkg")
                    add("/data/misc/profiles/ref/$pkg")
                }.joinToString(" ") { "'$it'" }
                Shell.exec("rm -rf $dirs 2>/dev/null; echo done", asRoot)
                log("✓ Đã xóa thư mục dữ liệu còn sót trong /data của $pkg (root).")
            }

            // Reset per-app ops, then keep storage access so the store can read Download/PerfBoost.
            Shell.exec("appops reset $pkg 2>/dev/null", asRoot)
            Shell.exec("appops set $pkg MANAGE_EXTERNAL_STORAGE allow 2>/dev/null", asRoot)
        }

        if (clearTargets.isNotEmpty() && !anyCleared) {
            log("✗ Không xóa được dữ liệu của Theme Store nào — dừng trước khi mở lại.")
            return logs
        }
        if (!asRoot) {
            log("• Không có root: dữ liệu chuẩn được xóa bằng pm clear; thư mục nội bộ /data/user_de và /data/data còn sót (nếu có) cần root để xóa tay.")
        }

        // 5) Verify the final state and open the factory store once.
        log("• Kiểm tra lại sau khi sửa:")
        for (store in stores) {
            val pkg = store.packageName
            val now = pathsOf(pkg, asRoot)
            if (now.isEmpty()) {
                log("  • $pkg: đã gỡ khỏi máy")
            } else {
                val sys = now.any(::isSystemPath)
                val tag = if (sys) "APK trong ROM" else "APK trong /data/app"
                log("  • $pkg: $tag — ${now.first().take(140)}")
            }
        }

        val launchTarget = (resetPlan.system + resetPlan.dataOnly)
            .firstOrNull { pathsOf(it.packageName, asRoot).isNotEmpty() }
            ?: return logs + "✗ Không còn Theme Store nào để mở."

        Shell.exec("logcat -c 2>/dev/null", asRoot)
        val launch = Shell.exec(
            "monkey -p ${launchTarget.packageName} -c android.intent.category.LAUNCHER 1 2>/dev/null",
            asRoot
        )
        if (launch.code == 0) {
            log("✓ Đã mở ${launchTarget.packageName} để khởi tạo dữ liệu như lần đầu.")
            Thread.sleep(4000)
            val bad = Shell.exec(
                "logcat -d -t 600 2>/dev/null | grep -iE 'unofficial source|非官方|OPPO_COMPONENT_SAFE' | tail -n 3",
                asRoot
            ).out.trim()
            if (bad.isNotBlank()) {
                log("⚠ Vẫn còn dấu hiệu bị chặn:")
                bad.lineSequence().take(3).forEach { log("    ${it.trim().take(150)}") }
                log("  → Khởi động lại máy một lần. Nếu vẫn còn: Cài đặt → Ứng dụng → Theme Store → Gỡ cập nhật / Gỡ cài đặt, rồi cài lại từ App Market.")
            } else {
                log("• Không thấy dấu hiệu chặn trong log — xem màn hình còn hộp thoại \"unofficial source\" không.")
            }
        } else {
            log("• Đã reset xong; mở Theme Store thủ công để chạy thiết lập ban đầu.")
        }

        val kept = clearTargets.joinToString(", ") { it.packageName }
        log("• Chỉ dữ liệu của Theme Store ($kept) được xóa; ảnh, tin nhắn, tài khoản và ứng dụng khác không bị xóa.")
        return logs
    }
}
