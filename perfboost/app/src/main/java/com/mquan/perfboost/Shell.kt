package com.mquan.perfboost

import android.content.pm.PackageManager
import android.os.ParcelFileDescriptor
import android.util.Base64
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Runs shell commands either as root (su) or through Shizuku (shell uid 2000).
 * Root is preferred when available because most sysfs tweaks need uid 0.
 */
object Shell {

    data class Result(val code: Int, val out: String)

    const val SHIZUKU_REQ_CODE = 4210

    @Volatile
    private var cachedRoot: Boolean? = null

    fun rootAvailable(refresh: Boolean = false): Boolean {
        if (!refresh) cachedRoot?.let { return it }
        val ok = detectRoot()
        cachedRoot = ok
        return ok
    }

    private fun detectRoot(): Boolean {
        val known = listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su", "/system/sbin/su")
        val exists = known.any { File(it).exists() } ||
            runLocal(arrayOf("sh", "-c", "command -v su"), 3000).out.isNotBlank()
        if (!exists) return false
        val r = runLocal(arrayOf("su", "-c", "id"), 5000)
        return r.code == 0 && r.out.contains("uid=0")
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

    // Shizuku v13 keeps the service binder private; read it reflectively.
    private fun shizukuService(): IShizukuService? = try {
        val field = Shizuku::class.java.getDeclaredField("service")
        field.isAccessible = true
        field.get(null) as? IShizukuService
    } catch (t: Throwable) {
        null
    }

    fun exec(cmd: String, root: Boolean, timeoutMs: Long = 8000): Result {
        if (root) return runLocal(arrayOf("su", "-c", cmd), timeoutMs)

        if (shizukuAlive()) {
            return try {
                val service = shizukuService() ?: return Result(-1, "Shizuku chưa sẵn sàng")
                val proc = service.newProcess(arrayOf("sh", "-c", cmd), null, null)
                val out = ParcelFileDescriptor.AutoCloseInputStream(proc.inputStream)
                    .bufferedReader().readText()
                val err = ParcelFileDescriptor.AutoCloseInputStream(proc.errorStream)
                    .bufferedReader().readText()
                val code = proc.waitFor()
                Result(code, (out + err).trim())
            } catch (t: Throwable) {
                Result(-1, t.message ?: "shizuku error")
            }
        }
        return Result(-1, "Chưa có Root hoặc Shizuku")
    }

    /** Runs a command and streams [input] to its stdin (used for `pm install -S`). */
    fun execWithInput(cmd: String, input: ByteArray, root: Boolean): Result {
        if (root) {
            return try {
                val p = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
                val writer = Thread {
                    try {
                        p.outputStream.use { it.write(input) }
                    } catch (_: Throwable) {
                    }
                }
                writer.start()
                val out = p.inputStream.bufferedReader().readText()
                p.waitFor(180_000, TimeUnit.MILLISECONDS)
                writer.join(5000)
                Result(p.exitValue(), out.trim())
            } catch (t: Throwable) {
                Result(-1, t.message ?: "error")
            }
        }
        if (shizukuAlive()) {
            return try {
                val service = shizukuService() ?: return Result(-1, "Shizuku chưa sẵn sàng")
                val proc = service.newProcess(arrayOf("sh", "-c", cmd), null, null)
                val writer = Thread {
                    try {
                        ParcelFileDescriptor.AutoCloseOutputStream(proc.outputStream).use { it.write(input) }
                    } catch (_: Throwable) {
                    }
                }
                writer.start()
                val out = ParcelFileDescriptor.AutoCloseInputStream(proc.inputStream)
                    .bufferedReader().readText()
                val err = ParcelFileDescriptor.AutoCloseInputStream(proc.errorStream)
                    .bufferedReader().readText()
                val code = proc.waitFor()
                writer.join(5000)
                Result(code, (out + err).trim())
            } catch (t: Throwable) {
                Result(-1, t.message ?: "shizuku error")
            }
        }
        return Result(-1, "Chưa có Root hoặc Shizuku")
    }

    /** Executes a multi-line script safely by piping it (base64) into sh. */
    fun execScript(script: String, root: Boolean): Result {
        val b64 = Base64.encodeToString(script.toByteArray(), Base64.NO_WRAP)
        return exec("echo $b64 | base64 -d | sh", root)
    }
}
