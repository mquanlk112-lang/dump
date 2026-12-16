package com.mquan.perfboost

import android.content.Context
import android.os.Build

/**
 * Repairs the installed OPPO/ColorOS Theme Store without touching other applications.
 *
 * The Chinese Theme Store installed as a user APK in `/data/app` can show "This app was installed
 * from an unofficial source. Please install it from the app store." even after clearing its data
 * or reinstalling the same base.apk. The reason is that the sideloaded v17 package is base-only
 * and is missing install-time dynamic feature splits (`dynamicthemecard_AgentInit`,
 * `dynamicthemedetail_AgentInit`); its `StartupInstallSourceGate` treats that as an unofficial
 * install. A factory reset "fixes" it only because `/data` is wiped and the full standalone
 * Theme Store preload (same package name, same HeyTap signature) is restored from
 * `/my_heytap/del-app/KeKeThemeSpace/KeKeThemeSpace.apk`.
 *
 * [reset] reproduces that state:
 *
 *   locate factory APK in `/my_heytap/{del-app,app}/...` (validate package/version metadata)
 *   pm install -r -d -i com.heytap.market --user <u> <factory.apk>  replace base-only APK
 *   pm clear --user <u> <non-system store>                         allowed for shell uid 2000
 *   cmd package uninstall-system-updates / pm uninstall            roll back system updates
 *   pm clear --user <u> <system store>                             root only (shell is blocked)
 *   rm -rf ... (root) + appops reset + MANAGE_EXTERNAL_STORAGE
 *   monkey -p <store> -c LAUNCHER 1 / am start ThemeActivity        open factory UI
 *
 * ColorOS protects `com.heytap.themestore` from shell uninstall (`OplusForbidUninstallAppManager`)
 * and system `com.oplus.themestore` from shell clear (`OplusClearDataProtectManager`). Replacing
 * the former is an update, not an uninstall, so Shizuku can fix it; the latter is reported as
 * skipped rather than falsely claimed as wiped. With root, protected uninstall/clear and leftover
 * `/data/user*` directories are all handled.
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

    internal data class FactoryApk(
        val packageName: String,
        val path: String,
        val versionName: String = "",
        val versionCode: String = ""
    ) {
        val label: String
            get() = "v${versionName.ifBlank { "?" }} (${versionCode.ifBlank { "?" }})"
    }

    internal data class FactoryCandidate(
        val path: String,
        val versionName: String = "",
        val versionCode: String = ""
    )

    /** What [reset] will do with the stores it found. Split out so it can be unit tested. */
    data class ResetPlan(
        val system: List<StoreInfo>,
        val dataOnly: List<StoreInfo>,
        /** Data-installed stores that have a matching factory APK and should be replaced by it. */
        val restore: List<StoreInfo>,
        /** Data-installed stores to remove because a different system Theme Store exists. */
        val remove: List<StoreInfo>
    )

    /** Structured outcome so the UI can never show a success message for a failed repair. */
    data class RepairResult(
        val repaired: Boolean,
        val fullyWiped: Boolean,
        val summary: String,
        val logs: List<String>,
        val activeStore: String? = null,
        val clearedPackages: List<String> = emptyList(),
        val skippedPackages: List<String> = emptyList(),
        val warnings: List<String> = emptyList()
    ) {
        /** Summary is appended last so it is the final visible line in the log card. */
        fun logLines(): List<String> = logs + summary
    }

    internal enum class ClearDecision { CLEAR, SKIP_PROTECTED_SHELL }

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

    private val FACTORY_CANDIDATES = mapOf(
        "com.heytap.themestore" to listOf(
            FactoryCandidate(
                "/my_heytap/del-app/KeKeThemeSpace/KeKeThemeSpace.apk",
                versionName = "9.3.5",
                versionCode = "90354"
            ),
            FactoryCandidate(
                "/my_heytap/app/KeKeThemeSpace/KeKeThemeSpace.apk",
                versionName = "9.3.5",
                versionCode = "90354"
            ),
            FactoryCandidate("/my_heytap/del-app/ThemeStore/ThemeStore.apk"),
            FactoryCandidate("/my_heytap/app/ThemeStore/ThemeStore.apk")
        ),
        "com.oplus.themestore" to listOf(
            FactoryCandidate("/my_heytap/del-app/KeKeOplusThemeStore-CN/KeKeOplusThemeStore-CN.apk"),
            FactoryCandidate("/my_heytap/app/KeKeOplusThemeStore-CN/KeKeOplusThemeStore-CN.apk"),
            FactoryCandidate("/my_heytap/del-app/KeKeOplusThemeStore-Global/KeKeOplusThemeStore-Global.apk"),
            FactoryCandidate("/my_heytap/app/KeKeOplusThemeStore-Global/KeKeOplusThemeStore-Global.apk")
        ),
        "com.nearme.themestore" to listOf(
            FactoryCandidate("/my_heytap/del-app/ThemeStore/ThemeStore.apk"),
            FactoryCandidate("/my_heytap/app/ThemeStore/ThemeStore.apk")
        ),
        "com.oppo.themestore" to listOf(
            FactoryCandidate("/my_heytap/del-app/ThemeStore/ThemeStore.apk"),
            FactoryCandidate("/my_heytap/app/ThemeStore/ThemeStore.apk")
        ),
        "com.coloros.themestore" to listOf(
            FactoryCandidate("/my_heytap/del-app/ThemeStore/ThemeStore.apk"),
            FactoryCandidate("/my_heytap/app/ThemeStore/ThemeStore.apk")
        )
    )

    internal fun factoryCandidates(pkg: String): List<FactoryCandidate> =
        FACTORY_CANDIDATES[pkg].orEmpty()

    /**
     * Chooses the factory APK metadata. If the app process could read the archive, its manifest
     * package/version must match [pkg]; otherwise a known ROM candidate may supply the expected
     * version, and post-install verification still checks the installed package.
     */
    internal fun factoryFromArchive(
        pkg: String,
        path: String,
        archivePackage: String?,
        archiveVersionName: String?,
        archiveVersionCode: Long?,
        fallbackVersionName: String = "",
        fallbackVersionCode: String = ""
    ): FactoryApk? {
        if (archivePackage != null) {
            if (archivePackage != pkg) return null
            val vc = archiveVersionCode ?: return null
            if (vc <= 0L) return null
            return FactoryApk(pkg, path, archiveVersionName.orEmpty(), vc.toString())
        }
        if (fallbackVersionCode.isNotBlank()) {
            return FactoryApk(pkg, path, fallbackVersionName, fallbackVersionCode)
        }
        return null
    }

    internal fun needsFactoryRestore(store: StoreInfo, factory: FactoryApk?): Boolean {
        if (factory == null || store.isSystemApp) return false
        return store.versionCode.isBlank() || store.versionCode != factory.versionCode
    }

    internal fun replacementVerified(before: StoreInfo, factory: FactoryApk, after: StoreInfo?): Boolean {
        if (after == null) return false
        if (after.paths.isEmpty() || after.paths.none { it.startsWith("/data/app/") }) return false
        if (after.versionCode.isBlank()) return false
        return if (factory.versionCode.isNotBlank()) {
            after.versionCode == factory.versionCode
        } else {
            after.versionCode != before.versionCode
        }
    }

    internal fun clearDecision(store: StoreInfo, asRoot: Boolean): ClearDecision =
        if (!asRoot && store.isSystemApp) ClearDecision.SKIP_PROTECTED_SHELL else ClearDecision.CLEAR

    internal fun installSucceeded(code: Int, out: String): Boolean =
        code == 0 &&
            !out.contains("Failure", ignoreCase = true) &&
            out.lineSequence().any { it.trim().equals("Success", ignoreCase = true) }

    internal fun monkeyLaunchSucceeded(code: Int, out: String): Boolean =
        code == 0 && out.contains("Events injected", ignoreCase = true) &&
            !out.contains("No activities", ignoreCase = true) &&
            !out.contains("aborted", ignoreCase = true)

    internal fun summaryFor(
        repaired: Boolean,
        fullyWiped: Boolean,
        targetPackage: String?,
        targetVersion: String,
        restoredFromFactory: Boolean,
        skippedPackages: List<String>,
        failedClearPackages: List<String>,
        failedPackages: List<String>,
        gateWarning: Boolean,
        opened: Boolean
    ): String {
        if (!repaired) {
            val reasons = mutableListOf<String>()
            if (targetPackage == null) reasons += "không còn Theme Store nào để dùng"
            if (failedPackages.isNotEmpty()) reasons += "lỗi xử lý ${failedPackages.joinToString(", ")}"
            if (failedClearPackages.isNotEmpty()) reasons += "không xóa được dữ liệu ${failedClearPackages.joinToString(", ")}"
            if (targetPackage != null && skippedPackages.contains(targetPackage)) {
                reasons += "không xóa được dữ liệu $targetPackage vì bị bảo vệ (cần Root)"
            }
            if (gateWarning) reasons += "log vẫn báo unofficial source hoặc thiếu quyền OPPO_COMPONENT_SAFE"
            if (reasons.isEmpty()) reasons += "chưa xác nhận được trạng thái sau khi sửa"
            return "✗ Chưa khôi phục được Theme Store: ${reasons.joinToString("; ")}."
        }

        val sb = StringBuilder("✓ Đã khôi phục Theme Store")
        if (!targetPackage.isNullOrBlank()) {
            sb.append(" ").append(targetPackage)
            if (targetVersion.isNotBlank()) sb.append(" v").append(targetVersion)
        }
        if (restoredFromFactory) sb.append(" bằng bản factory đầy đủ trong ROM")
        if (fullyWiped) {
            sb.append(" và xóa dữ liệu của mọi gói Theme Store")
        } else if (!targetPackage.isNullOrBlank()) {
            sb.append(" và xóa dữ liệu của ").append(targetPackage)
        }
        if (skippedPackages.isNotEmpty()) {
            sb.append(". ⚠ Bỏ qua xóa dữ liệu ").append(skippedPackages.joinToString(", "))
                .append(" vì là ứng dụng hệ thống — Shizuku (uid shell) không được phép, chỉ Root mới xóa được")
        }
        if (failedClearPackages.isNotEmpty()) {
            sb.append(". ⚠ Chưa xóa được dữ liệu ").append(failedClearPackages.joinToString(", "))
        }
        if (!opened) sb.append(". Chưa tự mở được — hãy mở Theme Store thủ công")
        sb.append(".")
        return sb.toString()
    }

    private fun parsePaths(output: String): List<String> =
        output.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("package:") }
            .map { it.removePrefix("package:").trim() }
            .filter { it.isNotEmpty() }
            .toList()

    private fun isSystemPath(path: String): Boolean =
        SYSTEM_PREFIXES.any { path.startsWith(it) }

    private fun pathsOf(pkg: String, asRoot: Boolean): List<String> =
        parsePaths(Shell.exec("pm path $pkg 2>/dev/null", asRoot).out)

    private fun inspectOne(pkg: String, asRoot: Boolean): StoreInfo? {
        val paths = pathsOf(pkg, asRoot)
        if (paths.isEmpty()) return null
        val systemList = Shell.exec(
            "pm list packages -s 2>/dev/null | grep -Fx 'package:$pkg'",
            asRoot
        )
        val isSystem = systemList.out.lineSequence().any { it.trim() == "package:$pkg" } ||
            paths.any(::isSystemPath)
        val dump = Shell.exec("dumpsys package $pkg 2>/dev/null", asRoot).out
        val meta = parseDumpsys(pkg, dump, isSystem)
        return if (meta != null) {
            meta.copy(
                isSystemApp = isSystem,
                paths = if (meta.paths.isNotEmpty()) meta.paths else paths
            )
        } else {
            StoreInfo(packageName = pkg, isSystemApp = isSystem, paths = paths)
        }
    }

    /** Finds every installed Theme Store candidate (there can be a ROM one and a sideloaded one). */
    fun inspectAll(asRoot: Boolean): List<StoreInfo> =
        CANDIDATES.mapNotNull { inspectOne(it, asRoot) }.distinctBy { it.packageName }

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

    internal fun plan(infos: List<StoreInfo>, factoryPackages: Set<String> = emptySet()): ResetPlan {
        val system = infos.filter { it.isSystemApp }
        val dataOnly = infos.filterNot { it.isSystemApp }
        val restore = dataOnly.filter { it.packageName in factoryPackages }
        val remove = if (system.isNotEmpty()) {
            dataOnly.filter { it.packageName !in factoryPackages }
        } else {
            emptyList()
        }
        return ResetPlan(
            system = system,
            dataOnly = dataOnly,
            restore = restore,
            remove = remove
        )
    }

    private fun readArchive(ctx: Context, path: String): FactoryApk? = try {
        val info = ctx.packageManager.getPackageArchiveInfo(path, 0)
        if (info == null) {
            null
        } else {
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                info.versionCode.toLong()
            }
            val pkg = info.packageName
            if (pkg.isNullOrBlank() || code <= 0L) null
            else FactoryApk(pkg, path, info.versionName ?: "", code.toString())
        }
    } catch (_: Throwable) {
        null
    }

    private fun locateFactoryApk(
        ctx: Context?,
        pkg: String,
        asRoot: Boolean,
        log: (String) -> Unit
    ): FactoryApk? {
        for (candidate in factoryCandidates(pkg)) {
            val path = candidate.path
            val stat = Shell.exec("test -r '$path' && wc -c < '$path'", asRoot)
            val size = stat.out.lineSequence()
                .map { it.trim() }
                .lastOrNull { it.isNotEmpty() }
                ?.toLongOrNull() ?: 0L
            if (stat.code != 0 || size <= 0L) continue

            val archive = ctx?.let { readArchive(it, path) }
            if (ctx != null && archive == null && candidate.versionCode.isNotBlank()) {
                log("  • Không đọc được metadata APK bằng app; dùng thông tin bản ROM cho ${candidate.path.substringAfterLast('/')}.")
            }
            val factory = factoryFromArchive(
                pkg = pkg,
                path = path,
                archivePackage = archive?.packageName,
                archiveVersionName = archive?.versionName,
                archiveVersionCode = archive?.versionCode?.toLongOrNull(),
                fallbackVersionName = candidate.versionName,
                fallbackVersionCode = candidate.versionCode
            )
            if (factory == null) {
                val got = archive?.let { "${it.packageName} ${it.versionCode}" } ?: "không đọc được metadata"
                log("  • Bỏ qua APK factory không hợp lệ ($path — $got).")
                continue
            }
            return factory
        }
        return null
    }

    private fun isInstalledForUser(pkg: String, userId: Int, asRoot: Boolean): Boolean =
        Shell.exec("pm list packages --user $userId 2>/dev/null | grep -Fx 'package:$pkg'", asRoot)
            .out.lineSequence().any { it.trim() == "package:$pkg" }

    private fun clearSucceeded(code: Int, out: String): Boolean =
        code == 0 && out.lineSequence().any { it.trim().equals("Success", ignoreCase = true) }

    fun reset(asRoot: Boolean, context: Context? = null): RepairResult {
        val logs = mutableListOf<String>()
        fun log(message: String) { logs += message }
        fun result(
            repaired: Boolean,
            fullyWiped: Boolean,
            summary: String,
            activeStore: String? = null,
            cleared: List<String> = emptyList(),
            skipped: List<String> = emptyList(),
            warnings: List<String> = emptyList()
        ): RepairResult = RepairResult(
            repaired = repaired,
            fullyWiped = fullyWiped,
            summary = summary,
            logs = logs.toList(),
            activeStore = activeStore,
            clearedPackages = cleared,
            skippedPackages = skipped,
            warnings = warnings
        )

        if (!Shell.rootAvailable() && !Shell.shizukuGranted()) {
            val summary = "✗ Cần Root hoặc Shizuku để sửa dữ liệu Theme Store."
            return result(false, false, summary, warnings = listOf(summary))
        }

        val stores = inspectAll(asRoot)
        if (stores.isEmpty()) {
            val summary = "✗ Không tìm thấy gói Theme Store OPPO/ColorOS được hỗ trợ."
            return result(false, false, summary, warnings = listOf(summary))
        }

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

        // Find and validate a factory preload APK for every data-installed store.
        val factories = mutableMapOf<String, FactoryApk>()
        for (store in stores.filterNot { it.isSystemApp }) {
            val factory = locateFactoryApk(context, store.packageName, asRoot) { log(it) }
            if (factory != null) {
                factories[store.packageName] = factory
                log("• Bản factory cùng gói trong ROM: ${factory.path} — ${factory.label}")
                if (needsFactoryRestore(store, factory)) {
                    log(
                        "  Bản đang cài ${store.versionName.ifBlank { "?" }} (${store.versionCode.ifBlank { "?" }}) " +
                            "khác bản factory; bản cài ngoài thiếu split động sẽ hiện hộp thoại unofficial source."
                    )
                }
            }
        }
        val resetPlan = plan(stores, factories.keys)

        // 1) Kill every Theme Store process first.
        for (store in stores) {
            val pkg = store.packageName
            for (u in users) Shell.exec("am force-stop --user $u $pkg 2>/dev/null", asRoot)
            Shell.exec("am force-stop $pkg 2>/dev/null", asRoot)
        }

        val failedPackages = mutableListOf<String>()
        val restoredFromFactory = mutableSetOf<String>()

        // 2) Replace data-installed stores with the full factory APK of the same package.
        for (store in resetPlan.restore) {
            val pkg = store.packageName
            val factory = factories[pkg] ?: continue
            if (!needsFactoryRestore(store, factory)) {
                log("✓ $pkg đã đúng phiên bản factory trong ROM (${factory.label}); không cần cài lại.")
                restoredFromFactory += pkg
                continue
            }

            log("• Cài đè bản factory đầy đủ cho $pkg (${factory.label}) — giữ nguyên gói và chữ ký, không cần gỡ bảo vệ…")
            val installCmd = "pm install -r -d -i com.heytap.market --user $currentUser '${factory.path}'"
            val install = Shell.exec(installCmd, asRoot, timeoutMs = 300_000)
            var installed = installSucceeded(install.code, install.out)
            if (!installed) {
                log("✗ pm install thất bại: ${install.out.trim().take(240).ifBlank { "exit=${install.code}" }}")
                if (asRoot) {
                    // Root can uninstall the protected data package and install the factory APK cleanly.
                    log("• Thử gỡ bản cũ rồi cài lại bản factory bằng root…")
                    val uninstall = Shell.exec("pm uninstall $pkg", asRoot, timeoutMs = 60_000)
                    if (uninstall.out.contains("Success", ignoreCase = true)) {
                        val reinstall = Shell.exec(
                            "pm install -i com.heytap.market --user $currentUser '${factory.path}'",
                            asRoot,
                            timeoutMs = 300_000
                        )
                        installed = installSucceeded(reinstall.code, reinstall.out)
                        if (!installed) {
                            log("✗ Cài lại bản factory thất bại: ${reinstall.out.trim().take(240).ifBlank { "exit=${reinstall.code}" }}")
                        }
                    } else {
                        log("✗ Không gỡ được bản cũ để cài lại: ${uninstall.out.trim().take(180).ifBlank { "exit=${uninstall.code}" }}")
                    }
                }
            }

            if (installed) {
                var after = inspectOne(pkg, asRoot)
                var tries = 0
                while (!replacementVerified(store, factory, after) && tries < 5) {
                    Thread.sleep(500)
                    after = inspectOne(pkg, asRoot)
                    tries++
                }
                if (replacementVerified(store, factory, after)) {
                    log("✓ Đã cài bản factory $pkg: v${after?.versionName?.ifBlank { "?" }} (${after?.versionCode})")
                    log("  APK hiện tại: ${after?.paths?.firstOrNull()?.take(160) ?: "?"}")
                    restoredFromFactory += pkg
                } else {
                    val now = after?.let {
                        "v${it.versionName.ifBlank { "?" }} (${it.versionCode}) · ${it.paths.firstOrNull()?.take(140) ?: "không rõ APK"}"
                    } ?: "không tìm thấy gói"
                    log("✗ Lệnh cài báo thành công nhưng chưa xác nhận đúng bản factory: hiện tại $now")
                    failedPackages += pkg
                }
            } else {
                log("✗ Chưa khôi phục được $pkg bằng bản factory trong ROM.")
                if (!asRoot) {
                    log("  Shizuku (uid shell) không vượt được bảo vệ của ROM theo cách khác; cần Root hoặc bản cập nhật đúng từ App Market.")
                }
                failedPackages += pkg
            }
        }

        // 3) Remove data-only stores that have no same-package factory APK but another ROM store exists.
        for (store in resetPlan.remove) {
            val pkg = store.packageName
            log("• Gỡ Theme Store cài ngoài $pkg để quay về Theme Store hệ thống trong ROM…")
            val targets = if (asRoot) users else listOf(currentUser)
            var anySuccess = false
            for (u in targets) {
                val r = Shell.exec("pm uninstall --user $u $pkg", asRoot)
                if (r.out.contains("Success", ignoreCase = true)) {
                    anySuccess = true
                } else if (r.out.isNotBlank()) {
                    log("  • user $u: ${r.out.trim().take(180)}")
                }
            }
            val still = pathsOf(pkg, asRoot)
            if (still.isEmpty()) {
                log("✓ Đã gỡ hẳn $pkg khỏi máy.")
            } else {
                log("✗ Chưa gỡ được $pkg — APK vẫn còn: ${still.first().take(140)}")
                if (anySuccess) log("  Chỉ gỡ được một phần user; APK gốc vẫn còn trên máy.")
                failedPackages += pkg
            }
        }
        for (store in resetPlan.dataOnly) {
            if (store.packageName in factories) continue
            if (resetPlan.remove.any { it.packageName == store.packageName }) continue
            log("• Không có bản factory cùng gói cho ${store.packageName} — giữ lại APK, chỉ xóa dữ liệu.")
        }

        // 4) Roll back updates of system Theme Stores to the APK on the ROM partition.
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
                        if (rollback.out.isNotBlank()) log("  ${rollback.out.trim().take(180)}")
                    }
                } else {
                    log("⚠ ROM này không cung cấp lệnh hoàn tác cập nhật hệ thống; thử cách 2.")
                }

                if (!rolledBack) {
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
                        log("✗ Vẫn chưa xác nhận được APK gốc của $pkg.")
                        val detail = r.out.trim().ifBlank { "exit=${r.code}" }
                        log("  ${detail.take(200)}")
                        if (after.isNotEmpty()) log("  APK hiện tại: ${after.first().take(140)}")
                        failedPackages += pkg
                    }
                }
            }

            if (pathsOf(pkg, asRoot).isEmpty()) {
                val ex = Shell.exec("pm install-existing --user $currentUser $pkg", asRoot)
                if (ex.out.contains("installed for user", ignoreCase = true)) {
                    log("✓ Đã bật lại bản Theme Store gốc trong ROM.")
                } else {
                    log("⚠ $pkg không còn cài trên user $currentUser — cài lại từ App Market.")
                    if (store.packageName !in failedPackages) failedPackages += pkg
                }
            }
            Shell.exec("pm enable --user $currentUser $pkg 2>/dev/null", asRoot)
        }

        // 5) Re-inspect and wipe data only for stores we are allowed to clear.
        val finalStores = inspectAll(asRoot)
        if (finalStores.isEmpty()) {
            val summary = "✗ Không còn Theme Store nào trên máy sau khi sửa."
            return result(false, false, summary, warnings = listOf(summary))
        }

        val clearedPackages = mutableListOf<String>()
        val skippedPackages = mutableListOf<String>()
        val failedClearPackages = mutableListOf<String>()

        for (store in finalStores) {
            val pkg = store.packageName
            if (clearDecision(store, asRoot) == ClearDecision.SKIP_PROTECTED_SHELL) {
                log("⚠ Bỏ qua xóa dữ liệu $pkg: là ứng dụng hệ thống, Shizuku (uid shell) bị ColorOS chặn pm clear — cần Root.")
                skippedPackages += pkg
                continue
            }

            var pkgCleared = true
            var clearedCurrent = false
            for (u in users) {
                if (u != currentUser && !isInstalledForUser(pkg, u, asRoot)) continue
                Shell.exec("am force-stop --user $u $pkg 2>/dev/null", asRoot)
                val clear = Shell.exec("pm clear --user $u $pkg", asRoot, timeoutMs = 30_000)
                if (clearSucceeded(clear.code, clear.out)) {
                    log("✓ Đã xóa dữ liệu và cache của $pkg (user $u).")
                    if (u == currentUser) clearedCurrent = true
                } else {
                    log("✗ Không xóa được dữ liệu $pkg (user $u): ${clear.out.trim().take(200).ifBlank { "exit=${clear.code}" }}")
                    pkgCleared = false
                }
            }
            // Second pass for the active user: rollback/replace may recreate default files.
            if (clearedCurrent) {
                val second = Shell.exec("pm clear --user $currentUser $pkg", asRoot, timeoutMs = 30_000)
                if (!clearSucceeded(second.code, second.out)) {
                    log("✗ Lượt xóa thứ hai cho $pkg thất bại: ${second.out.trim().take(200).ifBlank { "exit=${second.code}" }}")
                    pkgCleared = false
                }
            }

            if (pkgCleared && clearedCurrent) {
                clearedPackages += pkg
            } else {
                failedClearPackages += pkg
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

        if (!asRoot) {
            log("• Không có root: chỉ xóa được dữ liệu các Theme Store không phải hệ thống; thư mục nội bộ /data/user* và app hệ thống cần Root để xóa tay.")
        }

        // 6) Verify final state and open the restored factory UI once.
        log("• Kiểm tra lại sau khi sửa:")
        for (store in finalStores) {
            val tag = if (store.isSystemApp) "APK trong ROM" else "APK trong /data/app"
            log("  • ${store.packageName}: v${store.versionName.ifBlank { "?" }} (${store.versionCode.ifBlank { "?" }}) · $tag — ${store.paths.firstOrNull()?.take(140) ?: "không rõ"}")
        }

        val launchTarget = finalStores.firstOrNull { it.packageName == "com.heytap.themestore" && !it.isSystemApp }
            ?: finalStores.firstOrNull { !it.isSystemApp }
            ?: finalStores.firstOrNull { it.packageName == "com.heytap.themestore" }
            ?: finalStores.firstOrNull()
        val targetPkg = launchTarget?.packageName
        val targetVersion = launchTarget?.versionName.orEmpty()
        var launched = false
        var gateWarning = false

        if (launchTarget != null) {
            Shell.exec("logcat -c 2>/dev/null", asRoot)
            val monkey = Shell.exec(
                "monkey -p ${launchTarget.packageName} -c android.intent.category.LAUNCHER 1 2>/dev/null",
                asRoot
            )
            launched = monkeyLaunchSucceeded(monkey.code, monkey.out)
            if (!launched && launchTarget.packageName == "com.heytap.themestore") {
                val am = Shell.exec(
                    "am start -n ${launchTarget.packageName}/com.nearme.themespace.activities.ThemeActivity",
                    asRoot
                )
                launched = am.code == 0 && am.out.contains("Starting:", ignoreCase = true) &&
                    !am.out.contains("Error", ignoreCase = true) &&
                    !am.out.contains("Exception", ignoreCase = true) &&
                    !am.out.contains("Permission Denial", ignoreCase = true) &&
                    !am.out.contains("does not exist", ignoreCase = true)
                if (!launched && am.out.isNotBlank()) {
                    log("• Không tự mở được Theme Store: ${am.out.trim().lineSequence().take(2).joinToString(" | ").take(180)}")
                }
            }
            if (launched) {
                log("✓ Đã mở ${launchTarget.packageName} để khởi tạo dữ liệu như lần đầu.")
                Thread.sleep(4000)
                val bad = Shell.exec(
                    "logcat -d -t 600 2>/dev/null | grep -iE 'unofficial source|非官方|OPPO_COMPONENT_SAFE' | tail -n 3",
                    asRoot
                ).out.trim()
                if (bad.isNotBlank()) {
                    gateWarning = true
                    log("⚠ Vẫn còn dấu hiệu bị chặn sau khi mở bản factory:")
                    bad.lineSequence().take(3).forEach { log("    ${it.trim().take(150)}") }
                    log("  → Khởi động lại máy một lần rồi mở lại Theme Store. Nếu vẫn còn, kiểm tra phiên bản/APK ở trên.")
                } else {
                    log("• Không thấy dấu hiệu unofficial source / thiếu quyền trong log — kiểm tra màn hình Theme Store vừa mở.")
                }
            } else {
                log("⚠ Chưa tự mở được Theme Store; hãy mở Theme Store thủ công.")
            }
        } else {
            log("✗ Không còn Theme Store nào để mở.")
        }

        val targetCleared = targetPkg != null && clearedPackages.contains(targetPkg)
        val repaired = failedPackages.isEmpty() &&
            failedClearPackages.isEmpty() &&
            !gateWarning &&
            launchTarget != null &&
            targetCleared
        val fullyWiped = repaired &&
            skippedPackages.isEmpty() &&
            failedClearPackages.isEmpty() &&
            finalStores.all { clearedPackages.contains(it.packageName) }
        val restoredTarget = targetPkg != null && restoredFromFactory.contains(targetPkg)
        val allWarnings = buildList {
            if (skippedPackages.isNotEmpty()) {
                add("Bỏ qua xóa dữ liệu ${skippedPackages.joinToString(", ")} (ứng dụng hệ thống, cần Root).")
            }
            if (failedClearPackages.isNotEmpty()) {
                add("Không xóa được dữ liệu ${failedClearPackages.joinToString(", ")}.")
            }
            if (failedPackages.isNotEmpty()) {
                add("Lỗi xử lý ${failedPackages.joinToString(", ")}.")
            }
            if (gateWarning) add("Log vẫn báo unofficial source hoặc thiếu quyền OPPO_COMPONENT_SAFE.")
            if (!launched) add("Chưa tự mở được Theme Store.")
        }
        val summary = summaryFor(
            repaired = repaired,
            fullyWiped = fullyWiped,
            targetPackage = targetPkg,
            targetVersion = targetVersion,
            restoredFromFactory = restoredTarget,
            skippedPackages = skippedPackages,
            failedClearPackages = failedClearPackages,
            failedPackages = failedPackages,
            gateWarning = gateWarning,
            opened = launched
        )
        if (repaired) {
            log("• Chỉ dữ liệu của Theme Store được xóa; ảnh, tin nhắn, tài khoản và ứng dụng khác không bị xóa.")
        } else {
            log("• Chưa hoàn tất khôi phục Theme Store — xem lỗi phía trên, không coi là đã reset xong.")
        }
        return result(
            repaired = repaired,
            fullyWiped = fullyWiped,
            summary = summary,
            activeStore = targetPkg,
            cleared = clearedPackages,
            skipped = skippedPackages,
            warnings = allWarnings
        )
    }
}
