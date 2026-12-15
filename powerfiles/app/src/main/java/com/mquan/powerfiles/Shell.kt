package com.mquan.powerfiles

import android.content.pm.PackageManager
import android.os.ParcelFileDescriptor
import android.util.Base64
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit

/**
 * Runs commands in three tiers:
 *  - uid 0 through `su` (full root, deepest),
 *  - Shizuku (shell uid 2000 when started by ADB, or uid 0 when Shizuku itself was started by root),
 *  - the app's own uid when neither is available.
 */
object Shell {

    data class Result(val code: Int, val out: String)

    const val SHIZUKU_REQ_CODE = 4210

    @Volatile
    private var cachedRoot: Boolean? = null

    /** When false the app deliberately stays on Shizuku even if `su` exists. */
    @Volatile
    var preferRoot: Boolean = true

    fun rootAvailable(refresh: Boolean = false): Boolean {
        if (!refresh) cachedRoot?.let { return it }
        val ok = detectRoot()
        cachedRoot = ok
        return ok
    }

    private fun detectRoot(): Boolean {
        val known = listOf(
            "/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su",
            "/system/sbin/su", "/debug_ramdisk/su", "/data/adb/ksu/bin/su",
            "/data/adb/ap/bin/su", "/data/adb/magisk/su"
        )
        val exists = known.any { File(it).exists() } ||
            runLocal(arrayOf("sh", "-c", "command -v su"), 3000).out.isNotBlank()
        if (!exists) return false
        // Superuser apps show a prompt on first call, so allow plenty of time.
        for (cmd in listOf(arrayOf("su", "-c", "id"), arrayOf("su", "0", "id"))) {
            val r = runLocal(cmd, 20_000)
            if (r.code == 0 && r.out.contains("uid=0")) return true
        }
        return false
    }

    fun runLocal(cmd: Array<String>, timeoutMs: Long = 8000): Result {
        return try {
            val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
            val done = p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!done) {
                p.destroy()
                return Result(-1, "timeout")
            }
            val out = p.inputStream.bufferedReader().readText().trim()
            Result(p.exitValue(), out)
        } catch (t: Throwable) {
            Result(-1, t.message ?: "error")
        }
    }

    fun shizukuAlive(): Boolean = try {
        Shizuku.pingBinder()
    } catch (t: Throwable) {
        false
    }

    fun shizukuGranted(): Boolean = try {
        shizukuAlive() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (t: Throwable) {
        false
    }

    fun requestShizuku(): Boolean = try {
        if (!shizukuAlive()) {
            false
        } else {
            Shizuku.requestPermission(SHIZUKU_REQ_CODE)
            true
        }
    } catch (t: Throwable) {
        false
    }

    /** Real uid of the Shizuku server: 0 when Shizuku was started by root, 2000 when started via ADB. */
    fun shizukuUid(): Int = try {
        if (shizukuAlive() && shizukuGranted()) Shizuku.getUid() else -1
    } catch (t: Throwable) {
        -1
    }

    fun shizukuContext(): String = try {
        if (shizukuAlive() && shizukuGranted()) Shizuku.getSELinuxContext() ?: "?" else "?"
    } catch (t: Throwable) {
        "?"
    }

    /** Root (su) is used when allowed and present, otherwise Shizuku. */
    fun useRoot(): Boolean = preferRoot && rootAvailable()

    /** True when we can act as uid 0: via su, or a Shizuku server that was started by root. */
    fun rootCapable(): Boolean = useRoot() || (shizukuGranted() && shizukuUid() == 0)

    fun privileged(): Boolean = rootCapable() || shizukuGranted()

    fun effectiveUid(): Int = when {
        useRoot() -> 0
        shizukuGranted() -> shizukuUid().let { if (it >= 0) it else 2000 }
        else -> android.os.Process.myUid()
    }

    fun modeLabel(): String = when {
        effectiveUid() == 0 -> if (useRoot()) "ROOT · uid 0" else "ROOT (Shizuku) · uid 0"
        shizukuGranted() -> "SHIZUKU · uid 2000"
        else -> "APP"
    }

    // Shizuku v13 keeps the service binder private; read it reflectively.
    private fun shizukuService(): IShizukuService? = try {
        val field = Shizuku::class.java.getDeclaredField("service")
        field.isAccessible = true
        field.get(null) as? IShizukuService
    } catch (t: Throwable) {
        null
    }

    private class Proc(
        val inp: InputStream,
        val err: InputStream,
        val out: OutputStream,
        val waitFor: () -> Int
    ) {
        fun close() {
            try { inp.close() } catch (_: Throwable) {}
            try { err.close() } catch (_: Throwable) {}
            try { out.close() } catch (_: Throwable) {}
        }
    }

    private fun open(cmd: String, root: Boolean): Proc? {
        if (root) {
            return try {
                val p = ProcessBuilder("su", "-c", cmd).start()
                Proc(p.inputStream, p.errorStream, p.outputStream, {
                    try {
                        p.waitFor()
                        p.exitValue()
                    } catch (t: Throwable) {
                        -1
                    }
                })
            } catch (t: Throwable) {
                null
            }
        }
        if (shizukuAlive()) {
            return try {
                val service = shizukuService() ?: return null
                val proc = service.newProcess(arrayOf("sh", "-c", cmd), null, null)
                Proc(
                    ParcelFileDescriptor.AutoCloseInputStream(proc.inputStream),
                    ParcelFileDescriptor.AutoCloseInputStream(proc.errorStream),
                    ParcelFileDescriptor.AutoCloseOutputStream(proc.outputStream),
                    {
                        try {
                            proc.waitFor()
                        } catch (t: Throwable) {
                            -1
                        }
                    }
                )
            } catch (t: Throwable) {
                null
            }
        }
        return null
    }

    private inline fun <R> withProc(p: Proc, block: (Proc) -> R): R {
        try {
            return block(p)
        } finally {
            p.close()
        }
    }

    private fun unavailable(root: Boolean): Result =
        Result(-1, if (root) "Không chạy được su (root)" else "Chưa có Shizuku (hoặc chưa cấp quyền)")

    fun exec(cmd: String, root: Boolean): Result {
        val p = open(cmd, root) ?: return unavailable(root)
        return withProc(p) { pr ->
            val out = try { pr.inp.bufferedReader().readText() } catch (t: Throwable) { "" }
            val err = try { pr.err.bufferedReader().readText() } catch (t: Throwable) { "" }
            val code = try { pr.waitFor() } catch (t: Throwable) { -1 }
            Result(code, (out + err).trim())
        }
    }

    /** Binary-safe stdout (e.g. `cat /protected/file`). Returns null when the command fails. */
    fun execBytes(cmd: String, root: Boolean): ByteArray? {
        val p = open(cmd, root) ?: return null
        return withProc(p) { pr ->
            val bytes = try { pr.inp.readBytes() } catch (t: Throwable) { null }
            val code = try { pr.waitFor() } catch (t: Throwable) { -1 }
            if (code == 0) bytes else null
        }
    }

    /** Streams the process stdout straight into [outFile] (no memory blow-up for huge files). */
    fun execToFile(cmd: String, root: Boolean, outFile: File): Boolean {
        val p = open(cmd, root) ?: return false
        return withProc(p) { pr ->
            try {
                outFile.parentFile?.mkdirs()
                outFile.outputStream().use { os -> pr.inp.copyTo(os, 1 shl 16) }
                try { pr.err.readBytes() } catch (_: Throwable) {}
                pr.waitFor() == 0
            } catch (t: Throwable) {
                false
            }
        }
    }

    /** Feeds [file] into the process stdin (used for `cat > /protected/file`). */
    fun execFromFile(cmd: String, root: Boolean, file: File): Result {
        val p = open(cmd, root) ?: return unavailable(root)
        return withProc(p) { pr ->
            val writer = Thread {
                try {
                    file.inputStream().use { ins -> ins.copyTo(pr.out, 1 shl 16) }
                } catch (_: Throwable) {
                }
                try { pr.out.close() } catch (_: Throwable) {}
            }
            writer.start()
            val out = try { pr.inp.bufferedReader().readText() } catch (t: Throwable) { "" }
            val err = try { pr.err.bufferedReader().readText() } catch (t: Throwable) { "" }
            val code = try { pr.waitFor() } catch (t: Throwable) { -1 }
            try { writer.join(5000) } catch (_: Throwable) {}
            Result(code, (out + err).trim())
        }
    }

    /** Runs a command and streams [input] to its stdin. */
    fun execWithInput(cmd: String, input: ByteArray, root: Boolean): Result {
        val p = open(cmd, root) ?: return unavailable(root)
        return withProc(p) { pr ->
            val writer = Thread {
                try {
                    pr.out.write(input)
                } catch (_: Throwable) {
                }
                try { pr.out.close() } catch (_: Throwable) {}
            }
            writer.start()
            val out = try { pr.inp.bufferedReader().readText() } catch (t: Throwable) { "" }
            val err = try { pr.err.bufferedReader().readText() } catch (t: Throwable) { "" }
            val code = try { pr.waitFor() } catch (t: Throwable) { -1 }
            try { writer.join(5000) } catch (_: Throwable) {}
            Result(code, (out + err).trim())
        }
    }

    /** Executes a multi-line script safely by piping it (base64) into sh. */
    fun execScript(script: String, root: Boolean): Result {
        val b64 = Base64.encodeToString(script.toByteArray(), Base64.NO_WRAP)
        return exec("echo $b64 | base64 -d | sh", root)
    }

    /** Human-readable dump shown in the privilege screen to explain what is blocked and why. */
    fun diagnostics(): List<String> {
        val out = mutableListOf<String>()
        out += "App uid: ${android.os.Process.myUid()}"
        out += "Shizuku: " + when {
            !shizukuAlive() -> "không thấy binder"
            !shizukuGranted() -> "có binder, chưa cấp quyền"
            else -> "uid ${shizukuUid()} · SELinux ${shizukuContext()}"
        }
        out += "su: " + (if (rootAvailable()) "có" else "không") + " · ưu tiên root: $preferRoot"
        if (privileged()) {
            val r = useRoot()
            out += "id: " + exec("id", r).out.take(180)
            out += "getenforce: " + exec("getenforce", r).out.take(40)
            val ls = exec("ls -ld /data/data 2>&1; ls /data/data 2>&1 | head -2", r)
            out += "/data/data: " + ls.out.lines().take(3).joinToString(" | ").take(260)
        }
        return out
    }
}
