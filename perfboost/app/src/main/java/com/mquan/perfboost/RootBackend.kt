package com.mquan.perfboost

/**
 * Detects which root solution is active (Magisk / KernelSU family / APatch / temp root)
 * and which root manager app is installed.
 */
object RootBackend {

    data class Info(
        val su: Boolean = false,
        val name: String = "Chưa có root",
        val version: String = "",
        val temporary: Boolean = false,
        val managers: List<String> = emptyList(),
        val kernel: String = ""
    )

    private const val D = "$"

    private val PROBE = """
        echo "KERNEL=${D}(uname -r)"
        echo "UID=${D}(id -u)"
        if command -v magisk >/dev/null 2>&1; then echo "MAGISK=${D}(magisk -v 2>/dev/null)"; fi
        if [ -x /data/adb/ksu/bin/ksud ]; then echo "KSUD=${D}(/data/adb/ksu/bin/ksud -V 2>/dev/null || /data/adb/ksu/bin/ksud --version 2>/dev/null)"; fi
        if command -v ksud >/dev/null 2>&1; then echo "KSUD2=${D}(ksud -V 2>/dev/null || ksud --version 2>/dev/null)"; fi
        if [ -x /data/adb/ap/bin/apd ]; then echo "APD=${D}(/data/adb/ap/bin/apd -V 2>/dev/null || /data/adb/ap/bin/apd --version 2>/dev/null)"; fi
        if command -v apd >/dev/null 2>&1; then echo "APD2=${D}(apd -V 2>/dev/null || apd --version 2>/dev/null)"; fi
        for d in /data/adb/magisk /data/adb/ksu /data/adb/ap /data/adb/modules; do
          [ -d "${D}d" ] && echo "DIR=${D}d"
        done
        echo "SU=${D}(command -v su 2>/dev/null)"
        echo "PKGS"
        pm list packages 2>/dev/null | grep -Ei 'kernelsu|sukisu|ksunext|apatch|magisk|helproot|temp.?root' | head -20
    """.trimIndent()

    fun detect(refresh: Boolean = false): Info {
        val kernel = Shell.runLocal(arrayOf("sh", "-c", "uname -r"), 3000).out
        if (!Shell.rootAvailable(refresh)) {
            return Info(su = false, kernel = kernel)
        }

        val r = Shell.execScript(PROBE, root = true)
        if (r.code != 0) {
            return Info(su = true, name = "Root", temporary = true, kernel = kernel)
        }

        var magisk = ""
        var ksud = ""
        var apd = ""
        var suPath = ""
        val dirs = mutableSetOf<String>()
        val pkgs = mutableListOf<String>()
        var inPkgs = false
        for (raw in r.out.lines()) {
            val line = raw.trim()
            if (line == "PKGS") {
                inPkgs = true
                continue
            }
            if (inPkgs) {
                val pkg = line.removePrefix("package:").trim()
                if (pkg.isNotEmpty()) pkgs += pkg
                continue
            }
            when {
                line.startsWith("MAGISK=") -> magisk = line.removePrefix("MAGISK=").trim()
                line.startsWith("KSUD=") -> ksud = line.removePrefix("KSUD=").trim()
                line.startsWith("KSUD2=") && ksud.isEmpty() -> ksud = line.removePrefix("KSUD2=").trim()
                line.startsWith("APD=") -> apd = line.removePrefix("APD=").trim()
                line.startsWith("APD2=") && apd.isEmpty() -> apd = line.removePrefix("APD2=").trim()
                line.startsWith("DIR=") -> dirs += line.removePrefix("DIR=").trim()
                line.startsWith("SU=") -> suPath = line.removePrefix("SU=").trim()
            }
        }

        val k = kernel.lowercase()
        val kernelHasKsu = k.contains("kernelsu") || k.contains("sukisu") || k.contains("-ksu") || k.contains("ksu-")
        val ksuDir = "/data/adb/ksu" in dirs
        val magiskDir = "/data/adb/magisk" in dirs
        val apDir = "/data/adb/ap" in dirs

        val name: String
        val version: String
        val temporary: Boolean

        when {
            magisk.isNotEmpty() || magiskDir -> {
                name = "Magisk"
                version = magisk
                temporary = false
            }
            ksud.isNotEmpty() || ksuDir || kernelHasKsu -> {
                name = when {
                    pkgs.any { it.contains("sukisu", true) } -> "SukiSU Ultra"
                    pkgs.any { it.contains("ksunext", true) } -> "KernelSU-Next"
                    else -> "KernelSU"
                }
                version = ksud
                temporary = ksud.isEmpty() && !ksuDir
            }
            apd.isNotEmpty() || apDir -> {
                name = "APatch"
                version = apd
                temporary = false
            }
            else -> {
                // su works but nothing persistent is installed -> exploit based temp root
                name = "Temp root"
                version = if (suPath.isNotEmpty()) suPath else ""
                temporary = true
            }
        }

        return Info(
            su = true,
            name = name,
            version = version,
            temporary = temporary,
            managers = pkgs,
            kernel = kernel
        )
    }

    fun labelFor(pkg: String): String = when {
        pkg.contains("sukisu", true) -> "SukiSU Ultra"
        pkg.contains("ksunext", true) -> "KernelSU-Next"
        pkg.contains("kernelsu", true) -> "KernelSU"
        pkg.contains("apatch", true) -> "APatch"
        pkg.contains("magisk", true) -> "Magisk"
        pkg.contains("helproot", true) -> "Help Root"
        else -> pkg
    }

    private const val TOOL_GREP = "helproot|ghostlock|dirtyfrag|temp.?root|mtk.?su|root.?tool"

    /** Temp root tools (Help Root, ...) installed on the device, found through Shizuku or root. */
    fun findTempTools(): List<String> {
        val useRoot = Shell.rootAvailable()
        if (!useRoot && !Shell.shizukuGranted()) return emptyList()
        val r = Shell.exec("pm list packages 2>/dev/null | grep -Ei '$TOOL_GREP'", useRoot)
        if (r.code != 0) return emptyList()
        return r.out.lines()
            .map { it.removePrefix("package:").trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    /** Runs `su -c id`, which triggers the superuser prompt of the active manager. */
    fun requestRootGrant(): Shell.Result = Shell.exec("id", root = true)

    /** Launches any package (manager or temp root tool) via monkey, root or Shizuku shell. */
    fun openManager(pkg: String): Boolean {
        val r = Shell.exec("monkey -p $pkg -c android.intent.category.LAUNCHER 1", root = Shell.rootAvailable())
        return r.code == 0
    }
}
