package com.mquan.powerfiles

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun fmtSize(b: Long): String {
    if (b < 0) return "?"
    if (b < 1024) return "$b B"
    val kb = b / 1024.0
    if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
    return String.format(Locale.US, "%.2f GB", mb / 1024.0)
}

fun fmtTime(ms: Long): String =
    if (ms <= 0) "" else SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US).format(Date(ms))

fun ownerLabel(uid: Int, gid: Int): String = when {
    uid < 0 -> ""
    uid == 0 -> "root"
    uid == 1000 -> "system"
    uid == 2000 -> "shell"
    uid == 1015 -> "sdcard_rw"
    uid == 1023 -> "media_rw"
    uid >= 10000 -> "u0_a${uid - 10000}"
    else -> "u$uid"
}
