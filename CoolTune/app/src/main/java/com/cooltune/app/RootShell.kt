package com.cooltune.app

import java.io.DataOutputStream

object RootShell {
    data class Result(val code: Int, val out: String, val err: String)

    /** Chạy cả script qua `su` (stdin). Gọi từ thread nền, không gọi trên UI thread. */
    fun run(script: String): Result = try {
        exec(Runtime.getRuntime().exec("su"), script)
    } catch (e: Exception) {
        Result(-1, "", e.message ?: "su failed")
    }

    /** Đẩy script vào stdin của một shell đã mở (su hoặc Shizuku) rồi đọc kết quả. */
    fun exec(p: Process, script: String): Result {
        val os = DataOutputStream(p.outputStream)
        os.write((script + "\nexit\n").toByteArray())
        os.flush()

        var err = ""
        val t = Thread { err = p.errorStream.bufferedReader().readText() }
        t.start()
        val out = p.inputStream.bufferedReader().readText()
        t.join()
        val code = p.waitFor()
        return Result(code, out.trim(), err.trim())
    }
}
