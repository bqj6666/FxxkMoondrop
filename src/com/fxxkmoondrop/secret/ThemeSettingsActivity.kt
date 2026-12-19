package com.fxxkmoondrop.secret

import android.app.Activity
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * 主题设置（二级页）。
 *
 * 对齐 LSPosed「主题设置」的信息层级：主题 / 强调色 / 调色规范 / 调色板风格 / 背景与模糊 / 界面缩放
 * 全部收在这一页，设置页只留一个入口 —— 避免外观分组被七八行下拉撑爆。
 */
@Suppress("DEPRECATION")
class ThemeSettingsActivity : BaseActivity() {

    companion object {
        private const val REQ_PICK_BG = 4101
    }

    private lateinit var pal: ThemeUtil.Palette
    private lateinit var body: LinearLayout
    private var pendingBgPick = false

    private val recreateRunnable = Runnable {
        if (!isFinishing && !isDestroyed) recreateSmooth()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pal = ThemeUtil.Palette(this)
        val page = M3Ui.largeHeaderPageWithBack(this, pal,
                Lang.t("主题设置", "Theme settings")) { finish() }
        body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        // 与设置页同一套版心：左右 12dp、上下 16/24dp。
        // 不设的话卡片会直接贴到屏幕边缘，浅色下看不出、深色下像被切掉一条。
        body.setPadding(dp(12), dp(16), dp(12), dp(24))
        rebuild()
        page.sv.addView(body, LinearLayout.LayoutParams(-1, -2))
        setContentView(page.container)
        M3Ui.fitSystemBars(this, pal)
    }

    override fun onDestroy() {
        if (::body.isInitialized) {
            body.removeCallbacks(recreateRunnable)
        }
        super.onDestroy()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun sp() = getSharedPreferences("cfg", MODE_PRIVATE)

    private fun scheduleRecreate(delayMs: Long = 260L) {
        body.removeCallbacks(recreateRunnable)
        body.postDelayed(recreateRunnable, delayMs)
    }

    private fun pickBackgroundImage() {
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "image/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        runCatching { startActivityForResult(intent, REQ_PICK_BG) }.onFailure {
            pendingBgPick = false
            Toast.makeText(this, Lang.t("无法打开图片选择器", "Could not open image picker"), Toast.LENGTH_SHORT).show()
            rebuild()
        }
    }

    @Deprecated("BaseActivity extends android.app.Activity without ComponentActivity registry")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_PICK_BG) return
        val uri = if (resultCode == Activity.RESULT_OK) data?.data else null
        val wasPending = pendingBgPick
        pendingBgPick = false
        if (uri == null) {
            if (wasPending) rebuild()
            return
        }
        Thread {
            val ok = AppBackground.importCustomImage(this, uri)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (ok) {
                    recreateSmooth()
                } else {
                    if (wasPending) rebuild()
                    Toast.makeText(this, Lang.t("无法读取所选图片", "Could not read selected image"), Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun rebuild() {
        body.removeAllViews()

        // ── 主题 ─────────────────────────────────────────────
        body.addView(M3Ui.sectionTitle(this, pal, Lang.t("主题", "Theme")))
        val modeRow = M3Ui.dropdownRow(this, pal,
                Lang.t("主题", "Theme"),
                "",
                arrayOf(Lang.t("跟随系统", "System"), Lang.t("浅色", "Light"), Lang.t("深色", "Dark")),
                ThemeUtil.themeMode(this)) { mi ->
            sp().edit().putInt("theme_mode", mi).commit()
            recreateSmooth()
        }

        // 强调色（种子色）：只在跟固定主色时才显示。
        // 始终建出来、用 visibility 控制，才能在开关切换时走 reveal 的淡入/淡出动画
        // （条件创建 = 只能"啪"地出现或消失，没有过渡）。
        val dynOn = sp().getBoolean("dynamic_color", true)
        val seedRow = buildSeedRow()
        seedRow.visibility = if (dynOn) View.GONE else View.VISIBLE

        body.addView(M3Ui.groupCard(this, pal, modeRow, seedRow), LinearLayout.LayoutParams(-1, -2))

        // ── 配色 ─────────────────────────────────────────────
        body.addView(M3Ui.sectionTitle(this, pal, Lang.t("配色", "Colors")))
        val dynRow = M3Ui.switchRow(this, pal,
                Lang.t("动态取色", "Dynamic color"),
                "",
                themeSwitch("dynamic_color", true, Lang.t("动态取色", "Dynamic color")) { on ->
                    // 立刻播强调色行的显隐动画；palette 重建延后到开关动画结束
                    M3Ui.reveal(seedRow, !on)
                })
        val amoledSw = com.google.android.material.materialswitch.MaterialSwitch(this)
        amoledSw.isChecked = sp().getBoolean("amoled", false)
        amoledSw.contentDescription = "AMOLED"
        M3Ui.standardSwitch(amoledSw, pal)
        amoledSw.setOnCheckedChangeListener { _, checked ->
            AppBackground.setAmoled(this, checked)
            scheduleRecreate()
        }
        val amoledRow = M3Ui.switchRow(this, pal,
                Lang.t("AMOLED 纯黑", "AMOLED pure black"),
                if (AppBackground.isActive(this)) Lang.t("开启将关闭自定义背景", "Turns off custom background") else "",
                amoledSw)
        // 色彩规范：只换 M3 语义角色的 tone 表（颜色），不影响形状与动效。
        val stdRow = M3Ui.dropdownRow(this, pal,
                Lang.t("色彩规范", "Color spec"),
                "",
                ColorSpec.entries.map { Lang.t(it.zh, it.en) }.toTypedArray(),
                ColorSpec.current(this).ordinal) { i ->
            ColorSpec.set(this, ColorSpec.entries[i])
            recreateSmooth()
        }
        val variantRow = M3Ui.dropdownRow(this, pal,
                Lang.t("调色板风格", "Palette style"),
                "",
                M3SchemeVariant.entries.map { Lang.t(it.zh, it.en) }.toTypedArray(),
                M3SchemeVariant.current(this).ordinal) { i ->
            M3SchemeVariant.set(this, M3SchemeVariant.entries[i])
            recreateSmooth()
        }
        body.addView(M3Ui.groupCard(this, pal, dynRow, amoledRow, stdRow, variantRow),
                LinearLayout.LayoutParams(-1, -2))

        // ── 背景与模糊 ────────────────────────────────────────
        body.addView(M3Ui.sectionTitle(this, pal, Lang.t("背景与模糊", "Background & blur")))
        val curBgMode = AppBackground.effectiveMode(this)
        val bgActive = curBgMode != AppBackground.MODE_DEFAULT
        val bgModeRow = M3Ui.dropdownRow(this, pal,
                Lang.t("应用背景", "App background"),
                null,
                arrayOf(
                        Lang.t("默认", "Default"),
                        Lang.t("自定义图片", "Custom image"),
                        Lang.t("跟随系统壁纸", "System wallpaper")
                ),
                curBgMode) { pick ->
            when (pick) {
                AppBackground.MODE_DEFAULT -> {
                    AppBackground.setMode(this, AppBackground.MODE_DEFAULT)
                    recreateSmooth()
                }
                AppBackground.MODE_CUSTOM -> {
                    if (AppBackground.hasCustomImage(this)) {
                        AppBackground.setMode(this, AppBackground.MODE_CUSTOM)
                        recreateSmooth()
                    } else {
                        pendingBgPick = true
                        pickBackgroundImage()
                    }
                }
                AppBackground.MODE_WALLPAPER -> {
                    RootShell.retryNow()
                    AppBackground.setMode(this, AppBackground.MODE_WALLPAPER)
                    recreateSmooth()
                }
            }
        }
        val changeBgRow = M3Ui.navRow(this, pal, 0,
                Lang.t("更换背景图片", "Change background"),
                null,
                Runnable {
                    pendingBgPick = false
                    pickBackgroundImage()
                })
        changeBgRow.visibility = if (curBgMode == AppBackground.MODE_CUSTOM) View.VISIBLE else View.GONE

        val curBgBlur = AppBackground.bgBlurRadiusDp(this)
        val (bgBlurWrap, bgBlurValTv, bgBlurSlider) = buildSliderRow(
                Lang.t("背景模糊", "Background blur"),
                "${curBgBlur}dp",
                AppBackground.MIN_BG_BLUR_DP.toFloat(),
                AppBackground.MAX_BG_BLUR_DP.toFloat(),
                2f,
                curBgBlur.toFloat()) { v -> "${v.toInt()}dp" }
        bgBlurWrap.visibility = if (bgActive) View.VISIBLE else View.GONE
        bgBlurSlider.addOnChangeListener { _, v, fromUser ->
            if (!fromUser) return@addOnChangeListener
            val r = v.toInt()
            AppBackground.setBgBlurRadiusDp(this, r)
            bgBlurValTv.text = "${r}dp"
            AppBackground.refreshLiveBlur(this, pal)
        }

        val curBgAlpha = AppBackground.bgTransparencyPercent(this)
        val (bgAlphaWrap, bgAlphaValTv, bgAlphaSlider) = buildSliderRow(
                Lang.t("背景透明度", "Background transparency"),
                "$curBgAlpha%",
                AppBackground.MIN_BG_TRANSPARENCY.toFloat(),
                AppBackground.MAX_BG_TRANSPARENCY.toFloat(),
                5f,
                curBgAlpha.toFloat()) { v -> "${v.toInt()}%" }
        bgAlphaWrap.visibility = if (bgActive) View.VISIBLE else View.GONE
        bgAlphaSlider.addOnChangeListener { _, v, fromUser ->
            if (!fromUser) return@addOnChangeListener
            val p = v.toInt()
            AppBackground.setBgTransparencyPercent(this, p)
            bgAlphaValTv.text = "$p%"
            AppBackground.refreshLiveBlur(this, pal)
        }

        val blurOn = M3Blur.isEnabled(this)
        val curAlpha = M3Blur.transparencyPercent(this)
        val (blurAlphaWrap, alphaValTv, alphaSlider) = buildSliderRow(
                Lang.t("模糊透明度", "Blur transparency"),
                "$curAlpha%",
                M3Blur.MIN_TRANSPARENCY.toFloat(),
                M3Blur.MAX_TRANSPARENCY.toFloat(),
                5f,
                curAlpha.toFloat()) { v -> "${v.toInt()}%" }
        blurAlphaWrap.visibility = if (blurOn) View.VISIBLE else View.GONE
        alphaSlider.addOnChangeListener { _, v, fromUser ->
            if (!fromUser) return@addOnChangeListener
            val p = v.toInt()
            M3Blur.setTransparencyPercent(this, p)
            alphaValTv.text = "$p%"
            AppBackground.refreshLiveBlur(this, pal)
        }

        val curRadius = M3Blur.blurRadiusDp(this)
        val (blurRadiusWrap, radiusValTv, radiusSlider) = buildSliderRow(
                Lang.t("模糊强度", "Blur strength"),
                "${curRadius}dp",
                M3Blur.MIN_RADIUS_DP.toFloat(),
                M3Blur.MAX_RADIUS_DP.toFloat(),
                2f,
                curRadius.toFloat()) { v -> "${v.toInt()}dp" }
        blurRadiusWrap.visibility = if (blurOn) View.VISIBLE else View.GONE
        radiusSlider.addOnChangeListener { _, v, fromUser ->
            if (!fromUser) return@addOnChangeListener
            val r = v.toInt()
            M3Blur.setBlurRadiusDp(this, r)
            radiusValTv.text = "${r}dp"
            AppBackground.refreshLiveBlur(this, pal)
        }

        val blurSw = com.google.android.material.materialswitch.MaterialSwitch(this)
        blurSw.isChecked = blurOn
        blurSw.contentDescription = Lang.t("高斯模糊", "Gaussian blur")
        M3Ui.standardSwitch(blurSw, pal)
        blurSw.setOnCheckedChangeListener { _, checked ->
            M3Blur.setEnabled(this, checked)
            M3Ui.reveal(blurAlphaWrap, checked)
            M3Ui.reveal(blurRadiusWrap, checked)
            AppBackground.refreshLiveBlur(this, pal)
            scheduleRecreate()
        }
        val blurRow = M3Ui.switchRow(this, pal,
                Lang.t("高斯模糊", "Gaussian blur"),
                "",
                blurSw)
        body.addView(M3Ui.groupCard(this, pal, bgModeRow, changeBgRow, bgBlurWrap, bgAlphaWrap, blurRow, blurAlphaWrap, blurRadiusWrap),
                LinearLayout.LayoutParams(-1, -2))

        // ── 界面：导航方式 + 界面缩放 ─────────────────────────
        body.addView(M3Ui.sectionTitle(this, pal, Lang.t("界面", "Interface")))
        val navRow = M3Ui.dropdownRow(this, pal,
                Lang.t("导航方式", "Navigation"),
                null,
                arrayOf(Lang.t("悬浮导航栏", "Floating bar"),
                        Lang.t("抽屉菜单", "Navigation drawer")),
                if (sp().getInt("nav_mode", 1) == 1) 0 else 1) { mi ->
            sp().edit().putInt("nav_mode", if (mi == 0) 1 else 0).commit()
            // 只写偏好：主页在 onResume 检测到变化后自己重建，不把用户弹回去
        }
        val scale = ThemeUtil.clampUiScale(sp().getFloat("ui_scale", 1f))
        val (scaleWrap, scaleTxt, scaleSlider) = buildSliderRow(
                Lang.t("界面缩放", "UI scale"),
                "${(scale * 100).toInt()}%",
                0.8f, 1.2f, 0.05f, scale) { v -> "${(v * 100).toInt()}%" }
        scaleSlider.addOnChangeListener { _, v, fromUser ->
            if (!fromUser) return@addOnChangeListener
            sp().edit().putFloat("ui_scale", v).commit()
            scaleTxt.text = "${(v * 100).toInt()}%"
        }
        body.addView(M3Ui.groupCard(this, pal, navRow, scaleWrap), LinearLayout.LayoutParams(-1, -2))
    }

    private fun buildSliderRow(
        title: String,
        initialLabel: String,
        valueFrom: Float,
        valueTo: Float,
        stepSize: Float,
        initialValue: Float,
        labelFormatter: (Float) -> String
    ): Triple<LinearLayout, TextView, com.google.android.material.slider.Slider> {
        val titleRow = LinearLayout(this)
        titleRow.orientation = LinearLayout.HORIZONTAL
        titleRow.gravity = Gravity.CENTER_VERTICAL
        titleRow.setPadding(dp(16), dp(12), dp(16), dp(4))
        val lbl = TextView(this)
        lbl.text = title
        lbl.textSize = 16f
        lbl.typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        lbl.setTextColor(pal.onSurface)
        titleRow.addView(lbl, LinearLayout.LayoutParams(0, -2, 1f))
        val txt = TextView(this)
        txt.text = initialLabel
        txt.textSize = 14f
        txt.setTextColor(pal.onVariant)
        titleRow.addView(txt, LinearLayout.LayoutParams(-2, -2))
        val slider = com.google.android.material.slider.Slider(this)
        slider.valueFrom = valueFrom
        slider.valueTo = valueTo
        slider.stepSize = stepSize
        slider.value = initialValue.coerceIn(valueFrom, valueTo)
        slider.setLabelFormatter(labelFormatter)
        val wrap = LinearLayout(this)
        wrap.orientation = LinearLayout.VERTICAL
        wrap.addView(titleRow, LinearLayout.LayoutParams(-1, -2))
        wrap.addView(slider, LinearLayout.LayoutParams(-1, -2).also {
            it.leftMargin = dp(12); it.rightMargin = dp(12); it.bottomMargin = dp(8)
        })
        return Triple(wrap, txt, slider)
    }

    /** 强调色：五个官方种子色点，选一个即关闭动态取色（与 Material 轨行为一致）。 */
    private fun buildSeedRow(): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(16), dp(12), dp(16), dp(12))
        row.minimumHeight = dp(56)
        val label = TextView(this)
        label.text = Lang.t("强调色", "Accent")
        label.textSize = 14f
        label.typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        label.setTextColor(pal.onSurface)
        row.addView(label, LinearLayout.LayoutParams(0, -2, 1f))
        val cur = ThemeUtil.seed(this)
        ThemeUtil.SEEDS.forEachIndexed { i, color ->
            val hit = android.widget.FrameLayout(this)
            hit.contentDescription = Lang.zhText(this, ThemeUtil.SEED_NAMES[i])
            val mask = GradientDrawable()
            mask.shape = GradientDrawable.OVAL
            mask.setColor(0xFFFFFFFF.toInt())
            hit.background = android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf((pal.onSurface and 0x00FFFFFF) or 0x33000000),
                    null, mask)
            val dot = View(this)
            val dg = GradientDrawable()
            dg.shape = GradientDrawable.OVAL
            dg.setColor(color)
            if (i == cur) dg.setStroke(dp(3), pal.onSurface)
            dot.background = dg
            dot.isClickable = false
            hit.addView(dot, android.widget.FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER))
            hit.setOnClickListener {
                sp().edit().putInt("seed", i).putBoolean("dynamic_color", false).commit()
                recreateSmooth()
            }
            val lp = LinearLayout.LayoutParams(dp(48), dp(48))
            row.addView(hit, lp)
        }
        return row
    }

    /**
     * 主题相关开关：改即写 SP。
     *
     * ⚠️ 不要立刻 [rebirth]：整页重建会当场销毁这个 MaterialSwitch，
     * 滑块动画（约 200ms）根本没机会播完，用户只觉得「点了没有任何反应」。
     * 所以先让开关自己的动画跑完，再用 postDelayed 重建配色。
     */
    private fun themeSwitch(key: String, def: Boolean, label: String,
                            afterChange: ((Boolean) -> Unit)? = null):
            com.google.android.material.materialswitch.MaterialSwitch {
        val sw = com.google.android.material.materialswitch.MaterialSwitch(this)
        sw.isChecked = sp().getBoolean(key, def)
        sw.contentDescription = label
        M3Ui.standardSwitch(sw, pal)
        sw.setOnCheckedChangeListener { _, c ->
            sp().edit().putBoolean(key, c).commit()
            afterChange?.invoke(c)
            scheduleRecreate()
        }
        return sw
    }
}
