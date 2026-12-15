package com.mquan.perfboost

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import org.json.JSONObject
import java.io.File
import java.util.Calendar

/**
 * Live version of a Xiaomi "miwallpaper": the same day / night picture pair the MIUI wallpaper
 * engine cross-fades, plus the frosted glass dock of the original layout, drawn by a plain
 * Android WallpaperService so it also runs on ColorOS.
 *
 * The MIUI MiWallpaper format itself is an XML script engine (expressions, binders, blur
 * groups) that only exists inside HyperOS; this service reproduces the visual result for the
 * layout used by the theme (full screen day/night image + glass dock), not the scripting.
 */
object LiveWallpaper {
    private const val PREFS = "perfboost"
    private const val KEY = "live_cfg"

    const val MODE_MI = "mi"
    const val MODE_IOS = "ios17"

    data class Cfg(val day: String?, val night: String?, val dock: Boolean, val mode: String = MODE_MI)

    fun save(ctx: Context, t: MiuiTheme.Theme) {
        val o = JSONObject()
            .put("day", t.liveDay ?: "")
            .put("night", t.liveNight ?: "")
            .put("dock", t.dock)
            .put("mode", MODE_MI)
        ctx.getSharedPreferences(PREFS, 0).edit().putString(KEY, o.toString()).apply()
    }

    /** Selects the built-in iOS 17 animated wallpaper (light by day, dark at night). */
    fun saveIos(ctx: Context, dock: Boolean = true) {
        val o = JSONObject()
            .put("mode", MODE_IOS)
            .put("dock", dock)
        ctx.getSharedPreferences(PREFS, 0).edit().putString(KEY, o.toString()).apply()
    }

    fun load(ctx: Context): Cfg? {
        val raw = ctx.getSharedPreferences(PREFS, 0).getString(KEY, null) ?: return null
        return runCatching {
            val o = JSONObject(raw)
            if (o.optString("mode", MODE_MI) == MODE_IOS) {
                return@runCatching Cfg(null, null, o.optBoolean("dock", true), MODE_IOS)
            }
            val d = o.optString("day").takeIf { it.isNotBlank() && File(it).exists() }
            val n = o.optString("night").takeIf { it.isNotBlank() && File(it).exists() }
            if (d == null && n == null) null else Cfg(d, n, o.optBoolean("dock"), MODE_MI)
        }.getOrNull()
    }

    /** Same rule the theme uses when the weather provider is missing: 06:00 – 18:00 is day. */
    fun isNightNow(): Boolean {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return h < 6 || h >= 18
    }

    fun set(ctx: Context, t: MiuiTheme.Theme): List<String> {
        if (t.liveDay == null && t.liveNight == null) {
            return listOf("✗ Theme này không có hình nền động (miwallpaper)")
        }
        save(ctx, t)
        return openPicker(ctx)
    }

    /** iOS 17 live wallpaper — no theme file needed. */
    fun setIos(ctx: Context, dock: Boolean = true): List<String> {
        saveIos(ctx, dock)
        return openPicker(ctx)
    }

    private fun openPicker(ctx: Context): List<String> {
        val i = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
            putExtra(
                WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                ComponentName(ctx, LiveWallpaperService::class.java)
            )
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            ctx.startActivity(i)
            listOf("✓ Đang mở xem trước hình nền động — bấm \"Đặt làm hình nền\" / \"Áp dụng\"")
        } catch (t1: Throwable) {
            try {
                ctx.startActivity(
                    Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                listOf("• Mở danh sách hình nền động — chọn PerfBoost")
            } catch (t2: Throwable) {
                listOf("✗ Không mở được trình đặt hình nền động: ${t1.message ?: t1.javaClass.simpleName}")
            }
        }
    }
}

class LiveWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = EngineImpl()

    private inner class EngineImpl : Engine() {
        private val handler = Handler(Looper.getMainLooper())
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        private val dockPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG)

        private var visible = false
        private var day: Bitmap? = null
        private var night: Bitmap? = null
        private var dock = false
        private var mode = LiveWallpaper.MODE_MI
        private var cfgKey = ""
        private var xOffset = 0.5f

        private var target = if (LiveWallpaper.isNightNow()) 1f else 0f
        private var blend = target
        private var animating = false
        private var animStart = 0L
        private var animFrom = 0f

        private var dockDay: Bitmap? = null
        private var dockNight: Bitmap? = null
        private var dockKey = ""

        private val tick = object : Runnable {
            override fun run() {
                if (!visible) return
                if (mode == LiveWallpaper.MODE_IOS) {
                    // iOS 17 live wallpaper: drift the blobs every 50 ms, cross-fade light/dark.
                    val want = if (LiveWallpaper.isNightNow()) 1f else 0f
                    if (want != target) {
                        target = want
                        animFrom = blend
                        animStart = System.currentTimeMillis()
                        animating = true
                    }
                    if (animating) {
                        val t = ((System.currentTimeMillis() - animStart) / 1500f).coerceIn(0f, 1f)
                        blend = animFrom + (target - animFrom) * ease(t)
                        if (t >= 1f) {
                            animating = false
                            blend = target
                        }
                    }
                    draw()
                    handler.postDelayed(this, 50)
                    return
                }
                val want = if (LiveWallpaper.isNightNow()) 1f else 0f
                if (want != target) {
                    target = want
                    animFrom = blend
                    animStart = System.currentTimeMillis()
                    animating = true
                }
                if (animating) {
                    val t = ((System.currentTimeMillis() - animStart) / 1500f).coerceIn(0f, 1f)
                    blend = animFrom + (target - animFrom) * ease(t)
                    if (t >= 1f) {
                        animating = false
                        blend = target
                    }
                    draw()
                    handler.postDelayed(this, 33)
                } else {
                    handler.postDelayed(this, 20_000)
                }
            }
        }

        private fun ease(t: Float): Float = t * t * (3f - 2f * t)

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            dockKey = ""
            dockDay = null
            dockNight = null
            draw()
        }

        override fun onVisibilityChanged(visible: Boolean) {
            this.visible = visible
            handler.removeCallbacks(tick)
            if (visible) {
                loadIfNeeded()
                blend = if (LiveWallpaper.isNightNow()) 1f else 0f
                target = blend
                animating = false
                draw()
                handler.postDelayed(tick, 1_000)
            }
        }

        override fun onOffsetsChanged(
            xOffset: Float,
            yOffset: Float,
            xOffsetStep: Float,
            yOffsetStep: Float,
            xPixelOffset: Int,
            yPixelOffset: Int
        ) {
            this.xOffset = xOffset
            if (visible) draw()
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            visible = false
            handler.removeCallbacks(tick)
            super.onSurfaceDestroyed(holder)
        }

        override fun onDestroy() {
            handler.removeCallbacks(tick)
            super.onDestroy()
        }

        private fun loadIfNeeded() {
            val cfg = LiveWallpaper.load(applicationContext) ?: return
            val key = "${cfg.mode}|${cfg.day}|${cfg.night}|${cfg.dock}"
            if (key == cfgKey) return
            cfgKey = key
            mode = cfg.mode
            dock = cfg.dock
            day = cfg.day?.let { decode(it) }
            night = cfg.night?.let { decode(it) }
            dockKey = ""
            dockDay = null
            dockNight = null
        }

        private fun decode(path: String): Bitmap? {
            return try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, bounds)
                if (bounds.outWidth <= 0) return null
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= 1080) sample *= 2
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeFile(path, opts)
            } catch (t: Throwable) {
                null
            }
        }

        private fun draw() {
            val holder = surfaceHolder
            var canvas: Canvas? = null
            try {
                canvas = holder.lockCanvas() ?: return
                render(canvas)
            } catch (t: Throwable) {
                // surface gone or locked by the system — next frame will retry
            } finally {
                if (canvas != null) runCatching { holder.unlockCanvasAndPost(canvas) }
            }
        }

        private fun render(c: Canvas) {
            val w = c.width.toFloat()
            val h = c.height.toFloat()
            if (w <= 0f || h <= 0f) return
            c.drawColor(Color.BLACK)
            if (mode == LiveWallpaper.MODE_IOS) {
                Ios17Live.draw(c, w.toInt(), h.toInt(), blend, System.currentTimeMillis(), dock)
                return
            }

            val dx = (xOffset - 0.5f) * w * 0.06f
            val d = day
            val n = night
            if (d != null) drawCover(c, d, w, h, dx, 255f * (1f - blend))
            if (n != null) drawCover(c, n, w, h, dx, 255f * blend)
            if (d == null && n != null) drawCover(c, n, w, h, dx, 255f)
            if (dock) drawDock(c, w, h)
        }

        private fun drawCover(c: Canvas, bmp: Bitmap, w: Float, h: Float, dx: Float, alpha: Float) {
            if (alpha <= 1f) return
            val scale = maxOf(w / bmp.width, h / bmp.height)
            val dw = bmp.width * scale
            val dh = bmp.height * scale
            val left = (w - dw) / 2f + dx
            val top = (h - dh) / 2f
            paint.alpha = alpha.toInt().coerceIn(0, 255)
            c.drawBitmap(bmp, null, RectF(left, top, left + dw, top + dh), paint)
            paint.alpha = 255
        }

        /** Frosted glass dock of the original layout: 1040x274 @ radius 100, 90 above the bottom,
         *  on a 1080x2400 canvas — scaled to the real screen. */
        private fun drawDock(c: Canvas, w: Float, h: Float) {
            val fit = maxOf(w / 1080f, h / 2400f)
            val length = 1040f * fit
            val height = 274f * fit
            val radius = (100f * fit).coerceAtMost(minOf(length, height) / 2f)
            val gap = 90f * fit
            val rect = RectF((w - length) / 2f, h - gap - height, (w + length) / 2f, h - gap)

            val isNight = blend >= 0.5f
            val blur = dockBlur(isNight, w, h, rect)
            if (blur != null) {
                val path = Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) }
                val save = c.save()
                c.clipPath(path)
                dockPaint.alpha = 255
                c.drawBitmap(blur, null, rect, dockPaint)
                c.restoreToCount(save)
            }

            // white 20% tint + light rim, like duoDockGlassTint / duoDockGlassRim
            fillPaint.color = Color.argb(51, 255, 255, 255)
            c.drawRoundRect(rect, radius, radius, fillPaint)

            rimPaint.style = Paint.Style.STROKE
            rimPaint.strokeWidth = 3f * fit
            rimPaint.color = Color.argb(114, 242, 247, 255)
            val inset = rimPaint.strokeWidth / 2f
            val rimRect = RectF(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset)
            c.drawRoundRect(rimRect, radius - inset, radius - inset, rimPaint)
        }

        private fun dockBlur(isNight: Boolean, w: Float, h: Float, rect: RectF): Bitmap? {
            val key = "${w.toInt()}x${h.toInt()}"
            if (key != dockKey) {
                dockKey = key
                dockDay = null
                dockNight = null
            }
            val cached = if (isNight) dockNight else dockDay
            if (cached != null) return cached
            val src = (if (isNight) night ?: day else day ?: night) ?: return null
            val bmp = downscaleRegion(src, rect, w, h) ?: return null
            if (isNight) dockNight = bmp else dockDay = bmp
            return bmp
        }

        /** Cuts the part of the wallpaper that sits under the dock and shrinks it to a few pixels:
         *  drawing that back stretched is a cheap blur that works on a software canvas. */
        private fun downscaleRegion(bmp: Bitmap, rect: RectF, w: Float, h: Float): Bitmap? {
            return try {
                val s = maxOf(w / bmp.width, h / bmp.height)
                val offX = (w - bmp.width * s) / 2f
                val offY = (h - bmp.height * s) / 2f
                val sx = ((rect.left - offX) / s).toInt().coerceIn(0, bmp.width - 1)
                val sy = ((rect.top - offY) / s).toInt().coerceIn(0, bmp.height - 1)
                val sw = (rect.width() / s).toInt().coerceAtLeast(1).coerceAtMost(bmp.width - sx)
                val sh = (rect.height() / s).toInt().coerceAtLeast(1).coerceAtMost(bmp.height - sy)
                val smallW = 48
                val smallH = (smallW * sh / sw).coerceAtLeast(1)
                val cut = Bitmap.createBitmap(bmp, sx, sy, sw, sh)
                val small = Bitmap.createScaledBitmap(cut, smallW, smallH, true)
                if (small != cut) cut.recycle()
                small
            } catch (t: Throwable) {
                null
            }
        }
    }
}
