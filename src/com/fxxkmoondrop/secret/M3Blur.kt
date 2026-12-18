package com.fxxkmoondrop.secret

import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.graphics.drawable.InsetDrawable
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.appcompat.app.AlertDialog
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.shape.MaterialShapeDrawable
import java.lang.ref.WeakReference
import java.util.function.Consumer

/**
 * Material 3 Expressive 高斯模糊支持：
 *  - 实时窗口内背景模糊容器 [BackdropBlurFrameLayout]（GPU RenderNode + RenderEffect，零额外依赖）
 *  - 跨窗口模糊与透明调节 [applyDialogBlur] / [applyAlertDialogBlur]
 *  - 纯色与透明度规范计算（纯 JVM 可测，含 AMOLED / 高对比度 / 关闭回退）
 */
object M3Blur {
    const val PREF_KEY = "ui_blur"

    enum class SurfaceRole {
        TOP_BAR,
        FLOATING_NAV,
        MENU,
        DRAWER,
        DIALOG
    }

    const val MAX_BLUR_RADIUS_PX = 150f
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
    fun clampBlurRadiusPx(radiusPx: Float): Float {
        if (!radiusPx.isFinite()) return 0f
        return radiusPx.coerceIn(0f, MAX_BLUR_RADIUS_PX)
    }

    @JvmStatic
    fun frostedAlpha(role: SurfaceRole, dark: Boolean, amoledOn: Boolean, contrastLevel: Double): Int {
        val base = when (role) {
            SurfaceRole.TOP_BAR -> when {
                amoledOn -> 218
                dark -> 200
                else -> 198
            }
            SurfaceRole.FLOATING_NAV -> when {
                amoledOn -> 214
                dark -> 192
                else -> 190
            }
            SurfaceRole.MENU -> when {
                amoledOn -> 226
                dark -> 212
                else -> 210
            }
            SurfaceRole.DRAWER -> when {
                amoledOn -> 232
                dark -> 222
                else -> 220
            }
            SurfaceRole.DIALOG -> when {
                amoledOn -> 236
                dark -> 226
                else -> 224
            }
        }
        val boost = when {
            !contrastLevel.isFinite() -> 0
            contrastLevel >= 0.5 -> 22
            contrastLevel >= 0.25 -> 12
            else -> 0
        }
        return (base + boost).coerceIn(0, 245)
    }

    @JvmStatic
    fun resolveTintColor(
        baseColor: Int,
        role: SurfaceRole,
        dark: Boolean,
        amoledOn: Boolean,
        contrastLevel: Double,
        blurred: Boolean
    ): Int {
        val a = if (!blurred) 255 else frostedAlpha(role, dark, amoledOn, contrastLevel)
        return (baseColor and 0x00FFFFFF) or (a shl 24)
    }

    @JvmStatic
    fun headerBlurFraction(scrollT: Float): Float {
        if (!scrollT.isFinite()) return 0f
        return ((scrollT - 0.04f) / 0.56f).coerceIn(0f, 1f)
    }

    @JvmStatic
    fun blendHeaderFill(
        surfaceColor: Int,
        scrolledColor: Int,
        scrollT: Float,
        blurred: Boolean,
        frostedAlpha: Int
    ): Int {
        if (!scrollT.isFinite() || scrollT <= 0f) {
            return (surfaceColor and 0x00FFFFFF) or (0xFF shl 24)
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
        val a = if (!blurred) {
            255
        } else {
            val frac = headerBlurFraction(t)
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
                lp.blurBehindRadius = Math.round(DIALOG_BLUR_BEHIND_DP * ctx.resources.displayMetrics.density)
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
                        blurred = true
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

        fun apply(crossWindowEnabled: Boolean) {
            val win = dlg.window ?: return
            val active = isEnabled(ctx) && crossWindowEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            val lp = win.attributes
            if (active) {
                win.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                win.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                lp.blurBehindRadius = Math.round(DIALOG_BLUR_BEHIND_DP * ctx.resources.displayMetrics.density)
                win.attributes = lp
                win.setDimAmount(dialogDimAmount(true, pal.dark))
            } else {
                win.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                lp.blurBehindRadius = 0
                win.attributes = lp
                win.setDimAmount(dialogDimAmount(false, pal.dark))
            }
            runCatching {
                val bg = win.decorView.background
                val shape = if (bg is InsetDrawable) bg.drawable else bg
                if (shape is MaterialShapeDrawable) {
                    val alpha = if (active) {
                        frostedAlpha(
                            SurfaceRole.DIALOG,
                            pal.dark,
                            pal.amoledOn,
                            ThemeUtil.contrastLevel(ctx)
                        )
                    } else {
                        255
                    }
                    shape.alpha = alpha
                    shape.invalidateSelf()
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

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        backdropDirty = true
        if (SystemClock.uptimeMillis() < pulseUntilMs && !pulseScheduled) {
            pulseScheduled = true
            postOnAnimation(pulseRunnable)
        }
    }

    override fun onDetachedFromWindow() {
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
                if (fallbackSurfaceColor != 0) {
                    rec.drawColor(fallbackSurfaceColor)
                }
                rec.scale(1f / scale, 1f / scale)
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

    override fun dispatchDraw(canvas: Canvas) {
        val w = width
        val h = height
        if (w > 0 && h > 0) {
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
            val saveCount = canvas.save()
            if (hasClipPath) {
                canvas.clipPath(clipPath)
            }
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
        super.dispatchDraw(canvas)
    }

    companion object {
        @JvmStatic
        private var captureDepth: Int = 0
    }
}
