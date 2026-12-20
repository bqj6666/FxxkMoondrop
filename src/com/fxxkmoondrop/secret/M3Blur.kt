package com.fxxkmoondrop.secret

import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ListView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.shape.MaterialShapeDrawable
import java.lang.ref.WeakReference
import java.util.function.Consumer

/**
 * Material 3 Expressive 高斯模糊支持：
 *  - 实时窗口内背景模糊容器 [BackdropBlurFrameLayout]（GPU RenderNode + RenderEffect，零额外依赖）
 *  - 共享全局背景缓存模糊模式（选项卡片在自定义背景 / 静态壁纸上零额外功耗实时毛玻璃）
 *  - 跨窗口模糊与透明调节 [applyDialogBlur] / [applyAlertDialogBlur]
 *  - 纯色与透明度规范计算（纯 JVM 可测，含可调透明度 / 模糊强度 / AMOLED / 高对比度回退）
 */
object M3Blur {
    const val PREF_KEY = "ui_blur"
    const val PREF_TRANSPARENCY = "ui_blur_transparency"
    const val PREF_RADIUS_DP = "ui_blur_radius"

    const val MIN_TRANSPARENCY = 15
    const val DEFAULT_TRANSPARENCY = 50
    const val MAX_TRANSPARENCY = 80

    const val MIN_RADIUS_DP = 8
    const val DEFAULT_RADIUS_DP = 22
    const val MAX_RADIUS_DP = 36

    enum class SurfaceRole {
        CARD,
        TOP_BAR,
        FLOATING_NAV,
        MENU,
        DRAWER,
        DIALOG
    }

    const val MAX_BLUR_RADIUS_PX = 150f
    const val CARD_BLUR_DP = 22f
    const val TOP_BAR_BLUR_DP = 18f
    const val FLOATING_NAV_BLUR_DP = 22f
    const val MENU_BLUR_DP = 18f
    const val DRAWER_BLUR_DP = 24f
    const val DIALOG_BLUR_BEHIND_DP = 20f

    @JvmStatic
    fun isEnabled(c: Context): Boolean = runCatching {
        c.getSharedPreferences("cfg", Context.MODE_PRIVATE).getBoolean(PREF_KEY, true)
    }.getOrDefault(true)

    @JvmStatic
    fun setEnabled(c: Context, enabled: Boolean) {
        runCatching {
            c.getSharedPreferences("cfg", Context.MODE_PRIVATE)
                .edit()
                .putBoolean(PREF_KEY, enabled)
                .commit()
        }
    }

    @JvmStatic
    fun clampTransparency(percent: Int): Int =
        percent.coerceIn(MIN_TRANSPARENCY, MAX_TRANSPARENCY)

    @JvmStatic
    fun transparencyPercent(c: Context): Int = runCatching {
        clampTransparency(
            c.getSharedPreferences("cfg", Context.MODE_PRIVATE)
                .getInt(PREF_TRANSPARENCY, DEFAULT_TRANSPARENCY)
        )
    }.getOrDefault(DEFAULT_TRANSPARENCY)

    @JvmStatic
    fun setTransparencyPercent(c: Context, percent: Int) {
        runCatching {
            c.getSharedPreferences("cfg", Context.MODE_PRIVATE)
                .edit()
                .putInt(PREF_TRANSPARENCY, clampTransparency(percent))
                .commit()
        }
    }

    @JvmStatic
    fun clampBlurRadiusDp(dp: Int): Int = dp.coerceIn(MIN_RADIUS_DP, MAX_RADIUS_DP)

    @JvmStatic
    fun blurRadiusDp(c: Context): Int = runCatching {
        clampBlurRadiusDp(
            c.getSharedPreferences("cfg", Context.MODE_PRIVATE)
                .getInt(PREF_RADIUS_DP, DEFAULT_RADIUS_DP)
        )
    }.getOrDefault(DEFAULT_RADIUS_DP)

    @JvmStatic
    fun setBlurRadiusDp(c: Context, dp: Int) {
        runCatching {
            c.getSharedPreferences("cfg", Context.MODE_PRIVATE)
                .edit()
                .putInt(PREF_RADIUS_DP, clampBlurRadiusDp(dp))
                .commit()
        }
    }

    @JvmStatic
    fun roleBlurRadiusDp(baseRadiusDp: Int, role: SurfaceRole): Float {
        val base = clampBlurRadiusDp(baseRadiusDp).toFloat()
        val factor = when (role) {
            SurfaceRole.CARD -> 1.0f
            SurfaceRole.FLOATING_NAV -> 1.0f
            SurfaceRole.TOP_BAR -> 0.85f
            SurfaceRole.MENU -> 0.85f
            SurfaceRole.DRAWER -> 1.1f
            SurfaceRole.DIALOG -> 0.95f
        }
        return base * factor
    }

    @JvmStatic
    fun roleBlurRadiusDp(c: Context, role: SurfaceRole): Float =
        roleBlurRadiusDp(blurRadiusDp(c), role)

    @JvmStatic
    fun clampBlurRadiusPx(radiusPx: Float): Float {
        if (!radiusPx.isFinite()) return 0f
        return radiusPx.coerceIn(0f, MAX_BLUR_RADIUS_PX)
    }

    @JvmStatic
    @JvmOverloads
    fun frostedAlpha(
        role: SurfaceRole,
        dark: Boolean,
        amoledOn: Boolean,
        contrastLevel: Double,
        transparencyPercent: Int = DEFAULT_TRANSPARENCY
    ): Int {
        val t = clampTransparency(transparencyPercent)
        val baseOpaque = (100 - t) / 100f
        val roleOffset = when (role) {
            SurfaceRole.CARD -> if (dark) 4 else 0
            SurfaceRole.FLOATING_NAV -> if (dark) 8 else 6
            SurfaceRole.TOP_BAR -> if (dark) 14 else 12
            SurfaceRole.MENU -> if (dark) 30 else 28
            SurfaceRole.DRAWER -> if (dark) 36 else 34
            SurfaceRole.DIALOG -> if (dark) 44 else 42
        }
        val amoledBoost = if (amoledOn) 18 else 0
        val contrastBoost = when {
            !contrastLevel.isFinite() -> 0
            contrastLevel >= 0.5 -> 22
            contrastLevel >= 0.25 -> 12
            else -> 0
        }
        return Math.round(baseOpaque * 255f + roleOffset + amoledBoost + contrastBoost)
            .coerceIn(45, 245)
    }

    @JvmStatic
    fun frostedAlpha(c: Context, role: SurfaceRole, pal: ThemeUtil.Palette): Int =
        frostedAlpha(
            role = role,
            dark = pal.dark,
            amoledOn = pal.amoledOn,
            contrastLevel = ThemeUtil.contrastLevel(c),
            transparencyPercent = transparencyPercent(c)
        )

    /** 自定义背景模式下但高斯模糊关闭时的卡片半透明兜底 alpha，避免纯实色挡死整张背景。 */
    @JvmStatic
    fun cardFallbackAlpha(dark: Boolean, contrastLevel: Double): Int {
        val base = if (dark) 220 else 216
        val boost = when {
            !contrastLevel.isFinite() -> 0
            contrastLevel >= 0.5 -> 18
            contrastLevel >= 0.25 -> 10
            else -> 0
        }
        return (base + boost).coerceIn(180, 245)
    }

    @JvmStatic
    @JvmOverloads
    fun resolveTintColor(
        baseColor: Int,
        role: SurfaceRole,
        dark: Boolean,
        amoledOn: Boolean,
        contrastLevel: Double,
        blurred: Boolean,
        transparencyPercent: Int = DEFAULT_TRANSPARENCY
    ): Int {
        val a = if (!blurred) 255 else frostedAlpha(role, dark, amoledOn, contrastLevel, transparencyPercent)
        return (baseColor and 0x00FFFFFF) or (a shl 24)
    }

    @JvmStatic
    @JvmOverloads
    fun resolveTintColorWithMinAlpha(
        baseColor: Int,
        role: SurfaceRole,
        dark: Boolean,
        amoledOn: Boolean,
        contrastLevel: Double,
        blurred: Boolean,
        transparencyPercent: Int = DEFAULT_TRANSPARENCY,
        minAlpha: Int = 0
    ): Int {
        val raw = if (!blurred) 255 else frostedAlpha(role, dark, amoledOn, contrastLevel, transparencyPercent)
        val a = maxOf(raw, minAlpha.coerceIn(0, 255))
        return (baseColor and 0x00FFFFFF) or (a shl 24)
    }

    @JvmStatic
    fun resolveTintColor(
        c: Context,
        baseColor: Int,
        role: SurfaceRole,
        pal: ThemeUtil.Palette,
        blurred: Boolean
    ): Int = resolveTintColor(
        baseColor = baseColor,
        role = role,
        dark = pal.dark,
        amoledOn = pal.amoledOn,
        contrastLevel = ThemeUtil.contrastLevel(c),
        blurred = blurred,
        transparencyPercent = transparencyPercent(c)
    )

    @JvmStatic
    fun headerBlurFraction(scrollT: Float): Float {
        if (!scrollT.isFinite()) return 0f
        return ((scrollT - 0.04f) / 0.56f).coerceIn(0f, 1f)
    }

    @JvmStatic
    @JvmOverloads
    fun blendHeaderFill(
        surfaceColor: Int,
        scrolledColor: Int,
        scrollT: Float,
        blurred: Boolean,
        frostedAlpha: Int,
        transparentAtTop: Boolean = false
    ): Int {
        if (!scrollT.isFinite() || scrollT <= 0f) {
            return if (transparentAtTop) {
                surfaceColor and 0x00FFFFFF
            } else {
                (surfaceColor and 0x00FFFFFF) or (0xFF shl 24)
            }
        }
        val t = scrollT.coerceIn(0f, 1f)
        val r0 = (surfaceColor ushr 16) and 0xFF
        val g0 = (surfaceColor ushr 8) and 0xFF
        val b0 = surfaceColor and 0xFF
        val r1 = (scrolledColor ushr 16) and 0xFF
        val g1 = (scrolledColor ushr 8) and 0xFF
        val b1 = scrolledColor and 0xFF
        val r = Math.round(r0 + (r1 - r0) * t).coerceIn(0, 255)
        val g = Math.round(g0 + (g1 - g0) * t).coerceIn(0, 255)
        val b = Math.round(b0 + (b1 - b0) * t).coerceIn(0, 255)
        val frac = headerBlurFraction(t)
        val a = if (transparentAtTop) {
            val targetAlpha = if (blurred) frostedAlpha.coerceIn(0, 255) else 235
            Math.round(targetAlpha * frac).coerceIn(0, 255)
        } else if (!blurred) {
            255
        } else {
            val targetAlpha = frostedAlpha.coerceIn(0, 255)
            Math.round(255f + (targetAlpha - 255f) * frac).coerceIn(0, 255)
        }
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    @JvmStatic
    fun dialogDimAmount(blurred: Boolean, dark: Boolean): Float =
        if (!blurred) 0.50f else if (dark) 0.34f else 0.28f

    @JvmStatic
    fun borderColor(pal: ThemeUtil.Palette, blurred: Boolean): Int {
        if (!blurred) return pal.cardStroke
        val alpha = when {
            pal.amoledOn -> 0xA6000000.toInt()
            pal.dark -> 0x8C000000.toInt()
            else -> 0x80000000.toInt()
        }
        return (pal.cardStroke and 0x00FFFFFF) or alpha
    }

    @JvmStatic
    fun dividerColor(pal: ThemeUtil.Palette, fraction: Float): Int {
        val f = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 0f
        val maxAlpha = if (pal.dark) 0x59 else 0x47
        val a = Math.round(maxAlpha * f).coerceIn(0, 255)
        return (pal.cardStroke and 0x00FFFFFF) or (a shl 24)
    }

    @JvmStatic
    fun applyDialogBlur(
        dlg: Dialog,
        card: MaterialCardView?,
        pal: ThemeUtil.Palette,
        opaqueCardColor: Int
    ) {
        val ctx = dlg.context
        val wm = runCatching { ctx.getSystemService(WindowManager::class.java) }.getOrNull()

        fun apply(crossWindowEnabled: Boolean) {
            val win = dlg.window ?: return
            val active = isEnabled(ctx) && crossWindowEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            val lp = win.attributes
            if (active) {
                win.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                win.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                val radiusDp = roleBlurRadiusDp(ctx, SurfaceRole.DIALOG)
                lp.blurBehindRadius = Math.round(clampBlurRadiusPx(radiusDp * ctx.resources.displayMetrics.density))
                win.attributes = lp
                win.setDimAmount(dialogDimAmount(true, pal.dark))
                val contrast = ThemeUtil.contrastLevel(ctx)
                card?.setCardBackgroundColor(
                    resolveTintColor(
                        opaqueCardColor,
                        SurfaceRole.DIALOG,
                        pal.dark,
                        pal.amoledOn,
                        contrast,
                        blurred = true,
                        transparencyPercent = transparencyPercent(ctx)
                    )
                )
                card?.setStrokeColor(borderColor(pal, blurred = true))
            } else {
                win.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                lp.blurBehindRadius = 0
                win.attributes = lp
                win.setDimAmount(dialogDimAmount(false, pal.dark))
                card?.setCardBackgroundColor(opaqueCardColor)
                card?.setStrokeColor((pal.primary and 0x00FFFFFF) or 0x1F000000)
            }
        }

        val initial = runCatching {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && wm?.isCrossWindowBlurEnabled == true
        }.getOrDefault(false)
        apply(initial)

        val decor = dlg.window?.decorView ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && wm != null) {
            val listener = Consumer<Boolean> { enabled -> apply(enabled) }
            decor.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    runCatching {
                        wm.addCrossWindowBlurEnabledListener(ctx.mainExecutor, listener)
                        apply(wm.isCrossWindowBlurEnabled)
                    }
                }

                override fun onViewDetachedFromWindow(v: View) {
                    runCatching { wm.removeCrossWindowBlurEnabledListener(listener) }
                    v.removeOnAttachStateChangeListener(this)
                }
            })
        }
    }

    @JvmStatic
    fun applyAlertDialogBlur(dlg: AlertDialog, pal: ThemeUtil.Palette) {
        val ctx = dlg.context
        val wm = runCatching { ctx.getSystemService(WindowManager::class.java) }.getOrNull()
        val origInsetPad = Rect()
        runCatching { dlg.window?.decorView?.background?.getPadding(origInsetPad) }

        fun findIdByName(name: String): Int =
            ctx.resources.getIdentifier(name, "id", ctx.packageName)

        fun apply(crossWindowEnabled: Boolean) {
            val win = dlg.window ?: return
            val active = isEnabled(ctx) && crossWindowEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            val lp = win.attributes
            if (active) {
                win.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                win.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                val radiusDp = roleBlurRadiusDp(ctx, SurfaceRole.DIALOG)
                lp.blurBehindRadius = Math.round(clampBlurRadiusPx(radiusDp * ctx.resources.displayMetrics.density))
                win.attributes = lp
                win.setDimAmount(dialogDimAmount(true, pal.dark))
            } else {
                win.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                lp.blurBehindRadius = 0
                win.attributes = lp
                win.setDimAmount(dialogDimAmount(false, pal.dark))
            }

            runCatching {
                val density = ctx.resources.displayMetrics.density
                val radiusPx = M3Ui.RADIUS_DIALOG * density
                val strokePx = Math.max(1, (1f * density).toInt())
                val fill = resolveTintColor(
                    pal.surfaceContainerHigh,
                    SurfaceRole.DIALOG,
                    pal.dark,
                    pal.amoledOn,
                    ThemeUtil.contrastLevel(ctx),
                    blurred = active,
                    transparencyPercent = transparencyPercent(ctx)
                )
                val stroke = borderColor(pal, active)
                val roundedBg = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = radiusPx
                    setColor(fill)
                    setStroke(strokePx, stroke)
                }

                // Clear floating window elevation/background so no rectangular shadow or double scrim shows behind corners.
                win.setElevation(0f)
                val decor = win.decorView
                decor.elevation = 0f

                val parentPanel = dlg.findViewById<View>(androidx.appcompat.R.id.parentPanel)
                if (parentPanel != null) {
                    win.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                    decor.background = null

                    val content = dlg.findViewById<View>(android.R.id.content)
                    if (content != null) {
                        content.background = null
                        val defaultInset = Math.round(12f * density)
                        val padL = if (origInsetPad.left > 0) origInsetPad.left else defaultInset
                        val padT = if (origInsetPad.top > 0) origInsetPad.top else defaultInset
                        val padR = if (origInsetPad.right > 0) origInsetPad.right else defaultInset
                        val padB = if (origInsetPad.bottom > 0) origInsetPad.bottom else defaultInset
                        content.setPadding(padL, padT, padR, padB)
                    }

                    val innerIds = listOf(
                        "topPanel",
                        "title_template",
                        "contentPanel",
                        "scrollView",
                        "customPanel",
                        "custom",
                        "buttonPanel",
                        "select_dialog_listview"
                    )
                    for (name in innerIds) {
                        val id = findIdByName(name)
                        if (id != 0) {
                            val v = dlg.findViewById<View>(id)
                            v?.background = null
                            if (v is ListView) {
                                v.cacheColorHint = Color.TRANSPARENT
                            }
                        }
                    }
                    // Also clear parentPanel's immediate children backgrounds in case theme inflated custom wrappers.
                    if (parentPanel is ViewGroup) {
                        for (i in 0 until parentPanel.childCount) {
                            parentPanel.getChildAt(i)?.background = null
                        }
                    }

                    parentPanel.elevation = 0f
                    parentPanel.background = roundedBg
                    parentPanel.outlineProvider = ViewOutlineProvider.BACKGROUND
                    parentPanel.clipToOutline = true
                    if (parentPanel is ViewGroup) {
                        parentPanel.clipChildren = true
                    }
                } else {
                    val padL = if (origInsetPad.left > 0) origInsetPad.left else Math.round(10f * density)
                    val padT = if (origInsetPad.top > 0) origInsetPad.top else Math.round(10f * density)
                    val padR = if (origInsetPad.right > 0) origInsetPad.right else Math.round(10f * density)
                    val padB = if (origInsetPad.bottom > 0) origInsetPad.bottom else Math.round(10f * density)
                    win.setBackgroundDrawable(InsetDrawable(roundedBg, padL, padT, padR, padB))
                }
            }
        }

        val initial = runCatching {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && wm?.isCrossWindowBlurEnabled == true
        }.getOrDefault(false)
        apply(initial)

        val decor = dlg.window?.decorView ?: return
        val listener = Consumer<Boolean> { enabled -> apply(enabled) }
        decor.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                val cur = runCatching {
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && wm?.isCrossWindowBlurEnabled == true
                }.getOrDefault(false)
                apply(cur)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && wm != null) {
                    runCatching { wm.addCrossWindowBlurEnabledListener(ctx.mainExecutor, listener) }
                }
            }

            override fun onViewDetachedFromWindow(v: View) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && wm != null) {
                    runCatching { wm.removeCrossWindowBlurEnabledListener(listener) }
                }
                v.removeOnAttachStateChangeListener(this)
            }
        })
    }

    @JvmStatic
    @JvmOverloads
    fun showAlertDialog(
        builder: MaterialAlertDialogBuilder,
        pal: ThemeUtil.Palette? = null
    ): AlertDialog {
        val dlg = builder.create()
        val p = pal ?: ThemeUtil.Palette(builder.context)
        applyAlertDialogBlur(dlg, p)
        dlg.show()
        return dlg
    }
}

/**
 * 实时硬件加速高斯模糊背景容器（Android 12+ RenderNode + RenderEffect.createBlurEffect）。
 * 支持两种模糊模式：
 *  1. 局部采样源模式（用于顶栏 / 悬浮导航 / 抽屉 / 弹出菜单，实时模糊下方内容）。
 *  2. 共享背景缓冲模式 [useSharedBackgroundBlur]（用于选项卡片，O(1) 复用全局壁纸/背景模糊节点，并严格按不对称圆角裁剪子视图按压涟漪）。
 */
class BackdropBlurFrameLayout(context: Context) : FrameLayout(context) {

    var blurEnabled: Boolean = M3Blur.isEnabled(context)
        set(value) {
            if (field != value) {
                field = value
                invalidateBackdrop()
            }
        }

    var blurRadiusDp: Float = M3Blur.FLOATING_NAV_BLUR_DP
        set(value) {
            if (field != value) {
                field = value
                lastAppliedScaledRadius = -1f
                invalidateBackdrop()
            }
        }

    var downscale: Float = 3f
        set(value) {
            val clamped = value.coerceAtLeast(1f)
            if (field != clamped) {
                field = clamped
                lastAppliedScaledRadius = -1f
                invalidateBackdrop()
            }
        }

    var blurStrength: Float = 1f
        set(value) {
            val clamped = if (value.isFinite()) value.coerceIn(0f, 1f) else 0f
            if (field != clamped) {
                field = clamped
                if (clamped <= 0.005f) {
                    hasCapturedNode = false
                }
                invalidateBackdrop()
            }
        }

    var useSharedBackgroundBlur: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                if (value) registerScrollObserver() else unregisterScrollObserver()
                invalidateBackdrop()
            }
        }

    var frostedRole: M3Blur.SurfaceRole? = null
    var frostedBaseColor: Int = 0
    var frostedMinAlpha: Int = 0
    var onLiveBlurRefresh: ((ThemeUtil.Palette) -> Unit)? = null

    var fallbackSurfaceColor: Int = 0
    var tintColor: Int = 0
    var opaqueColor: Int = 0
    var strokeColor: Int = 0
    var strokeWidthPx: Float = 0f
    var bottomDividerColor: Int = 0
    var bottomDividerPx: Float = 0f
    var rightDividerColor: Int = 0
    var rightDividerPx: Float = 0f

    private var sourceRef: WeakReference<View>? = null
    private var manualOffsetX: Int = 0
    private var manualOffsetY: Int = 0
    private var useManualOffset: Boolean = false

    private var cornerRadii: FloatArray? = null
    private var uniformCornerRadiusPx: Float = 0f
    private val clipPath = Path()
    private val strokePath = Path()
    private var hasClipPath: Boolean = false

    private val blurNode = RenderNode("M3BackdropBlur")
    private var lastAppliedScaledRadius: Float = -1f
    private var backdropDirty: Boolean = true
    private var hasCapturedNode: Boolean = false

    private val myLoc = IntArray(2)
    private val srcLoc = IntArray(2)
    private var lastWindowX: Int = Int.MIN_VALUE
    private var lastWindowY: Int = Int.MIN_VALUE
    private var scrollObserverRegistered: Boolean = false
    private val boundsRect = RectF()
    private val strokeRect = RectF()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val scrollChangedListener = ViewTreeObserver.OnScrollChangedListener {
        if (!useSharedBackgroundBlur || !isShown || !blurEnabled || blurStrength <= 0.005f) return@OnScrollChangedListener
        getLocationInWindow(myLoc)
        if (myLoc[0] != lastWindowX || myLoc[1] != lastWindowY) {
            invalidate()
        }
    }

    private var pulseUntilMs: Long = 0L
    private var pulseScheduled: Boolean = false
    private val pulseRunnable = object : Runnable {
        override fun run() {
            pulseScheduled = false
            if (!isAttachedToWindow || SystemClock.uptimeMillis() >= pulseUntilMs) return
            invalidateBackdrop()
            pulseScheduled = true
            postOnAnimation(this)
        }
    }

    init {
        setWillNotDraw(false)
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val w = view.width
                val h = view.height
                if (w <= 0 || h <= 0) return
                val radii = cornerRadii
                when {
                    radii != null -> {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !clipPath.isEmpty) {
                            outline.setPath(clipPath)
                        } else {
                            val r = radii.maxOrNull() ?: 0f
                            outline.setRoundRect(0, 0, w, h, r)
                        }
                    }
                    uniformCornerRadiusPx > 0f -> {
                        outline.setRoundRect(0, 0, w, h, uniformCornerRadiusPx)
                    }
                    else -> {
                        outline.setRect(0, 0, w, h)
                    }
                }
            }
        }
    }

    fun setCornerRadiusPx(r: Float) {
        uniformCornerRadiusPx = r.coerceAtLeast(0f)
        cornerRadii = null
        clipToOutline = uniformCornerRadiusPx > 0f
        rebuildPaths(width, height)
        invalidateOutline()
        invalidate()
    }

    fun setCornerRadiiPx(radii: FloatArray) {
        require(radii.size == 8) { "corner radii array must have length 8" }
        cornerRadii = radii.copyOf()
        uniformCornerRadiusPx = 0f
        clipToOutline = radii.any { it > 0f }
        rebuildPaths(width, height)
        invalidateOutline()
        invalidate()
    }

    fun attachBackdrop(source: View) {
        sourceRef = WeakReference(source)
        backdropDirty = true
        invalidate()
    }

    fun setManualOffset(x: Int, y: Int) {
        manualOffsetX = x
        manualOffsetY = y
        useManualOffset = true
        backdropDirty = true
        invalidate()
    }

    fun invalidateBackdrop() {
        backdropDirty = true
        if (visibility == View.VISIBLE) {
            invalidate()
        }
    }

    fun pulseRefresh(durationMs: Long) {
        if (durationMs <= 0L) return
        val target = SystemClock.uptimeMillis() + durationMs
        if (target > pulseUntilMs) {
            pulseUntilMs = target
        }
        invalidateBackdrop()
        if (!pulseScheduled && isAttachedToWindow) {
            pulseScheduled = true
            postOnAnimation(pulseRunnable)
        }
    }

    fun refreshFrostedLook(pal: ThemeUtil.Palette) {
        val custom = onLiveBlurRefresh
        if (custom != null) {
            custom(pal)
            return
        }
        val role = frostedRole ?: return
        val bgActive = AppBackground.isActive(context)
        val blurOn = M3Blur.isEnabled(context)
        val contrast = ThemeUtil.contrastLevel(context)
        blurRadiusDp = M3Blur.roleBlurRadiusDp(context, role)
        if (role == M3Blur.SurfaceRole.CARD) {
            useSharedBackgroundBlur = bgActive
            blurEnabled = bgActive && blurOn
            val base = if (frostedBaseColor != 0) frostedBaseColor else pal.card
            tintColor = M3Blur.resolveTintColorWithMinAlpha(
                baseColor = base,
                role = role,
                dark = pal.dark,
                amoledOn = pal.amoledOn,
                contrastLevel = contrast,
                blurred = true,
                transparencyPercent = M3Blur.transparencyPercent(context),
                minAlpha = frostedMinAlpha
            )
            opaqueColor = if (bgActive) {
                val a = maxOf(M3Blur.cardFallbackAlpha(pal.dark, contrast), frostedMinAlpha.coerceIn(0, 255))
                (base and 0x00FFFFFF) or (a shl 24)
            } else {
                base
            }
            strokeColor = when {
                bgActive && blurOn -> M3Blur.borderColor(pal, blurred = true)
                bgActive -> (pal.cardStroke and 0x00FFFFFF) or 0x59000000
                pal.amoledOn -> pal.cardStroke
                else -> 0
            }
            strokeWidthPx = if (bgActive || pal.amoledOn) M3Ui.hairline(context).toFloat() else 0f
        } else {
            blurEnabled = blurOn
            fallbackSurfaceColor = if (AppBackground.usesLiveWallpaperWindow(context)) 0 else pal.surface
            val base = if (frostedBaseColor != 0) frostedBaseColor else pal.surface
            tintColor = M3Blur.resolveTintColor(context, base, role, pal, blurred = true)
            opaqueColor = base
            if (role == M3Blur.SurfaceRole.FLOATING_NAV) {
                strokeColor = M3Blur.borderColor(pal, blurOn)
            } else if (role == M3Blur.SurfaceRole.MENU) {
                strokeColor = if (blurOn) M3Blur.borderColor(pal, true) else if (pal.amoledOn) pal.cardStroke else 0
                strokeWidthPx = if (blurOn || pal.amoledOn) M3Ui.hairline(context).toFloat() else 0f
            } else if (role == M3Blur.SurfaceRole.DRAWER) {
                rightDividerColor = if (blurOn) M3Blur.dividerColor(pal, 1f) else 0
                rightDividerPx = if (blurOn) M3Ui.hairline(context).toFloat() else 0f
            }
        }
        invalidateBackdrop()
    }

    private fun registerScrollObserver() {
        if (!scrollObserverRegistered && isAttachedToWindow && useSharedBackgroundBlur) {
            runCatching {
                viewTreeObserver.addOnScrollChangedListener(scrollChangedListener)
                scrollObserverRegistered = true
            }
        }
    }

    private fun unregisterScrollObserver() {
        if (scrollObserverRegistered) {
            runCatching {
                viewTreeObserver.removeOnScrollChangedListener(scrollChangedListener)
            }
            scrollObserverRegistered = false
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        backdropDirty = true
        registerScrollObserver()
        if (SystemClock.uptimeMillis() < pulseUntilMs && !pulseScheduled) {
            pulseScheduled = true
            postOnAnimation(pulseRunnable)
        }
    }

    override fun onDetachedFromWindow() {
        unregisterScrollObserver()
        pulseScheduled = false
        removeCallbacks(pulseRunnable)
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildPaths(w, h)
        invalidateOutline()
        backdropDirty = true
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        backdropDirty = true
    }

    private fun rebuildPaths(w: Int, h: Int) {
        clipPath.reset()
        strokePath.reset()
        if (w <= 0 || h <= 0) {
            hasClipPath = false
            return
        }
        boundsRect.set(0f, 0f, w.toFloat(), h.toFloat())
        val inset = if (strokeWidthPx > 0f) strokeWidthPx * 0.5f else 0f
        strokeRect.set(inset, inset, (w - inset).coerceAtLeast(inset), (h - inset).coerceAtLeast(inset))
        val radii = cornerRadii
        when {
            radii != null -> {
                clipPath.addRoundRect(boundsRect, radii, Path.Direction.CW)
                val insetRadii = FloatArray(8) { idx -> (radii[idx] - inset).coerceAtLeast(0f) }
                strokePath.addRoundRect(strokeRect, insetRadii, Path.Direction.CW)
                hasClipPath = true
            }
            uniformCornerRadiusPx > 0f -> {
                clipPath.addRoundRect(boundsRect, uniformCornerRadiusPx, uniformCornerRadiusPx, Path.Direction.CW)
                val rIn = (uniformCornerRadiusPx - inset).coerceAtLeast(0f)
                strokePath.addRoundRect(strokeRect, rIn, rIn, Path.Direction.CW)
                hasClipPath = true
            }
            else -> {
                hasClipPath = false
            }
        }
    }

    private fun isAncestorOf(parent: View, child: View): Boolean {
        if (parent === child) return true
        if (parent !is ViewGroup) return false
        var p = child.parent
        while (p is View) {
            if (p === parent) return true
            p = p.parent
        }
        return false
    }

    private fun captureBackdrop(w: Int, h: Int) {
        val source = sourceRef?.get() ?: run {
            hasCapturedNode = false
            return
        }
        if (!source.isAttachedToWindow || source.width <= 0 || source.height <= 0) {
            hasCapturedNode = false
            return
        }
        val scale = downscale.coerceAtLeast(1f)
        val nodeW = Math.max(1, Math.ceil(w / scale.toDouble()).toInt())
        val nodeH = Math.max(1, Math.ceil(h / scale.toDouble()).toInt())
        val radiusPx = M3Blur.clampBlurRadiusPx(blurRadiusDp * resources.displayMetrics.density)
        val scaledRadius = (radiusPx / scale).coerceAtLeast(0.5f)
        if (Math.abs(scaledRadius - lastAppliedScaledRadius) > 0.05f) {
            blurNode.setRenderEffect(
                RenderEffect.createBlurEffect(scaledRadius, scaledRadius, Shader.TileMode.CLAMP)
            )
            lastAppliedScaledRadius = scaledRadius
        }
        val ox: Float
        val oy: Float
        if (useManualOffset) {
            ox = manualOffsetX.toFloat()
            oy = manualOffsetY.toFloat()
        } else {
            getLocationInWindow(myLoc)
            source.getLocationInWindow(srcLoc)
            ox = (myLoc[0] - srcLoc[0]).toFloat()
            oy = (myLoc[1] - srcLoc[1]).toFloat()
        }
        captureDepth++
        try {
            blurNode.setPosition(0, 0, nodeW, nodeH)
            val rec = blurNode.beginRecording(nodeW, nodeH)
            try {
                rec.scale(1f / scale, 1f / scale)
                val bgHost = rootView?.findViewById<AppBackgroundView>(R.id.m3_app_bg_host)
                if (bgHost != null && bgHost.hasBitmap() && !isAncestorOf(source, bgHost)) {
                    val bgX: Float
                    val bgY: Float
                    if (useManualOffset) {
                        source.getLocationInWindow(myLoc)
                        bgHost.getLocationInWindow(srcLoc)
                        bgX = ox + (myLoc[0] - srcLoc[0]).toFloat()
                        bgY = oy + (myLoc[1] - srcLoc[1]).toFloat()
                    } else {
                        getLocationInWindow(myLoc)
                        bgHost.getLocationInWindow(srcLoc)
                        bgX = (myLoc[0] - srcLoc[0]).toFloat()
                        bgY = (myLoc[1] - srcLoc[1]).toFloat()
                    }
                    val bgSave = rec.save()
                    rec.translate(-bgX, -bgY)
                    bgHost.draw(rec)
                    rec.restoreToCount(bgSave)
                } else if (fallbackSurfaceColor != 0) {
                    rec.drawColor(fallbackSurfaceColor)
                }
                rec.translate(-ox - source.scrollX.toFloat(), -oy - source.scrollY.toFloat())
                source.draw(rec)
            } finally {
                blurNode.endRecording()
            }
            hasCapturedNode = true
            backdropDirty = false
        } catch (_: Throwable) {
            hasCapturedNode = false
        } finally {
            captureDepth--
        }
    }

    private fun isAnyAncestorTranslating(): Boolean {
        var cur: View? = this
        var depth = 0
        while (cur != null && depth <= 4) {
            if (Math.abs(cur.translationX) > 0.5f || Math.abs(cur.translationY) > 0.5f) {
                return true
            }
            cur = cur.parent as? View
            depth++
        }
        return false
    }

    override fun dispatchDraw(canvas: Canvas) {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) {
            super.dispatchDraw(canvas)
            return
        }
        val saveCount = canvas.save()
        if (hasClipPath) {
            canvas.clipPath(clipPath)
        }
        if (useSharedBackgroundBlur) {
            val bgHost = rootView?.findViewById<AppBackgroundView>(R.id.m3_app_bg_host)
            if (blurEnabled &&
                blurStrength > 0.005f &&
                bgHost != null &&
                bgHost.hasBitmap()
            ) {
                getLocationInWindow(myLoc)
                bgHost.getLocationInWindow(srcLoc)
                lastWindowX = myLoc[0]
                lastWindowY = myLoc[1]
                val ox = (myLoc[0] - srcLoc[0]).toFloat()
                val oy = (myLoc[1] - srcLoc[1]).toFloat()
                val bgSave = canvas.save()
                canvas.translate(-ox, -oy)
                bgHost.drawBlurredTo(canvas)
                canvas.restoreToCount(bgSave)
                if ((tintColor ushr 24) != 0) {
                    fillPaint.color = tintColor
                    canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), fillPaint)
                }
                if (isAnyAncestorTranslating()) {
                    postInvalidateOnAnimation()
                }
            } else if (blurEnabled && blurStrength > 0.005f && AppBackground.usesLiveWallpaperWindow(context)) {
                if ((tintColor ushr 24) != 0) {
                    fillPaint.color = tintColor
                    canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), fillPaint)
                }
            } else if ((opaqueColor ushr 24) != 0) {
                fillPaint.color = opaqueColor
                canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), fillPaint)
            }
        } else {
            val wantBlur = blurEnabled &&
                blurStrength > 0.005f &&
                canvas.isHardwareAccelerated &&
                captureDepth == 0 &&
                sourceRef?.get() != null &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            if (wantBlur && backdropDirty) {
                captureBackdrop(w, h)
            }
            val drawBlur = wantBlur && hasCapturedNode
            if (drawBlur) {
                val scale = downscale.coerceAtLeast(1f)
                val nodeSave = canvas.save()
                canvas.scale(scale, scale)
                canvas.drawRenderNode(blurNode)
                canvas.restoreToCount(nodeSave)
                if ((tintColor ushr 24) != 0) {
                    fillPaint.color = tintColor
                    canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), fillPaint)
                }
            } else if ((opaqueColor ushr 24) != 0) {
                fillPaint.color = opaqueColor
                canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), fillPaint)
            }
        }

        // 在同一 clipPath 作用域内绘制子视图，确保非对称圆角内所有按压水波纹不越界
        super.dispatchDraw(canvas)
        canvas.restoreToCount(saveCount)

        if (strokeWidthPx > 0f && (strokeColor ushr 24) != 0) {
            strokePaint.color = strokeColor
            strokePaint.strokeWidth = strokeWidthPx
            if (hasClipPath) {
                canvas.drawPath(strokePath, strokePaint)
            } else {
                val half = strokeWidthPx * 0.5f
                canvas.drawRect(half, half, (w - half).coerceAtLeast(half), (h - half).coerceAtLeast(half), strokePaint)
            }
        }
        if (bottomDividerPx > 0f && (bottomDividerColor ushr 24) != 0) {
            dividerPaint.color = bottomDividerColor
            canvas.drawRect(0f, h - bottomDividerPx, w.toFloat(), h.toFloat(), dividerPaint)
        }
        if (rightDividerPx > 0f && (rightDividerColor ushr 24) != 0) {
            dividerPaint.color = rightDividerColor
            canvas.drawRect(w - rightDividerPx, 0f, w.toFloat(), h.toFloat(), dividerPaint)
        }
    }

    companion object {
        @JvmStatic
        private var captureDepth: Int = 0
    }
}
