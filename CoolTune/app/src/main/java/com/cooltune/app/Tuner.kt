package com.cooltune.app

import android.content.Context
import kotlin.math.abs

private fun String.l(): Long = trim().toLongOrNull() ?: 0L

private fun String.list(): List<Long> =
    trim().split(Regex("\\s+")).mapNotNull { it.toLongOrNull() }

object Tuner {
    const val NO_ROOT =
        "Không lấy được root (su) hoặc máy không lộ cpufreq. " +
            "Mở Magisk/KernelSU và cấp quyền root cho CoolTune."

    /** hz: -1 = giữ nguyên, 0 = trả về mặc định hệ thống, >0 = khoá tần số quét */
    data class Plan(val cpu: Int, val gpu: Int, val hz: Int)

    data class Cpu(
        val name: String,
        val cur: Long,
        val min: Long,
        val max: Long,
        val hwMax: Long,
        val gov: String,
        val freqs: List<Long>
    )

    data class Gpu(
        val path: String,
        val cur: Long,
        val min: Long,
        val max: Long,
        val freqs: List<Long>,
        val gov: String
    )

    data class Snapshot(
        val cpus: List<Cpu>,
        val gpus: List<Gpu>,
        val peakHz: String,
        val minHz: String,
        val tempC: Double?
    )

    fun probe(ctx: Context): Snapshot? {
        val script = ctx.assets.open("probe.sh").bufferedReader().use { it.readText() }
        val r = RootShell.run(script)
        if (r.out.isBlank()) return null

        val cpus = mutableListOf<Cpu>()
        val gpus = mutableListOf<Gpu>()
        var peak = "null"
        var min = "null"
        var temp: Double? = null

        for (line in r.out.lines()) {
            val p = line.split("|")
            when (p[0]) {
                "CPU" -> if (p.size >= 9) {
                    cpus.add(Cpu(p[1], p[2].l(), p[3].l(), p[4].l(), p[5].l(), p[6].trim(), p[7].list()))
                }
                "GPU" -> if (p.size >= 7) {
                    gpus.add(Gpu(p[1], p[2].l(), p[3].l(), p[4].l(), p[5].list(), p[6].trim()))
                }
                "HZ" -> if (p.size >= 3) {
                    peak = p[1].trim()
                    min = p[2].trim()
                }
                "TEMP" -> if (p.size >= 2) {
                    val raw = p[1].trim().toDoubleOrNull()
                    if (raw != null) temp = if (raw > 100) raw / 10.0 else raw
                }
            }
        }
        if (cpus.isEmpty() && gpus.isEmpty()) return null
        return Snapshot(cpus, gpus, peak, min, temp)
    }

    private fun pick(freqs: List<Long>, target: Long): Long {
        if (freqs.isEmpty()) return target
        return freqs.filter { it <= target }.maxOrNull() ?: (freqs.minOrNull() ?: target)
    }

    private fun near(a: Long, b: Long): Boolean = abs(a - b) * 20L <= b

    private fun gpuMhz(v: Long): Long = if (v >= 10_000_000L) v / 1_000_000L else v / 1000L

    fun describe(s: Snapshot): String {
        val sb = StringBuilder()
        for (c in s.cpus) {
            sb.append("${c.name}: ${c.cur / 1000}/${c.max / 1000} MHz (tối đa ${c.hwMax / 1000}) · ${c.gov}\n")
        }
        for (g in s.gpus) {
            val label = if ("kgsl" in g.path) "GPU Adreno" else "GPU " + g.path.substringAfterLast('/')
            sb.append("$label: ${gpuMhz(g.cur)}/${gpuMhz(g.max)} MHz · ${g.gov}\n")
        }
        sb.append("Hz: peak=${s.peakHz} min=${s.minHz} (null = mặc định)\n")
        val t = s.tempC
        if (t != null) sb.append("Nhiệt pin: ${"%.1f".format(t)}°C\n")
        return sb.toString().trim()
    }

    /** Ghi cap CPU/GPU/Hz theo plan rồi đọc lại để báo kết quả thật. Gọi từ thread nền. */
    fun applyPlan(ctx: Context, plan: Plan, auto: Boolean): String {
        val prefs = ctx.getSharedPreferences("cooltune", Context.MODE_PRIVATE)
        prefs.edit()
            .putInt("cpu", plan.cpu)
            .putInt("gpu", plan.gpu)
            .putInt("hz", plan.hz)
            .putBoolean("auto", auto)
            .apply()

        val snap = probe(ctx) ?: return NO_ROOT
        val sh = StringBuilder()
        val expect = mutableMapOf<String, Long>()

        for (c in snap.cpus) {
            val base = if (c.hwMax > 0) c.hwMax else c.max
            val t = maxOf(pick(c.freqs, base * plan.cpu / 100), c.min)
            val f = "/sys/devices/system/cpu/cpufreq/${c.name}/scaling_max_freq"
            sh.append("chmod 644 $f 2>/dev/null; echo $t > $f\n")
            expect[f] = t
        }

        for (g in snap.gpus) {
            val key = "gpu_orig_" + g.path
            var base = g.freqs.maxOrNull() ?: 0L
            if (base == 0L) {
                base = prefs.getLong(key, 0L)
                if (base == 0L) {
                    base = g.max
                    prefs.edit().putLong(key, base).apply()
                }
            }
            if (base <= 0L) continue
            val t = maxOf(pick(g.freqs, base * plan.gpu / 100), g.min)
            val f = g.path + "/max_freq"
            sh.append("chmod 644 $f 2>/dev/null; echo $t > $f\n")
            expect[f] = t
        }

        when {
            plan.hz == 0 -> {
                sh.append("settings delete system peak_refresh_rate\n")
                sh.append("settings delete system min_refresh_rate\n")
            }
            plan.hz > 0 -> {
                sh.append("settings put system peak_refresh_rate ${plan.hz}\n")
                sh.append("settings put system min_refresh_rate ${plan.hz}\n")
            }
        }

        RootShell.run(sh.toString())
        Thread.sleep(700)

        val after = probe(ctx) ?: return NO_ROOT
        var bad = 0
        for (c in after.cpus) {
            val want = expect["/sys/devices/system/cpu/cpufreq/${c.name}/scaling_max_freq"] ?: continue
            if (!near(c.max, want)) bad++
        }
        for (g in after.gpus) {
            val want = expect[g.path + "/max_freq"] ?: continue
            if (!near(g.max, want)) bad++
        }

        val head = if (bad == 0) {
            "Đã áp dụng ✓"
        } else {
            "⚠ $bad mục không đổi được (kernel khoá node hoặc thermal đè lại)"
        }
        return head + "\n" + describe(after)
    }
}
