package com.mquan.perfboost

import android.app.WallpaperManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File

/** Wallpaper helpers shared by the Xiaomi and the OPPO theme importers. */
object Wallpapers {

    fun decode(file: File, maxW: Int = 540): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > maxW * 2) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }

    /** target: 1 = home, 2 = lock, other = both. Each screen is applied on its own so a
     *  ROM blocking the lock screen (ColorOS) still gets the home screen set. */
    fun setWallpaper(ctx: Context, file: File, target: Int): List<String> {
        val out = mutableListOf<String>()
        val bmp: Bitmap = try {
            decode(file, 2160)
        } catch (t: Throwable) {
            null
        } ?: return listOf("✗ Không đọc được ảnh hình nền")

        val wm = WallpaperManager.getInstance(ctx)
        val allowed = runCatching { wm.isSetWallpaperAllowed }.getOrDefault(true)
        if (!allowed) {
            out += "• ROM không cho app đặt hình nền trực tiếp — mở trình đặt hình nền của hệ thống"
            out += openWallpaperPicker(ctx, file)
            return out
        }

        if (target != 2) out += trySet(wm, bmp, WallpaperManager.FLAG_SYSTEM, "màn hình chính")
        if (target != 1) {
            val lock = trySet(wm, bmp, WallpaperManager.FLAG_LOCK, "màn hình khóa")
            out += lock
            if (lock.startsWith("✗")) {
                out += "• Dùng \"Mở trình đặt hình nền của máy\" trong hộp thoại để đặt màn hình khóa bằng ứng dụng hệ thống"
            }
        }
        return out
    }

    private fun trySet(wm: WallpaperManager, bmp: Bitmap, flag: Int, label: String): String =
        try {
            wm.setBitmap(bmp, null, true, flag)
            "✓ Đã đặt hình nền $label"
        } catch (t: Throwable) {
            "✗ Không đặt được $label: ${t.message ?: t.javaClass.simpleName}"
        }

    /** Hands the image to the system "set as wallpaper" screen — the fallback that works when
     *  the ROM refuses WallpaperManager calls from a normal app. */
    fun openWallpaperPicker(ctx: Context, file: File): String {
        return try {
            val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file)
            val i = Intent(Intent.ACTION_ATTACH_DATA).apply {
                setDataAndType(uri, "image/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra("mimeType", "image/*")
            }
            ctx.startActivity(Intent.createChooser(i, "Đặt hình nền").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "✓ Đã mở trình đặt hình nền — chọn Màn hình chính / Khóa / Cả hai"
        } catch (t: Throwable) {
            "✗ Không mở được trình đặt hình nền: ${t.message ?: t.javaClass.simpleName}"
        }
    }

    /** Copies [src] into Download/PerfBoost and returns a URI other apps can read (null on failure). */
    fun saveToDownloads(ctx: Context, src: File, name: String, mime: String): Uri? = try {
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/PerfBoost")
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (uri == null) null else {
                ctx.contentResolver.openOutputStream(uri)?.use { out ->
                    src.inputStream().use { it.copyTo(out) }
                }
                uri
            }
        } else {
            val dir = File(ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "PerfBoost").apply { mkdirs() }
            val out = File(dir, name)
            src.inputStream().use { ins -> out.outputStream().use { ins.copyTo(it) } }
            Uri.fromFile(out)
        }
    } catch (t: Throwable) {
        null
    }

    /** Same as [saveToDownloads] but returns the log line shown in the app. */
    fun export(ctx: Context, src: File, name: String, mime: String): String {
        val uri = saveToDownloads(ctx, src, name, mime)
            ?: return "✗ Không lưu được file vào Download/PerfBoost"
        return if (Build.VERSION.SDK_INT >= 29) {
            "✓ Đã lưu Download/PerfBoost/$name"
        } else {
            "✓ Đã lưu ${uri.path}"
        }
    }

    fun safeName(s: String): String =
        s.replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_").trim('_').ifBlank { "theme" }.take(40)
}
