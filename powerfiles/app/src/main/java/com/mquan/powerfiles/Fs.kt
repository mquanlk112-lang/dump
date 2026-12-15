package com.mquan.powerfiles

import java.io.File
import java.util.Calendar

/**
 * File system access layer. Every operation goes straight to java.io when the app's own uid
 * is allowed to do it, and falls back to the shell (Shizuku or root) otherwise — that fallback
 * is what lets PowerFiles browse /data/local/tmp, /data/app, /data/data, /system…
 */
object Fs {

    data class Entry(
        val name: String,
        val path: String,
        val isDir: Boolean,
        val isLink: Boolean = false,
        val linkTarget: String? = null,
        val size: Long = 0,
        val mode: String = "",
        val uid: Int = -1,
        val gid: Int = -1,
        val mtime: Long = 0,
        /** True when the active uid cannot read/enter this entry (e.g. /data/data under Shizuku). */
        val locked: Boolean = false
    ) {
        val permOctal: String get() = modeToOctal(mode)
    }

    data class ListResult(
        val entries: List<Entry>,
        val error: String? = null,
        /** Extra explanation for synthetic listings of protected directories. */
        val note: String? = null
    )

    private fun root(): Boolean = Shell.useRoot()

    fun privileged(): Boolean = Shell.privileged()

    fun q(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    fun join(dir: String, name: String): String =
        if (dir == "/") "/$name" else if (dir.endsWith("/")) "$dir$name" else "$dir/$name"

    fun parent(path: String): String {
        if (path == "/" || path.isEmpty()) return "/"
        val p = path.trimEnd('/')
        val i = p.lastIndexOf('/')
        return if (i <= 0) "/" else p.substring(0, i)
    }

    fun modeToOctal(mode: String): String {
        if (mode.length < 10) return "???"
        var v = 0
        val bits = intArrayOf(4, 2, 1)
        for (i in 0 until 9) {
            val ch = mode[i + 1]
            if (ch == 'r' || ch == 'w' || ch == 'x' || ch == 's' || ch == 't') {
                v = v or (bits[i % 3] shl (6 - (i / 3) * 3))
            }
        }
        return String.format("%03o", v)
    }

    /** `ls -la` prints user names when `-n` is not used; map the common ones back to uids. */
    internal fun parseOwner(s: String): Int {
        s.toIntOrNull()?.let { return it }
        if (s.startsWith("u0_a")) return s.removePrefix("u0_a").toIntOrNull()?.let { 10000 + it } ?: -1
        return when (s) {
            "root" -> 0
            "system" -> 1000
            "radio" -> 1001
            "bluetooth" -> 1002
            "graphics" -> 1003
            "input" -> 1004
            "audio" -> 1005
            "camera" -> 1006
            "log" -> 1007
            "wifi" -> 1010
            "adb" -> 1011
            "install" -> 1012
            "media" -> 1013
            "sdcard_rw" -> 1015
            "keystore" -> 1017
            "media_rw" -> 1023
            "nfc" -> 1027
            "sdcard_r" -> 1028
            "package" -> 1032
            "sdcard_all" -> 1035
            "shell" -> 2000
            "everybody" -> 9997
            else -> -1
        }
    }

    /** DAC check for [myUid] against a mode string (SELinux may still block more). */
    internal fun lockedFor(mode: String, uid: Int, gid: Int, myUid: Int): Boolean {
        if (myUid <= 0) return false
        if (mode.length < 10) return false
        val type = mode[0]
        if (type != '-' && type != 'd') return false
        val bit = when {
            uid == myUid -> 0
            gid == myUid -> 3
            else -> 6
        }
        val r = mode[1 + bit] == 'r'
        val x = mode[3 + bit] == 'x' || mode[3 + bit] == 's' || mode[3 + bit] == 't'
        return !r || (type == 'd' && !x)
    }

    private fun parseTime(date: String, time: String): Long {
        val d = date.split('-')
        val t = time.split(':')
        if (d.size != 3 || t.size < 2) return 0
        val y = d[0].toIntOrNull() ?: return 0
        val mo = d[1].toIntOrNull() ?: return 0
        val da = d[2].toIntOrNull() ?: return 0
        val h = t[0].toIntOrNull() ?: return 0
        val mi = t[1].toIntOrNull() ?: return 0
        val cal = Calendar.getInstance()
        cal.set(y, mo - 1, da, h, mi, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    /**
     * Parses one line of `ls -lan` / `ls -la`:
     * `drwxrwx--x 2 u0_a123 u0_a123 4096 2024-05-01 10:20 name`
     * When [dir] is null the printed name is already an absolute path (ls of a single file).
     */
    internal fun parseLsLine(
        line: String,
        dir: String?,
        nameOverride: String? = null,
        myUid: Int = -1
    ): Entry? {
        val t = line.trim()
        if (t.isEmpty() || t.startsWith("total ")) return null
        val p = t.split(Regex("\\s+"), limit = 8)
        if (p.size < 8) return null
        val mode = p[0]
        if (mode.length < 10) return null
        val type = mode[0]
        if (type != '-' && type != 'd' && type != 'l' && type != 'c' && type != 'b' && type != 's' && type != 'p') return null
        var rawName = p[7]
        var link: String? = null
        val idx = rawName.indexOf(" -> ")
        if (type == 'l' && idx > 0) {
            link = rawName.substring(idx + 4)
            rawName = rawName.substring(0, idx)
        }
        val uid = parseOwner(p[2])
        val gid = parseOwner(p[3])
        val size = p[4].toLongOrNull() ?: 0L
        val mtime = parseTime(p[5], p[6])
        val name = nameOverride ?: rawName.substringAfterLast('/')
        val path = if (dir != null) join(dir, rawName) else rawName
        val locked = if (myUid > 0 && type != 'l') lockedFor(mode, uid, gid, myUid) else false
        return Entry(name, path, type == 'd', type == 'l', link, size, mode, uid, gid, mtime, locked)
    }

    private fun lsCmd(withN: String, plain: String): Shell.Result {
        val r = Shell.exec(withN, root())
        if (r.code == 0) return r
        val o = r.out
        // toybox ls may not know -n on some builds: retry without it.
        if (o.contains("denied", true) || o.contains("No such", true) ||
            o.contains("Not a directory", true) || o.contains("Not found", true)
        ) return r
        return Shell.exec(plain, root())
    }

    private fun parseLines(out: String, dir: String): List<Entry> {
        val shared = dir == "/sdcard" || dir.startsWith("/sdcard/") || dir.startsWith("/storage") || dir.startsWith("/mnt")
        val myUid = if (shared) -1 else Shell.effectiveUid()
        return out.lines().mapNotNull { parseLsLine(it, dir, null, myUid) }
            .filter { it.name != "." && it.name != ".." }
            .sortedWith(compareBy({ !it.isDir }, { it.name.lowercase() }))
    }

    fun list(path: String): ListResult {
        if (Shell.privileged()) {
            val r = lsCmd("ls -lan ${q(path)}", "ls -la ${q(path)}")
            if (r.code == 0) return ListResult(parseLines(r.out, path))
            val direct = listDirect(path)
            if (direct.error == null) return direct
            Virtual.list(path)?.let { return it }
            val msg = r.out.lines().firstOrNull { it.contains("denied", true) || it.contains("No such", true) }
                ?: r.out.ifBlank { "Không đọc được $path" }
            return ListResult(emptyList(), cleanError(msg))
        }
        return listDirect(path)
    }

    private fun cleanError(s: String): String = s
        .replace("ls: ", "")
        .replace("Permission denied", "Không có quyền truy cập")
        .replace("No such file or directory", "Không tồn tại")
        .replace("Not a directory", "Không phải thư mục")
        .trim()

    private fun listDirect(path: String): ListResult {
        val d = File(path)
        if (!d.exists()) return ListResult(emptyList(), "Không tồn tại: $path")
        if (!d.isDirectory) return ListResult(emptyList(), "Không phải thư mục: $path")
        val files = try {
            d.listFiles()
        } catch (t: Throwable) {
            null
        } ?: return ListResult(emptyList(), "Không có quyền đọc thư mục này (cần Shizuku hoặc Root)")
        val list = files.map { f ->
            Entry(
                name = f.name,
                path = f.absolutePath,
                isDir = f.isDirectory,
                size = if (f.isDirectory) 0 else f.length(),
                mode = if (f.isDirectory) "d---------" else "----------",
                mtime = f.lastModified()
            )
        }.sortedWith(compareBy({ !it.isDir }, { it.name.lowercase() }))
        return ListResult(list)
    }

    fun stat(path: String): Entry? {
        if (Shell.privileged()) {
            val r = lsCmd("ls -land ${q(path)}", "ls -lad ${q(path)}")
            if (r.code == 0) {
                val line = r.out.lines().firstOrNull { it.trim().isNotEmpty() } ?: ""
                val e = parseLsLine(line, null, path.substringAfterLast('/'), Shell.effectiveUid())
                if (e != null) return e.copy(path = path)
            }
        }
        val f = File(path)
        if (!f.exists()) return null
        return Entry(
            name = f.name,
            path = path,
            isDir = f.isDirectory,
            size = if (f.isDirectory) 0 else f.length(),
            mode = if (f.isDirectory) "d---------" else "----------",
            mtime = f.lastModified()
        )
    }

    fun readBytes(path: String, max: Int = 16 shl 20): ByteArray? {
        val f = File(path)
        if (f.isFile && f.canRead() && f.length() <= max) {
            try {
                return f.readBytes()
            } catch (_: Throwable) {
            }
        }
        if (!Shell.privileged()) return null
        return Shell.execBytes("cat ${q(path)}", root())
    }

    fun writeBytes(path: String, data: ByteArray): Boolean {
        try {
            val f = File(path)
            if (f.parentFile?.let { it.exists() && it.canWrite() } == true) {
                f.writeBytes(data)
                return true
            }
        } catch (_: Throwable) {
        }
        if (!Shell.privileged()) return false
        return Shell.execWithInput("cat > ${q(path)}", data, root()).code == 0
    }

    fun mkdirs(path: String): Boolean {
        val f = File(path)
        if (f.isDirectory) return true
        if (f.mkdirs()) return true
        if (!Shell.privileged()) return false
        return Shell.exec("mkdir -p ${q(path)}", root()).code == 0
    }

    fun delete(path: String): Boolean {
        val f = File(path)
        try {
            if (f.deleteRecursively()) return true
        } catch (_: Throwable) {
        }
        if (!Shell.privileged()) return false
        return Shell.exec("rm -rf ${q(path)}", root()).code == 0
    }

    fun rename(src: String, dst: String): Boolean {
        val s = File(src)
        val d = File(dst)
        if (s.renameTo(d)) return true
        if (!Shell.privileged()) return false
        return Shell.exec("mv ${q(src)} ${q(dst)}", root()).code == 0
    }

    fun copy(src: String, dst: String): Boolean {
        val s = File(src)
        val d = File(dst)
        try {
            if (s.canRead() && d.parentFile?.let { it.canWrite() } == true) {
                if (s.isDirectory) {
                    s.copyRecursively(d, overwrite = true)
                } else {
                    d.parentFile?.mkdirs()
                    s.copyTo(d, overwrite = true)
                }
                return true
            }
        } catch (_: Throwable) {
        }
        if (!Shell.privileged()) return false
        return Shell.exec("cp -a ${q(src)} ${q(dst)}", root()).code == 0
    }

    fun move(src: String, dst: String): Boolean {
        if (rename(src, dst)) return true
        if (!copy(src, dst)) return false
        return delete(src)
    }

    fun chmod(path: String, mode: String, recursive: Boolean = false): Boolean {
        if (!Shell.privileged()) return false
        val flag = if (recursive) "-R " else ""
        return Shell.exec("chmod $flag$mode ${q(path)}", root()).code == 0
    }

    fun chown(path: String, owner: String, recursive: Boolean = false): Boolean {
        if (!Shell.rootCapable()) return false
        val flag = if (recursive) "-R " else ""
        return Shell.exec("chown $flag$owner ${q(path)}", root()).code == 0
    }

    fun symlink(target: String, link: String): Boolean {
        if (!Shell.privileged()) return false
        return Shell.exec("ln -s ${q(target)} ${q(link)}", root()).code == 0
    }

    /** Copies a file the app may not read into an app-private file, streaming through the shell. */
    fun copyToApp(srcPath: String, dst: File): Boolean {
        val s = File(srcPath)
        if (s.isFile && s.canRead()) {
            try {
                dst.parentFile?.mkdirs()
                s.copyTo(dst, overwrite = true)
                return true
            } catch (_: Throwable) {
            }
        }
        if (!Shell.privileged()) return false
        return Shell.execToFile("cat ${q(srcPath)}", root(), dst)
    }

    /** Copies a tree extracted into app cache into a directory only the shell can write. */
    fun copyTreePriv(srcDir: File, dstPath: String): Boolean {
        if (!Shell.privileged()) return false
        val r = Shell.exec(
            "mkdir -p ${q(dstPath)} && cp -a ${q(srcDir.absolutePath.trimEnd('/') + "/.")} ${q(dstPath.trimEnd('/') + "/")}",
            root()
        )
        return r.code == 0
    }

    /** Returns a readable local copy of an archive (protected dirs are streamed out through the shell). */
    fun localArchive(path: String, cacheDir: File): File? {
        val name = path.substringAfterLast('/')
        val dst = File(cacheDir, "arch/$name")
        dst.parentFile?.mkdirs()
        if (copyToApp(path, dst)) return dst
        return null
    }

    fun isExternalStorageManager(): Boolean = try {
        android.os.Environment.isExternalStorageManager()
    } catch (t: Throwable) {
        false
    }
}
