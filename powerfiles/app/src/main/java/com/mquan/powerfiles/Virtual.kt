package com.mquan.powerfiles

/**
 * Synthetic listings for directories the active shell uid cannot read directly (DAC/SELinux)
 * but whose children can still be enumerated from system commands:
 *  - /data            : curated AOSP/OEM children, stat'ed one by one with `ls -ld`
 *  - /data/data, /data/user/0 : every installed package from `pm list packages -U`
 *  - /data/app        : real APK directories derived from `pm list packages -f`
 *  - /data/user       : current Android user ids from `am get-current-user`
 */
object Virtual {

    private val VIRTUAL = setOf("/data", "/data/data", "/data/user/0", "/data/app", "/data/user")

    fun isVirtual(path: String): Boolean = normalize(path) in VIRTUAL

    private fun normalize(path: String): String {
        val p = path.trimEnd('/')
        return if (p.isEmpty()) "/" else p
    }

    fun list(path: String): Fs.ListResult? {
        if (!Shell.privileged()) return null
        return when (val p = normalize(path)) {
            "/data" -> dataChildren()
            "/data/data", "/data/user/0" -> dataPackages(p)
            "/data/app" -> appDirs()
            "/data/user" -> userDirs()
            else -> null
        }
    }

    private val DATA_CHILDREN = listOf(
        "adb", "anr", "app", "app-asec", "app-lib", "app-private", "backup", "bootanim", "camera",
        "dalvik-cache", "data", "drm", "font", "incremental", "local", "media", "misc", "nfc",
        "ota", "property", "resource-cache", "rollback", "ssh", "system", "system_ce", "system_de",
        "tombstoned", "tombstones", "user", "user_de", "vendor", "vendor_ce", "vendor_de",
        "oplus", "coloros", "oppo", "heytap"
    )

    private fun dataChildren(): Fs.ListResult {
        val cmd = DATA_CHILDREN.joinToString("; ") { n ->
            "echo \"@@$n\"; ls -ld ${Fs.q("/data/$n")} 2>&1"
        }
        val r = Shell.exec(cmd, Shell.useRoot())
        val myUid = Shell.effectiveUid()
        val entries = mutableListOf<Fs.Entry>()
        var cur: String? = null
        for (raw in r.out.lines()) {
            val line = raw.trim()
            if (line.startsWith("@@")) {
                cur = line.substring(2)
                continue
            }
            val n = cur ?: continue
            if (line.isEmpty()) continue
            if (line.contains("No such file")) {
                cur = null
                continue
            }
            cur = null
            val path = "/data/$n"
            if (line.startsWith("ls:")) {
                entries += Fs.Entry(n, path, true, mode = "??????????", locked = true)
                continue
            }
            val e = Fs.parseLsLine(line, null, n, myUid)
            if (e != null) {
                entries += e.copy(path = path)
            } else {
                entries += Fs.Entry(n, path, true, mode = "??????????", locked = true)
            }
        }
        return Fs.ListResult(
            entries.sortedWith(compareBy({ it.locked }, { it.name })),
            note = "Danh sách tổng hợp: /data không cho shell đọc. 🔒 = cần Root uid 0; các mục không khoá vào được bằng Shizuku."
        )
    }

    private fun dataPackages(base: String): Fs.ListResult {
        val pkgs = mutableListOf<Pair<String, Int>>()
        val r = Shell.exec("pm list packages -U", Shell.useRoot())
        for (line in r.out.lines()) {
            if (!line.startsWith("package:")) continue
            val parts = line.removePrefix("package:").trim().split(Regex("\\s+"))
            val name = parts.getOrNull(0).orEmpty()
            if (name.isEmpty()) continue
            val uid = parts.firstOrNull { it.startsWith("uid:") }?.removePrefix("uid:")?.toIntOrNull() ?: -1
            pkgs += name to uid
        }
        if (pkgs.isEmpty()) {
            val r2 = Shell.exec("pm list packages", Shell.useRoot())
            r2.out.lines().filter { it.startsWith("package:") }.forEach {
                val n = it.removePrefix("package:").trim()
                if (n.isNotEmpty()) pkgs += n to -1
            }
        }
        val root = Shell.rootCapable()
        val entries = pkgs.distinctBy { it.first }.sortedBy { it.first }.map { (pkg, uid) ->
            Fs.Entry(
                name = pkg,
                path = "$base/$pkg",
                isDir = true,
                mode = "drwx------",
                uid = uid,
                gid = uid,
                locked = !root
            )
        }
        return Fs.ListResult(
            entries,
            note = if (root) "Thư mục data của ${entries.size} app."
            else "Thư mục data của ${entries.size} app. Shizuku uid 2000 bị SELinux chặn đọc /data/data — bấm vào từng app để xem cách mở bằng Root."
        )
    }

    private fun appDirs(): Fs.ListResult {
        val r = Shell.exec("pm list packages -f", Shell.useRoot())
        val dirs = r.out.lines().filter { it.startsWith("package:") }
            .map { it.removePrefix("package:").trim().substringBeforeLast('/') }
            .filter { it.startsWith("/data/app/") }
            .map { it.removePrefix("/data/app/").substringBefore('/') }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()
        val entries = dirs.map { Fs.Entry(it, "/data/app/$it", true, mode = "drwxr-xr-x") }
        return Fs.ListResult(
            entries,
            note = "Thư mục APK thật của app (lấy từ pm list packages -f). Shizuku đọc được APK bên trong."
        )
    }

    private fun userDirs(): Fs.ListResult {
        val cur = Shell.exec("am get-current-user", Shell.useRoot()).out.trim().toIntOrNull() ?: 0
        val ids = listOf(0, cur).distinct().sorted()
        val root = Shell.rootCapable()
        val entries = ids.map {
            Fs.Entry(
                name = it.toString(),
                path = "/data/user/$it",
                isDir = true,
                mode = "drwxrwx--x",
                uid = 1000,
                gid = 1000,
                locked = !root
            )
        }
        return Fs.ListResult(entries, note = "/data/user/0 = /data/data (user chính).")
    }
}
