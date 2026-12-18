package com.fxxkmoondrop.secret

import android.app.Activity
import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import java.io.File
import java.io.FileOutputStream
import java.util.WeakHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.function.Consumer

/**
 * 应用全局背景管理（默认 / 自定义图片 / 跟随系统壁纸）与 AMOLED 纯黑冲突裁决：
 *  - 默认(0)：保持 Material 3 纯色页面底与可选 AMOLED 纯黑。
 *  - 自定义图片(1)：将相册图片按屏幕分辨率安全下采样、纠正 EXIF 方向并缓存于私有目录。
 *  - 跟随系统壁纸(2)：优先复用系统静态壁纸快照（支持卡片内真实高斯模糊）；
 *    若系统壁纸为动态壁纸或受限于系统权限无法读取位图，则通过 Wallpaper 主题 + FLAG_SHOW_WALLPAPER
 *    + WindowManager.blurBehindRadius 实时呈现并模糊系统壁纸。
 *  - 冲突处理：启用自定义背景或系统壁纸同步时自动关闭并绕过 AMOLED 纯黑，开启 AMOLED 时自动恢复默认背景。
 */
object AppBackground {

    const val MODE_DEFAULT = 0
    const val MODE_CUSTOM = 1
    const val MODE_WALLPAPER = 2

    const val KEY_MODE = "bg_mode"
    const val KEY_REV = "bg_rev"
    const val KEY_WP_ID = "bg_wp_id"
    const val KEY_BG_BLUR_DP = "bg_blur_radius"
    const val KEY_BG_TRANSPARENCY = "bg_transparency"

    const val MIN_BG_BLUR_DP = 0
    const val DEFAULT_BG_BLUR_DP = 0
    const val MAX_BG_BLUR_DP = 36

    const val MIN_BG_TRANSPARENCY = 0
    const val DEFAULT_BG_TRANSPARENCY = 35
    const val MAX_BG_TRANSPARENCY = 85

    const val MAX_EFFECTIVE_CARD_BLUR_DP = 48f

    private const val SP = "cfg"
    private const val FILE_CUSTOM = "app_bg"
    private const val FILE_CUSTOM_TMP = "app_bg_tmp"
    private const val FILE_CUSTOM_NEW = "app_bg_new"
    private const val FILE_WP_CACHE = "sys_wallpaper_cache"
    private const val FILE_WP_TMP = "sys_wallpaper_tmp"
    private const val FILE_WP_NEW = "sys_wallpaper_new"

    @Volatile private var cachedKey: String? = null
    @Volatile private var cachedBitmap: Bitmap? = null
    private val bitmapLock = Any()
    private val wpRefreshing = AtomicBoolean(false)
    private val blurListenerAttached = WeakHashMap<View, Boolean>()
    private val pendingWpCallbacks = CopyOnWriteArrayList<() -> Unit>()
    private val uiHandler = Handler(Looper.getMainLooper())

    @JvmStatic
    fun clampMode(mode: Int): Int =
        if (mode in MODE_DEFAULT..MODE_WALLPAPER) mode else MODE_DEFAULT

    @JvmStatic
    fun mode(c: Context): Int = runCatching {
        clampMode(c.getSharedPreferences(SP, Context.MODE_PRIVATE).getInt(KEY_MODE, MODE_DEFAULT))
    }.getOrDefault(MODE_DEFAULT)

    @JvmStatic
    fun revision(c: Context): Int = runCatching {
        c.getSharedPreferences(SP, Context.MODE_PRIVATE).getInt(KEY_REV, 0)
    }.getOrDefault(0)

    @JvmStatic
    fun clampBgBlurRadiusDp(dp: Int): Int = dp.coerceIn(MIN_BG_BLUR_DP, MAX_BG_BLUR_DP)

    @JvmStatic
    fun bgBlurRadiusDp(c: Context): Int = runCatching {
        clampBgBlurRadiusDp(
            c.getSharedPreferences(SP, Context.MODE_PRIVATE).getInt(KEY_BG_BLUR_DP, DEFAULT_BG_BLUR_DP)
        )
    }.getOrDefault(DEFAULT_BG_BLUR_DP)

    @JvmStatic
    fun setBgBlurRadiusDp(c: Context, dp: Int) {
        runCatching {
            c.getSharedPreferences(SP, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_BG_BLUR_DP, clampBgBlurRadiusDp(dp))
                .commit()
        }
    }

    @JvmStatic
    fun clampBgTransparency(percent: Int): Int =
        percent.coerceIn(MIN_BG_TRANSPARENCY, MAX_BG_TRANSPARENCY)

    @JvmStatic
    fun bgTransparencyPercent(c: Context): Int = runCatching {
        clampBgTransparency(
            c.getSharedPreferences(SP, Context.MODE_PRIVATE)
                .getInt(KEY_BG_TRANSPARENCY, DEFAULT_BG_TRANSPARENCY)
        )
    }.getOrDefault(DEFAULT_BG_TRANSPARENCY)

    @JvmStatic
    fun setBgTransparencyPercent(c: Context, percent: Int) {
        runCatching {
            c.getSharedPreferences(SP, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_BG_TRANSPARENCY, clampBgTransparency(percent))
                .commit()
        }
    }

    @JvmStatic
    fun effectiveCardBlurDp(cardRadiusDp: Float, bgBlurDp: Int): Float {
        val c = if (cardRadiusDp.isFinite()) cardRadiusDp.coerceAtLeast(0f)
        else M3Blur.DEFAULT_RADIUS_DP.toFloat()
        val bg = clampBgBlurRadiusDp(bgBlurDp)
        return if (bg <= 0) {
            c.coerceAtMost(MAX_EFFECTIVE_CARD_BLUR_DP)
        } else {
            maxOf(c, bg + 8f).coerceAtMost(MAX_EFFECTIVE_CARD_BLUR_DP)
        }
    }

    @JvmStatic
    fun hasCustomImage(c: Context): Boolean = runCatching {
        val dir = c.filesDir ?: return false
        val f = File(dir, FILE_CUSTOM)
        f.isFile && f.length() > 0L
    }.getOrDefault(false)

    @JvmStatic
    fun isLiveWallpaperActive(c: Context): Boolean = runCatching {
        WallpaperManager.getInstance(c)?.wallpaperInfo != null
    }.getOrDefault(false)

    @JvmStatic
    fun hasCachedStaticWallpaper(c: Context): Boolean {
        if (isLiveWallpaperActive(c)) return false
        return runCatching {
            val dir = c.filesDir ?: return false
            val f = File(dir, FILE_WP_CACHE)
            f.isFile && f.length() > 0L
        }.getOrDefault(false)
    }

    @JvmStatic
    fun effectiveMode(c: Context): Int {
        val m = mode(c)
        if (m == MODE_CUSTOM && !hasCustomImage(c)) return MODE_DEFAULT
        return m
    }

    @JvmStatic
    fun isActive(c: Context): Boolean = effectiveMode(c) != MODE_DEFAULT

    @JvmStatic
    fun resolveAmoledActive(amoledPref: Boolean, dark: Boolean, bgActive: Boolean): Boolean =
        amoledPref && dark && !bgActive

    @JvmStatic
    fun setMode(c: Context, newMode: Int) {
        val m = clampMode(newMode)
        runCatching {
            val ed = c.getSharedPreferences(SP, Context.MODE_PRIVATE).edit()
            ed.putInt(KEY_MODE, m)
            if (m != MODE_DEFAULT) {
                ed.putBoolean("amoled", false)
            }
            ed.commit()
        }
        clearBitmapCache()
    }

    @JvmStatic
    fun setAmoled(c: Context, enabled: Boolean) {
        runCatching {
            val ed = c.getSharedPreferences(SP, Context.MODE_PRIVATE).edit()
            ed.putBoolean("amoled", enabled)
            if (enabled) {
                ed.putInt(KEY_MODE, MODE_DEFAULT)
            }
            ed.commit()
        }
        if (enabled) clearBitmapCache()
    }

    @JvmStatic
    @JvmOverloads
    fun scrimAlpha(
        dark: Boolean,
        contrastLevel: Double,
        bgTransparencyPercent: Int = DEFAULT_BG_TRANSPARENCY
    ): Int {
        val t = clampBgTransparency(bgTransparencyPercent)
        val base = Math.round(t / 100f * 255f)
        val darkOffset = if (dark && t > 0) 12 else 0
        val contrastBoost = when {
            !contrastLevel.isFinite() -> 0
            contrastLevel >= 0.5 -> 36
            contrastLevel >= 0.25 -> 18
            else -> 0
        }
        return (base + darkOffset + contrastBoost).coerceIn(0, 230)
    }

    @JvmStatic
    @JvmOverloads
    fun scrimColor(
        surfaceColor: Int,
        dark: Boolean,
        contrastLevel: Double,
        bgTransparencyPercent: Int = DEFAULT_BG_TRANSPARENCY
    ): Int = (surfaceColor and 0x00FFFFFF) or (scrimAlpha(dark, contrastLevel, bgTransparencyPercent) shl 24)

    @JvmStatic
    fun scrimColor(c: Context, pal: ThemeUtil.Palette): Int =
        scrimColor(pal.surface, pal.dark, ThemeUtil.contrastLevel(c), bgTransparencyPercent(c))

    @JvmStatic
    fun windowBlurBehindPx(blurRadiusDp: Int, density: Float): Int {
        if (!density.isFinite() || density <= 0f || blurRadiusDp <= 0) return 0
        val clampedDp = clampBgBlurRadiusDp(blurRadiusDp)
        return Math.round(M3Blur.clampBlurRadiusPx(clampedDp * 0.75f * density))
    }

    @JvmStatic
    fun usesLiveWallpaperWindow(c: Context): Boolean =
        effectiveMode(c) == MODE_WALLPAPER && !hasCachedStaticWallpaper(c)

    /**
     * 纯 Kotlin 3-pass 分离盒式模糊近似高斯核（CLAMP 边缘延拓，不改变固定亮度且不产生黑边）。
     */
    @JvmStatic
    @JvmOverloads
    fun boxBlurArgb(pixels: IntArray, width: Int, height: Int, radius: Int, passes: Int = 3) {
        if (width <= 0 || height <= 0 || radius <= 0 || passes <= 0 || pixels.size < width * height) {
            return
        }
        val tmp = IntArray(width * height)
        val div = radius * 2 + 1
        val half = radius
        val wMax = width - 1
        val hMax = height - 1

        for (pass in 0 until passes) {
            // Horizontal: pixels -> tmp
            for (y in 0 until height) {
                val rowOff = y * width
                var sr = 0
                var sg = 0
                var sb = 0
                for (dx in -radius..radius) {
                    val c = pixels[rowOff + dx.coerceIn(0, wMax)]
                    sr += (c ushr 16) and 0xFF
                    sg += (c ushr 8) and 0xFF
                    sb += c and 0xFF
                }
                for (x in 0 until width) {
                    val r = ((sr + half) / div).coerceIn(0, 255)
                    val g = ((sg + half) / div).coerceIn(0, 255)
                    val b = ((sb + half) / div).coerceIn(0, 255)
                    tmp[rowOff + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

                    val addIdx = rowOff + (x + radius + 1).coerceAtMost(wMax)
                    val remIdx = rowOff + (x - radius).coerceAtLeast(0)
                    val addC = pixels[addIdx]
                    val remC = pixels[remIdx]
                    sr += ((addC ushr 16) and 0xFF) - ((remC ushr 16) and 0xFF)
                    sg += ((addC ushr 8) and 0xFF) - ((remC ushr 8) and 0xFF)
                    sb += (addC and 0xFF) - (remC and 0xFF)
                }
            }

            // Vertical: tmp -> pixels
            for (x in 0 until width) {
                var sr = 0
                var sg = 0
                var sb = 0
                for (dy in -radius..radius) {
                    val c = tmp[dy.coerceIn(0, hMax) * width + x]
                    sr += (c ushr 16) and 0xFF
                    sg += (c ushr 8) and 0xFF
                    sb += c and 0xFF
                }
                for (y in 0 until height) {
                    val r = ((sr + half) / div).coerceIn(0, 255)
                    val g = ((sg + half) / div).coerceIn(0, 255)
                    val b = ((sb + half) / div).coerceIn(0, 255)
                    pixels[y * width + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

                    val addIdx = (y + radius + 1).coerceAtMost(hMax) * width + x
                    val remIdx = (y - radius).coerceAtLeast(0) * width + x
                    val addC = tmp[addIdx]
                    val remC = tmp[remIdx]
                    sr += ((addC ushr 16) and 0xFF) - ((remC ushr 16) and 0xFF)
                    sg += ((addC ushr 8) and 0xFF) - ((remC ushr 8) and 0xFF)
                    sb += (addC and 0xFF) - (remC and 0xFF)
                }
            }
        }
    }

    @JvmStatic
    fun createBlurredBitmap(
        src: Bitmap,
        radiusDp: Float,
        viewW: Int,
        viewH: Int,
        density: Float
    ): Bitmap? {
        if (src.isRecycled || src.width <= 0 || src.height <= 0 || viewW <= 0 || viewH <= 0 || !radiusDp.isFinite() || radiusDp <= 0.1f) {
            return null
        }
        val targetMax = when {
            radiusDp <= 6f -> 480
            radiusDp <= 16f -> 360
            else -> 280
        }
        val srcMax = maxOf(src.width, src.height)
        val scale = if (srcMax > targetMax) targetMax.toFloat() / srcMax.toFloat() else 1f
        val smallW = Math.max(1, Math.round(src.width * scale))
        val smallH = Math.max(1, Math.round(src.height * scale))

        val scaled = Bitmap.createScaledBitmap(src, smallW, smallH, true)
        val work = if (scaled.config == Bitmap.Config.ARGB_8888 && scaled.isMutable) {
            scaled
        } else {
            val copy = scaled.copy(Bitmap.Config.ARGB_8888, true)
            if (scaled !== src) scaled.recycle()
            copy ?: return null
        }

        val cropScale = maxOf(viewW.toFloat() / smallW.toFloat(), viewH.toFloat() / smallH.toFloat())
            .coerceAtLeast(0.01f)
        val d = if (density.isFinite() && density > 0f) density else 1f
        val radiusPx = M3Blur.clampBlurRadiusPx(radiusDp * d)
        val boxRadius = Math.round(radiusPx / cropScale - 0.5f).coerceIn(1, 40)

        val buf = IntArray(smallW * smallH)
        work.getPixels(buf, 0, smallW, 0, 0, smallW, smallH)
        boxBlurArgb(buf, smallW, smallH, boxRadius, 3)
        work.setPixels(buf, 0, smallW, 0, 0, smallW, smallH)
        return work
    }

    private fun clearBitmapCache() {
        synchronized(bitmapLock) {
            cachedKey = null
            cachedBitmap = null
        }
    }

    private fun bumpRevision(c: Context) {
        runCatching {
            val sp = c.getSharedPreferences(SP, Context.MODE_PRIVATE)
            val next = sp.getInt(KEY_REV, 0) + 1
            sp.edit().putInt(KEY_REV, next).commit()
        }
    }

    private fun targetMaxDimensionPx(c: Context): Int {
        val dm = runCatching { c.resources?.displayMetrics }.getOrNull() ?: return 1920
        val longEdge = maxOf(dm.widthPixels, dm.heightPixels)
        return longEdge.coerceIn(1080, 2400)
    }

    private fun decodeDownsampledBitmap(file: File, maxDim: Int): Bitmap? {
        if (!file.isFile || file.length() <= 0L) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val rawW = bounds.outWidth
        val rawH = bounds.outHeight
        if (rawW <= 0 || rawH <= 0) return null

        var sample = 1
        while (maxOf(rawW / sample, rawH / sample) > maxDim * 2) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        val exifOriented = applyExifOrientation(file.absolutePath, decoded)
        val curMax = maxOf(exifOriented.width, exifOriented.height)
        if (curMax <= maxDim) return exifOriented
        val ratio = maxDim.toFloat() / curMax.toFloat()
        val dstW = Math.max(1, Math.round(exifOriented.width * ratio))
        val dstH = Math.max(1, Math.round(exifOriented.height * ratio))
        val scaled = Bitmap.createScaledBitmap(exifOriented, dstW, dstH, true)
        if (scaled !== exifOriented) exifOriented.recycle()
        return scaled
    }

    private fun applyExifOrientation(path: String, bmp: Bitmap): Bitmap {
        val ori = runCatching {
            ExifInterface(path).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val m = Matrix()
        when (ori) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.preScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                m.postRotate(90f)
                m.preScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                m.postRotate(270f)
                m.preScale(-1f, 1f)
            }
            else -> return bmp
        }
        val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        if (rotated !== bmp) bmp.recycle()
        return rotated
    }

    private fun scaleBitmapToMax(src: Bitmap, maxDim: Int): Bitmap {
        val curMax = maxOf(src.width, src.height)
        if (curMax <= 0) return src
        if (curMax <= maxDim && src.config == Bitmap.Config.ARGB_8888) return src
        val ratio = if (curMax > maxDim) maxDim.toFloat() / curMax.toFloat() else 1f
        val dstW = Math.max(1, Math.round(src.width * ratio))
        val dstH = Math.max(1, Math.round(src.height * ratio))
        return Bitmap.createScaledBitmap(src, dstW, dstH, true)
    }

    private fun saveBitmapAtomically(bmp: Bitmap, tmpNew: File, target: File): Boolean {
        FileOutputStream(tmpNew).use { out ->
            if (!bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)) return false
            out.flush()
        }
        if (target.exists()) target.delete()
        return tmpNew.renameTo(target)
    }

    /** 将相册 URI 下采样压缩到私有目录并切换为自定义背景模式（失败不修改当前模式）。 */
    @JvmStatic
    fun importCustomImage(c: Context, uri: Uri): Boolean {
        val appCtx = c.applicationContext ?: c
        val dir = runCatching { appCtx.filesDir }.getOrNull() ?: return false
        val tmpIn = File(dir, FILE_CUSTOM_TMP)
        val tmpNew = File(dir, FILE_CUSTOM_NEW)
        val dst = File(dir, FILE_CUSTOM)
        try {
            appCtx.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tmpIn).use { out -> input.copyTo(out) }
            } ?: return false
            val bmp = decodeDownsampledBitmap(tmpIn, targetMaxDimensionPx(appCtx)) ?: return false
            try {
                if (!saveBitmapAtomically(bmp, tmpNew, dst)) return false
            } finally {
                bmp.recycle()
            }
            clearBitmapCache()
            bumpRevision(appCtx)
            setMode(appCtx, MODE_CUSTOM)
            return true
        } catch (_: Throwable) {
            return false
        } finally {
            runCatching { tmpIn.delete() }
            runCatching { tmpNew.delete() }
        }
    }

    /**
     * 后台尝试同步系统静态壁纸快照（免权先试 WallpaperManager，有 root 时兜底读取系统壁纸文件）。
     * 若当前系统为动态壁纸或无读取权限，则安全跳过，由实时窗口壁纸路径接管显示。
     */
    @JvmStatic
    fun refreshSystemWallpaperAsync(
        c: Context,
        allowRootProbe: Boolean,
        onUpdated: (() -> Unit)? = null
    ) {
        val appCtx = c.applicationContext ?: c
        if (onUpdated != null) {
            pendingWpCallbacks.add(onUpdated)
        }
        if (!wpRefreshing.compareAndSet(false, true)) return
        Thread {
            var changed = false
            try {
                val wm = runCatching { WallpaperManager.getInstance(appCtx) }.getOrNull()
                val dir = runCatching { appCtx.filesDir }.getOrNull()
                if (wm == null || dir == null) return@Thread

                val cacheFile = File(dir, FILE_WP_CACHE)
                if (wm.wallpaperInfo != null) {
                    if (cacheFile.exists()) {
                        cacheFile.delete()
                        clearBitmapCache()
                        bumpRevision(appCtx)
                        changed = true
                    }
                    return@Thread
                }

                val sp = appCtx.getSharedPreferences(SP, Context.MODE_PRIVATE)
                val wpId = runCatching { wm.getWallpaperId(WallpaperManager.FLAG_SYSTEM) }.getOrDefault(0)
                if (wpId != 0 && cacheFile.isFile && cacheFile.length() > 0L &&
                    sp.getInt(KEY_WP_ID, Int.MIN_VALUE) == wpId
                ) {
                    return@Thread
                }

                val maxDim = targetMaxDimensionPx(appCtx)
                var fetched: Bitmap? = null
                var ownsFetched = false

                // 路径 1：系统允许免权读取 WallpaperManager.drawable / peekDrawable
                val direct = runCatching {
                    (wm.drawable as? BitmapDrawable)?.bitmap
                        ?: (wm.peekDrawable() as? BitmapDrawable)?.bitmap
                }.getOrNull()
                if (direct != null && !direct.isRecycled) {
                    fetched = scaleBitmapToMax(direct, maxDim)
                    ownsFetched = fetched !== direct
                }

                // 路径 2：尝试已有 root（或用户主动选择时探测 root）快照系统当前用户壁纸文件
                val tmpWp = File(dir, FILE_WP_TMP)
                if (fetched == null && !tmpWp.absolutePath.contains('\'')) {
                    if (allowRootProbe) RootShell.retryNow()
                    val hasRoot = if (allowRootProbe) RootShell.isAvailable() else RootShell.binary() != null
                    if (hasRoot) {
                        val myUid = Process.myUid()
                        val userId = myUid / 100000
                        val p = tmpWp.absolutePath
                        val cmd = "for s in /data/system/users/$userId/wallpaper " +
                            "/data/system/users/$userId/wallpaper_orig; do " +
                            "if [ -s \"\$s\" ]; then cat \"\$s\" > '$p' && chown $myUid:$myUid '$p' " +
                            "&& chmod 600 '$p' && (restorecon '$p' 2>/dev/null || true) && exit 0; fi; done; exit 1"
                        if (RootShell.execExit(cmd) == 0 && tmpWp.isFile && tmpWp.length() > 0L) {
                            fetched = decodeDownsampledBitmap(tmpWp, maxDim)
                            ownsFetched = fetched != null
                        }
                    }
                }
                runCatching { tmpWp.delete() }

                if (fetched != null) {
                    val tmpNew = File(dir, FILE_WP_NEW)
                    try {
                        if (saveBitmapAtomically(fetched, tmpNew, cacheFile)) {
                            sp.edit().putInt(KEY_WP_ID, wpId).commit()
                            clearBitmapCache()
                            bumpRevision(appCtx)
                            changed = true
                        }
                    } finally {
                        runCatching { tmpNew.delete() }
                        if (ownsFetched) runCatching { fetched.recycle() }
                    }
                }
            } catch (_: Throwable) {
                // 动态壁纸或受限设备静默退回 FLAG_SHOW_WALLPAPER 实时显示
            } finally {
                val cbs = ArrayList(pendingWpCallbacks)
                pendingWpCallbacks.clear()
                wpRefreshing.set(false)
                if (changed && cbs.isNotEmpty()) {
                    uiHandler.post { cbs.forEach { it() } }
                }
            }
        }.apply {
            isDaemon = true
            name = "MoonEar-WallpaperSync"
        }.start()
    }

    @JvmStatic
    fun loadActiveBitmap(c: Context): Bitmap? {
        val m = effectiveMode(c)
        val fileName = when (m) {
            MODE_CUSTOM -> FILE_CUSTOM
            MODE_WALLPAPER -> if (hasCachedStaticWallpaper(c)) FILE_WP_CACHE else return null
            else -> return null
        }
        val key = "$m:${revision(c)}"
        synchronized(bitmapLock) {
            val cur = cachedBitmap
            if (cachedKey == key && cur != null && !cur.isRecycled) {
                return cur
            }
            val dir = runCatching { c.filesDir }.getOrNull() ?: return null
            val f = File(dir, fileName)
            if (!f.isFile || f.length() <= 0L) return null
            val bmp = runCatching {
                decodeDownsampledBitmap(f, targetMaxDimensionPx(c))
            }.getOrNull() ?: return null
            cachedKey = key
            cachedBitmap = bmp
            return bmp
        }
    }

    @JvmStatic
    fun prepareActivityTheme(act: Activity) {
        runCatching {
            if (usesLiveWallpaperWindow(act)) {
                act.setTheme(R.style.Theme_FxxkMoondrop_Wallpaper)
            }
        }
    }

    @JvmStatic
    fun applyWindowBackground(act: Activity, pal: ThemeUtil.Palette) {
        runCatching {
            val win = act.window ?: return
            if (usesLiveWallpaperWindow(act)) {
                win.setFormat(PixelFormat.TRANSLUCENT)
                win.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                win.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
                applyWindowBlurBehind(act)
                ensureCrossWindowBlurListener(act)
            } else {
                win.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
                win.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                val lp = win.attributes
                if (lp.blurBehindRadius != 0) {
                    lp.blurBehindRadius = 0
                    win.attributes = lp
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    runCatching { win.setBackgroundBlurRadius(0) }
                }
                win.setBackgroundDrawable(ColorDrawable(pal.surface))
            }
        }
    }

    private fun applyWindowBlurBehind(act: Activity) {
        val win = act.window ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val wm = runCatching { act.getSystemService(WindowManager::class.java) }.getOrNull()
        val sysBlurOn = wm?.isCrossWindowBlurEnabled == true
        val px = windowBlurBehindPx(bgBlurRadiusDp(act), act.resources.displayMetrics.density)
        val lp = win.attributes
        if (usesLiveWallpaperWindow(act) && sysBlurOn && px > 0) {
            win.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            if (lp.blurBehindRadius != px) {
                lp.blurBehindRadius = px
                win.attributes = lp
            }
            runCatching { win.setBackgroundBlurRadius(px) }
        } else {
            win.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            if (lp.blurBehindRadius != 0) {
                lp.blurBehindRadius = 0
                win.attributes = lp
            }
            runCatching { win.setBackgroundBlurRadius(0) }
        }
    }

    private fun ensureCrossWindowBlurListener(act: Activity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        runCatching {
            val decor = act.window?.decorView ?: return
            synchronized(blurListenerAttached) {
                if (blurListenerAttached[decor] == true) return
                blurListenerAttached[decor] = true
            }
            val wm = act.getSystemService(WindowManager::class.java)
            if (wm == null) {
                synchronized(blurListenerAttached) { blurListenerAttached.remove(decor) }
                return
            }
            val listener = Consumer<Boolean> {
                applyWindowBlurBehind(act)
            }
            decor.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    runCatching {
                        wm.addCrossWindowBlurEnabledListener(act.mainExecutor, listener)
                        applyWindowBlurBehind(act)
                    }
                }

                override fun onViewDetachedFromWindow(v: View) {
                    runCatching { wm.removeCrossWindowBlurEnabledListener(listener) }
                    synchronized(blurListenerAttached) { blurListenerAttached.remove(v) }
                    v.removeOnAttachStateChangeListener(this)
                }
            })
            if (decor.isAttachedToWindow) {
                wm.addCrossWindowBlurEnabledListener(act.mainExecutor, listener)
                applyWindowBlurBehind(act)
            }
        }
    }

    @JvmStatic
    fun attachToActivity(act: Activity, pal: ThemeUtil.Palette) {
        val content = act.findViewById<FrameLayout>(android.R.id.content) ?: return
        val existing = content.findViewById<View>(R.id.m3_app_bg_host)
        if (!isActive(act)) {
            if (existing != null) content.removeView(existing)
            return
        }
        val bgView = (existing as? AppBackgroundView) ?: AppBackgroundView(act).apply {
            id = R.id.m3_app_bg_host
            content.addView(this, 0, FrameLayout.LayoutParams(-1, -1))
        }
        val bmp = loadActiveBitmap(act)
        bgView.setBackgroundBitmap(bmp, scrimColor(act, pal), bgBlurRadiusDp(act))
        applyWindowBackground(act, pal)
    }

    /** 拖动主题页模糊滑块时实时刷新窗口/卡片/顶栏模糊效果，无需重建页面。 */
    @JvmStatic
    fun refreshLiveBlur(act: Activity, pal: ThemeUtil.Palette) {
        val content = act.findViewById<FrameLayout>(android.R.id.content)
        val bgView = content?.findViewById<AppBackgroundView>(R.id.m3_app_bg_host)
        bgView?.updateAppearance(scrimColor(act, pal), bgBlurRadiusDp(act))
        if (usesLiveWallpaperWindow(act)) {
            applyWindowBlurBehind(act)
        }
        val decor = act.window?.decorView
        if (decor != null) {
            refreshBlurTree(decor, pal)
        }
    }

    private fun refreshBlurTree(view: View, pal: ThemeUtil.Palette) {
        if (view is BackdropBlurFrameLayout) {
            view.refreshFrostedLook(pal)
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val child = view.getChildAt(i) ?: continue
                refreshBlurTree(child, pal)
            }
        }
    }
}

/**
 * 承载全局背景图、可读性遮罩与共享模糊位图缓冲的轻量背景视图。
 * 卡片与背景使用预模糊位图缓存直接绘制，滚动与滑块调节时零闪烁、零渲染依赖问题。
 */
class AppBackgroundView(context: Context) : View(context) {

    private var bitmap: Bitmap? = null
    private var scrimColor: Int = 0
    private var bgBlurDp: Int = AppBackground.bgBlurRadiusDp(context)

    private val drawMatrix = Matrix()
    private var lastMatrixW = -1
    private var lastMatrixH = -1
    private var lastMatrixBmpW = -1
    private var lastMatrixBmpH = -1

    private var bgBlurredBitmap: Bitmap? = null
    private val bgBlurMatrix = Matrix()
    private var bgCacheBmpId = 0
    private var bgCacheW = -1
    private var bgCacheH = -1
    private var bgCacheRadiusDp = -1
    private var bgBlurDirty = true

    private var cardBlurredBitmap: Bitmap? = null
    private val cardBlurMatrix = Matrix()
    private var cardCacheBmpId = 0
    private var cardCacheW = -1
    private var cardCacheH = -1
    private var cardCacheRadiusDp = -1f
    private var cardBlurDirty = true

    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    fun hasBitmap(): Boolean = bitmap != null && bitmap?.isRecycled == false

    @JvmOverloads
    fun setBackgroundBitmap(
        bmp: Bitmap?,
        scrim: Int,
        newBgBlurDp: Int = AppBackground.bgBlurRadiusDp(context)
    ) {
        val clampedBgBlur = AppBackground.clampBgBlurRadiusDp(newBgBlurDp)
        val bmpChanged = bitmap !== bmp
        val blurChanged = bgBlurDp != clampedBgBlur
        val scrimChanged = scrimColor != scrim
        bitmap = bmp
        scrimColor = scrim
        bgBlurDp = clampedBgBlur
        if (bmpChanged) {
            lastMatrixW = -1
            bgBlurredBitmap = null
            cardBlurredBitmap = null
            bgBlurDirty = true
            cardBlurDirty = true
        } else if (blurChanged) {
            bgBlurDirty = true
            cardBlurDirty = true
        }
        if (bmpChanged || blurChanged || scrimChanged) {
            invalidate()
        }
    }

    fun updateAppearance(scrim: Int, newBgBlurDp: Int) {
        val clampedBgBlur = AppBackground.clampBgBlurRadiusDp(newBgBlurDp)
        val blurChanged = bgBlurDp != clampedBgBlur
        val scrimChanged = scrimColor != scrim
        scrimColor = scrim
        bgBlurDp = clampedBgBlur
        if (blurChanged) {
            bgBlurDirty = true
            cardBlurDirty = true
        }
        if (blurChanged || scrimChanged) {
            invalidate()
        }
    }

    fun setScrimOnly(scrim: Int) {
        if (scrimColor != scrim) {
            scrimColor = scrim
            invalidate()
        }
    }

    fun invalidateCardBlurCache() {
        cardBlurDirty = true
        invalidate()
    }

    fun invalidateBlurredCache() {
        bgBlurDirty = true
        cardBlurDirty = true
        invalidate()
    }

    private fun computeCenterCropMatrix(dst: Matrix, vw: Int, vh: Int, bw: Int, bh: Int) {
        if (bw <= 0 || bh <= 0 || vw <= 0 || vh <= 0) return
        val scale = maxOf(vw.toFloat() / bw.toFloat(), vh.toFloat() / bh.toFloat())
        val dx = (vw - bw * scale) * 0.5f
        val dy = (vh - bh * scale) * 0.5f
        dst.reset()
        dst.setScale(scale, scale)
        dst.postTranslate(dx, dy)
    }

    private fun updateMatrixIfNeeded(vw: Int, vh: Int, bmp: Bitmap) {
        val bw = bmp.width
        val bh = bmp.height
        if (bw <= 0 || bh <= 0 || vw <= 0 || vh <= 0) return
        if (lastMatrixW == vw && lastMatrixH == vh && lastMatrixBmpW == bw && lastMatrixBmpH == bh) return
        computeCenterCropMatrix(drawMatrix, vw, vh, bw, bh)
        lastMatrixW = vw
        lastMatrixH = vh
        lastMatrixBmpW = bw
        lastMatrixBmpH = bh
    }

    private fun ensureBgBlurredBitmap(bmp: Bitmap): Bitmap? {
        if (bgBlurDp <= 0 || width <= 0 || height <= 0) return null
        val bmpId = System.identityHashCode(bmp)
        val cur = bgBlurredBitmap
        if (!bgBlurDirty && cur != null && !cur.isRecycled &&
            bgCacheBmpId == bmpId && bgCacheW == width && bgCacheH == height &&
            bgCacheRadiusDp == bgBlurDp
        ) {
            return cur
        }
        val blurred = AppBackground.createBlurredBitmap(
            bmp, bgBlurDp.toFloat(), width, height, resources.displayMetrics.density
        )
        if (blurred != null) {
            computeCenterCropMatrix(bgBlurMatrix, width, height, blurred.width, blurred.height)
            bgBlurredBitmap = blurred
            bgCacheBmpId = bmpId
            bgCacheW = width
            bgCacheH = height
            bgCacheRadiusDp = bgBlurDp
            bgBlurDirty = false
        }
        return bgBlurredBitmap
    }

    private fun ensureCardBlurredBitmap(bmp: Bitmap, effCardDp: Float): Bitmap? {
        if (effCardDp <= 0.1f || width <= 0 || height <= 0) return null
        val bmpId = System.identityHashCode(bmp)
        val cur = cardBlurredBitmap
        if (!cardBlurDirty && cur != null && !cur.isRecycled &&
            cardCacheBmpId == bmpId && cardCacheW == width && cardCacheH == height &&
            Math.abs(cardCacheRadiusDp - effCardDp) <= 0.1f
        ) {
            return cur
        }
        val blurred = AppBackground.createBlurredBitmap(
            bmp, effCardDp, width, height, resources.displayMetrics.density
        )
        if (blurred != null) {
            computeCenterCropMatrix(cardBlurMatrix, width, height, blurred.width, blurred.height)
            cardBlurredBitmap = blurred
            cardCacheBmpId = bmpId
            cardCacheW = width
            cardCacheH = height
            cardCacheRadiusDp = effCardDp
            cardBlurDirty = false
        }
        return cardBlurredBitmap
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        lastMatrixW = -1
        bgBlurDirty = true
        cardBlurDirty = true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        val bmp = bitmap
        if (bmp != null && !bmp.isRecycled) {
            val blurredBg = if (bgBlurDp > 0) ensureBgBlurredBitmap(bmp) else null
            if (blurredBg != null && !blurredBg.isRecycled) {
                canvas.drawBitmap(blurredBg, bgBlurMatrix, bitmapPaint)
            } else {
                updateMatrixIfNeeded(width, height, bmp)
                canvas.drawBitmap(bmp, drawMatrix, bitmapPaint)
            }
        }
        if ((scrimColor ushr 24) != 0) {
            scrimPaint.color = scrimColor
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrimPaint)
        }
    }

    fun drawBlurredTo(canvas: Canvas) {
        val bmp = bitmap ?: return
        if (bmp.isRecycled || width <= 0 || height <= 0) return
        val effCardDp = AppBackground.effectiveCardBlurDp(
            M3Blur.roleBlurRadiusDp(context, M3Blur.SurfaceRole.CARD),
            bgBlurDp
        )
        val blurred = ensureCardBlurredBitmap(bmp, effCardDp)
        if (blurred != null && !blurred.isRecycled) {
            canvas.drawBitmap(blurred, cardBlurMatrix, bitmapPaint)
        } else {
            updateMatrixIfNeeded(width, height, bmp)
            canvas.drawBitmap(bmp, drawMatrix, bitmapPaint)
        }
        if ((scrimColor ushr 24) != 0) {
            scrimPaint.color = scrimColor
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrimPaint)
        }
    }
}
