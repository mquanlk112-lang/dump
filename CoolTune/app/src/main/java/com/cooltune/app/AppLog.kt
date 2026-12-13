package com.cooltune.app

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Log ra file trong bộ nhớ app, dùng chung cho UI và BootReceiver. */
object AppLog {
    private const val NAME = "cooltune.log"
    private const val MAX_BYTES = 120_000
    private var dir: File? = null

    fun setup(ctx: Context) {
        if (dir == null) dir = ctx.applicationContext.filesDir
    }

    @Synchronized
    fun add(msg: String) {
        val d = dir ?: return
        try {
            val f = File(d, NAME)
            val stamp = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date())
            f.appendText(stamp + " " + msg.trimEnd() + "\n")
            if (f.length() > MAX_BYTES) {
                f.writeText(f.readText().takeLast(MAX_BYTES / 2))
            }
        } catch (e: Exception) {
            // không ghi được log thì bỏ qua, không làm hỏng việc chính
        }
    }

    @Synchronized
    fun read(): String {
        val d = dir ?: return ""
        return try {
            File(d, NAME).readText()
        } catch (e: Exception) {
            ""
        }
    }

    fun tail(lines: Int): String =
        read().lines().filter { it.isNotEmpty() }.takeLast(lines).joinToString("\n")

    @Synchronized
    fun clear() {
        val d = dir ?: return
        try {
            File(d, NAME).writeText("")
        } catch (e: Exception) {
            // bỏ qua
        }
    }
}
