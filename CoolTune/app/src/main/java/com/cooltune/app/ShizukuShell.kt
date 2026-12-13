package com.cooltune.app

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku

object ShizukuShell {
    /** Mô tả trạng thái Shizuku để ghi log. */
    fun state(): String = try {
        if (!Shizuku.pingBinder()) {
            "binder chưa có (Shizuku chưa chạy?)"
        } else if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
            "binder ok, quyền đã cấp"
        } else {
            "binder ok, quyền chưa cấp"
        }
    } catch (e: Throwable) {
        "lỗi ${e.javaClass.simpleName}: ${e.message}"
    }

    /** Shizuku đang chạy và app đã được cấp quyền. */
    fun ready(): Boolean = try {
        Shizuku.pingBinder() && !Shizuku.isPreV11() &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (e: Throwable) {
        false
    }

    /** Chạy script bằng shell của Shizuku (uid 2000 nếu bật qua ADB, uid 0 nếu Shizuku chạy bằng root). */
    fun run(script: String): RootShell.Result = try {
        // Shizuku.newProcess là API private từ bản 13, gọi qua reflection như các app khác vẫn làm
        val m = Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java
        )
        m.isAccessible = true
        val p = m.invoke(null, arrayOf("sh"), null, null) as Process
        RootShell.exec(p, script)
    } catch (e: Throwable) {
        RootShell.Result(-1, "", "${e.javaClass.simpleName}: ${e.message}")
    }
}

/** Chọn đường chạy lệnh: root (su) ưu tiên, không có thì Shizuku. */
object Backend {
    enum class Kind { ROOT, SHIZUKU }

    data class Info(val kind: Kind, val uid: Int) {
        /** Chỉ uid 0 mới ghi được sysfs CPU/GPU. */
        val sysfs: Boolean get() = uid == 0
    }

    fun detect(): Info? {
        val r = RootShell.run("id -u")
        AppLog.add("su: code=${r.code} out='${r.out.take(60)}' err='${r.err.take(120)}'")
        if (r.out.trim() == "0") return Info(Kind.ROOT, 0)

        AppLog.add("shizuku: " + ShizukuShell.state())
        if (ShizukuShell.ready()) {
            val s = ShizukuShell.run("id -u")
            AppLog.add("shizuku id -u: code=${s.code} out='${s.out.take(60)}' err='${s.err.take(120)}'")
            val uid = s.out.trim().toIntOrNull()
            if (uid != null) return Info(Kind.SHIZUKU, uid)
        }
        AppLog.add("backend: không có root, không có Shizuku dùng được")
        return null
    }

    fun run(info: Info, script: String): RootShell.Result =
        if (info.kind == Kind.ROOT) RootShell.run(script) else ShizukuShell.run(script)
}
