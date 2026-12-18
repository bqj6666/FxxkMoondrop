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
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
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
    fun scrimAlpha(dark: Boolean, contrastLevel: Double): Int {
        val base = if (dark) 102 else 84
        val boost = when {
            !contrastLevel.isFinite() -> 0
            contrastLevel >= 0.5 -> 36
            contrastLevel >= 0.25 -> 18
            else -> 0
        }
        return (base + boost).coerceIn(0, 165)
    }

    @JvmStatic
    fun scrimColor(surfaceColor: Int, dark: Boolean, contrastLevel: Double): Int =
        (surfaceColor and 0x00FFFFFF) or (scrimAlpha(dark, contrastLevel) shl 24)

    @JvmStatic
    fun windowBlurBehindPx(blurRadiusDp: Int, density: Float): Int {
        if (!density.isFinite() || density <= 0f) return 0
        val clampedDp = M3Blur.clampBlurRadiusDp(blurRadiusDp)
        return Math.round(M3Blur.clampBlurRadiusPx(clampedDp * 0.75f * density))
    }

    @JvmStatic
    fun usesLiveWallpaperWindow(c: Context): Boolean =
        effectiveMode(c) == MODE_WALLPAPER && !hasCachedStaticWallpaper(c)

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

                // 路径 1：系统允许免权读取 WallpaperManager.drawable（部分系统/已授权环境）
                val direct = runCatching { (wm.drawable as? BitmapDrawable)?.bitmap }.getOrNull()
                if (direct != null && !direct.isRecycled) {
                    fetched = scaleBitmapToMax(direct, maxDim)
                    ownsFetched = fetched !== direct
                }

                // 路径 2：尝试已有 root（或用户主动选择时探测 root）快照系统当前用户壁纸文件
                val tmpWp = File(dir, FILE_WP_TMP)
                if (fetched == null && !tmpWp.absolutePath.contains('\'')) {
                    val hasRoot = if (allowRootProbe) RootShell.isAvailable() else RootShell.binary() != null
                    if (hasRoot) {
                        val myUid = Process.myUid()
                        val userId = myUid / 100000
                        val p = tmpWp.absolutePath
                        val cmd = "for s in /data/system/users/$userId/wallpaper " +
                            "/data/system/users/$userId/wallpaper_orig; do " +
                            "if [ -f \"\$s\" ]; then cp \"\$s\" '$p' && chown $myUid:$myUid '$p' " +
                            "&& chmod 600 '$p' && exit 0; fi; done; exit 1"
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
                applyWindowBlurBehind(act, M3Blur.isEnabled(act))
                ensureCrossWindowBlurListener(act)
            } else {
                win.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
                win.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                val lp = win.attributes
                if (lp.blurBehindRadius != 0) {
                    lp.blurBehindRadius = 0
                    win.attributes = lp
                }
                win.setBackgroundDrawable(ColorDrawable(pal.surface))
            }
        }
    }

    private fun applyWindowBlurBehind(act: Activity, appBlurEnabled: Boolean) {
        val win = act.window ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val wm = runCatching { act.getSystemService(WindowManager::class.java) }.getOrNull()
        val sysBlurOn = wm?.isCrossWindowBlurEnabled == true
        val lp = win.attributes
        if (appBlurEnabled && sysBlurOn && usesLiveWallpaperWindow(act)) {
            win.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            val px = windowBlurBehindPx(M3Blur.blurRadiusDp(act), act.resources.displayMetrics.density)
            if (lp.blurBehindRadius != px) {
                lp.blurBehindRadius = px
                win.attributes = lp
            }
        } else {
            win.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            if (lp.blurBehindRadius != 0) {
                lp.blurBehindRadius = 0
                win.attributes = lp
            }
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
            val listener = Consumer<Boolean> { enabled ->
                applyWindowBlurBehind(act, M3Blur.isEnabled(act) && enabled)
            }
            decor.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    runCatching {
                        wm.addCrossWindowBlurEnabledListener(act.mainExecutor, listener)
                        applyWindowBlurBehind(act, M3Blur.isEnabled(act) && wm.isCrossWindowBlurEnabled)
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
                applyWindowBlurBehind(act, M3Blur.isEnabled(act) && wm.isCrossWindowBlurEnabled)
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
        val contrast = ThemeUtil.contrastLevel(act)
        bgView.setBackgroundBitmap(bmp, scrimColor(pal.surface, pal.dark, contrast))
        applyWindowBackground(act, pal)
    }

    /** 拖动主题页模糊滑块时实时刷新窗口/卡片/顶栏模糊效果，无需重建页面。 */
    @JvmStatic
    fun refreshLiveBlur(act: Activity, pal: ThemeUtil.Palette) {
        val content = act.findViewById<FrameLayout>(android.R.id.content)
        val bgView = content?.findViewById<AppBackgroundView>(R.id.m3_app_bg_host)
        bgView?.setScrimOnly(scrimColor(pal.surface, pal.dark, ThemeUtil.contrastLevel(act)))
        bgView?.invalidateBlurredCache()
        if (usesLiveWallpaperWindow(act)) {
            applyWindowBlurBehind(act, M3Blur.isEnabled(act))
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
 * 承载全局背景图、可读性遮罩与共享 GPU 模糊缓冲的轻量背景视图。
 * 所有启用共享模糊的卡片均直接裁剪绘制同一份 RenderNode 缓存，滚动时保持 120fps 零额外模糊开销。
 */
class AppBackgroundView(context: Context) : View(context) {

    private var bitmap: Bitmap? = null
    private var scrimColor: Int = 0

    private val drawMatrix = Matrix()
    private var lastMatrixW = -1
    private var lastMatrixH = -1
    private var lastMatrixBmpW = -1
    private var lastMatrixBmpH = -1

    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private val blurredNode = RenderNode("M3AppBgBlur")
    private var lastScaledRadius = -1f
    private var lastNodeW = -1
    private var lastNodeH = -1
    private var lastBlurScrim = 0
    private var lastBlurBmpId = 0
    private var blurDirty = true

    fun hasBitmap(): Boolean = bitmap != null && bitmap?.isRecycled == false

    fun setBackgroundBitmap(bmp: Bitmap?, scrim: Int) {
        val changed = bitmap !== bmp || scrimColor != scrim
        bitmap = bmp
        scrimColor = scrim
        lastMatrixW = -1
        if (changed) {
            invalidateBlurredCache()
        }
    }

    fun setScrimOnly(scrim: Int) {
        if (scrimColor != scrim) {
            scrimColor = scrim
            invalidateBlurredCache()
        }
    }

    fun invalidateBlurredCache() {
        blurDirty = true
        invalidate()
    }

    private fun updateMatrixIfNeeded(vw: Int, vh: Int, bmp: Bitmap) {
        val bw = bmp.width
        val bh = bmp.height
        if (bw <= 0 || bh <= 0 || vw <= 0 || vh <= 0) return
        if (lastMatrixW == vw && lastMatrixH == vh && lastMatrixBmpW == bw && lastMatrixBmpH == bh) return
        val scale = maxOf(vw.toFloat() / bw.toFloat(), vh.toFloat() / bh.toFloat())
        val dx = (vw - bw * scale) * 0.5f
        val dy = (vh - bh * scale) * 0.5f
        drawMatrix.reset()
        drawMatrix.setScale(scale, scale)
        drawMatrix.postTranslate(dx, dy)
        lastMatrixW = vw
        lastMatrixH = vh
        lastMatrixBmpW = bw
        lastMatrixBmpH = bh
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        lastMatrixW = -1
        blurDirty = true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        val bmp = bitmap
        if (bmp != null && !bmp.isRecycled) {
            updateMatrixIfNeeded(width, height, bmp)
            canvas.drawBitmap(bmp, drawMatrix, bitmapPaint)
        }
        if ((scrimColor ushr 24) != 0) {
            scrimPaint.color = scrimColor
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrimPaint)
        }
    }

    fun drawBlurredTo(canvas: Canvas) {
        val bmp = bitmap ?: return
        if (bmp.isRecycled || width <= 0 || height <= 0) return
        if (!canvas.isHardwareAccelerated || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val radiusDp = M3Blur.roleBlurRadiusDp(context, M3Blur.SurfaceRole.CARD)
        val radiusPx = M3Blur.clampBlurRadiusPx(radiusDp * resources.displayMetrics.density)
        val scaledRadius = (radiusPx / BLUR_DOWNSCALE).coerceAtLeast(0.5f)
        if (Math.abs(scaledRadius - lastScaledRadius) > 0.05f) {
            blurredNode.setRenderEffect(
                RenderEffect.createBlurEffect(scaledRadius, scaledRadius, Shader.TileMode.CLAMP)
            )
            lastScaledRadius = scaledRadius
            blurDirty = true
        }
        val bmpId = System.identityHashCode(bmp)
        if (blurDirty || lastNodeW != width || lastNodeH != height ||
            lastBlurScrim != scrimColor || lastBlurBmpId != bmpId
        ) {
            val nw = Math.max(1, Math.ceil(width / BLUR_DOWNSCALE.toDouble()).toInt())
            val nh = Math.max(1, Math.ceil(height / BLUR_DOWNSCALE.toDouble()).toInt())
            blurredNode.setPosition(0, 0, nw, nh)
            val rec = blurredNode.beginRecording(nw, nh)
            try {
                updateMatrixIfNeeded(width, height, bmp)
                rec.scale(1f / BLUR_DOWNSCALE, 1f / BLUR_DOWNSCALE)
                rec.drawBitmap(bmp, drawMatrix, bitmapPaint)
                if ((scrimColor ushr 24) != 0) {
                    scrimPaint.color = scrimColor
                    rec.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrimPaint)
                }
            } finally {
                blurredNode.endRecording()
            }
            lastNodeW = width
            lastNodeH = height
            lastBlurScrim = scrimColor
            lastBlurBmpId = bmpId
            blurDirty = false
        }
        val save = canvas.save()
        canvas.scale(BLUR_DOWNSCALE, BLUR_DOWNSCALE)
        canvas.drawRenderNode(blurredNode)
        canvas.restoreToCount(save)
    }

    companion object {
        private const val BLUR_DOWNSCALE = 3f
    }
}
