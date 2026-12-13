package com.cooltune.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return

        val prefs = context.getSharedPreferences("cooltune", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("auto", false)) return

        val plan = Tuner.Plan(
            prefs.getInt("cpu", 100),
            prefs.getInt("gpu", 100),
            prefs.getInt("hz", -1),
            prefs.getInt("res", -1)
        )
        val app = context.applicationContext
        val pending = goAsync()
        Thread {
            try {
                Thread.sleep(5000) // đợi kernel/thermal khởi động xong rồi mới ghi
                Tuner.applyPlan(app, plan, true)
            } finally {
                pending.finish()
            }
        }.start()
    }
}
