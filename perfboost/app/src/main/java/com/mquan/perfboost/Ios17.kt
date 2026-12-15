package com.mquan.perfboost

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.core.content.res.ResourcesCompat
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * "iOS 17" theme for ColorOS / OPPO.
 *
 * What is real and applied on the phone:
 *  - the iOS 17 style gradient wallpaper (home + lock screen), generated on device;
 *  - a ColorOS `.theme` package built here: wallpaper module, `lockscreen/lockstyle`
 *    (ColorOS MAML: big clock, date, slide up to unlock), `icons` (every launcher app masked
 *    into an iOS squircle), `picture` previews — applied through the Theme Store;
 *  - an animated version of the wallpaper as a live wallpaper (drifting colour blobs + liquid
 *    glass dock), drawn by [LiveWallpaperService] with no root;
 *  - an iOS-like system font (Inter, the open SF Pro substitute) installed through a
 *    Magisk/KernelSU/APatch module when root is available.
 *
 * What a third-party app cannot replace on ColorOS (no public API, needs system signature):
 * the real lock screen, the control centre and the fingerprint animation. Those are shown in
 * [Ios17PreviewActivity] as a full-screen preview instead.
 */
object Ios17 {

    // iOS 17 system colours (light mode values; dark variants are the usual iOS pairs).
    const val BLUE = 0xFF007AFF.toInt()
    const val INDIGO = 0xFF5856D6.toInt()
    const val PINK = 0xFFFF2D55.toInt()
    const val TEAL = 0xFF5AC8FA.toInt()
    const val GREEN = 0xFF34C759.toInt()
    const val ORANGE = 0xFFFF9500.toInt()
    const val YELLOW = 0xFFFFCC00.toInt()
    const val RED = 0xFFFF3B30.toInt()

    data class AppIcon(val pkg: String, val label: String, val bitmap: Bitmap)

    private class Blob(val color: Int, val x: Float, val y: Float, val r: Float, val a: Float)

    private val DARK_BLOBS = listOf(
        Blob(0x2E5BFF, 0.25f, 0.28f, 0.90f, 0.78f),
        Blob(0x7B3DFF, 0.84f, 0.30f, 0.78f, 0.66f),
        Blob(0xFF4F8B, 0.70f, 0.72f, 0.72f, 0.40f),
        Blob(0x1FB6FF, 0.12f, 0.78f, 0.76f, 0.46f),
        Blob(0xFF9F6B, 0.55f, 0.96f, 0.58f, 0.24f)
    )

    private val LIGHT_BLOBS = listOf(
        Blob(0x7FA8FF, 0.25f, 0.28f, 0.90f, 0.62f),
        Blob(0xB99BFF, 0.84f, 0.30f, 0.78f, 0.52f),
        Blob(0xFF9EC2, 0.70f, 0.72f, 0.72f, 0.46f),
        Blob(0x7FD8FF, 0.12f, 0.78f, 0.76f, 0.44f),
        Blob(0xFFC98F, 0.55f, 0.96f, 0.58f, 0.30f)
    )

    private val DARK_BASE = intArrayOf(0xFF040714.toInt(), 0xFF0B1030.toInt(), 0xFF1A0F3D.toInt())
    private val LIGHT_BASE = intArrayOf(0xFFEEF4FF.toInt(), 0xFFF4ECFF.toInt(), 0xFFFFE9F1.toInt())

    // ---------------------------------------------------------------- wallpaper

    /** iOS 17 style gradient wallpaper: soft vertical base + a few large radial colour blobs. */
    fun wallpaper(w: Int, h: Int, dark: Boolean): Bitmap {
        val sw = 360
        val sh = (sw.toFloat() * h / w).toInt().coerceAtLeast(1)
        val small = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
        val c = Canvas(small)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val base = if (dark) DARK_BASE else LIGHT_BASE
        p.shader = LinearGradient(
            0f, 0f, sw * 0.3f, sh.toFloat(), base,
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, sw.toFloat(), sh.toFloat(), p)
        for (b in if (dark) DARK_BLOBS else LIGHT_BLOBS) {
            val cx = b.x * sw
            val cy = b.y * sh
            val r = b.r * maxOf(sw, sh)
            val rgb = b.color and 0xFFFFFF
            val r0 = Color.red(rgb)
            val g0 = Color.green(rgb)
            val b0 = Color.blue(rgb)
            p.shader = RadialGradient(
                cx, cy, r,
                intArrayOf(
                    Color.argb((b.a * 255).toInt(), r0, g0, b0),
                    Color.argb((b.a * 130).toInt(), r0, g0, b0),
                    Color.argb(0, r0, g0, b0)
                ),
                floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
            )
            c.drawCircle(cx, cy, r, p)
        }
        val out = Bitmap.createScaledBitmap(small, w, h, true)
        if (out !== small) small.recycle()
        return out
    }

    /** Generates (and caches) the wallpaper JPEG at the screen resolution, capped at 1440 px. */
    fun wallpaperFile(ctx: Context, dark: Boolean): File {
        val dm = ctx.resources.displayMetrics
        val long = maxOf(dm.widthPixels, dm.heightPixels).coerceAtLeast(1)
        val short = minOf(dm.widthPixels, dm.heightPixels).coerceAtLeast(1)
        val scale = if (long > 1440) 1440f / long else 1f
        val w = (short * scale).toInt().coerceAtLeast(1)
        val h = (long * scale).toInt().coerceAtLeast(1)
        val dir = File(ctx.filesDir, "ios17").apply { mkdirs() }
        val f = File(dir, if (dark) "ios17_wall_dark.jpg" else "ios17_wall_light.jpg")
        if (!f.exists() || f.length() < 2048) {
            val bmp = wallpaper(w, h, dark)
            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            bmp.recycle()
        }
        return f
    }

    /** Sets the generated wallpaper on the home + lock screen (with the system picker fallback). */
    fun applyWallpaper(ctx: Context, dark: Boolean): List<String> {
        val f = wallpaperFile(ctx, dark)
        return Wallpapers.setWallpaper(ctx, f, 0)
    }

    // ---------------------------------------------------------------- squircle icons

    /** Draws [d] inside an iOS squircle: rounded background layer + glyph at the iOS size. */
    fun squircle(d: Drawable, size: Int): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val r = size * 0.2237f
        val path = Path().apply {
            addRoundRect(RectF(0f, 0f, size.toFloat(), size.toFloat()), r, r, Path.Direction.CW)
        }
        val save = c.save()
        c.clipPath(path)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.WHITE
        c.drawRect(0f, 0f, size.toFloat(), size.toFloat(), p)
        try {
            if (Build.VERSION.SDK_INT >= 26 && d is AdaptiveIconDrawable) {
                d.background?.let {
                    it.setBounds(0, 0, size, size)
                    it.draw(c)
                }
                d.foreground?.let {
                    val pad = (size * 0.16f).toInt()
                    it.setBounds(pad, pad, size - pad, size - pad)
                    it.draw(c)
                }
            } else {
                val pad = (size * 0.13f).toInt()
                d.setBounds(pad, pad, size - pad, size - pad)
                d.draw(c)
            }
        } catch (t: Throwable) {
            runCatching {
                val pad = (size * 0.13f).toInt()
                d.setBounds(pad, pad, size - pad, size - pad)
                d.draw(c)
            }
        }
        c.restoreToCount(save)
        return bmp
    }

    private fun launcherInfos(ctx: Context): List<android.content.pm.ResolveInfo> {
        val pm = ctx.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return try {
            if (Build.VERSION.SDK_INT >= 33) {
                pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, 0)
            }
        } catch (t: Throwable) {
            emptyList()
        }
    }

    /** Installed launcher apps as iOS squircle icons (used by the preview screen). */
    fun launcherIcons(ctx: Context, size: Int = 144, limit: Int = 16): List<AppIcon> {
        val pm = ctx.packageManager
        val out = LinkedHashMap<String, AppIcon>()
        for (ri in launcherInfos(ctx)) {
            val ai = ri.activityInfo ?: continue
            val pkg = ai.packageName
            if (out.containsKey(pkg)) continue
            val label = try {
                ri.loadLabel(pm).toString()
            } catch (t: Throwable) {
                pkg
            }
            val d = try {
                ri.loadIcon(pm)
            } catch (t: Throwable) {
                null
            } ?: continue
            val bmp = try {
                squircle(d, size)
            } catch (t: Throwable) {
                null
            } ?: continue
            out[pkg] = AppIcon(pkg, label, bmp)
            if (out.size >= limit) break
        }
        return out.values.toList()
    }

    /** Writes `res/drawable-xxhdpi/<package>.png` for every launcher app into the OPPO icons module. */
    private fun writeIconsZip(ctx: Context, out: File, size: Int): Int {
        val pm = ctx.packageManager
        var count = 0
        val seen = HashSet<String>()
        val apps = StringBuilder()
        ZipOutputStream(out.outputStream().buffered()).use { zo ->
            for (ri in launcherInfos(ctx)) {
                val ai = ri.activityInfo ?: continue
                val pkg = ai.packageName
                if (!seen.add(pkg)) continue
                val d = try {
                    ri.loadIcon(pm)
                } catch (t: Throwable) {
                    null
                } ?: continue
                val bmp = try {
                    squircle(d, size)
                } catch (t: Throwable) {
                    null
                } ?: continue
                val bytes = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.PNG, 100, bytes)
                bmp.recycle()
                put(zo, "res/drawable-xxhdpi/$pkg.png", bytes.toByteArray())
                apps.append("  <icon name=\"").append(pkg).append(".png\" package=\"").append(pkg).append("\"/>\n")
                count++
            }
            if (count > 0) {
                val xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<iconinfo>\n$apps</iconinfo>\n"
                put(zo, "allApps.xml", xml.toByteArray(Charsets.UTF_8))
            }
        }
        if (count == 0) out.delete()
        return count
    }

    // ---------------------------------------------------------------- ColorOS .theme

    /** ColorOS MAML lock screen styled like iOS 17: date, big clock, swipe up to unlock. */
    @Suppress("UNUSED_PARAMETER")
    internal fun lockManifest(id: Long): String = """<?xml version="1.0" encoding="utf-8"?>
<Lockscreen displayDesktop="true" frameRate="60" screenWidth="1080" showSysWallpaper="false" version="1">
	<Wallpaper x="#screen_width/2" y="#screen_height/2" alignV="center" align="center" w="#screen_width" h="#screen_height+30" src="bg.jpg"/>
	<Var name="unlock_pan" expression="ifelse(ge(#touch_begin_y-#touch_y,200),1,0)"/>
	<DateTime x="#screen_width/2" y="330" align="center" alignV="center" size="44" color="#ffffff" format="EEEE, d MMMM" alpha="235"/>
	<DateTime x="#screen_width/2" y="390" align="center" alignV="center" size="230" color="#ffffff" format="HH:mm" alpha="255"/>
	<Text x="#screen_width/2" y="#screen_height-190" align="center" alignV="center" size="32" color="#ccffffff" format="Vuốt lên để mở khóa"/>
	<Unlocker name="unlocker" alwaysShow="true" bounceInitSpeed="2000" bounceAccelation="1500">
		<StartPoint x="#touch_begin_x" y="#touch_begin_y" w="1" h="1"><NormalState></NormalState></StartPoint>
		<EndPoint x="#touch_x" y="ifelse(#unlock_pan,#touch_y,-100)" w="1" h="1"></EndPoint>
	</Unlocker>
</Lockscreen>
"""

    /** Builds the whole `.theme` package and imports it into the app's OPPO theme list. */
    fun buildTheme(ctx: Context): List<String> {
        val logs = mutableListOf<String>()
        val dm = ctx.resources.displayMetrics
        val longSide = maxOf(dm.widthPixels, dm.heightPixels).coerceAtLeast(1)
        val shortSide = minOf(dm.widthPixels, dm.heightPixels).coerceAtLeast(1)
        val res = "${longSide}x${shortSide}"
        val editor = Shell.runLocal(arrayOf("getprop", "ro.oplus.theme.version"), 3000)
            .out.trim().ifBlank { "17000" }
        val dir = File(ctx.filesDir, "ios17").apply { mkdirs() }
        val work = File(dir, "build").apply {
            deleteRecursively()
            mkdirs()
        }
        // drop previous generated packages so only the fresh one stays around
        dir.listFiles()?.filter { it.name.startsWith("ios17_") && it.name.endsWith(".theme") }
            ?.forEach { runCatching { it.delete() } }

        val wallFile = wallpaperFile(ctx, dark = true)
        val wallBytes = wallFile.readBytes()

        val iconsZip = File(work, "icons.zip")
        val iconCount = try {
            writeIconsZip(ctx, iconsZip, 192)
        } catch (t: Throwable) {
            0
        }
        logs += if (iconCount > 0) "• Icon iOS 17 (squircle): $iconCount app"
        else "• Không đọc được app nào để tạo icon — theme vẫn có hình nền + khóa màn hình"

        // ---- lockscreen/lockstyle
        val lockZip = File(work, "lockstyle.zip")
        val manifest = lockManifest(System.currentTimeMillis() / 1000)
        ZipOutputStream(lockZip.outputStream().buffered()).use { zo ->
            put(zo, "advance/bg.jpg", wallBytes)
            put(zo, "advance/manifest.xml", manifest.toByteArray(Charsets.UTF_8))
            for (r in MtzToOppo.ratiosFor(longSide, shortSide)) {
                put(zo, "advance/$r/manifest.xml", manifest.toByteArray(Charsets.UTF_8))
            }
        }

        // ---- previews (picture module)
        val pw = 540
        val ph = (pw.toFloat() * longSide / shortSide).toInt().coerceAtLeast(1)
        val prevWall = wallpaper(pw, ph, true)
        val lockPrev = previewLock(ctx, pw, ph, prevWall)
        val homePrev = previewHome(ctx, pw, ph, prevWall, launcherIcons(ctx, 96, 16))
        prevWall.recycle()
        val lockPng = png(lockPrev)
        val homePng = png(homePrev)
        lockPrev.recycle()
        homePrev.recycle()

        val uuid = MtzToOppo.newUuid()
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val modules = mutableListOf("wallpaper", "lockscreen", "picture")
        if (iconCount > 0) modules += "icons"
        modules.sort()

        val out = File(dir, "ios17_${uuid.take(8)}.theme")
        ZipOutputStream(out.outputStream().buffered()).use { zo ->
            put(
                zo, "themeInfo.xml",
                MtzToOppo.themeInfoXml(
                    "iOS 17", "PerfBoost",
                    "iOS 17 theme cho ColorOS: hình nền gradient iOS 17, khóa màn hình kiểu iOS 17 " +
                        "(đồng hồ lớn, ngày, vuốt lên mở khóa), icon squircle cho app đã cài, ảnh xem trước.",
                    uuid, editor, modules, longSide, shortSide, now
                ).toByteArray(Charsets.UTF_8)
            )

            val wallZip = ByteArrayOutputStream()
            ZipOutputStream(wallZip).use { wz ->
                put(wz, "res/drawable-xxhdpi-$res/oppo_default_wallpaper.jpg", wallBytes)
                put(wz, "res/drawable-xxhdpi/oppo_default_wallpaper.jpg", wallBytes)
                put(wz, "res/drawable-xxhdpi-$res/oppo_default_keyguard_wallpaper.jpg", wallBytes)
                put(wz, "res/drawable-xxhdpi/oppo_default_keyguard_wallpaper.jpg", wallBytes)
            }
            put(zo, "wallpaper", wallZip.toByteArray())
            if (iconCount > 0) addFile(zo, "icons", iconsZip)
            put(zo, "lockscreen/", ByteArray(0))
            addFile(zo, "lockscreen/lockstyle", lockZip)
            put(zo, "picture/", ByteArray(0))
            put(zo, "picture/res/", ByteArray(0))
            put(zo, "picture/res/drawable-xxhdpi-$res/", ByteArray(0))
            put(zo, "picture/res/drawable-xxhdpi/", ByteArray(0))
            put(zo, "picture/res/drawable-xxhdpi-$res/preview_lock.png", lockPng)
            put(zo, "picture/res/drawable-xxhdpi/preview_lock.png", lockPng)
            put(zo, "picture/res/drawable-xxhdpi-$res/preview_menu.png", homePng)
            put(zo, "picture/res/drawable-xxhdpi/preview_menu.png", homePng)
            put(zo, "picture/res/drawable-xxhdpi-$res/thumbnail.png", lockPng)
            put(zo, "picture/res/drawable-xxhdpi/thumbnail.png", lockPng)
        }
        runCatching { work.deleteRecursively() }

        logs += "✓ Đã tạo theme iOS 17 (.theme) — ${out.length() / 1024} KB (${modules.joinToString(", ")})"
        logs += OppoTheme.importTheme(ctx, out, "iOS 17")
        return logs
    }

    // ---------------------------------------------------------------- previews

    private fun previewLock(ctx: Context, w: Int, h: Int, wall: Bitmap): Bitmap {
        val bmp = Bitmap.createScaledBitmap(wall, w, h, true)
        val c = Canvas(bmp)
        val bold = ResourcesCompat.getFont(ctx, R.font.inter_bold) ?: Typeface.DEFAULT_BOLD
        val semi = ResourcesCompat.getFont(ctx, R.font.inter_semibold) ?: Typeface.DEFAULT_BOLD
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
        }
        val now = Date()
        val date = SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(now)
        val time = SimpleDateFormat("HH:mm", Locale.US).format(now)
        val cp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(46, 255, 255, 255) }
        val cr = w * 0.075f
        c.drawCircle(w * 0.14f, h * 0.925f, cr, cp)
        c.drawCircle(w * 0.86f, h * 0.925f, cr, cp)
        tp.typeface = semi
        tp.textSize = w * 0.044f
        c.drawText(date, w / 2f, h * 0.145f, tp)
        tp.typeface = bold
        tp.textSize = w * 0.29f
        c.drawText(time, w / 2f, h * 0.27f, tp)
        tp.typeface = semi
        tp.textSize = w * 0.030f
        tp.alpha = 210
        c.drawText("Vuốt lên để mở khóa", w / 2f, h - h * 0.045f, tp)
        return bmp
    }

    private fun previewHome(ctx: Context, w: Int, h: Int, wall: Bitmap, icons: List<AppIcon>): Bitmap {
        val bmp = Bitmap.createScaledBitmap(wall, w, h, true)
        val c = Canvas(bmp)
        val semi = ResourcesCompat.getFont(ctx, R.font.inter_semibold) ?: Typeface.DEFAULT_BOLD
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = semi
            textSize = w * 0.028f
        }
        val dp = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val picks = icons.take(16)
        val cols = 4
        val iconSize = w * 0.155f
        val left = w * 0.09f
        val gap = (w - left * 2 - iconSize * cols) / (cols - 1)
        val top = h * 0.10f
        val rowH = h * 0.125f
        for ((i, ic) in picks.withIndex()) {
            val col = i % cols
            val row = i / cols
            val x = left + col * (iconSize + gap)
            val y = top + row * rowH
            c.drawBitmap(ic.bitmap, null, RectF(x, y, x + iconSize, y + iconSize), dp)
            c.drawText(ic.label.take(12), x + iconSize / 2f, y + iconSize + w * 0.040f, tp)
        }
        val dockW = w * 0.86f
        val dockH = h * 0.115f
        val dock = RectF((w - dockW) / 2f, h - dockH - h * 0.05f, (w + dockW) / 2f, h - h * 0.05f)
        val gp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(52, 255, 255, 255) }
        c.drawRoundRect(dock, dockH * 0.32f, dockH * 0.32f, gp)
        val dockIcons = picks.take(4)
        if (dockIcons.isNotEmpty()) {
            val ds = dockH * 0.68f
            val step = (dockW - ds) / dockIcons.size
            for ((i, ic) in dockIcons.withIndex()) {
                val x = dock.left + (step - ds) / 2f + i * step
                val y = dock.top + (dockH - ds) / 2f
                c.drawBitmap(ic.bitmap, null, RectF(x, y, x + ds, y + ds), dp)
            }
        }
        return bmp
    }

    // ---------------------------------------------------------------- helpers

    private fun png(bmp: Bitmap): ByteArray {
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }

    private fun put(zo: ZipOutputStream, name: String, data: ByteArray) {
        zo.putNextEntry(ZipEntry(name))
        zo.write(data)
        zo.closeEntry()
    }

    private fun addFile(zo: ZipOutputStream, name: String, file: File) {
        zo.putNextEntry(ZipEntry(name))
        file.inputStream().buffered().use { it.copyTo(zo) }
        zo.closeEntry()
    }
}

/**
 * Animated iOS 17 wallpaper for [LiveWallpaperService]: the same gradient palette, with the
 * colour blobs drifting slowly, plus an optional liquid glass dock.
 *
 * Everything is drawn into a 270 px wide offscreen buffer and stretched to the screen — the
 * gradients stay smooth and a software canvas can keep up with a slow animation.
 */
object Ios17Live {

    private var buf: Bitmap? = null
    private var bufW = 0
    private var bufH = 0
    private val up = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    private class LBlob(
        val light: Int, val dark: Int,
        val x: Float, val y: Float, val r: Float, val a: Float, val phase: Float
    )

    private val BLOBS = listOf(
        LBlob(0x7FA8FF, 0x2E5BFF, 0.25f, 0.28f, 0.90f, 0.75f, 0f),
        LBlob(0xB99BFF, 0x7B3DFF, 0.84f, 0.30f, 0.78f, 0.65f, 1.7f),
        LBlob(0xFF9EC2, 0xFF4F8B, 0.70f, 0.72f, 0.72f, 0.42f, 3.1f),
        LBlob(0x7FD8FF, 0x1FB6FF, 0.12f, 0.78f, 0.76f, 0.46f, 4.4f),
        LBlob(0xFFC98F, 0xFF9F6B, 0.55f, 0.96f, 0.58f, 0.26f, 5.2f)
    )

    fun draw(c: Canvas, w: Int, h: Int, dark: Float, tMs: Long, dock: Boolean) {
        if (w <= 0 || h <= 0) return
        val bw = 270
        val bh = (bw.toFloat() * h / w).toInt().coerceAtLeast(1)
        if (buf == null || bufW != bw || bufH != bh) {
            buf?.recycle()
            buf = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            bufW = bw
            bufH = bh
        }
        val b = buf ?: return
        val t = tMs / 1000f
        val bc = Canvas(b)
        val top = mix(0xFFEEF4FF.toInt(), 0xFF040714.toInt(), dark)
        val mid = mix(0xFFF4ECFF.toInt(), 0xFF0B1030.toInt(), dark)
        val bot = mix(0xFFFFE9F1.toInt(), 0xFF1A0F3D.toInt(), dark)
        p.shader = LinearGradient(
            0f, 0f, bw * 0.3f, bh.toFloat(), intArrayOf(top, mid, bot),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        )
        bc.drawRect(0f, 0f, bw.toFloat(), bh.toFloat(), p)
        for (bl in BLOBS) {
            val a = t * 0.16f + bl.phase
            val cx = (bl.x + 0.09f * sin(a)) * bw
            val cy = (bl.y + 0.06f * cos(a * 0.8f)) * bh
            val rad = bl.r * maxOf(bw.toFloat(), bh.toFloat()) * (1f + 0.05f * sin(a * 0.6f))
            val rgb = mix(bl.light, bl.dark, dark) and 0xFFFFFF
            val r0 = Color.red(rgb)
            val g0 = Color.green(rgb)
            val b0 = Color.blue(rgb)
            p.shader = RadialGradient(
                cx, cy, rad,
                intArrayOf(
                    Color.argb((bl.a * 255).toInt(), r0, g0, b0),
                    Color.argb((bl.a * 120).toInt(), r0, g0, b0),
                    Color.argb(0, r0, g0, b0)
                ),
                floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
            )
            bc.drawCircle(cx, cy, rad, p)
        }
        up.alpha = 255
        c.drawBitmap(b, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), up)
        if (dock) drawDock(c, w, h, b, dark)
    }

    private fun drawDock(c: Canvas, w: Int, h: Int, small: Bitmap, dark: Float) {
        val fit = maxOf(w / 1080f, h / 2400f)
        val length = 1040f * fit
        val height = 274f * fit
        val radius = (100f * fit).coerceAtMost(minOf(length, height) / 2f)
        val gap = 90f * fit
        val rect = RectF((w - length) / 2f, h - gap - height, (w + length) / 2f, h - gap)

        // Liquid glass: the low-res buffer zoomed into the dock is a free blur of what is behind it.
        val sx = small.width.toFloat() / w
        val sy = small.height.toFloat() / h
        val src = Rect(
            floor(rect.left * sx).toInt().coerceIn(0, small.width - 1),
            floor(rect.top * sy).toInt().coerceIn(0, small.height - 1),
            ceil(rect.right * sx).toInt().coerceIn(1, small.width),
            ceil(rect.bottom * sy).toInt().coerceIn(1, small.height)
        )
        val path = Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) }
        val save = c.save()
        c.clipPath(path)
        up.alpha = 255
        c.drawBitmap(small, src, rect, up)
        c.restoreToCount(save)

        p.shader = null
        p.style = Paint.Style.FILL
        p.color = Color.argb(56, 255, 255, 255)
        c.drawRoundRect(rect, radius, radius, p)
        p.color = Color.argb((40 + 30 * dark).toInt(), 255, 255, 255)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 3f * fit
        val inset = p.strokeWidth / 2f
        c.drawRoundRect(
            RectF(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset),
            radius - inset, radius - inset, p
        )
        p.style = Paint.Style.FILL
    }

    private fun mix(a: Int, b: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        val ar = Color.red(a)
        val ag = Color.green(a)
        val ab = Color.blue(a)
        val br = Color.red(b)
        val bg = Color.green(b)
        val bb = Color.blue(b)
        return Color.rgb(
            (ar + (br - ar) * k).toInt().coerceIn(0, 255),
            (ag + (bg - ag) * k).toInt().coerceIn(0, 255),
            (ab + (bb - ab) * k).toInt().coerceIn(0, 255)
        )
    }
}
