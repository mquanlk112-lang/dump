package com.mquan.perfboost

/**
 * All tweaks exposed by the app. Every function returns human readable log lines.
 * Commands go through [Shell], which uses root when available, otherwise Shizuku.
 */
object BoostEngine {

    private const val D = "$"

    private fun ok(desc: String, r: Shell.Result): String =
        if (r.code == 0) "✓ $desc"
        else "✗ $desc — " + (r.out.lineSequence().firstOrNull { it.isNotBlank() }?.take(90)
            ?: "exit ${r.code}")

    // ---------------------------------------------------------------- refresh rate

    fun refresh(hz: Int?, root: Boolean): List<String> {
        return if (hz == null) {
            listOf(
                ok(
                    "Bỏ khoá Hz (Auto)",
                    Shell.exec(
                        "settings delete system peak_refresh_rate; settings delete system min_refresh_rate",
                        root
                    )
                )
            )
        } else {
            listOf(
                ok(
                    "min_refresh_rate = $hz",
                    Shell.exec("settings put system min_refresh_rate $hz", root)
                ),
                ok(
                    "peak_refresh_rate = $hz",
                    Shell.exec("settings put system peak_refresh_rate $hz", root)
                )
            )
        }
    }

    // ---------------------------------------------------------------- animation scale

    fun animation(scale: Float, root: Boolean): List<String> =
        listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale").map { key ->
            ok("$key = $scale", Shell.exec("settings put global $key $scale", root))
        }

    // ---------------------------------------------------------------- CPU governor

    private val CPU_PERF = """
        for c in /sys/devices/system/cpu/cpu[0-9]*; do
          d="${D}c/cpufreq"
          [ -d "${D}d" ] || continue
          if [ -f "${D}d/scaling_available_governors" ] && grep -qw performance "${D}d/scaling_available_governors"; then
            echo performance > "${D}d/scaling_governor" 2>/dev/null && echo "cpu:${D}(basename ${D}c)"
          fi
          [ -f "${D}d/cpuinfo_max_freq" ] && cat "${D}d/cpuinfo_max_freq" > "${D}d/scaling_min_freq" 2>/dev/null
        done
        echo DONE
    """.trimIndent()

    private val CPU_RESTORE = """
        for c in /sys/devices/system/cpu/cpu[0-9]*; do
          d="${D}c/cpufreq"
          [ -d "${D}d" ] || continue
          [ -f "${D}d/scaling_available_governors" ] || continue
          for g in schedutil interactive ondemand conservative powersave; do
            if grep -qw "${D}g" "${D}d/scaling_available_governors"; then
              echo "${D}g" > "${D}d/scaling_governor" 2>/dev/null && echo "cpu:${D}(basename ${D}c)=${D}g"
              break
            fi
          done
          [ -f "${D}d/cpuinfo_min_freq" ] && cat "${D}d/cpuinfo_min_freq" > "${D}d/scaling_min_freq" 2>/dev/null
        done
        echo DONE
    """.trimIndent()

    fun cpu(performance: Boolean, root: Boolean): List<String> {
        val r = Shell.execScript(if (performance) CPU_PERF else CPU_RESTORE, root)
        if (r.code != 0) {
            return listOf("✗ CPU governor — " + r.out.take(90).ifBlank { "exit ${r.code}" })
        }
        val cores = r.out.lines().count { it.startsWith("cpu:") }
        if (cores == 0) return listOf("✗ CPU governor — không ghi được sysfs (cần Root?)")
        val mode = if (performance) "performance" else "mặc định"
        return listOf("✓ CPU governor → $mode ($cores nhân)")
    }

    // ---------------------------------------------------------------- GPU governor

    private val GPU_PERF = """
        hit=""
        if [ -f /sys/class/kgsl/kgsl-3d0/devfreq/governor ]; then
          echo performance > /sys/class/kgsl/kgsl-3d0/devfreq/governor 2>/dev/null && hit="${D}hit kgsl"
        fi
        if [ -f /sys/kernel/gpu/gpu_governor ]; then
          echo performance > /sys/kernel/gpu/gpu_governor 2>/dev/null && hit="${D}hit mtk"
        fi
        echo "GPU:${D}hit"
    """.trimIndent()

    private val GPU_RESTORE = """
        hit=""
        if [ -f /sys/class/kgsl/kgsl-3d0/devfreq/available_governors ]; then
          for g in msm-adreno-tz simple_ondemand msm-adreno; do
            if grep -qw "${D}g" /sys/class/kgsl/kgsl-3d0/devfreq/available_governors; then
              echo "${D}g" > /sys/class/kgsl/kgsl-3d0/devfreq/governor 2>/dev/null && hit="${D}hit kgsl"
              break
            fi
          done
        fi
        if [ -f /sys/kernel/gpu/gpu_governor ]; then
          echo default > /sys/kernel/gpu/gpu_governor 2>/dev/null && hit="${D}hit mtk"
        fi
        echo "GPU:${D}hit"
    """.trimIndent()

    fun gpu(performance: Boolean, root: Boolean): List<String> {
        val r = Shell.execScript(if (performance) GPU_PERF else GPU_RESTORE, root)
        val hit = r.out.lines().firstOrNull { it.startsWith("GPU:") }?.removePrefix("GPU:")?.trim().orEmpty()
        if (r.code != 0 || hit.isBlank()) {
            return listOf("✗ GPU governor — không tìm thấy node GPU (hoặc thiếu quyền)")
        }
        val mode = if (performance) "performance" else "mặc định"
        return listOf("✓ GPU governor → $mode (${hit.trim()})")
    }

    // ---------------------------------------------------------------- cleanup

    fun cleanup(root: Boolean): List<String> {
        val out = mutableListOf<String>()
        out += ok("Dọn app nền (am kill-all)", Shell.exec("am kill-all", root))
        if (root) {
            out += ok("Xả cache RAM (drop_caches)", Shell.exec("sync; echo 3 > /proc/sys/vm/drop_caches", root))
        } else {
            out += "• Bỏ qua drop_caches (cần Root)"
        }
        return out
    }
}
