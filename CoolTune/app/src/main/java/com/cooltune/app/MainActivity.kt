package com.cooltune.app

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import rikka.shizuku.Shizuku

class MainActivity : Activity() {
    private class Choice(val labels: Array<String>, val values: IntArray) {
        val radios = mutableListOf<RadioButton>()

        fun selected(): Int {
            val i = radios.indexOfFirst { it.isChecked }
            return values[if (i < 0) 0 else i]
        }

        fun select(v: Int) {
            val i = values.indexOf(v)
            radios[if (i < 0) 0 else i].isChecked = true
        }
    }

    private val hzChoice = Choice(
        arrayOf("Giữ nguyên", "Mặc định", "60 Hz", "90 Hz", "120 Hz"),
        intArrayOf(-1, 0, 60, 90, 120)
    )
    private val resChoice = Choice(
        arrayOf("Giữ nguyên", "Gốc (100%)", "90%", "80%", "70%"),
        intArrayOf(-1, 100, 90, 80, 70)
    )

    private lateinit var status: TextView
    private lateinit var cpuText: TextView
    private lateinit var gpuText: TextView
    private lateinit var cpuBar: SeekBar
    private lateinit var gpuBar: SeekBar
    private lateinit var autoBox: CheckBox
    private lateinit var logText: TextView

    private val permListener = Shizuku.OnRequestPermissionResultListener { _, _ -> refresh() }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun label(s: String, size: Float): TextView = TextView(this).apply {
        text = s
        textSize = size
        setPadding(0, dp(10), 0, dp(4))
    }

    private fun button(s: String, onClick: () -> Unit): Button = Button(this).apply {
        text = s
        setOnClickListener { onClick() }
    }

    private fun slider(onChange: (Int) -> Unit): SeekBar = SeekBar(this).apply {
        max = 60 // progress 0..60 <-> 40%..100%
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) = onChange(p + 40)
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
    }

    private fun addChoice(root: LinearLayout, title: String, c: Choice) {
        root.addView(label(title, 15f))
        val group = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        for (i in c.labels.indices) {
            val rb = RadioButton(this).apply {
                id = View.generateViewId()
                text = c.labels[i]
            }
            c.radios.add(rb)
            group.addView(rb)
        }
        root.addView(group)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppLog.setup(this)
        AppLog.add(
            "--- CoolTune 1.2 | ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}) | " +
                "Android ${Build.VERSION.RELEASE} SDK ${Build.VERSION.SDK_INT} | ${Build.HARDWARE}"
        )

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(24))
        }

        root.addView(label("CoolTune", 26f))
        status = label("Đang đọc thông số…", 13f)
        root.addView(status)

        cpuText = label("", 15f)
        root.addView(cpuText)
        cpuBar = slider { cpuText.text = "CPU max: $it% (cần root)" }
        root.addView(cpuBar)

        gpuText = label("", 15f)
        root.addView(gpuText)
        gpuBar = slider { gpuText.text = "GPU max: $it% (cần root)" }
        root.addView(gpuBar)

        addChoice(root, "Tần số quét (Hz)", hzChoice)
        addChoice(root, "Độ phân giải màn hình", resChoice)

        autoBox = CheckBox(this).apply { text = "Tự áp lại khi khởi động máy" }
        root.addView(autoBox)

        root.addView(button("Áp dụng") { doApply(currentPlan()) })
        root.addView(button("Preset Mát (CPU 70 · GPU 60 · 60Hz)") { preset(70, 60, 60, -1) })
        root.addView(button("Preset Cân bằng (CPU 85 · GPU 80 · Hz mặc định)") { preset(85, 80, 0, -1) })
        root.addView(button("Khôi phục mặc định") { restore() })
        root.addView(button("Cấp quyền Shizuku") { requestShizuku() })
        root.addView(button("Làm mới thông số") { refresh() })

        root.addView(label("Log (chạm giữ để chọn chữ)", 15f))
        logText = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(0, dp(4), 0, dp(4))
        }
        root.addView(logText)
        root.addView(button("Copy log") { copyLog() })
        root.addView(button("Xoá log") {
            AppLog.clear()
            showLog()
        })

        setContentView(ScrollView(this).apply { addView(root) })

        val prefs = getSharedPreferences("cooltune", MODE_PRIVATE)
        showPlan(
            Tuner.Plan(
                prefs.getInt("cpu", 100),
                prefs.getInt("gpu", 100),
                prefs.getInt("hz", -1),
                prefs.getInt("res", -1)
            )
        )
        autoBox.isChecked = prefs.getBoolean("auto", false)

        try {
            Shizuku.addRequestPermissionResultListener(permListener)
        } catch (e: Throwable) {
            AppLog.add("Shizuku listener: ${e.javaClass.simpleName}: ${e.message}")
        }

        showLog()
        refresh()
    }

    override fun onDestroy() {
        try {
            Shizuku.removeRequestPermissionResultListener(permListener)
        } catch (e: Throwable) {
            // bỏ qua
        }
        super.onDestroy()
    }

    private fun showLog() {
        val t = AppLog.tail(60)
        logText.text = if (t.isEmpty()) "(chưa có log)" else t
    }

    private fun copyLog() {
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("CoolTune log", AppLog.read()))
        status.text = "Đã copy toàn bộ log vào clipboard"
    }

    private fun showPlan(p: Tuner.Plan) {
        cpuBar.progress = (p.cpu - 40).coerceIn(0, 60)
        gpuBar.progress = (p.gpu - 40).coerceIn(0, 60)
        cpuText.text = "CPU max: ${p.cpu}% (cần root)"
        gpuText.text = "GPU max: ${p.gpu}% (cần root)"
        hzChoice.select(p.hz)
        resChoice.select(p.res)
    }

    private fun currentPlan(): Tuner.Plan =
        Tuner.Plan(cpuBar.progress + 40, gpuBar.progress + 40, hzChoice.selected(), resChoice.selected())

    private fun preset(cpu: Int, gpu: Int, hz: Int, res: Int) {
        showPlan(Tuner.Plan(cpu, gpu, hz, res))
        doApply(currentPlan())
    }

    private fun restore() {
        autoBox.isChecked = false
        val p = Tuner.Plan(100, 100, 0, 100)
        showPlan(p)
        doApply(p)
    }

    private fun requestShizuku() {
        try {
            if (!Shizuku.pingBinder()) {
                status.text = "Shizuku chưa chạy. Mở app Shizuku, bật nó lên rồi bấm lại."
                AppLog.add("cấp quyền Shizuku: binder chưa có")
                showLog()
                return
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                refresh()
                return
            }
            AppLog.add("cấp quyền Shizuku: đang xin quyền")
            Shizuku.requestPermission(1001)
        } catch (e: Throwable) {
            status.text = "Không gọi được Shizuku: ${e.message}"
            AppLog.add("cấp quyền Shizuku lỗi: ${e.javaClass.simpleName}: ${e.message}")
        }
        showLog()
    }

    private fun doApply(plan: Tuner.Plan) {
        val auto = autoBox.isChecked
        status.text = "Đang áp dụng…"
        Thread {
            val r = Tuner.applyPlan(this, plan, auto)
            runOnUiThread {
                status.text = r
                showLog()
            }
        }.start()
    }

    private fun refresh() {
        status.text = "Đang đọc thông số…"
        Thread {
            val t = Tuner.status(this)
            runOnUiThread {
                status.text = t
                showLog()
            }
        }.start()
    }
}
