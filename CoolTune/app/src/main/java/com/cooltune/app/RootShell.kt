package com.cooltune.app

import java.io.DataOutputStream

object RootShell {
    data class Result(val code: Int, val out: String, val err: String)

    /** Chạy cả script qua `su` (stdin). Gọi từ thread nền, không gọi trên UI thread. */
    fun run(script: String): Result {
        return try {
            val p = Runtime.getRuntime().exec("su")
            val os = DataOutputStream(p.outputStream)
            os.write((script + "\nexit\n").toByteArray())
            os.flush()

            var err = ""
            val t = Thread { err = p.errorStream.bufferedReader().readText() }
            t.start()
            val out = p.inputStream.bufferedReader().readText()
            t.join()
            val code = p.waitFor()
            Result(code, out.trim(), err.trim())
        } catch (e: Exception) {
            Result(-1, "", e.message ?: "su failed")
        }
    }
}
