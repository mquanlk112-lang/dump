package com.mquan.powerfiles

import java.io.File

/** APK / data backup helpers — data needs real root, the APK itself works with Shizuku too. */
object AppBackup {

    const val DEST = "/sdcard/Download/PowerFiles"

    fun destDir(): File = File(DEST).apply { mkdirs() }

    fun listPackages(): List<String> {
        val r = Shell.exec("pm list packages -3", Shell.useRoot())
        if (r.code != 0 && r.out.isBlank()) return emptyList()
        return r.out.lines()
            .filter { it.startsWith("package:") }
            .map { it.removePrefix("package:").trim() }
            .filter { it.isNotEmpty() }
            .sorted()
    }

    fun backupApk(pkg: String, onLog: (String) -> Unit): Boolean {
        val r = Shell.exec("pm path $pkg", Shell.useRoot())
        val line = r.out.lines().firstOrNull { it.startsWith("package:") }
        if (line == null) {
            onLog("✗ Không tìm thấy APK của $pkg")
            return false
        }
        val apk = line.removePrefix("package:").trim()
        val out = File(destDir(), "$pkg.apk")
        if (out.exists()) out.delete()
        val ok = Fs.copyToApp(apk, out)
        if (ok) {
            onLog("✓ APK $pkg → ${out.absolutePath} (${fmtSize(out.length())})")
        } else {
            onLog("✗ Không chép được APK của $pkg")
        }
        return ok
    }

    fun backupData(pkg: String, onLog: (String) -> Unit): Boolean {
        if (!Shell.rootCapable()) {
            onLog("✗ Sao lưu dữ liệu cần Root uid 0 (Shizuku uid 2000 không đọc được /data/data)")
            return false
        }
        val out = File(destDir(), "$pkg-data.tar.gz")
        val r = Shell.exec("tar -czf ${Fs.q(out.absolutePath)} -C /data/data ${Fs.q(pkg)}", Shell.useRoot())
        if (r.code == 0) {
            onLog("✓ Data $pkg → ${out.absolutePath} (${fmtSize(out.length())})")
            return true
        }
        onLog("✗ Không sao lưu được data $pkg: ${r.out.take(200)}")
        return false
    }
}
