package com.cooltune.app

import android.content.Context
import kotlin.math.abs

private fun String.l(): Long = trim().toLongOrNull() ?: 0L

private fun String.list(): List<Long> =
    trim().split(Regex("\\s+")).mapNotNull { it.toLongOrNull() }

private val FPS_RE = Regex("fps=([0-9]+(?:\\.[0-9]+)?)")
private val HZ_RE = Regex("([0-9]+(?:\\.[0-9]+)?) ?Hz")

object Tuner {
    const val NO_BACKEND =
        "Không có root và Shizuku chưa chạy hoặc chưa cấp quyền. " +
            "Bật Shizuku rồi bấm Cấp quyền Shizuku, hoặc cấp root cho CoolTune."

    /**
     * hz: -1 = giữ nguyên, 0 = trả về mặc định hệ thống, >0 = khoá tần số quét
     * res: -1 = giữ nguyên, 100 = về độ phân giải gốc, 50..99 = hạ độ phân giải theo %
     */
    data class Plan(val cpu: Int, val gpu: Int, val hz: Int, val res: Int)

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

    data class Screen(val physW: Int, val physH: Int, val physDpi: Int, val curW: Int, val curH: Int)

    data class Snapshot(
        val cpus: List<Cpu>,
        val gpus: List<Gpu>,
        val peakHz: String,
        val minHz: String,
        val tempC: Double?,
        val screen: Screen,
        val real: Double?,
        val realRaw: String
    )

    fun probe(ctx: Context, info: Backend.Info): Snapshot? {
        AppLog.setup(ctx)
        val script = ctx.assets.open("probe.sh").bufferedReader().use { it.readText() }
        val r = Backend.run(info, script)
        if (r.out.isBlank()) {
            AppLog.add("probe: output trống, code=${r.code} err='${r.err.take(200)}'")
            return null
        }

        val cpus = mutableListOf<Cpu>()
        val gpus = mutableListOf<Gpu>()
        var peak = "null"
        var min = "null"
        var temp: Double? = null
        var physW = 0
        var physH = 0
        var physDpi = 0
        var curW = 0
        var curH = 0
        var real: Double? = null
        var realRaw = ""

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
                "HZREAL" -> if (p.size >= 4) {
                    realRaw = "display[" + p[1].trim() + "] sfActive[" + p[2].trim() + "] sfRate[" + p[3].trim() + "]"
                    val m = FPS_RE.find(p[1]) ?: FPS_RE.find(p[2]) ?: HZ_RE.find(p[2]) ?: HZ_RE.find(p[3])
                    real = m?.groupValues?.get(1)?.toDoubleOrNull()
                }
                "WM" -> if (p.size >= 3) {
                    val ph = Regex("Physical size: (\\d+)x(\\d+)").find(p[1])
                    val ov = Regex("Override size: (\\d+)x(\\d+)").find(p[1])
                    val pd = Regex("Physical density: (\\d+)").find(p[2])
                    if (ph != null) {
                        physW = ph.groupValues[1].toInt()
                        physH = ph.groupValues[2].toInt()
                        curW = physW
                        curH = physH
                    }
                    if (ov != null) {
                        curW = ov.groupValues[1].toInt()
                        curH = ov.groupValues[2].toInt()
                    }
                    if (pd != null) physDpi = pd.groupValues[1].toInt()
                }
                "TEMP" -> if (p.size >= 2) {
                    val raw = p[1].trim().toDoubleOrNull()
                    if (raw != null) temp = if (raw > 100) raw / 10.0 else raw
                }
            }
        }

        AppLog.add(
            "probe: cpu=${cpus.size} gpu=${gpus.size} hz peak=$peak min=$min " +
                "man=${curW}x$curH real=$real"
        )
        if (realRaw.isNotEmpty()) AppLog.add("probe raw Hz thật: " + realRaw.take(500))
        return Snapshot(cpus, gpus, peak, min, temp, Screen(physW, physH, physDpi, curW, curH), real, realRaw)
    }

    private fun pick(freqs: List<Long>, target: Long): Long {
        if (freqs.isEmpty()) return target
        return freqs.filter { it <= target }.maxOrNull() ?: (freqs.minOrNull() ?: target)
    }

    private fun near(a: Long, b: Long): Boolean = abs(a - b) * 20L <= b

    private fun gpuMhz(v: Long): Long = if (v >= 10_000_000L) v / 1_000_000L else v / 1000L

    fun label(info: Backend.Info): String = when {
        info.kind == Backend.Kind.ROOT -> "Chế độ: Root (chỉnh được CPU/GPU/Hz/độ phân giải)"
        info.uid == 0 -> "Chế độ: Shizuku chạy root (chỉnh được hết)"
        else -> "Chế độ: Shizuku/ADB (chỉ chỉnh Hz + độ phân giải, CPU/GPU cần root)"
    }

    fun describe(s: Snapshot): String {
        val sb = StringBuilder()
        for (c in s.cpus) {
            sb.append("${c.name}: ${c.cur / 1000}/${c.max / 1000} MHz (tối đa ${c.hwMax / 1000}) · ${c.gov}\n")
        }
        for (g in s.gpus) {
            val name = if ("kgsl" in g.path) "GPU Adreno" else "GPU " + g.path.substringAfterLast('/')
            sb.append("$name: ${gpuMhz(g.cur)}/${gpuMhz(g.max)} MHz · ${g.gov}\n")
        }
        sb.append("Hz cài đặt: peak=${s.peakHz} min=${s.minHz} (null = mặc định)\n")
        val realText = if (s.real != null) "${s.real}" else "không đọc được (xem log)"
        sb.append("Hz thật (đọc từ dumpsys, ước đoán): $realText\n")
        val sc = s.screen
        if (sc.physW > 0) {
            sb.append("Màn: ${sc.curW}x${sc.curH} (gốc ${sc.physW}x${sc.physH}, ${sc.physDpi} dpi)\n")
        }
        val t = s.tempC
        if (t != null) sb.append("Nhiệt pin: ${"%.1f".format(t)}°C\n")
        return sb.toString().trim()
    }

    /** Đọc trạng thái hiện tại để hiện lên màn hình. Gọi từ thread nền. */
    fun status(ctx: Context): String {
        AppLog.setup(ctx)
        AppLog.add("== làm mới thông số")
        val info = Backend.detect() ?: return NO_BACKEND
        val s = probe(ctx, info) ?: return NO_BACKEND
        return label(info) + "\n" + describe(s)
    }

    /** Ghi cap CPU/GPU/Hz/độ phân giải theo plan rồi đọc lại để báo kết quả thật. Gọi từ thread nền. */
    fun applyPlan(ctx: Context, plan: Plan, auto: Boolean): String {
        AppLog.setup(ctx)
        AppLog.add("== áp dụng plan: cpu=${plan.cpu}% gpu=${plan.gpu}% hz=${plan.hz} res=${plan.res} auto=$auto")

        val prefs = ctx.getSharedPreferences("cooltune", Context.MODE_PRIVATE)
        prefs.edit()
            .putInt("cpu", plan.cpu)
            .putInt("gpu", plan.gpu)
            .putInt("hz", plan.hz)
            .putInt("res", plan.res)
            .putBoolean("auto", auto)
            .apply()

        val info = Backend.detect() ?: return NO_BACKEND
        AppLog.add("backend: ${info.kind} uid=${info.uid} sysfs=${info.sysfs}")
        val snap = probe(ctx, info) ?: return NO_BACKEND
        val sh = StringBuilder()
        val expect = mutableMapOf<String, Long>()

        // CPU/GPU: chỉ ghi được khi uid 0 (root, hoặc Shizuku chạy bằng root)
        if (info.sysfs) {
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
        }

        // Hz: shell (ADB) cũng ghi được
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

        // Độ phân giải: hạ size và density cùng tỉ lệ để giao diện không bị phóng to
        val sc = snap.screen
        var resReset = false
        var wantW = 0
        var wantH = 0
        if (plan.res == 100) {
            sh.append("wm size reset\n")
            sh.append("wm density reset\n")
            resReset = true
        } else if (plan.res in 50..99 && sc.physW > 0 && sc.physDpi > 0) {
            wantW = (sc.physW * plan.res / 100) / 2 * 2
            wantH = (sc.physH * plan.res / 100) / 2 * 2
            val d = sc.physDpi * plan.res / 100
            sh.append("wm size ${wantW}x${wantH}\n")
            sh.append("wm density $d\n")
        }

        if (sh.isNotEmpty()) {
            AppLog.add("lệnh sẽ chạy:\n" + sh.toString().trimEnd().lines().joinToString("\n") { "  > $it" })
            val run = Backend.run(info, sh.toString())
            AppLog.add("kết quả chạy: code=${run.code} err='${run.err.take(300)}' out='${run.out.take(300)}'")
            Thread.sleep(700)
        } else {
            AppLog.add("không có lệnh nào để chạy (plan toàn 'giữ nguyên' hoặc không hỗ trợ)")
        }

        val after = probe(ctx, info) ?: return NO_BACKEND
        var bad = 0

        for (c in after.cpus) {
            val want = expect["/sys/devices/system/cpu/cpufreq/${c.name}/scaling_max_freq"] ?: continue
            val ok = near(c.max, want)
            if (!ok) bad++
            AppLog.add("kiểm tra CPU ${c.name}: muốn=$want đọc lại=${c.max} ${if (ok) "OK" else "SAI"}")
        }
        for (g in after.gpus) {
            val want = expect[g.path + "/max_freq"] ?: continue
            val ok = near(g.max, want)
            if (!ok) bad++
            AppLog.add("kiểm tra GPU ${g.path}: muốn=$want đọc lại=${g.max} ${if (ok) "OK" else "SAI"}")
        }

        if (plan.hz > 0) {
            val v = after.peakHz.toDoubleOrNull()
            val ok = v != null && v.toInt() == plan.hz
            if (!ok) bad++
            AppLog.add("kiểm tra Hz cài đặt: muốn=${plan.hz} đọc lại peak=${after.peakHz} min=${after.minHz} ${if (ok) "OK" else "SAI"}")
        } else if (plan.hz == 0) {
            val ok = after.peakHz.isEmpty() || after.peakHz == "null"
            if (!ok) bad++
            AppLog.add("kiểm tra Hz về mặc định: peak=${after.peakHz} ${if (ok) "OK" else "SAI"}")
        }

        var realNote = ""
        val rr = after.real
        if (plan.hz > 0 && rr != null && abs(rr - plan.hz) > 1.0) {
            realNote = "Lưu ý: Hz thật đọc được là $rr, khác ${plan.hz} đã cài (có thể hãng hoặc app đè, xem log)\n"
            AppLog.add("kiểm tra Hz thật: muốn=${plan.hz} đọc=$rr LỆCH")
        } else if (plan.hz > 0) {
            AppLog.add("kiểm tra Hz thật: muốn=${plan.hz} đọc=$rr")
        }

        val a = after.screen
        if (resReset) {
            val ok = a.physW <= 0 || a.curW == a.physW
            if (!ok) bad++
            AppLog.add("kiểm tra độ phân giải về gốc: hiện=${a.curW}x${a.curH} gốc=${a.physW}x${a.physH} ${if (ok) "OK" else "SAI"}")
        } else if (wantW > 0) {
            val ok = a.curW == wantW && a.curH == wantH
            if (!ok) bad++
            AppLog.add("kiểm tra độ phân giải: muốn=${wantW}x$wantH hiện=${a.curW}x${a.curH} ${if (ok) "OK" else "SAI"}")
        }

        val note = if (!info.sysfs && (plan.cpu < 100 || plan.gpu < 100)) {
            "CPU/GPU bị bỏ qua: Shizuku/ADB không ghi được sysfs, cần root\n"
        } else {
            ""
        }
        val head = if (bad == 0) {
            "Đã áp dụng ✓"
        } else {
            "⚠ $bad mục không đổi được (hãng khoá hoặc thermal đè lại)"
        }
        AppLog.add("== xong: $head")
        return head + "\n" + note + realNote + label(info) + "\n" + describe(after)
    }
}
