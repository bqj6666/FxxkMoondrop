package com.fxxkmoondrop.secret

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsetsController
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView

/**
 * alpha2.0: 官方 Material 3 组件化（替换 alpha1.36 手搓实现）。
 * API 全部保持不变（返回类型/参数签名），调用方零修改；
 * 色板仍用 ThemeUtil 动态 Material You（pal），与官方组件叠加显示。
 * 组件：MaterialToolbar / MaterialButton / MaterialCardView。
 */
@Suppress("DEPRECATION")
class M3Ui {
    companion object {
        /** 下拉行右侧「当前值」TextView 的 tag（setDropdownValue 用） */
        private const val TAG_DROPDOWN_VALUE = "m3_dropdown_value"

        // M3 LargeTopAppBar 规范：展开 152dp / 中号 112dp / 收起 64dp；标题 headlineMedium 28sp -> titleLarge 22sp
        const val HEADER_EXPANDED_DP = 152
        const val HEADER_MEDIUM_DP = 112
        private const val HEADER_COLLAPSED_DP = 64
        private const val HEADER_EXPANDED_SP = 28f
        private const val HEADER_COLLAPSED_SP = 22f

        /**
         * M3 indeterminate 圆形加载指示（跨进程/异步取数时用）。
         *
         * 3.3.1 起改用官方 CircularProgressIndicator：此前用平台 android.widget.ProgressBar，
         * 那是 M3 之前的旧样式（描边细、无圆头）。M3 圆形指示是「圆头弧线、无轨道」，
         * 直径由 indicatorSize 控制。
         */
        @JvmStatic
        fun circularLoader(c: Context, sizeDp: Int, color: Int):
                com.google.android.material.progressindicator.CircularProgressIndicator {
            val pb = com.google.android.material.progressindicator.CircularProgressIndicator(c)
            pb.isIndeterminate = true
            pb.indicatorSize = dp(c, sizeDp)
            pb.trackThickness = 0
            pb.setIndicatorColor(color)
            pb.layoutParams = LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp))
            return pb
        }

        /**
         * M3 indeterminate 线性进度条（页面刷新中）。
         * 官方 LinearProgressIndicator；轨道厚 4dp（M3 规范值）＋ 圆头指示段。
         */
        @JvmStatic
        fun linearLoader(c: Context, color: Int):
                com.google.android.material.progressindicator.LinearProgressIndicator {
            val pb = com.google.android.material.progressindicator.LinearProgressIndicator(c)
            pb.isIndeterminate = true
            pb.trackThickness = dp(c, 4)
            pb.trackCornerRadius = dp(c, 2)
            pb.setIndicatorColor(color)
            pb.layoutParams = LinearLayout.LayoutParams(-1, dp(c, 4))
            return pb
        }

        /**
         * alpha2.53: M3 LargeTopAppBar 的「大标题随滚动收缩」。
         *
         * 结构（与官方一致：内容从标题下方穿过，标题钉在上层）：
         *   FrameLayout[ ScrollView(paddingTop = 展开高度) , Header(TOP 对齐, 高度随滚动变化) ]
         * 滚动只改 Header 自身高度，不动 ScrollView 的布局，因此不会每帧触发内容重新测量。
         */
        /**
         * 页面滚动钩子。ScrollView 只允许一个 OnScrollChangeListener，
         * 外部（如悬浮底栏的收起逻辑）不能自己再 set 一遍，否则会顶掉大标题的收缩动画。
         */
        @JvmStatic
        var pageScrollHook: ((android.widget.ScrollView, Int) -> Unit)? = null

        class LargeHeaderPage(val container: android.widget.FrameLayout,
                              val sv: android.widget.ScrollView,
                              val header: CollapseHeader)

        /**
         * 大标题栏（M3 large top app bar 语义）。
         *
         * 两个标题叠在同一栏里：
         *  - big：展开态的大标题（28sp，底部对齐）
         *  - mini：收起态的小标题（22sp，与菜单键同高，顶部对齐）
         *
         * 滚动时 big 渐隐、mini 渐显（交叉淡入淡出），同时栏高 152 → 64dp 收缩。
         * 只做字号插值、不做透明度的话，两个状态之间会"糊"在一起，就是之前那样。
         */
        class CollapseHeader @JvmOverloads constructor(
                             val view: android.widget.FrameLayout, private val title: TextView,
                             private val mini: TextView,
                             private val baseExpandedPx: Int, private val baseCollapsedPx: Int,
                             private val leftExpandedPx: Int = 0,
                             private val leftCollapsedPx: Int = 0,
                             initialTopInsetPx: Int = 0,
                             private val surfaceColor: Int = 0,
                             private val scrolledColor: Int = 0,
                             private val pal: ThemeUtil.Palette? = null,
                             private val blurBar: BackdropBlurFrameLayout? = null) {
            private var lastT = -1f
            private var topInsetPx: Int = initialTopInsetPx

            init {
                blurBar?.onLiveBlurRefresh = {
                    val cur = if (lastT < 0f) 0f else lastT
                    apply(cur, force = true)
                }
            }

            val expandedHeightPx: Int
                get() = baseExpandedPx + topInsetPx

            fun updateInsets(topPx: Int, leftPx: Int = 0, rightPx: Int = 0) {
                val changed = topInsetPx != topPx ||
                        view.paddingLeft != leftPx ||
                        view.paddingTop != topPx ||
                        view.paddingRight != rightPx
                topInsetPx = topPx
                view.setPadding(leftPx, topPx, rightPx, 0)
                if (changed) {
                    val curT = if (lastT < 0f) 0f else lastT
                    apply(curT, force = true)
                }
            }

            /** t: 0 = 完全展开，1 = 完全收起 */
            @JvmOverloads
            fun apply(t: Float, force: Boolean = false) {
                if (!force && t == lastT) return
                lastT = t
                val h = ((baseExpandedPx + (baseCollapsedPx - baseExpandedPx) * t).toInt()) + topInsetPx
                val lp = view.layoutParams
                if (lp != null && lp.height != h) {
                    lp.height = h
                    view.layoutParams = lp
                }
                if (blurBar != null && pal != null) {
                    val ctx = view.context
                    val blurOn = M3Blur.isEnabled(ctx)
                    val bgActive = AppBackground.isActive(ctx)
                    val liveWp = AppBackground.usesLiveWallpaperWindow(ctx)
                    val frostedAlpha = M3Blur.frostedAlpha(ctx, M3Blur.SurfaceRole.TOP_BAR, pal)
                    val blurFrac = if (blurOn) M3Blur.headerBlurFraction(t) else 0f
                    blurBar.blurEnabled = blurOn
                    blurBar.blurRadiusDp = M3Blur.roleBlurRadiusDp(ctx, M3Blur.SurfaceRole.TOP_BAR)
                    blurBar.fallbackSurfaceColor = if (liveWp) android.graphics.Color.TRANSPARENT else pal.surface
                    blurBar.frostedRole = M3Blur.SurfaceRole.TOP_BAR
                    blurBar.frostedBaseColor = scrolledColor
                    blurBar.blurStrength = blurFrac
                    blurBar.tintColor = M3Blur.blendHeaderFill(
                            surfaceColor, scrolledColor, t, blurred = true,
                            frostedAlpha = frostedAlpha, transparentAtTop = bgActive)
                    blurBar.opaqueColor = M3Blur.blendHeaderFill(
                            surfaceColor, scrolledColor, t, blurred = false,
                            frostedAlpha = 255, transparentAtTop = bgActive)
                    blurBar.bottomDividerColor = if (blurOn) M3Blur.dividerColor(pal, blurFrac) else 0
                    blurBar.bottomDividerPx = if (blurOn && blurFrac > 0.01f) hairline(ctx).toFloat() else 0f
                    blurBar.invalidateBackdrop()
                } else if (surfaceColor != scrolledColor) {
                    view.setBackgroundColor(
                            androidx.core.graphics.ColorUtils.blendARGB(surfaceColor, scrolledColor, t))
                }
                // 大标题：前 45% 就开始淡出，避免与小标题同时可见
                title.alpha = (1f - t / 0.55f).coerceIn(0f, 1f)
                // 小标题：后 45% 淡入
                mini.alpha = ((t - 0.55f) / 0.45f).coerceIn(0f, 1f)
                val sp = HEADER_EXPANDED_SP + (HEADER_COLLAPSED_SP - HEADER_EXPANDED_SP) * t
                title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sp)
                // 展开态标题与内容左边缘对齐（16dp）；收起过程中平移到 68dp，
                // 正好让开左上角常驻的 48dp 菜单键。
                if (leftCollapsedPx > 0) {
                    val lpTitle = title.layoutParams as? android.widget.FrameLayout.LayoutParams
                    if (lpTitle != null) {
                        val want = (leftExpandedPx + (leftCollapsedPx - leftExpandedPx) * t).toInt()
                        if (lpTitle.leftMargin != want) {
                            lpTitle.leftMargin = want
                            title.layoutParams = lpTitle
                        }
                    }
                }
            }

            fun onScroll(scrollY: Int) {
                val span = (baseExpandedPx - baseCollapsedPx).coerceAtLeast(1)
                val t = (scrollY.toFloat() / span).coerceIn(0f, 1f)
                apply(t)
                if (blurBar != null && t > 0.04f && blurBar.blurEnabled) {
                    blurBar.invalidateBackdrop()
                }
            }
        }

        private fun statusBarHeightFallback(c: Context): Int {
            val id = c.resources.getIdentifier("status_bar_height", "dimen", "android")
            return if (id > 0) c.resources.getDimensionPixelSize(id) else 0
        }

        private fun requestApplyInsetsWhenAttached(view: View) {
            if (view.isAttachedToWindow) {
                androidx.core.view.ViewCompat.requestApplyInsets(view)
            } else {
                view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) {
                        v.removeOnAttachStateChangeListener(this)
                        androidx.core.view.ViewCompat.requestApplyInsets(v)
                    }
                    override fun onViewDetachedFromWindow(v: View) {}
                })
            }
        }

        /**
         * 为 Edge-to-Edge 页面视图附加真实 WindowInsets 内边距，并**原样放行 insets** 供子树继续接收。
         */
        @JvmStatic
        @JvmOverloads
        fun applyEdgeToEdgePadding(
            view: View,
            baseLeft: Int = 0,
            baseTop: Int = 0,
            baseRight: Int = 0,
            baseBottom: Int = 0,
            applyTop: Boolean = true,
            applyBottom: Boolean = true,
            includeIme: Boolean = false
        ) {
            if (view is android.widget.ScrollView) view.clipToPadding = false
            androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
                val bars = insets.getInsets(
                        androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                                androidx.core.view.WindowInsetsCompat.Type.displayCutout())
                val imeBottom = if (includeIme) {
                    insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime()).bottom
                } else 0
                v.setPadding(
                        baseLeft + bars.left,
                        baseTop + if (applyTop) bars.top else 0,
                        baseRight + bars.right,
                        baseBottom + if (applyBottom) maxOf(bars.bottom, imeBottom) else 0)
                insets
            }
            requestApplyInsetsWhenAttached(view)
        }

        /**
         * 带返回键的大标题页（独立 Activity 用）。
         */
        @JvmStatic
        fun largeHeaderPageWithBack(act: Activity, pal: ThemeUtil.Palette, title: String,
                                    onBack: Runnable?): LargeHeaderPage {
            val sbh = statusBarHeightFallback(act)
            val baseExpanded = dp(act, HEADER_EXPANDED_DP)
            val baseCollapsed = dp(act, HEADER_COLLAPSED_DP)
            val scrolledBg = if (pal.amoledOn) pal.card else pal.surfaceContainerHigh

            val bar = BackdropBlurFrameLayout(act)
            bar.blurRadiusDp = M3Blur.roleBlurRadiusDp(act, M3Blur.SurfaceRole.TOP_BAR)
            val initBgColor = pageBackgroundColor(act, pal)
            bar.fallbackSurfaceColor = if (AppBackground.usesLiveWallpaperWindow(act)) android.graphics.Color.TRANSPARENT else pal.surface
            bar.opaqueColor = initBgColor
            bar.tintColor = initBgColor
            bar.frostedRole = M3Blur.SurfaceRole.TOP_BAR
            bar.frostedBaseColor = scrolledBg
            bar.blurStrength = 0f
            bar.setPadding(0, sbh, 0, 0)

            // 展开态大标题：底部对齐、左 16dp（与内容左边缘一致）
            val big = TextView(act)
            big.text = title
            big.isSingleLine = true
            big.setTextColor(pal.onSurface)
            big.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            big.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, HEADER_EXPANDED_SP)
            val blp = android.widget.FrameLayout.LayoutParams(-1, -2)
            blp.gravity = Gravity.BOTTOM
            blp.leftMargin = dp(act, 16)
            blp.rightMargin = dp(act, 16)
            blp.bottomMargin = dp(act, 16)
            bar.addView(big, blp)

            // 收起态小标题：48dp 行在 64dp 顶栏内垂直居中（topMargin=8dp），左 72dp
            val mini = TextView(act)
            mini.text = title
            mini.isSingleLine = true
            mini.setTextColor(pal.onSurface)
            mini.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            mini.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, HEADER_COLLAPSED_SP)
            mini.gravity = Gravity.CENTER_VERTICAL
            mini.alpha = 0f
            val mlp = android.widget.FrameLayout.LayoutParams(-1, dp(act, 48))
            mlp.gravity = Gravity.TOP
            mlp.leftMargin = dp(act, 72)
            mlp.rightMargin = dp(act, 16)
            mlp.topMargin = dp(act, 8)
            bar.addView(mini, mlp)

            // 返回键：固定在顶栏左上角，随 64dp 收起栏垂直居中
            val back = backButton(act, pal, onBack)
            val backLp = android.widget.FrameLayout.LayoutParams(dp(act, 48), dp(act, 48),
                    Gravity.TOP or Gravity.START).also {
                it.leftMargin = dp(act, 8); it.topMargin = dp(act, 8)
            }
            bar.addView(back, backLp)

            val header = CollapseHeader(bar, big, mini, baseExpanded, baseCollapsed,
                    initialTopInsetPx = sbh, surfaceColor = pal.surface, scrolledColor = scrolledBg,
                    pal = pal, blurBar = bar)

            val pageBg = pageBackgroundColor(act, pal)
            val sv = android.widget.ScrollView(act)
            sv.id = R.id.m3_page_scroll
            sv.setBackgroundColor(pageBg)
            sv.setPadding(0, header.expandedHeightPx, 0, 0)
            sv.clipToPadding = false
            bar.attachBackdrop(sv)
            sv.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                if (sv.scrollY > 0) bar.invalidateBackdrop()
            }

            val container = android.widget.FrameLayout(act)
            container.setBackgroundColor(pageBg)
            container.addView(sv, android.widget.FrameLayout.LayoutParams(-1, -1))
            container.addView(bar, android.widget.FrameLayout.LayoutParams(-1, header.expandedHeightPx).also {
                it.gravity = Gravity.TOP
            })

            androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(container) { _, insets ->
                val bars = insets.getInsets(
                        androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                                androidx.core.view.WindowInsetsCompat.Type.displayCutout())
                val ime = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime())
                header.updateInsets(bars.top, bars.left, bars.right)
                sv.setPadding(bars.left, header.expandedHeightPx, bars.right, maxOf(bars.bottom, ime.bottom))
                insets
            }
            requestApplyInsetsWhenAttached(container)

            sv.setOnScrollChangeListener { _, _, sy, _, _ ->
                header.onScroll(sy)
                pageScrollHook?.invoke(sv, sy)
            }
            header.apply(0f)
            sv.post { header.onScroll(sv.scrollY) }
            return LargeHeaderPage(container, sv, header)
        }

        /** alpha2.53: 用大标题页骨架替换普通 ScrollView（三页统一入口）。 */
        @JvmStatic
        @JvmOverloads
        fun largeHeaderPage(act: Activity, pal: ThemeUtil.Palette, title: String,
                            extraBottomDp: Int = -1,
                            expandedDp: Int = HEADER_EXPANDED_DP): LargeHeaderPage {
            val sbh = statusBarHeightFallback(act)
            val baseExpanded = dp(act, expandedDp)
            val resolvedBottomDp = if (extraBottomDp >= 0) extraBottomDp else {
                val floatingNav = try {
                    act.getSharedPreferences("cfg", 0).getInt("nav_mode", 1) == 1
                } catch (_: Throwable) { true }
                if (floatingNav) 108 else 16
            }
            val extraBottomPx = dp(act, resolvedBottomDp)
            val header = collapsingHeader(act, pal, title, baseExpanded, sbh)
            val pageBg = pageBackgroundColor(act, pal)

            val sv = android.widget.ScrollView(act)
            sv.id = R.id.m3_page_scroll
            sv.setBackgroundColor(pageBg)
            sv.setPadding(0, header.expandedHeightPx, 0, extraBottomPx)
            sv.clipToPadding = false
            (header.view as? BackdropBlurFrameLayout)?.let { bar ->
                bar.attachBackdrop(sv)
                sv.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                    if (sv.scrollY > 0) bar.invalidateBackdrop()
                }
            }

            val container = android.widget.FrameLayout(act)
            container.setBackgroundColor(pageBg)
            container.addView(sv, android.widget.FrameLayout.LayoutParams(-1, -1))
            val hlp = android.widget.FrameLayout.LayoutParams(-1, header.expandedHeightPx)
            hlp.gravity = Gravity.TOP
            container.addView(header.view, hlp)

            androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(container) { _, insets ->
                val bars = insets.getInsets(
                        androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                                androidx.core.view.WindowInsetsCompat.Type.displayCutout())
                header.updateInsets(bars.top, bars.left, bars.right)
                sv.setPadding(bars.left, header.expandedHeightPx, bars.right, bars.bottom + extraBottomPx)
                insets
            }
            requestApplyInsetsWhenAttached(container)

            sv.setOnScrollChangeListener { _, _, sy, _, _ ->
                header.onScroll(sy)
                pageScrollHook?.invoke(sv, sy)
            }
            header.apply(0f)
            sv.post { header.onScroll(sv.scrollY) }
            return LargeHeaderPage(container, sv, header)
        }

        /** alpha2.53: 大标题栏本体 —— 底部对齐，随容器高度收缩自然上移。 */
        @JvmStatic
        @JvmOverloads
        fun collapsingHeader(act: Activity, pal: ThemeUtil.Palette, title: String,
                             heightPx: Int, topInsetPx: Int = 0): CollapseHeader {
            val scrolledBg = if (pal.amoledOn) pal.card else pal.surfaceContainerHigh
            val initBg = pageBackgroundColor(act, pal)
            val bar = BackdropBlurFrameLayout(act)
            bar.blurRadiusDp = M3Blur.roleBlurRadiusDp(act, M3Blur.SurfaceRole.TOP_BAR)
            bar.fallbackSurfaceColor = if (AppBackground.usesLiveWallpaperWindow(act)) android.graphics.Color.TRANSPARENT else pal.surface
            bar.opaqueColor = initBg
            bar.tintColor = initBg
            bar.frostedRole = M3Blur.SurfaceRole.TOP_BAR
            bar.frostedBaseColor = scrolledBg
            bar.blurStrength = 0f
            bar.setPadding(0, topInsetPx, 0, 0)
            // 抽屉模式左 68dp（给 48dp 菜单键让位）；悬浮导航栏模式没有菜单键，标题左对齐 16dp
            val floatingNav = act.getSharedPreferences("cfg", 0).getInt("nav_mode", 1) == 1
            val padL = dp(act, if (floatingNav) 16 else 68)

            // 展开态大标题：底部对齐
            val big = TextView(act)
            big.text = title
            big.isSingleLine = true
            big.setTextColor(pal.onSurface)
            big.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            big.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, HEADER_EXPANDED_SP)
            val blp = android.widget.FrameLayout.LayoutParams(-1, -2)
            blp.gravity = Gravity.BOTTOM
            blp.leftMargin = dp(act, 16)
            blp.rightMargin = dp(act, 16)
            blp.bottomMargin = dp(act, 16)
            bar.addView(big, blp)

            // 收起态小标题：顶部对齐、与 48dp 菜单键在同一行垂直居中（topMargin=8dp），默认透明
            val mini = TextView(act)
            mini.text = title
            mini.isSingleLine = true
            mini.setTextColor(pal.onSurface)
            mini.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            mini.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, HEADER_COLLAPSED_SP)
            mini.alpha = 0f
            mini.gravity = Gravity.CENTER_VERTICAL
            val mlp = android.widget.FrameLayout.LayoutParams(-1, dp(act, 48))
            mlp.gravity = Gravity.TOP
            mlp.leftMargin = padL
            mlp.rightMargin = dp(act, 16)
            mlp.topMargin = dp(act, 8)
            bar.addView(mini, mlp)

            val lp = LinearLayout.LayoutParams(-1, heightPx + topInsetPx)
            bar.layoutParams = lp
            return CollapseHeader(bar, big, mini,
                    heightPx, dp(act, HEADER_COLLAPSED_DP),
                    dp(act, 16), padL,
                    initialTopInsetPx = topInsetPx,
                    surfaceColor = pal.surface,
                    scrolledColor = scrolledBg,
                    pal = pal,
                    blurBar = bar)
        }

        @JvmStatic
        fun dp(c: Context, v: Int): Int = Math.round(v * c.resources.displayMetrics.density)

        /** 自定义背景 / 壁纸同步开启时页面根容器与滚动视图改透，保证统一呈现全局背景。 */
        @JvmStatic
        fun pageBackgroundColor(c: Context, pal: ThemeUtil.Palette): Int =
            if (AppBackground.isActive(c)) android.graphics.Color.TRANSPARENT else pal.surface

        /** 按顶部/底部圆角 dp 生成 8 元素圆角像素数组（左上×2、右上×2、右下×2、左下×2）。 */
        @JvmStatic
        fun cornerRadiiPx(density: Float, topDp: Int, bottomDp: Int): FloatArray {
            val d = if (density.isFinite() && density > 0f) density else 1f
            val topPx = topDp.coerceAtLeast(0) * d
            val bottomPx = bottomDp.coerceAtLeast(0) * d
            return floatArrayOf(topPx, topPx, topPx, topPx, bottomPx, bottomPx, bottomPx, bottomPx)
        }

        /** 与所在卡片（包括非对称分段圆角 28dp/4dp）完全吻合的按压涟漪，避免圆角处露方影。 */
        @JvmStatic
        fun roundedPressRipple(c: Context, pal: ThemeUtil.Palette, topDp: Int, bottomDp: Int): RippleDrawable {
            val mask = GradientDrawable()
            mask.cornerRadii = cornerRadiiPx(c.resources.displayMetrics.density, topDp, bottomDp)
            mask.setColor(android.graphics.Color.WHITE)
            val color = ColorStateList.valueOf((pal.onSurface and 0x00FFFFFF) or 0x1F000000)
            return RippleDrawable(color, null, mask)
        }

        private fun applySegmentChildRipple(seg: ViewGroup, pal: ThemeUtil.Palette?, topDp: Int, bottomDp: Int) {
            val resolvedPal = pal ?: (seg.getTag(R.id.m3_card_pal) as? ThemeUtil.Palette) ?: return
            val child = seg.getChildAt(0) ?: return
            val tagged = child.getTag(R.id.m3_selectable_row) == true
            val curBg = child.background
            val plainRipple = curBg is RippleDrawable && curBg.numberOfLayers == 0
            if (tagged || plainRipple) {
                child.setTag(R.id.m3_selectable_row, true)
                child.background = roundedPressRipple(seg.context, resolvedPal, topDp, bottomDp)
            }
        }

        /**
         * 官方可点击背景：直接取主题的 `?attr/selectableItemBackground`，
         * 水波纹颜色由 Material 主题（M3 状态层）决定，无需自绘。
         * 返回 null 表示主题未提供（调用方保持无背景）。
         */
        @JvmStatic
        fun selectableBackground(c: Context): android.graphics.drawable.Drawable? {
            val tv = android.util.TypedValue()
            if (!c.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)) return null
            return try { androidx.core.content.ContextCompat.getDrawable(c, tv.resourceId) } catch (_: Throwable) { null }
        }

        /**
         * M3 状态层水波纹：按下色取**内容色（onSurface）12%** —— 这是 M3 对 surface 容器的规范；
         * 用主色会因浅色主题下主色本身很亮而几乎看不见（实测反馈：没有按下反馈）。
         * @param content 形状（圆角矩形/圆形），为 null 时只提供光晕
         */
        @JvmStatic
        fun pressRipple(c: Context, content: android.graphics.drawable.Drawable?): android.graphics.drawable.RippleDrawable {
            val pal = ThemeUtil.Palette(c)
            return android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf((pal.onSurface and 0x00FFFFFF) or 0x1F000000),
                    content, null)
        }

        /** 发丝线宽（AMOLED 纯黑下卡片描边用，任意 dpi 下都保持 1px 级别，不显得笨重） */
        @JvmStatic
        fun hairline(c: Context): Int =
                Math.max(1, Math.round(c.resources.displayMetrics.density * 0.75f))

        /** Edge-to-Edge 沉浸式系统栏：全透状态栏/导航栏 + 自适应亮暗图标 */
        @JvmStatic
        fun fitSystemBars(act: Activity, pal: ThemeUtil.Palette) {
            androidx.core.view.WindowCompat.setDecorFitsSystemWindows(act.window, false)
            AppBackground.applyWindowBackground(act, pal)
            act.window.statusBarColor = android.graphics.Color.TRANSPARENT
            act.window.navigationBarColor = android.graphics.Color.TRANSPARENT
            act.window.isNavigationBarContrastEnforced = false
            act.window.isStatusBarContrastEnforced = false
            val ic = androidx.core.view.WindowCompat.getInsetsController(act.window, act.window.decorView)
            ic.isAppearanceLightStatusBars = !pal.dark
            ic.isAppearanceLightNavigationBars = !pal.dark
        }

        /** M3 Top App Bar：并行一级页标题栏（无返回箭头，与主页平行，官方样式） */
        @JvmStatic
        fun topBarTitle(act: Activity, pal: ThemeUtil.Palette, title: String): LinearLayout {
            val pageBg = pageBackgroundColor(act, pal)
            val bar = LinearLayout(act)
            bar.orientation = LinearLayout.HORIZONTAL
            bar.setBackgroundColor(pageBg)
            val tb = MaterialToolbar(act)
            tb.minimumHeight = dp(act, 64)
            tb.setBackgroundColor(pageBg)
            tb.title = title
            tb.setTitleTextColor(pal.onSurface)
            bar.addView(tb, LinearLayout.LayoutParams(-1, -2))
            return bar
        }

        /** M3 Top App Bar（64dp）：官方 MaterialToolbar，导航箭头 + titleLarge 标题 */
        @JvmStatic
        fun topBar(act: Activity, pal: ThemeUtil.Palette, title: String,
                   onBack: Runnable?): LinearLayout {
            val pageBg = pageBackgroundColor(act, pal)
            val bar = LinearLayout(act)
            bar.orientation = LinearLayout.HORIZONTAL
            bar.setBackgroundColor(pageBg)
            val tb = MaterialToolbar(act)
            tb.minimumHeight = dp(act, 64)
            tb.setBackgroundColor(pageBg)
            tb.title = title
            tb.setTitleTextColor(pal.onSurface)
            tb.setNavigationIcon(com.fxxkmoondrop.secret.R.drawable.abc_ic_ab_back_material)
            tb.setNavigationIconTint(pal.onSurface)
            tb.setNavigationContentDescription(Lang.t(act, "返回", "Back"))
            if (onBack != null) tb.setNavigationOnClickListener { onBack.run() }
            bar.addView(tb, LinearLayout.LayoutParams(-1, -2))
            return bar
        }

        /** M3 返回箭头按钮：MaterialButton（IconButton 式），48dp 点击区 + 官方涟漪 */
        @JvmStatic
        fun arrowBack(c: Context, pal: ThemeUtil.Palette, onBack: Runnable?): View {
            val b = MaterialButton(c, null,
                    com.google.android.material.R.attr.materialIconButtonStyle)
            b.setIconResource(com.fxxkmoondrop.secret.R.drawable.abc_ic_ab_back_material)
            b.iconTint = ColorStateList.valueOf(pal.onSurface)
            b.contentDescription = Lang.t(c, "返回", "Back")
            b.layoutParams = LinearLayout.LayoutParams(dp(c, 48), dp(c, 48))
            if (onBack != null) b.setOnClickListener { onBack.run() }
            return b
        }


        /**
         * 简洁返回键：48dp 容器 + 居中箭头 + 圆形涟漪（半径 24dp 正好铺满触摸区）。
         * 不用 Material 图标按钮：它的 inset/padding/背景形状会让按压轮廓偏移，
         * 这个自绘版本位置与轮廓都完全可控。
         */
        @JvmStatic
        fun backButton(act: Activity, pal: ThemeUtil.Palette, onBack: Runnable?): View {
            val box = android.widget.FrameLayout(act)
            val mask = android.graphics.drawable.GradientDrawable()
            mask.shape = android.graphics.drawable.GradientDrawable.OVAL
            mask.setColor(0xFFFFFFFF.toInt())
            val rippleColor = android.content.res.ColorStateList.valueOf((pal.onSurface and 0x00FFFFFF) or 0x2B000000)
            box.background = android.graphics.drawable.RippleDrawable(rippleColor, null, mask)
            val iv = android.widget.ImageView(act)
            iv.setImageResource(R.drawable.abc_ic_ab_back_material)
            iv.imageTintList = android.content.res.ColorStateList.valueOf(pal.onSurface)
            iv.isClickable = false
            box.addView(iv, android.widget.FrameLayout.LayoutParams(dp(act, 24), dp(act, 24),
                    Gravity.CENTER))
            if (onBack != null) box.setOnClickListener { onBack.run() }
            return box
        }

        /** 行尾 chevron（12dp 矢量，M3 navigation 指示） */
        @JvmStatic
        fun chevron(c: Context, color: Int): View {
            return object : View(c) {
                private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
                private val path = Path()

                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    setMeasuredDimension(
                            resolveSize(dp(c, 24), widthMeasureSpec),
                            resolveSize(dp(c, 24), heightMeasureSpec))
                }

                override fun onDraw(canvas: Canvas) {
                    super.onDraw(canvas)
                    val u = Math.min(width, height) / 24f
                    path.reset()
                    path.moveTo(8.59f * u, 16.59f * u)
                    path.lineTo(13.17f * u, 12f * u)
                    path.lineTo(8.59f * u, 7.41f * u)
                    path.lineTo(10f * u, 6f * u)
                    path.lineTo(16f * u, 12f * u)
                    path.lineTo(10f * u, 18f * u)
                    path.close()
                    paint.color = color
                    canvas.drawPath(path, paint)
                }
            }
        }

        /**
         * 卡片圆角 —— Material3 官方规范值。
         *
         * 依据 material-1.14.0.aar 实测：
         *   Base.Widget.Material3.CardView
         *     → shapeAppearance = ?attr/shapeAppearanceCornerMedium
         *     → m3_sys_shape_corner_value_medium = 12dp
         *
         * 3.3.1 之前各处散落 20 / 24 / 28 三种值（属 largeIncreased 等非 Card 档），
         * 同一屏里圆角不一致正是「看着很奇怪」的来源。现统一到规范档。
         */
        const val RADIUS_CARD = 28

        /**
         * 对话框圆角 —— Material3 官方规范值。
         *
         * m3_sys_shape_corner_value_extra_large = 28dp，
         * 与 Card 的 12dp 是两个不同档位，不要混用。
         */
        const val RADIUS_DIALOG = 28


        /** 统一的卡片外观（MaterialCardView 版）：AMOLED 下同样带描边，避免卡片"消失" */
        @JvmStatic
        fun applyCardLook(card: MaterialCardView, c: Context, pal: ThemeUtil.Palette, radiusDp: Int) {
            // 对齐 Android 16 Settings（M3 Expressive）的 Filled Card：
            // 非 AMOLED 下无描边靠色调层次区分；AMOLED 下补回发丝细描边防止卡片融进纯黑底。
            card.radius = dp(c, radiusDp).toFloat()
            card.setCardBackgroundColor(pal.card)
            card.cardElevation = 0f
            if (pal.amoledOn) {
                card.strokeWidth = hairline(c)
                card.strokeColor = pal.cardStroke
            } else {
                card.strokeWidth = 0
            }
        }

        @JvmStatic
        fun buildCardContainer(c: Context, pal: ThemeUtil.Palette,
                               topDp: Int, bottomDp: Int,
                               baseColor: Int = pal.card,
                               minBlurAlpha: Int = 0): BackdropBlurFrameLayout {
            val card = BackdropBlurFrameLayout(c)
            card.setTag(R.id.m3_card_pal, pal)
            card.setCornerRadiiPx(cornerRadiiPx(c.resources.displayMetrics.density, topDp, bottomDp))
            card.frostedRole = M3Blur.SurfaceRole.CARD
            card.frostedBaseColor = baseColor
            card.frostedMinAlpha = minBlurAlpha
            card.refreshFrostedLook(pal)
            return card
        }

        /**
         * 把已有内容包进 M3 卡片容器：内容自带的 padding 原样保留，
         * 卡片提供统一圆角裁剪 / 毛玻璃背景 / 发丝描边。
         */
        @JvmStatic
        fun wrapInCard(c: Context, pal: ThemeUtil.Palette, content: View,
                       radiusDp: Int = RADIUS_CARD): BackdropBlurFrameLayout {
            val card = buildCardContainer(c, pal, radiusDp, radiusDp)
            card.addView(content, android.view.ViewGroup.LayoutParams(-1, -2))
            applySegmentChildRipple(card, pal, radiusDp, radiusDp)
            return card
        }

        /** 包进带语义底色的毛玻璃卡片容器（如英雄卡 / 状态卡），兼顾着色与最小可读透明度。 */
        @JvmStatic
        @JvmOverloads
        fun wrapInTintedCard(
            c: Context,
            pal: ThemeUtil.Palette,
            content: View,
            baseColor: Int,
            radiusDp: Int = RADIUS_CARD,
            minBlurAlpha: Int = 0
        ): BackdropBlurFrameLayout {
            val card = buildCardContainer(c, pal, radiusDp, radiusDp, baseColor, minBlurAlpha)
            card.addView(content, android.view.ViewGroup.LayoutParams(-1, -2))
            applySegmentChildRipple(card, pal, radiusDp, radiusDp)
            return card
        }

        /** alpha2.28: 统一 MaterialCardView 弹窗构建器（与 Google 弹窗同风格）
         *  @return Pair<Dialog, LinearLayout(body)> — body 用于添加内容 */
        @JvmStatic
        fun materialDialog(c: Context, accent: Int, cardColor: Int): Pair<android.app.Dialog, LinearLayout> {
            val dlg = android.app.Dialog(c)
            val win = dlg.window
            if (win != null) {
                win.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0x00000000))
                win.setDimAmount(0.5f)
                // 3.2.10: 进出场动效在此收口 —— 自绘弹窗此前既无进场也无退场，
                // 卡片是「啪」地出现、点关闭又硬切消失，明显比系统弹窗廉价。
                // 放在构建器里，所有走 materialDialog 的弹窗自动一致。
                win.setWindowAnimations(R.style.M3DialogAnim)
            }
            val density = c.resources.displayMetrics.density
            val card = MaterialCardView(c)
            card.setRadius(dp(c, RADIUS_DIALOG).toFloat())
            card.setCardBackgroundColor(cardColor)
            // alpha2.52: 弹窗描边弱化（0x33 -> 0x1F、1.5dp -> 1dp）。
            // 浮层已有 0.5f scrim 与背景分离，原先的强调色描边在纯黑下过于抢眼。
            card.setStrokeColor((accent and 0x00FFFFFF) or 0x1F000000)
            card.setStrokeWidth(Math.max(1, (1f * density).toInt()))
            // 弹窗卡片不用 elevation：这个窗体的 decor 不做圆角裁剪，阴影会被画成矩形，
            // 圆角外侧露出两块直角灰块（真机放大可见，像"两个小尖角"）。
            // 层次靠 0.5 scrim + 1dp 描边撑，M3 也允许无阴影的对话框。
            card.setCardElevation(0f)
            val body = LinearLayout(c)
            body.orientation = LinearLayout.VERTICAL
            body.setPadding(dp(c, 24), dp(c, 22), dp(c, 24), dp(c, 24))
            card.addView(body, android.widget.FrameLayout.LayoutParams(-1, -2))
            // 卡片外面必须留出 ≥ 阴影半径的空间：卡片贴满窗口时，elevation 阴影被窗口裁掉，
            // 底部两角会剩下直角状的暗块（看起来像"两个尖角"）。20dp 容器给足扩散空间，
            // 卡片宽度仍在 M3 对话框的 280–560dp 区间内。
            val root = android.widget.FrameLayout(c)
            val pad = dp(c, 12)
            root.setPadding(pad, pad, pad, pad)
            root.addView(card, android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.WRAP_CONTENT))
            dlg.setContentView(root)
            win?.setLayout((c.resources.displayMetrics.widthPixels * 0.84).toInt(), -2)
            M3Blur.applyDialogBlur(dlg, card, ThemeUtil.Palette(c), cardColor)
            return Pair(dlg, body)
        }

        /** alpha2.28: 弹窗标题 TextView（统一字号/字重/颜色） */
        @JvmStatic
        fun dialogTitle(c: Context, text: String, color: Int): TextView {
            val tv = TextView(c)
            tv.text = text
            tv.textSize = 22f
            tv.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            tv.setTextColor(color)
            // M3 规范：弹窗标题与正文同一条起始线，左对齐。
            // 居中标题是 MD2 时代的做法，和下面左对齐的正文摆在一起会明显不齐。
            tv.gravity = Gravity.START
            return tv
        }

        /** M3 列表导航行：40dp 语义图标容器 + 标题/副标题 + chevron */
        @JvmStatic
        fun navRow(act: Activity, pal: ThemeUtil.Palette,
                   iconRes: Int, title: String, sub: String?,
                   onClick: Runnable?): LinearLayout {
            val row = LinearLayout(act)
            row.setTag(R.id.m3_selectable_row, true)
            row.background = roundedPressRipple(act, pal, RADIUS_CARD, RADIUS_CARD)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            val hasSubNav = !sub.isNullOrEmpty()
            val padVNav = dp(act, if (hasSubNav) 8 else 4)
            row.setPadding(dp(act, 16), padVNav, dp(act, 16), padVNav)
            row.minimumHeight = dp(act, if (hasSubNav) 72 else 56)
            if (iconRes != 0) {
                val chip = android.widget.FrameLayout(act)
                val (chipBg, chipFg) = iconChipColors(pal, iconRes)
                chip.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(chipBg)
                }
                val ic = android.widget.ImageView(act)
                ic.setImageResource(iconRes)
                ic.imageTintList = ColorStateList.valueOf(chipFg)
                chip.addView(ic, android.widget.FrameLayout.LayoutParams(
                        dp(act, 22), dp(act, 22), Gravity.CENTER))
                val ilp = LinearLayout.LayoutParams(dp(act, 40), dp(act, 40))
                ilp.marginEnd = dp(act, 16)
                row.addView(chip, ilp)
            }
            val labels = LinearLayout(act)
            labels.orientation = LinearLayout.VERTICAL
            val t1 = TextView(act)
            t1.text = title
            t1.textSize = 16f
            t1.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            t1.setTextColor(pal.onSurface)
            labels.addView(t1, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(act, 2) })
            if (!sub.isNullOrEmpty()) {
                val t2 = TextView(act)
                t2.text = sub
                t2.textSize = 14f
                t2.setTextColor(pal.onVariant)
                labels.addView(t2, LinearLayout.LayoutParams(-2, -2))
            }
            row.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
            val ch = chevron(act, pal.onVariant)
            val clp = LinearLayout.LayoutParams(dp(act, 24), dp(act, 24))
            clp.marginStart = dp(act, 16)
            row.addView(ch, clp)
            if (onClick != null) {
                row.isClickable = true
                row.setOnClickListener { onClick.run() }
            }
            return row
        }

        /** M3 开关行：标题/副标题 + 开关（整行可点击联动开关） */
        @JvmStatic
        fun switchRow(act: Activity, pal: ThemeUtil.Palette, title: String, sub: String,
                      sw: com.google.android.material.materialswitch.MaterialSwitch): LinearLayout {
            val row = LinearLayout(act)
            row.setTag(R.id.m3_selectable_row, true)
            row.background = roundedPressRipple(act, pal, RADIUS_CARD, RADIUS_CARD)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            val hasSub = !sub.isNullOrEmpty()
            val padV = dp(act, if (hasSub) 8 else 4)
            row.setPadding(dp(act, 16), padV, dp(act, 16), padV)
            row.minimumHeight = dp(act, if (hasSub) 72 else 56)
            val labels = LinearLayout(act)
            labels.orientation = LinearLayout.VERTICAL
            val t1 = TextView(act)
            t1.text = title
            t1.textSize = 16f
            t1.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            t1.setTextColor(pal.onSurface)
            labels.addView(t1, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(act, 2) })
            if (sub.isNotEmpty()) {
                val t2 = TextView(act)
                t2.text = sub
                t2.textSize = 14f
                t2.setTextColor(pal.onVariant)
                labels.addView(t2, LinearLayout.LayoutParams(-2, -2))
            }
            row.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(sw, LinearLayout.LayoutParams(-2, -2))
            row.setOnClickListener { if (sw.isEnabled) sw.toggle() }
            return row
        }

        /**
         * ANC 模式按钮图标几何（Canvas 绘制）—— 主界面与 GMS 弹窗共用同一份，
         * 避免两处各画一套导致语义漂移。
         *
         * 与 Material Symbols 语义对齐（UI 模式顺序见 AncProfileLib：0=关闭 1=降噪 2=透传 3=抗风）：
         *  0=电源符号（关闭）   1=同心弧（声波被逐层屏蔽 = 降噪）
         *  2=耳道（声音进入 = 透传）  3=波浪线（与 Material `air` 同形 = 抗风）
         */
        /**
         * alpha2.53: 取模块自身 Resources 里的 Drawable。
         *
         * Settings / GMS 等 hook 进程里，宿主 Context 解析不了模块的 R.drawable：
         * 两边资源表都是 0x7f 包 ID，同一个数值在宿主体内被解释成宿主自己的资源
         * （实测 ic_anc_off 命中 com.android.settings:dimen/animation_max_size，
         * 抛 Resources$NotFoundException，整个设备详情面板构建失败，退化成单行条目）。
         * 模块进程内直接用传入的 Context，行为与改动前逐字一致。
         * 做法与 FastPairHookEntry 拿 sModCtx 同源。
         */
        @Volatile private var sSelfCtx: Context? = null

        @JvmStatic
        fun moduleDrawable(c: Context, resId: Int): Drawable? {
            val ctx = try {
                if (c.packageName == "com.fxxkmoondrop.secret") c
                else sSelfCtx ?: c.createPackageContext("com.fxxkmoondrop.secret",
                        Context.CONTEXT_IGNORE_SECURITY).also { sSelfCtx = it }
            } catch (t: Throwable) { c }
            return try { ctx.getDrawable(resId) } catch (t: Throwable) { null }
        }

        @JvmStatic
fun ancModeDrawable(c: Context, mode: Int, px: Int, color: Int): Drawable? {
            // alpha2.52: 改用 Material Symbols 规范图标，替代原先手绘 Canvas 几何。
            // 语义（UI 模式顺序见 AncProfileLib：0=关闭 1=降噪 2=透传 3=抗风）：
            //   noise_control_off（ANC 关闭）/ noise_control_on（降噪）
            //   hearing（透传）/ air（抗风）
            val res = when (mode) {
                0 -> R.drawable.ic_anc_off
                1 -> R.drawable.ic_anc_on
                2 -> R.drawable.ic_anc_passthrough
                3 -> R.drawable.ic_air
                // 3.0.3: 自适应(4)。仓库暂无 Material Symbols 的 noise_aware 矢量，
                // 复用降噪图标而非自造 path；资源到位后只改这一行。
                4 -> R.drawable.ic_anc_on
                else -> R.drawable.ic_air
            }
            val d = moduleDrawable(c, res)?.mutate() ?: return null
            d.setBounds(0, 0, px, px)
            d.setTint(color)
            return d
        }

        /**
         * M3 标准开关（对齐 org.lsposed.manager）：开 = primary 轨道 + onPrimary 拇指 + ✓；
         * 关 = surfaceContainerHighest 轨道 + outline 拇指 + ✗。
         * 原先三处各写一份 tint，样式不一，统一收敛到这里。
         */
        @JvmStatic
        fun standardSwitch(sw: com.google.android.material.materialswitch.MaterialSwitch,
                           pal: ThemeUtil.Palette) {
            sw.setTrackTintList(ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(pal.primary, pal.surfaceContainerHighest)))
            sw.setThumbTintList(ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(pal.onPrimary, pal.outline)))
            // 拇指图标：✓ / ✗（StateListDrawable 按选中态切换）
            val c = sw.context
            val on = moduleDrawable(c, R.drawable.ic_check)
            val off = moduleDrawable(c, R.drawable.ic_close)
            if (on != null && off != null) {
                val sl = android.graphics.drawable.StateListDrawable()
                on.setTint(pal.primary)
                off.setTint(pal.surfaceContainerHighest)
                sl.addState(intArrayOf(android.R.attr.state_checked), on)
                sl.addState(intArrayOf(), off)
                sw.thumbIconDrawable = sl
            }
        }

        /**
         * M3 Text Button（弹窗动作按钮）：无底色、仅涟漪，primary 文字，高 40dp。
         * 旧实现有一层 0x14000000 药丸底，与 LSPosed 的纯文本按钮不一致。
         */
        @JvmStatic
        fun textButton(c: Context, pal: ThemeUtil.Palette, text: String,
                       onClick: android.view.View.OnClickListener): TextView {
            val b = TextView(c)
            b.text = text
            b.textSize = 14f
            b.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            b.gravity = Gravity.CENTER
            b.isSingleLine = true
            b.minimumHeight = dp(c, 48)
            b.setPadding(dp(c, 16), dp(c, 12), dp(c, 16), dp(c, 12))
            b.setTextColor(pal.primary)
            val mask = GradientDrawable()
            mask.cornerRadius = dp(c, 24).toFloat()
            b.background = android.graphics.drawable.RippleDrawable(
                    ColorStateList.valueOf((pal.primary and 0x00FFFFFF) or 0x1F000000),
                    null, mask)
            b.setOnClickListener(onClick)
            return b
        }

        /**
         * M3 分段控件（Segmented Button）：主题模式 / 语言等单选。
         * 规范：高 48dp（M3 最小可点尺寸）、圆角 24dp、labelLarge 14sp；
         * 选中 = secondaryContainer/onSecondaryContainer，未选中 = 透明底 + 1dp outline 描边。
         * 原实现两处各写一份（主题模式、语言），样式与规范不符，统一收敛到这里。
         */
        /**
         * alpha2.53: 对齐 org.lsposed.manager 的「行 + 当前值 + 下拉菜单」选择器。
         *
         * LSPosed 的主题/语言都不做成排按钮，而是一整行（标题 + 右侧当前值），点开圆角菜单、
         * 选中项填 primary 并带 ✓。此处按同一形态实现，供「主题」「语言」等三选一项使用。
         */
        @JvmStatic
        fun dropdownRow(act: Activity, pal: ThemeUtil.Palette, title: String, sub: String?,
                        items: Array<String>, selected: Int, onPick: (Int) -> Unit): LinearLayout {
            val value = TextView(act)
            value.tag = TAG_DROPDOWN_VALUE
            value.text = if (selected in items.indices) items[selected] else ""
            value.textSize = 14f
            value.setTextColor(pal.onVariant)
            value.isSingleLine = true
            val row = listRow(act, pal, 0, title, sub, value, null)
            row.setTag(R.id.m3_selectable_row, true)
            row.background = roundedPressRipple(act, pal, RADIUS_CARD, RADIUS_CARD)
            // 无说明的下拉行（只有标题 + 当前值）按 56dp 单行节奏排，
            // 与「语言 / Language」那类条目一致；强行撑到 72dp 会显得中间空一块。
            if (sub.isNullOrEmpty()) row.minimumHeight = dp(act, 56)
            // alpha2.53: 菜单跟随手指位置（官方行为）。
            // 触摸点用 OnTouchListener 记录但返回 false，保留行自身的点击/涟漪；
            // 无障碍与键盘触发的 click 没有触摸点，退化为锚到行中心。
            val at = intArrayOf(0, 0)
            var hasAt = false
            // 当前选中态必须可变：否则选完再打开菜单，高亮还停在初始值上
            var cur = selected
            row.setOnTouchListener { v, e ->
                if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
                    at[0] = e.rawX.toInt(); at[1] = e.rawY.toInt(); hasAt = true
                }
                false
            }
            row.setOnClickListener { v ->
                if (!hasAt || v.width == 0) {
                    val loc = IntArray(2)
                    v.getLocationOnScreen(loc)
                    at[0] = loc[0] + v.width / 2
                    at[1] = loc[1] + v.height / 2
                }
                showMenuAt(v, pal, items, cur, { pick ->
                    cur = pick
                    // 右侧「当前值」必须在这里统一就地刷新。
                    // 原先只有部分调用点自己调 setDropdownValue，漏调的行（如「更新通道」）
                    // 选完看不出任何变化，得等整页重建才更新 —— 就是那种「不实时」。
                    value.text = items[pick]
                    onPick(pick)
                }, at[0], at[1])
            }
            return row
        }

        /** alpha2.53: 就地更新下拉行右侧的当前值（不重建页面）。 */
        @JvmStatic
        fun setDropdownValue(row: View, text: String) {
            row.findViewWithTag<TextView>(TAG_DROPDOWN_VALUE)?.text = text
        }

        /**
         * M3 对话框内的动作行（list item）：**前导图标 24dp 单色、无彩色底片、无卡片**。
         *
         * 设置页列表用「彩色圆形底片」是对的（那是 Settings 的分组列表语汇），
         * 但对话框是临时浮层，里面再出现彩色底片会抢掉标题与动作按钮的层级。
         * 官方 dialog 里的动作列表就是：24dp 图标 + 16sp 标题 + 14sp 说明 + chevron。
         */
        @JvmStatic
        fun dialogRow(act: Activity, pal: ThemeUtil.Palette,
                      iconRes: Int, title: String, sub: String?,
                      trailing: View?, onClick: Runnable?): LinearLayout {
            val row = LinearLayout(act)
            row.setTag(R.id.m3_selectable_row, true)
            row.background = roundedPressRipple(act, pal, 14, 14)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            // 与 listRow / switchRow 同一套行高分级：单行 56dp、双行 72dp。
            // 这里原来固定 16dp 垂直内边距，注释掉副标题后行仍按双行撑开。
            val hasSubNav = !sub.isNullOrEmpty()
            val padVNav = dp(act, if (hasSubNav) 8 else 4)
            row.setPadding(dp(act, 16), padVNav, dp(act, 16), padVNav)
            row.minimumHeight = dp(act, if (hasSubNav) 72 else 56)
            if (iconRes != 0) {
                val ic = android.widget.ImageView(act)
                ic.setImageResource(iconRes)
                ic.imageTintList = ColorStateList.valueOf(pal.onVariant)
                val ilp = LinearLayout.LayoutParams(dp(act, 24), dp(act, 24))
                ilp.marginEnd = dp(act, 16)
                row.addView(ic, ilp)
            }
            val labels = LinearLayout(act)
            labels.orientation = LinearLayout.VERTICAL
            val t1 = TextView(act)
            t1.text = title
            t1.textSize = 16f
            t1.setTextColor(pal.onSurface)
            labels.addView(t1, LinearLayout.LayoutParams(-2, -2))
            if (!sub.isNullOrEmpty()) {
                val t2 = TextView(act)
                t2.text = sub
                t2.textSize = 14f
                t2.setTextColor(pal.onVariant)
                labels.addView(t2, LinearLayout.LayoutParams(-2, -2))
            }
            row.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
            if (trailing != null) row.addView(trailing)
            if (onClick != null) row.setOnClickListener { onClick.run() }
            return row
        }

        /** 行组进出的标准动效：MD3e Spring 物理过渡（联动分段圆角刷新）。 */
        @JvmStatic
        fun reveal(v: View, show: Boolean) {
            val target = segmentContainerOf(v) ?: v
            if (show == (target.visibility == View.VISIBLE)) return
            val ctx = target.context
            val group = target.parent as? LinearLayout
            if (!Motion.animationsEnabled(ctx)) {
                target.alpha = if (show) 1f else 0f
                target.translationY = 0f
                target.visibility = if (show) View.VISIBLE else View.GONE
                refreshSegmentedGroup(group)
                return
            }
            val dy = dp(ctx, 8).toFloat()
            val spatial = Motion.defaultSpatialForce(ctx)
            val effects = Motion.defaultEffectsForce(ctx)
            if (show) {
                target.alpha = 0f
                target.translationY = dy
                target.visibility = View.VISIBLE
                refreshSegmentedGroup(group)
                Motion.springTo(target, androidx.dynamicanimation.animation.DynamicAnimation.TRANSLATION_Y, 0f, spatial)
                Motion.springTo(target, androidx.dynamicanimation.animation.DynamicAnimation.ALPHA, 1f, effects)
            } else {
                Motion.springTo(target, androidx.dynamicanimation.animation.DynamicAnimation.TRANSLATION_Y, dy, spatial)
                Motion.springTo(target, androidx.dynamicanimation.animation.DynamicAnimation.ALPHA, 0f, effects) {
                    if (target.alpha < 0.05f) {
                        target.visibility = View.GONE
                        target.translationY = 0f
                        refreshSegmentedGroup(group)
                    }
                }
            }
        }

        /**
         * alpha2.53: LSPosed 同款下拉菜单 —— 圆角 24dp 卡片；选中项 primary 填充 + ✓，未选中透明。
         *
         * [x]/[y] 是屏幕绝对坐标：菜单就出现在用户手指落下的地方（官方行为），
         * 贴边时向屏幕内收，避免被裁掉。
         */
        @JvmStatic
        fun showMenuAt(anchor: View, pal: ThemeUtil.Palette, items: Array<String>,
                       selected: Int, onPick: (Int) -> Unit, x: Int, y: Int) {
            val c = anchor.context
            // ── M3 Expressive「Vertical menu」规范（m3.material.io/components/menus/specs）──
            // 与 baseline 菜单的差别（官方原文 + 实测标注图）：
            //   · 容器是**圆角**的（baseline 是 4dp 方角），标注 16dp
            //   · 选中态**不再横贯整个容器宽度**：菜单项是内缩的圆角块（12dp），
            //     容器四周只留 4dp / 2dp —— 这正是「选中不占满宽度」的实现方式
            //   · 标准配色里选中项是 **tertiaryContainer / onTertiaryContainer**
            //     （baseline 才是 secondaryContainer）
            //   · 容器色 = surfaceContainerLow（比页面底亮一档，靠高程+色差区分）
            // 尺寸：菜单项 48dp、项内左右 12dp、前导图标 20dp、项间距 2dp
            val menuColor = if (pal.amoledOn) pal.card else pal.surfaceContainerLow
            val selBg = pal.tertiaryContainer
            val selFg = pal.onTertiaryContainer
            val blurOn = M3Blur.isEnabled(c)
            val menuContainer = BackdropBlurFrameLayout(c)
            menuContainer.setCornerRadiusPx(dp(c, 16).toFloat())
            menuContainer.blurEnabled = blurOn
            menuContainer.blurRadiusDp = M3Blur.roleBlurRadiusDp(c, M3Blur.SurfaceRole.MENU)
            menuContainer.frostedRole = M3Blur.SurfaceRole.MENU
            menuContainer.frostedBaseColor = menuColor
            menuContainer.fallbackSurfaceColor = if (AppBackground.usesLiveWallpaperWindow(c)) android.graphics.Color.TRANSPARENT else pal.surface
            menuContainer.opaqueColor = menuColor
            menuContainer.tintColor = M3Blur.resolveTintColor(
                    c, menuColor, M3Blur.SurfaceRole.MENU, pal, blurred = true)
            menuContainer.strokeColor = if (blurOn) M3Blur.borderColor(pal, true) else if (pal.amoledOn) pal.cardStroke else 0
            menuContainer.strokeWidthPx = if (blurOn || pal.amoledOn) hairline(c).toFloat() else 0f
            menuContainer.elevation = dp(c, 3).toFloat()
            anchor.rootView?.let { menuContainer.attachBackdrop(it) }

            val menu = LinearLayout(c)
            menu.orientation = LinearLayout.VERTICAL
            menu.setPadding(dp(c, 4), dp(c, 2), dp(c, 4), dp(c, 2))
            menuContainer.addView(menu, android.widget.FrameLayout.LayoutParams(-1, -2))

            val pop = android.widget.PopupWindow(menuContainer,
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, true)
            pop.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
            pop.isOutsideTouchable = true
            pop.elevation = dp(c, 3).toFloat()
            for (i in items.indices) {
                val on = i == selected
                val item = LinearLayout(c)
                item.orientation = LinearLayout.HORIZONTAL
                item.gravity = Gravity.CENTER_VERTICAL
                item.setPadding(dp(c, 12), 0, dp(c, 12), 0)
                val fill = GradientDrawable()
                fill.cornerRadius = dp(c, 12).toFloat()
                fill.setColor(if (on) selBg else 0x00000000)
                val mask = GradientDrawable()
                mask.cornerRadius = dp(c, 12).toFloat()
                mask.setColor(android.graphics.Color.BLACK)
                item.background = android.graphics.drawable.RippleDrawable(
                        ColorStateList.valueOf((pal.onSurface and 0x00FFFFFF) or 0x1F000000), fill, mask)
                val cb = android.widget.ImageView(c)
                cb.setImageDrawable(moduleDrawable(c, R.drawable.ic_check))
                cb.imageTintList = ColorStateList.valueOf(if (on) selFg else 0x00000000)
                // 始终占位（INVISIBLE 而非 GONE）：否则选中项有勾、未选中项没有，
                // 文字会在两种缩进之间横跳，点一下整个菜单的文字就错位了
                cb.visibility = if (on) View.VISIBLE else View.INVISIBLE
                val clp = LinearLayout.LayoutParams(dp(c, 20), dp(c, 20))
                clp.marginEnd = dp(c, 12)
                item.addView(cb, clp)
                val tv = TextView(c)
                tv.text = items[i]
                tv.textSize = 14f
                // 字重比正文高一档（参考界面是 medium，不是更大字号）
                tv.typeface = android.graphics.Typeface.create("sans-serif-medium",
                        android.graphics.Typeface.NORMAL)
                tv.setTextColor(if (on) selFg else pal.onSurface)
                item.addView(tv, LinearLayout.LayoutParams(-2, -2))
                item.setOnClickListener {
                    // M3 退场：缩回 0.9 + 淡出，120ms 后再真正 dismiss
                    menuContainer.animate().alpha(0f).scaleX(0.9f).scaleY(0.9f)
                            .setDuration(Motion.SHORT3)
                            .setInterpolator(Motion.exit())
                            .withEndAction {
                                try { pop.dismiss() } catch (_: Throwable) { }
                            }
                            .start()
                    onPick(i)
                }
                val ilp = LinearLayout.LayoutParams(-1, dp(c, 48))
                if (i > 0) ilp.topMargin = dp(c, 2)
                menu.addView(item, ilp)
            }
            // 先量一次拿到菜单实际尺寸，再夹到屏幕内（贴边不裁切）
            menuContainer.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
            val dm = c.resources.displayMetrics
            // M3 规范：菜单最小宽度 112dp；两侧各留 16dp 边距封顶
            val mw = Math.max(menuContainer.measuredWidth, dp(c, 112))
                    .coerceAtMost(dm.widthPixels - dp(c, 32))
            val mh = menuContainer.measuredHeight
            val m = dp(c, 8)
            // 弹出方式保持原样：**从触摸点弹出**，只夹到屏幕内（贴边不裁切）。
            val px = x.coerceIn(m, (dm.widthPixels - mw - m).coerceAtLeast(m))
            val py = y.coerceIn(m, (dm.heightPixels - mh - m).coerceAtLeast(m))
            pop.width = mw
            pop.height = mh

            anchor.rootView?.let { rv ->
                val rootLoc = IntArray(2)
                rv.getLocationOnScreen(rootLoc)
                menuContainer.setManualOffset(px - rootLoc[0], py - rootLoc[1])
            }

            // M3 入场：从触摸点所在的那个角长出来（fadeIn + scaleIn 0.8，emphasized decelerate）
            menuContainer.pivotX = (x - px).coerceIn(0, mw).toFloat()
            menuContainer.pivotY = (y - py).coerceIn(0, mh).toFloat()
            menuContainer.alpha = 0f
            menuContainer.scaleX = 0.8f
            menuContainer.scaleY = 0.8f

            pop.showAtLocation(anchor.rootView, Gravity.NO_GRAVITY, px, py)

            menuContainer.animate()
                    .alpha(1f).scaleX(1f).scaleY(1f)
                    .setDuration(Motion.SHORT3)
                    .setInterpolator(Motion.enter())
                    .start()
        }

        /**
         * M3 官方加载行：LoadingIndicator + 文字（material 1.14 新增组件）。
         * 用于真正耗时的后台任务占位（root 探测、模块 PING、日志打包等）——
         * 取代原先只有一行「正在检查…」文字、没有任何进度反馈的写法。
         */
        @JvmStatic
        fun loadingRow(c: Context, pal: ThemeUtil.Palette, text: String): LinearLayout {
            val row = LinearLayout(c)
            row.setTag(R.id.m3_selectable_row, true)
            row.background = roundedPressRipple(c, pal, RADIUS_CARD, RADIUS_CARD)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER
            val ind = com.google.android.material.loadingindicator.LoadingIndicator(c)
            ind.indicatorSize = dp(c, 20)
            ind.setIndicatorColor(pal.primary)
            row.addView(ind, LinearLayout.LayoutParams(dp(c, 24), dp(c, 24)))
            row.addView(View(c), LinearLayout.LayoutParams(dp(c, 10), 1))
            val t = TextView(c)
            t.text = text
            t.textSize = 14f
            t.setTextColor(pal.onVariant)
            row.addView(t, LinearLayout.LayoutParams(-2, -2))
            return row
        }

        /**
         * M3 Filled 按钮：官方 MaterialButton，尺寸/形状/内边距全部交给主题里的
         * Widget.Material3Expressive.Button（material 1.14 起生效）。
         *
         * 不再手写 padding / 圆角：expressive 用 materialSizeOverlay 决定尺寸档
         * （当前 Small：视觉 40dp + insetTop/Bottom 各 4dp = 48dp 触摸区），并用
         * m3expressive_button_shape_state_list 做按下形变；手写这些值会把它覆盖掉。
         * 另注：MaterialButton 不实现 minHeight，写 View.setMinimumHeight 是空操作。
         */
        @JvmStatic
        fun filledButton(act: Activity, pal: ThemeUtil.Palette, text: String,
                         l: View.OnClickListener): TextView {
            val b = MaterialButton(act)
            b.text = text
            b.textSize = 14f
            b.setTextColor(pal.onPrimary)
            b.backgroundTintList = ColorStateList.valueOf(pal.primary)
            b.gravity = Gravity.CENTER
            b.setOnClickListener(l)
            return b
        }

        /** 官方 Text Button（M3 Expressive）：行尾次要动作，无容器无描边，primary 文字。 */
        @JvmStatic
        fun textActionButton(c: Context, pal: ThemeUtil.Palette, text: String,
                             onClick: View.OnClickListener): MaterialButton {
            val b = MaterialButton(android.view.ContextThemeWrapper(
                    c, R.style.ThemeOverlay_FxxkMoondrop_ButtonText))
            b.text = text
            b.setTextColor(pal.primary)
            b.isAllCaps = false
            b.gravity = Gravity.CENTER
            b.setOnClickListener(onClick)
            return b
        }


        /** M3 Filled Tonal Button（次要强动作，如次级操作 / 检测更新） */
        @JvmStatic
        fun tonalButton(act: Activity, pal: ThemeUtil.Palette, text: String,
                        l: View.OnClickListener): MaterialButton {
            val b = MaterialButton(act)
            b.text = text
            b.textSize = 14f
            b.isAllCaps = false
            b.setTextColor(pal.onSecondaryContainer)
            b.backgroundTintList = ColorStateList.valueOf(pal.secondaryContainer)
            b.gravity = Gravity.CENTER
            b.setOnClickListener(l)
            return b
        }

        /**
         * M3 Expressive 弹簧形状插值：支持 未选中(idleDp) / 选中(checkedDp) / 按下(pressedDp) 三态圆角切换。
         */
        @JvmStatic
        @JvmOverloads
        fun attachPressMorph(c: Context, v: View, idleDp: Float, pressedDp: Float, checkedDp: Float = idleDp) {
            val btn = v as? MaterialButton ?: return
            val density = c.resources.displayMetrics.density
            fun restPx(): Float = (if (btn.isChecked) checkedDp else idleDp) * density
            var cur = restPx()
            val holder = androidx.dynamicanimation.animation.FloatValueHolder(cur)
            var anim: androidx.dynamicanimation.animation.SpringAnimation? = null

            fun applyCorner(px: Float) {
                cur = px
                holder.value = px
                btn.shapeAppearanceModel = btn.shapeAppearanceModel.toBuilder()
                        .setAllCornerSizes(px).build()
            }

            fun animateTo(targetPx: Float) {
                anim?.cancel()
                if (!Motion.animationsEnabled(c)) {
                    applyCorner(targetPx)
                    return
                }
                holder.value = cur
                val force = Motion.fastSpatialForce(c)
                anim = androidx.dynamicanimation.animation.SpringAnimation(holder).apply {
                    spring = androidx.dynamicanimation.animation.SpringForce(targetPx)
                            .setStiffness(force.stiffness)
                            .setDampingRatio(force.dampingRatio)
                    minimumVisibleChange = 0.5f
                    addUpdateListener { _, value, _ ->
                        cur = value
                        btn.shapeAppearanceModel = btn.shapeAppearanceModel.toBuilder()
                                .setAllCornerSizes(value).build()
                    }
                    start()
                }
            }

            applyCorner(cur)
            btn.addOnCheckedChangeListener { _, _ ->
                val target = restPx()
                if (!Motion.animationsEnabled(c) || !btn.isLaidOut) {
                    anim?.cancel()
                    applyCorner(target)
                } else {
                    animateTo(target)
                }
                btn.post {
                    if (anim?.isRunning == true) {
                        btn.shapeAppearanceModel = btn.shapeAppearanceModel.toBuilder()
                                .setAllCornerSizes(cur).build()
                    } else {
                        applyCorner(restPx())
                    }
                }
            }
            btn.setOnTouchListener { _, e ->
                when (e.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> animateTo(pressedDp * density)
                    android.view.MotionEvent.ACTION_UP,
                    android.view.MotionEvent.ACTION_CANCEL -> animateTo(restPx())
                }
                false
            }
        }

        /**
         * 官方 M3 Expressive Icon Button（toggle 用法）：未选正圆 → 选中圆角方(14dp) → 按下收缩(10dp)。
         */
        @JvmStatic
        fun iconToggle(c: Context, pal: ThemeUtil.Palette,
                       icon: android.graphics.drawable.Drawable?,
                       sizeDp: Int = 56, iconDp: Int = 28): android.widget.FrameLayout {
            val holder = android.widget.FrameLayout(c)
            val btn = MaterialButton(c, null, com.google.android.material.R.attr.materialIconButtonStyle)
            btn.text = ""
            btn.isCheckable = true
            btn.insetLeft = 0
            btn.insetRight = 0
            btn.insetTop = 0
            btn.insetBottom = 0
            btn.setPadding(0, 0, 0, 0)
            btn.tag = "it_btn"
            attachPressMorph(c, btn, sizeDp / 2f, 10f, 14f)
            btn.backgroundTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(pal.primary, pal.container))
            holder.addView(btn, android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT))
            val iv = android.widget.ImageView(c)
            iv.tag = "it_img"
            iv.isClickable = false
            iv.setImageDrawable(icon)
            holder.addView(iv, android.widget.FrameLayout.LayoutParams(
                    dp(c, iconDp), dp(c, iconDp), Gravity.CENTER))
            holder.minimumWidth = dp(c, sizeDp)
            holder.minimumHeight = dp(c, sizeDp)
            return holder
        }

        /**
         * M3（expressive）动作按钮：**不手写尺寸与形状**。
         *
         * Widget.Material3Expressive.Button 由 materialSizeOverlay 决定尺寸档
         * （视觉 40dp + 上下 inset 各 4dp = **48dp 触摸区**），形状走
         * m3expressive_button_shape_state_list（按下有官方形变）。
         * 旧的 makeButton / makeM3Button 把 insetTop/Bottom 归零、又手写 cornerRadius=20dp
         * 和 minHeight=40dp，等于把尺寸档和状态形变全盖掉：看着一样高，
         * **触摸区只剩 40dp**（低于 48dp 无障碍下限），按下去也没有形变。
         */
        @JvmStatic
        fun actionButton(c: Context, text: String, iconRes: Int,
                         bgColor: Int, fgColor: Int,
                         onClick: View.OnClickListener,
                         medium: Boolean = false): MaterialButton {
            // 尺寸档：Small（默认，视觉 40dp + 4dp inset = 48dp 触摸区）/ Medium（视觉 56dp、字级 16sp、
            // 图标 24dp、左右 24dp，inset 0）。切档只换 SizeOverlay，不手写任何 padding/inset/字号 ——
            // 手写就等于把官方尺寸档覆盖掉（以前的 40dp 触摸区就是这么来的）。
            val ctx: Context = if (medium)
                android.view.ContextThemeWrapper(c, R.style.ThemeOverlay_FxxkMoondrop_ButtonMedium) else c
            val b = MaterialButton(ctx)
            b.text = text
            if (!medium) b.textSize = 14f
            b.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            b.setTextColor(fgColor)
            b.isAllCaps = false
            b.gravity = Gravity.CENTER
            b.backgroundTintList = ColorStateList.valueOf(bgColor)
            if (iconRes != 0) {
                b.setIconResource(iconRes)
                b.iconTint = ColorStateList.valueOf(fgColor)
                b.iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
                if (!medium) {
                    b.iconPadding = dp(c, 8)
                    b.iconSize = dp(c, 18)
                }
            }
            b.setOnClickListener(onClick)
            return b
        }

        /** 底部导航选中 tab：1=概览 / 2=设置 / 3=关于 */
        fun interface OnNavTab {
            fun onTab(id: Int)
        }

        /** M3 底部导航：官方 BottomNavigationView（LSPosed 同款 pill 指示器 + 动态色） */
        @JvmStatic
        fun navBar(act: Activity, pal: ThemeUtil.Palette, selectedTab: Int,
                   onTab: OnNavTab): BottomNavigationView {
            val nav = BottomNavigationView(act)
            nav.setBackgroundColor(pageBackgroundColor(act, pal))
            Lang.refresh(act)
            val nm = nav.menu
            nm.add(0, 1, 0, Lang.t("概览", "Overview")).setIcon(R.drawable.ic_home)
            nm.add(0, 2, 0, Lang.t("设置", "Settings")).setIcon(R.drawable.ic_settings)
            nm.add(0, 3, 0, Lang.t("关于", "About")).setIcon(R.drawable.ic_info)
            nav.selectedItemId = selectedTab
            val navTint = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(pal.primary, pal.onVariant))
            nav.setItemIconTintList(navTint)
            nav.setItemTextColor(navTint)
            nav.setItemActiveIndicatorColor(ColorStateList.valueOf(pal.container))
            // 始终回调：BottomNavigationView 点击当前已选中项不会触发 listener，
            // 无需拦截；否则初始 tab 被闭包写死，切回主页时被误吞（alpha2.12 bug 修复）
            nav.setOnItemSelectedListener { item ->
                onTab.onTab(item.itemId)
                true
            }
            return nav
        }

        // ── 官方设置页组件：分区标题 / 分组卡片 / 图标容器列表行 ──
        @JvmStatic
        fun sectionTitle(act: Activity, pal: ThemeUtil.Palette, text: String): TextView {
            val t = TextView(act)
            t.text = text
            t.textSize = 14f
            t.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            // 3.3.1: 完全对齐 rikkax material-preference（LSPosed 设置页同款）。
            //
            // 依据该库 res/values/values.xml + m3_preference_category.xml 实测：
            //   preferenceCategoryTitleTextColor = ?colorPrimary   <- 主色，不是 onVariant
            //   TextAppearance.Rikka.CategoryTitle.Material3      = 14sp
            //   layout_marginTop                                  = 16dp
            //   text paddingTop/Bottom                            = 8dp
            //   左内边距 = listPreferredItemPaddingStart          = 24dp
            //
            // 左 24dp 与列表行内容左边缘**完全对齐**，这是「边距对了」的关键：
            // 分组标题与卡片内文字共用同一条左基准线。
            //
            // top 用 24dp = 16dp(原 marginTop) + 8dp(原 paddingTop)：本标签背景透明，
            // 用 padding 表达 margin 效果一致，且不用改各处 addView 调用。
            t.setTextColor(pal.primary)
            // 3.3.2: 分组标题与卡片的呼吸感。
            //   左 24dp：与卡片内第一列文字同一条基准线（原来 16dp 比卡片内容更靠左，看着"挂"在卡片外）；
            //   上 20dp / 下 10dp：原来下边只有 8dp，标题底部会贴住卡片顶边，
            //   深色下圆角一压就像被卡片吞掉了半行字。
            t.setPadding(dp(act, 24), dp(act, 24), dp(act, 24), dp(act, 8))
            return t
        }

        private const val TAG_SEGMENTED_GROUP = "m3_seg_group"
        private const val TAG_SEGMENT_ITEM = "m3_seg_item"

        /** 分段列表组内相邻两行对接角半径 (dp) 与组内行间距 (dp) */
        const val RADIUS_SEGMENT_INNER = 4
        const val SEGMENT_GAP_DP = 2

        @JvmStatic
        fun segmentedCornerRadiiDp(index: Int, visibleCount: Int): Pair<Int, Int> {
            if (visibleCount <= 1) return RADIUS_CARD to RADIUS_CARD
            val top = if (index == 0) RADIUS_CARD else RADIUS_SEGMENT_INNER
            val bottom = if (index == visibleCount - 1) RADIUS_CARD else RADIUS_SEGMENT_INNER
            return top to bottom
        }

        private fun segmentContainerOf(v: View): View? {
            val p = v.parent as? View ?: return null
            return if (p is BackdropBlurFrameLayout && p.tag == TAG_SEGMENT_ITEM) p else null
        }

        @JvmStatic
        fun refreshSegmentedGroup(group: LinearLayout?) {
            if (group == null || group.tag != TAG_SEGMENTED_GROUP) return
            val c = group.context
            val density = c.resources.displayMetrics.density
            val visible = ArrayList<BackdropBlurFrameLayout>()
            for (i in 0 until group.childCount) {
                val seg = group.getChildAt(i) as? BackdropBlurFrameLayout ?: continue
                if (seg.visibility != View.GONE) visible.add(seg)
            }
            val n = visible.size
            for (i in 0 until n) {
                val seg = visible[i]
                val (topDp, bottomDp) = segmentedCornerRadiiDp(i, n)
                seg.setCornerRadiiPx(cornerRadiiPx(density, topDp, bottomDp))
                applySegmentChildRipple(seg, null, topDp, bottomDp)
                val lp = seg.layoutParams as? LinearLayout.LayoutParams
                if (lp != null) {
                    val wantTop = if (i == 0) 0 else dp(c, SEGMENT_GAP_DP)
                    if (lp.topMargin != wantTop) {
                        lp.topMargin = wantTop
                        seg.layoutParams = lp
                    }
                }
            }
        }

        @JvmStatic
        @JvmOverloads
        fun setRowVisible(v: View, show: Boolean, animate: Boolean = false) {
            if (animate) {
                reveal(v, show)
                return
            }
            val target = segmentContainerOf(v) ?: v
            target.visibility = if (show) View.VISIBLE else View.GONE
            refreshSegmentedGroup(target.parent as? LinearLayout)
        }

        @JvmStatic
        fun iconChipBucket(key: Int): Int = Math.floorMod(key, 3)

        @JvmStatic
        fun iconChipRole(iconRes: Int): Int = when (iconRes) {
            R.drawable.ic_headphones,
            R.drawable.ic_volume_up,
            R.drawable.ic_bluetooth,
            R.drawable.ic_anc_on,
            R.drawable.ic_anc_off,
            R.drawable.ic_anc_passthrough,
            R.drawable.ic_air,
            R.drawable.ic_battery_full,
            R.drawable.ic_devices,
            R.drawable.ic_home,
            R.drawable.ic_sensors,
            R.drawable.ic_touch_app,
            R.drawable.ic_refresh,
            R.drawable.ic_restart_alt -> 0

            R.drawable.ic_info,
            R.drawable.ic_settings,
            R.drawable.ic_settings_ethernet,
            R.drawable.ic_description,
            R.drawable.ic_bug_report,
            R.drawable.ic_code,
            R.drawable.ic_copyright,
            R.drawable.ic_shield,
            R.drawable.ic_visibility_off,
            R.drawable.ic_warning,
            R.drawable.ic_block -> 1

            R.drawable.ic_person,
            R.drawable.ic_group,
            R.drawable.ic_image,
            R.drawable.ic_tune,
            R.drawable.ic_toggle_on,
            R.drawable.ic_bolt,
            R.drawable.ic_ac_unit -> 2

            else -> iconChipBucket(iconRes)
        }

        @JvmStatic
        fun iconChipColors(pal: ThemeUtil.Palette, key: Int): Pair<Int, Int> = when (iconChipRole(key)) {
            0 -> pal.container to pal.onContainer
            1 -> pal.secondaryContainer to pal.onSecondaryContainer
            else -> pal.tertiaryContainer to pal.onTertiaryContainer
        }

        /** Android 16 Settings 分段列表组：单行单张大圆角卡，多行按 2dp 间隙与 28/4dp 分段圆角排布。 */
        @JvmStatic
        fun groupCard(act: Activity, pal: ThemeUtil.Palette, vararg rows: View): View {
            if (rows.size <= 1) {
                val card = buildCardContainer(act, pal, RADIUS_CARD, RADIUS_CARD)
                if (rows.size == 1) {
                    card.addView(rows[0], android.view.ViewGroup.LayoutParams(-1, -2))
                    applySegmentChildRipple(card, pal, RADIUS_CARD, RADIUS_CARD)
                }
                return card
            }
            val group = LinearLayout(act)
            group.orientation = LinearLayout.VERTICAL
            group.tag = TAG_SEGMENTED_GROUP
            for (r in rows) {
                val seg = buildCardContainer(act, pal, RADIUS_CARD, RADIUS_CARD)
                seg.tag = TAG_SEGMENT_ITEM
                if (r.visibility == View.GONE) {
                    seg.visibility = View.GONE
                    r.visibility = View.VISIBLE
                }
                seg.addView(r, android.view.ViewGroup.LayoutParams(-1, -2))
                group.addView(seg, LinearLayout.LayoutParams(-1, -2))
            }
            refreshSegmentedGroup(group)
            return group
        }

        /** 官方列表行：40dp 语义图标容器 + 标题/副标题 + 尾随控件 */
        @JvmStatic
        fun listRow(act: Activity, pal: ThemeUtil.Palette,
                    iconRes: Int, title: String, sub: String?,
                    trailing: View?, onClick: Runnable?): LinearLayout {
            val row = LinearLayout(act)
            val interactive = onClick != null || trailing is android.widget.CompoundButton
            if (interactive) {
                row.setTag(R.id.m3_selectable_row, true)
                row.background = roundedPressRipple(act, pal, RADIUS_CARD, RADIUS_CARD)
            }
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            val hasSub = !sub.isNullOrEmpty()
            val padV = dp(act, if (hasSub) 8 else 4)
            row.setPadding(dp(act, 16), padV, dp(act, 16), padV)
            row.minimumHeight = dp(act, if (hasSub) 72 else 56)
            if (iconRes != 0) {
                val chip = android.widget.FrameLayout(act)
                val (chipBg, chipFg) = iconChipColors(pal, iconRes)
                chip.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(chipBg)
                }
                val ic = android.widget.ImageView(act)
                ic.setImageResource(iconRes)
                ic.imageTintList = ColorStateList.valueOf(chipFg)
                chip.addView(ic, android.widget.FrameLayout.LayoutParams(
                        dp(act, 22), dp(act, 22), Gravity.CENTER))
                val ilp = LinearLayout.LayoutParams(dp(act, 40), dp(act, 40))
                ilp.marginEnd = dp(act, 16)
                row.addView(chip, ilp)
            }
            val labels = LinearLayout(act)
            labels.orientation = LinearLayout.VERTICAL
            val t1 = TextView(act)
            t1.text = title
            t1.textSize = 16f
            t1.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            t1.setTextColor(pal.onSurface)
            labels.addView(t1, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(act, 2) })
            if (!sub.isNullOrEmpty()) {
                val t2 = TextView(act)
                t2.text = sub
                t2.textSize = 14f
                t2.setTextColor(pal.onVariant)
                labels.addView(t2, LinearLayout.LayoutParams(-2, -2))
            }
            row.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
            if (trailing != null) {
                val tlp = LinearLayout.LayoutParams(-2, -2)
                tlp.marginStart = dp(act, 16)
                row.addView(trailing, tlp)
            }
            if (onClick != null) {
                row.setOnClickListener { onClick.run() }
            } else if (trailing is android.widget.CompoundButton) {
                row.setOnClickListener { if (trailing.isEnabled) trailing.toggle() }
            }
            return row
        }

        /** 页面统一入场动效：MD3e spring physics（ANIMATOR_DURATION_SCALE=0 时直接就位）。 */
        @JvmStatic
        fun staggerInContent(content: android.view.ViewGroup?) {
            if (content == null) return
            var host: android.view.ViewGroup? = null
            for (i in 0 until content.childCount) {
                val child = content.getChildAt(i) ?: continue
                if (child.id == R.id.m3_app_bg_host) continue
                if (child is android.view.ViewGroup) {
                    host = child
                    break
                }
            }
            if (host == null) return
            val container = findScrollBody(host) ?: host
            val ctx = container.context
            if (!Motion.animationsEnabled(ctx)) {
                for (i in 0 until container.childCount) {
                    val v = container.getChildAt(i) ?: continue
                    v.alpha = 1f
                    v.translationY = 0f
                }
                return
            }
            val dy = dp(ctx, 10).toFloat()
            val spatial = Motion.defaultSpatialForce(ctx)
            val effects = Motion.defaultEffectsForce(ctx)
            val count = minOf(container.childCount, 8)
            for (i in 0 until container.childCount) {
                val v = container.getChildAt(i) ?: continue
                if (i >= count) {
                    v.alpha = 1f
                    v.translationY = 0f
                    continue
                }
                v.animate().cancel()
                v.alpha = 0f
                v.translationY = dy
                v.postDelayed({
                    Motion.springTo(
                        v,
                        androidx.dynamicanimation.animation.DynamicAnimation.TRANSLATION_Y,
                        0f,
                        spatial,
                        onEnd = { invalidateBlurSubtree(v) }
                    )
                    Motion.springTo(v, androidx.dynamicanimation.animation.DynamicAnimation.ALPHA, 1f, effects)
                }, (i * 30L).coerceAtMost(240L))
            }
        }

        private fun invalidateBlurSubtree(v: android.view.View) {
            if (v is BackdropBlurFrameLayout) {
                v.invalidate()
            }
            if (v is android.view.ViewGroup) {
                for (i in 0 until v.childCount) {
                    val child = v.getChildAt(i) ?: continue
                    invalidateBlurSubtree(child)
                }
            }
        }

        /** 深度优先找 ScrollView，返回它的内容容器。 */
        private fun findScrollBody(v: android.view.View): android.view.ViewGroup? {
            if (v is android.widget.ScrollView) return v.getChildAt(0) as? android.view.ViewGroup
            if (v is android.view.ViewGroup) {
                for (i in 0 until v.childCount) {
                    val child = v.getChildAt(i) ?: continue
                    val r = findScrollBody(child)
                    if (r != null) return r
                }
            }
            return null
        }
    }
}

/**
 * M3 / M3 Expressive Motion 规范 token 与 Spring 物理引擎。
 */
object Motion {
    /** 小元件状态切换（开关、指示器形变） */
    const val SHORT2 = 100L
    /** 菜单/浮层进出、chip 选择 */
    const val SHORT3 = 150L
    /** 列表行、小型卡片进出 */
    const val SHORT4 = 200L
    /** 面板展开、行组显隐 */
    const val MEDIUM1 = 250L
    /** 大容器、页面级过渡 */
    const val MEDIUM2 = 300L

    /** M3 Expressive Spatial & Effects 弹簧刚度/阻尼规范常数 */
    const val FAST_SPATIAL_STIFFNESS = 1400f
    const val DEFAULT_SPATIAL_STIFFNESS = 700f
    const val SLOW_SPATIAL_STIFFNESS = 300f
    const val SPATIAL_DAMPING = 0.9f
    const val FAST_EFFECTS_STIFFNESS = 3800f
    const val DEFAULT_EFFECTS_STIFFNESS = 1600f
    const val SLOW_EFFECTS_STIFFNESS = 800f
    const val EFFECTS_DAMPING = 1.0f

    /** emphasized-decelerate：进场曲线 */
    private val EMPH_DECEL = android.view.animation.PathInterpolator(0.05f, 0.7f, 0.1f, 1f)
    /** emphasized-accelerate：退场曲线 */
    private val EMPH_ACCEL = android.view.animation.PathInterpolator(0.3f, 0f, 0.8f, 0.15f)

    private val activeSprings = java.util.WeakHashMap<
        View,
        MutableMap<
            androidx.dynamicanimation.animation.DynamicAnimation.ViewProperty,
            androidx.dynamicanimation.animation.SpringAnimation
        >
    >()

    /** 进场缓动（配 SHORT3/SHORT4/MEDIUM1/MEDIUM2） */
    @JvmStatic fun enter(): android.view.animation.Interpolator = EMPH_DECEL
    /** 退场缓动 */
    @JvmStatic fun exit(): android.view.animation.Interpolator = EMPH_ACCEL

    @JvmStatic
    fun animationsEnabled(c: Context): Boolean = try {
        android.provider.Settings.Global.getFloat(
                c.contentResolver,
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
                1f) != 0f
    } catch (_: Throwable) {
        true
    }

    private fun resolveForce(c: Context, attrRes: Int, fallbackStiffness: Float, fallbackDamping: Float):
            androidx.dynamicanimation.animation.SpringForce {
        val fallback = androidx.dynamicanimation.animation.SpringForce()
                .setStiffness(fallbackStiffness)
                .setDampingRatio(fallbackDamping)
        return try {
            val resolved = com.google.android.material.motion.MotionUtils.resolveThemeSpringForce(c, attrRes, 0)
            if (resolved.stiffness > 0f) resolved else fallback
        } catch (_: Throwable) {
            fallback
        }
    }

    @JvmStatic
    fun fastSpatialForce(c: Context): androidx.dynamicanimation.animation.SpringForce =
            resolveForce(c, com.google.android.material.R.attr.motionSpringFastSpatial, FAST_SPATIAL_STIFFNESS, SPATIAL_DAMPING)

    @JvmStatic
    fun defaultSpatialForce(c: Context): androidx.dynamicanimation.animation.SpringForce =
            resolveForce(c, com.google.android.material.R.attr.motionSpringDefaultSpatial, DEFAULT_SPATIAL_STIFFNESS, SPATIAL_DAMPING)

    @JvmStatic
    fun fastEffectsForce(c: Context): androidx.dynamicanimation.animation.SpringForce =
            resolveForce(c, com.google.android.material.R.attr.motionSpringFastEffects, FAST_EFFECTS_STIFFNESS, EFFECTS_DAMPING)

    @JvmStatic
    fun defaultEffectsForce(c: Context): androidx.dynamicanimation.animation.SpringForce =
            resolveForce(c, com.google.android.material.R.attr.motionSpringDefaultEffects, DEFAULT_EFFECTS_STIFFNESS, EFFECTS_DAMPING)

    @JvmStatic
    @JvmOverloads
    fun springTo(
        view: View,
        property: androidx.dynamicanimation.animation.DynamicAnimation.ViewProperty,
        target: Float,
        force: androidx.dynamicanimation.animation.SpringForce,
        onEnd: (() -> Unit)? = null
    ) {
        val map = activeSprings.getOrPut(view) { HashMap() }
        map.remove(property)?.cancel()
        if (!animationsEnabled(view.context)) {
            property.setValue(view, target)
            onEnd?.invoke()
            return
        }
        val anim = androidx.dynamicanimation.animation.SpringAnimation(view, property)
        anim.spring = androidx.dynamicanimation.animation.SpringForce(target)
                .setStiffness(force.stiffness)
                .setDampingRatio(force.dampingRatio)
        map[property] = anim
        anim.addEndListener { a, canceled, _, _ ->
            if (map[property] === a) map.remove(property)
            if (!canceled) onEnd?.invoke()
        }
        anim.start()
    }
}
