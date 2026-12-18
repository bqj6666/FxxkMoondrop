package com.fxxkmoondrop.secret

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.materialswitch.MaterialSwitch

/**
 * 3.1.0: 使用引导（横向分页，每页一个功能分区）。
 *
 * 页面顺序与内容：
 *   1. 关于      —— 应用定位、系统集成前置条件与使用说明。
 *   2. 权限申请  —— 复用 [PermissionChecker]（与权限检测页同一份判定），点击条目直接授权。
 *   3. 连接管理  —— 后台监听、电量通知、后台隐藏。
 *   4. 系统集成  —— 官方降噪面板、蓝牙详情页面板、通知内降噪控制、抗风噪按钮。
 *   5. 耳机控制  —— 概览页提供的各项耳机能力（只读说明）。
 *   6. 适配与诊断—— 自定义映射、弹窗图标、权限检测、日志抓取（只读说明）。
 *
 * 退出规则：第一次启动时仅「跳过」可提前退出；「返回」与系统返回键只回退到上一页，
 * 在第一页不退出（避免误触直接跳过整段引导）。末页「开始使用」为正常完成。
 *
 * 页面内的开关与设置页共用同一份偏好（cfg SP）与同一套副作用，改完立即生效，
 * 不存在第二套状态。不新增任何链路。
 */
class OnboardingActivity : BaseActivity() {

    private lateinit var pal: ThemeUtil.Palette
    private lateinit var pager: ViewPager2
    private lateinit var dots: DotsView
    private lateinit var backBtn: TextView
    private lateinit var nextBtn: TextView
    private lateinit var permBox: LinearLayout
    private var curPage = 0
    private var permLoading = false
    private var welcomeLoading = false
    private lateinit var welcomeBox: LinearLayout
    // 3.2.10: 权限页与欢迎页的内容会整块重建（removeAllViews -> 重新填充），
    // 重建瞬间内容高度归零，ScrollView 的 scrollY 被一起夹到 0。
    // 记下这两页的滚动容器，重建完把位置接回去。
    private var permScroll: ScrollView? = null
    private var welcomeScroll: ScrollView? = null

    /** 全应用唯一的偏好表（与设置页同源）。 */
    private fun sp() = getSharedPreferences("cfg", Context.MODE_PRIVATE)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        pal = ThemeUtil.Palette(this)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(M3Ui.pageBackgroundColor(this, pal))

        // 顶部只有「跳过」：第一次启动时它是唯一的提前退出入口，不放返回箭头。
        root.addView(buildTopRow(), LinearLayout.LayoutParams(-1, -2))

        pager = ViewPager2(this)
        pager.orientation = ViewPager2.ORIENTATION_HORIZONTAL
        pager.adapter = PagesAdapter(buildPages())
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                curPage = position
                syncChrome()
                if (isPermPage(position)) refreshPerms()
                if (position == PAGE_COUNT - 1) refreshWelcome()
            }
        })
        root.addView(pager, LinearLayout.LayoutParams(-1, 0, 1f))

        // 指示器与上方正文、下方按钮各留出间距，避免贴着正文底边。
        dots = DotsView(this)
        val dotsWrap = LinearLayout(this)
        dotsWrap.orientation = LinearLayout.VERTICAL
        dotsWrap.setPadding(0, dp(22), 0, dp(14))
        dotsWrap.addView(dots, LinearLayout.LayoutParams(-1, dp(24)))
        root.addView(dotsWrap, LinearLayout.LayoutParams(-1, -2))

        root.addView(buildBottomBar(), LinearLayout.LayoutParams(-1, -2))
        M3Ui.applyEdgeToEdgePadding(root, dp(24), 0, dp(24), dp(16))
        setContentView(root)
        M3Ui.fitSystemBars(this, pal)
        syncChrome()
        Log.d(TAG, "onboarding shown")
    }

    /**
     * 任何退出路径都记为已读：跳过、开始使用、以及万一被系统回收，
     * 都不会在下次启动时重复弹出。
     */
    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) sp().edit().putBoolean(KEY_DONE, true).apply()
    }

    /**
     * 系统返回键只回退一页，不在第一页退出 —— 第一次使用时提前退出只能走「跳过」。
     */
    @Deprecated("系统返回键按页回退，不退出引导")
    override fun onBackPressed() {
        if (curPage > 0) goTo(curPage - 1) else Unit
    }

    /** 从系统授权页返回后重新读取权限状态。 */
    override fun onResume() {
        super.onResume()
        if (isPermPage(curPage)) refreshPerms()
        if (curPage == PAGE_COUNT - 1) refreshWelcome()
    }

    /** 看完或跳过：记录已读并结束。 */
    private fun done() {
        Log.d(TAG, "onboarding done")
        sp().edit().putBoolean(KEY_DONE, true).apply()
        // 显式把主界面提到前台：首次启动时主界面在引导期间一直处于后台，
        // 若已被系统回收，单靠 finish() 会让整个任务变空、直接退到桌面。
        try {
            startActivity(Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                            or Intent.FLAG_ACTIVITY_CLEAR_TOP
                            or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        } catch (_: Exception) { }
        // 若主界面就在本页下面，CLEAR_TOP 已经把它带回前台（本页随之结束）；
        // 只有在引导是任务根（例如主界面已被系统回收）时才需要自己收尾。
        finish()
    }

    private fun isPermPage(p: Int) = p == PAGE_PERMS

    private fun goTo(p: Int) {
        if (p in 0 until PAGE_COUNT) pager.setCurrentItem(p, true)
    }

    private fun onNext() {
        if (curPage >= PAGE_COUNT - 1) done() else goTo(curPage + 1)
    }

    /**
     * 页码指示器与底部按钮随当前页同步。
     *
     * 指示器只重画、不增删子视图：ViewPager2 会在自己的布局阶段回调 onPageSelected，
     * 此刻改动视图树会因 requestLayout 被吞掉而留下 0 尺寸的子视图（点就画不出来）。
     * 自绘 + invalidate 没有这个问题。
     */
    private fun syncChrome() {
        dots.pages = PAGE_COUNT
        dots.current = curPage
        dots.invalidate()
        // 第一页没有上一页，也没有可退出入口：返回键隐藏，避免被当成「跳过」。
        backBtn.visibility = if (curPage > 0) View.VISIBLE else View.INVISIBLE
        nextBtn.text = if (curPage >= PAGE_COUNT - 1)
            Lang.t(this, "开始使用", "Get started")
        else
            Lang.t(this, "下一步", "Next")
    }

    // ── 页面骨架 ───────────────────────────────────────────────

    private fun buildTopRow(): View {
        val row = FrameLayout(this)
        val skip = M3Ui.textButton(this, pal, Lang.t(this, "跳过", "Skip")) { done() }
        skip.contentDescription = Lang.t(this, "跳过使用引导", "Skip the tour")
        row.addView(skip, FrameLayout.LayoutParams(-2, -2, Gravity.END))
        return row
    }

    private fun buildBottomBar(): View {
        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setPadding(0, dp(4), 0, 0)
        backBtn = M3Ui.textButton(this, pal, Lang.t(this, "返回", "Back")) {
            if (curPage > 0) goTo(curPage - 1)
        }
        bar.addView(backBtn, LinearLayout.LayoutParams(-2, -2))
        bar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        nextBtn = M3Ui.filledButton(this, pal, Lang.t(this, "下一步", "Next")) { onNext() }
        bar.addView(nextBtn, LinearLayout.LayoutParams(-2, -2))
        return bar
    }

    /**
     * 单页骨架：圆形图标 + 标题 + 副标题 + 内容区。
     *
     * 内容区可滚动（页内条目较多时超出屏幕），图标保持居中，
     * 与其它页面的视觉重心一致。
     */
    private fun buildPage(title: String, sub: String, iconRes: Int, body: View?,
                          appIcon: Boolean = false): View {
        val sv = ScrollView(this)
        sv.isFillViewport = true
        sv.overScrollMode = View.OVER_SCROLL_NEVER
        sv.layoutParams = ViewGroup.LayoutParams(-1, -1)

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER_HORIZONTAL
        col.setPadding(0, dp(28), 0, dp(20))

        if (appIcon) {
            // 首页放应用自身图标：无需外加色底，图标本身已带背景与形状。
            val logo = ImageView(this)
            logo.setImageResource(iconRes)
            logo.scaleType = ImageView.ScaleType.FIT_CENTER
            col.addView(logo, LinearLayout.LayoutParams(dp(104), dp(104)))
        } else {
            val circle = FrameLayout(this)
            val cd = GradientDrawable()
            cd.shape = GradientDrawable.OVAL
            cd.setColor(pal.container)
            circle.background = cd
            val ic = ImageView(this)
            ic.setImageResource(iconRes)
            ic.imageTintList = ColorStateList.valueOf(pal.onContainer)
            circle.addView(ic, FrameLayout.LayoutParams(dp(52), dp(52), Gravity.CENTER))
            col.addView(circle, LinearLayout.LayoutParams(dp(112), dp(112)))
        }

        col.addView(spacer(dp(26)))

        val t = TextView(this)
        t.text = title
        t.textSize = 28f
        t.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        t.setTextColor(pal.onSurface)
        t.gravity = Gravity.CENTER
        col.addView(t, LinearLayout.LayoutParams(-1, -2))

        col.addView(spacer(dp(10)))

        val s = TextView(this)
        s.text = sub
        s.textSize = 16f
        s.setTextColor(pal.onVariant)
        s.gravity = Gravity.CENTER
        // M3 typescale bodyLarge = 16sp/24sp（行高比 1.5）。此前是 16sp+4dp ≈ 20sp，
        // 明显紧于规范；引导页副标题是成段文字，按规范行高读起来才不挤。
        s.setLineSpacing(0f, 1.5f)
        col.addView(s, LinearLayout.LayoutParams(-1, -2))

        if (body != null) {
            col.addView(spacer(dp(26)))
            col.addView(body, LinearLayout.LayoutParams(-1, -2))
        }
        sv.addView(col, FrameLayout.LayoutParams(-1, -2))
        return sv
    }

    private fun buildPages(): List<View> {
        val pages = ArrayList<View>()
        pages.add(pageAbout())
        pages.add(pagePerms())
        pages.add(pageConnection())
        pages.add(pageInjection())
        pages.add(pageUpdate())
        pages.add(pageHeadset())
        pages.add(pageTools())
        pages.add(pageWelcome())
        if (pages.size != PAGE_COUNT) Log.w(TAG, "page count mismatch: " + pages.size)
        return pages
    }

    // ── 1. 关于 ───────────────────────────────────────────────

    private fun pageAbout(): View {
        val body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL

        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.setPadding(dp(18), dp(16), dp(18), dp(16))
        card.addView(this.body(Lang.t(this,
                "在应用内、通知栏和系统蓝牙页直接查看电量并控制水月雨耳机。",
                "View battery and control Moondrop earbuds from the app, notifications, and Bluetooth settings.")))
        card.addView(spacer(dp(12)))
        card.addView(this.body(Lang.t(this,
                "弹窗与系统蓝牙集成需在 LSPosed 中启用 FastPairHook（作用域：系统界面、Google Play 服务）；未启用时应用本体仍可正常使用。",
                "Popup and system integration require FastPairHook in LSPosed (System UI & Google Play services). The app still works standalone without it.")))
        body.addView(M3Ui.wrapInCard(this, pal, card), LinearLayout.LayoutParams(-1, -2))

        return buildPage("MoonEar",
                Lang.t(this, "Moondrop 蓝牙耳机助手 · V" + versionName(),
                        "Moondrop earbud assistant · V" + versionName()),
                R.mipmap.ic_launcher, body, appIcon = true)
    }

    // ── 2. 权限申请 ─────────────────────────────────────────────

    private fun pagePerms(): View {
        permBox = LinearLayout(this)
        permBox.orientation = LinearLayout.VERTICAL
        val page = buildPage(Lang.t(this, "权限申请", "Permissions"),
                Lang.t(this, "点击未授权项可直接开启",
                        "Tap any pending item to grant"),
                R.drawable.ic_shield, permBox)
        permScroll = page as? ScrollView
        return page
    }

    /**
     * 重读权限状态。
     *
     * [PermissionChecker.checkAll] 含一次模块 PING 与一次 root 探测，必须离开主线程执行
     * （与权限检测页 [PermissionActivity] 同一套做法）。
     */
    private fun refreshPerms() {
        if (!::permBox.isInitialized || permLoading) return
        permLoading = true
        // 3.2.10: 内容要整块重建，先记住滚动位置，重建完再补回去。
        val keepY = permScroll?.scrollY ?: 0
        permBox.removeAllViews()
        permBox.addView(M3Ui.loadingRow(this, pal, Lang.t(this, "正在检查…", "Checking…")))
        val act = this
        Thread {
            val items = try {
                PermissionChecker.checkAll(act)
            } catch (t: Throwable) {
                emptyList<PermissionChecker.Item>()
            }
            act.runOnUiThread {
                permLoading = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                permBox.removeAllViews()
                // 必要在前、可选在后，各成一组；组内为空则不出标题。
                addPermGroup(act, Lang.t(act, "必要权限", "Required"), items.filter { it.required })
                addPermGroup(act, Lang.t(act, "可选权限", "Optional"), items.filter { !it.required })
                // 就绪时不在这里下结论：整体状态由末页「欢迎使用」统一呈现。
                val missReq = PermissionChecker.countMissingRequired(items)
                if (missReq > 0) {
                    permBox.addView(hint(Lang.tf("还有 %d 项必要权限未开启",
                            "%d required item(s) pending", missReq)))
                }
                restorePageScroll(permScroll, keepY)
            }
        }.start()
    }

    /** 一组权限：组标题 + 每行一张卡片。 */
    private fun addPermGroup(act: Activity, title: String, items: List<PermissionChecker.Item>) {
        if (items.isEmpty()) return
        permBox.addView(groupLabel(title))
        val rows = ArrayList<View>()
        for (it in items) rows.add(permRow(it))
        permBox.addView(M3Ui.groupCard(act, pal, *rows.toTypedArray()))
    }

    /** 分组标题。 */
    private fun groupLabel(text: String): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = 14f
        t.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        t.setTextColor(pal.primary)
        t.setPadding(dp(6), dp(10), dp(6), dp(4))
        return t
    }

    private fun permRow(it: PermissionChecker.Item): View {
        // 就绪 = 绿色圆形背景勾；未就绪保持红色文字，读起来就是个待办。
        val trailing: View = if (it.ok) {
            readyBadge()
        } else {
            val status = TextView(this)
            status.text = Lang.t(this, "待处理", "Pending")
            status.textSize = 14f
            status.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            status.setTextColor(pal.red)
            status
        }
        return M3Ui.listRow(this, pal, 0, it.name, it.detail, trailing, Runnable { fixPerm(it) })
    }

    /**
     * 就绪徽标：绿色圆底 + 白色勾。
     *
     * 尺寸必须落在**内层**圆形上：M3Ui.listRow 会给尾随视图套上它自己的 LayoutParams，
     * 外层再设 layoutParams 会被覆盖，结果被压成图标本身那点大小。
     */
    private fun readyBadge(): View {
        val outer = LinearLayout(this)
        val circle = FrameLayout(this)
        val bg = GradientDrawable()
        bg.shape = GradientDrawable.OVAL
        bg.setColor(pal.green)
        circle.background = bg
        val ic = ImageView(this)
        ic.setImageResource(R.drawable.ic_check)
        // pal.green 深色主题下是浅绿(#8FD89B)，配白勾对比度仅 ~1.8:1；改为按主题取对比色。
        ic.imageTintList = ColorStateList.valueOf(
                if (pal.dark) 0xFF1C1B1F.toInt() else 0xFFFFFFFF.toInt())
        circle.addView(ic, FrameLayout.LayoutParams(dp(17), dp(17), Gravity.CENTER))
        outer.addView(circle, LinearLayout.LayoutParams(dp(30), dp(30)))
        return outer
    }

    /** 缺失项跳转修复：与权限检测页同一套动作（运行时权限 / 电池白名单 / root 重探）。 */
    private fun fixPerm(it: PermissionChecker.Item) {
        try {
            when (it.action) {
                PermissionChecker.ACTION_RUNTIME ->
                    if (it.requestCode == 1) {
                        requestPermissions(arrayOf(android.Manifest.permission.BLUETOOTH_CONNECT,
                                android.Manifest.permission.BLUETOOTH_SCAN), 1)
                    } else if (it.requestCode == 2) {
                        requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 2)
                    }
                PermissionChecker.ACTION_BATTERY -> KeepAlive.requestWhitelist(this)
                PermissionChecker.ACTION_ROOT_RECHECK -> {
                    // root 与模块的负结果可能是「未授权时整体隐藏」，必须给出重试入口；
                    // 探测会 exec（可能弹授权框），绝不能在主线程执行。
                    RootShell.retryNow()
                    EnvProbe.retryHookProbe()
                    permLoading = false
                    refreshPerms()
                }
                else -> toast(it.detail)
            }
        } catch (e: Exception) {
            toast(Lang.t(this, "无法打开授权页面：", "Cannot open the permission page: ") + e.message)
        }
    }

    // ── 3. 连接管理 ─────────────────────────────────────────────

    private fun pageConnection(): View {
        val rows = ArrayList<View>()

        // 后台监听总开关：开启即开始监听，启动 / 开机自动恢复；连上耳机直连 GAIA。
        val swAuto = m3Switch()
        swAuto.isChecked = KeepAlive.enabled(this)
        rows.add(M3Ui.listRow(this, pal, R.drawable.ic_sensors,
                Lang.t(this, "后台监听", "Background monitor"),
                Lang.t(this,
                        "自动发现并连接耳机",
                        "Auto-detect earbuds"),
                swAuto, null))
        swAuto.setOnCheckedChangeListener { _, checked ->
            // 两个偏好键始终同步写入（与设置页一致）；关闭时真正停止服务并取消看门狗。
            KeepAlive.setEnabled(this, checked)
        }

        val swBatt = m3Switch()
        swBatt.isChecked = sp().getBoolean("feat_notif_battery", true)
        rows.add(M3Ui.listRow(this, pal, R.drawable.ic_battery_full,
                Lang.t(this, "电量通知", "Battery notification"),
                Lang.t(this, "常驻显示左右耳电量",
                        "Ongoing L/R battery notification"),
                swBatt, null))
        swBatt.setOnCheckedChangeListener { _, checked ->
            sp().edit().putBoolean("feat_notif_battery", checked).apply()
            // 即时生效：refreshBattery 内部按开关取消或重建（GAIA 未连接时不执行任何操作）。
            DeviceNotif.refreshBattery(this)
        }

        val swBg = m3Switch()
        swBg.isChecked = sp().getBoolean("bg_hide", false)
        rows.add(M3Ui.listRow(this, pal, R.drawable.ic_visibility_off,
                Lang.t(this, "后台隐藏", "Hide in background"),
                Lang.t(this, "切到后台时隐藏任务卡片",
                        "Hide from recents when leaving"),
                swBg, null))
        swBg.setOnCheckedChangeListener { _, checked ->
            sp().edit().putBoolean("bg_hide", checked).apply()
        }

        return buildPage(Lang.t(this, "连接管理", "Connection"),
                Lang.t(this, "后台监听与通知选项",
                        "Background and notification options"),
                R.drawable.ic_sensors, M3Ui.groupCard(this, pal, *rows.toTypedArray()))
    }

    // ── 4. 系统集成 ─────────────────────────────────────────────

    private fun pageInjection(): View {
        val wrap = LinearLayout(this)
        wrap.orientation = LinearLayout.VERTICAL
        val hookOff = !EnvProbe.hookUsable()
        if (hookOff) {
            wrap.addView(hint(Lang.t(this,
                    "FastPairHook 未激活，以下系统集成项暂不可用。",
                    "FastPairHook is inactive; system integrations are disabled.")))
            wrap.addView(spacer(dp(10)))
        }

        val rows = ArrayList<View>()

        val swOfficial = m3Switch()
        swOfficial.isChecked = !hookOff && sp().getBoolean("feat_official_panel", true)
        rows.add(M3Ui.listRow(this, pal, R.drawable.ic_headphones,
                Lang.t(this, "官方降噪面板", "Official noise-control panel"),
                Lang.t(this, "Google Fast Pair 降噪控制",
                        "Google Fast Pair noise controls"),
                swOfficial, null))
        if (!hookOff) swOfficial.setOnCheckedChangeListener { _, c ->
            sp().edit().putBoolean("feat_official_panel", c).apply()
        }

        val swDetail = m3Switch()
        swDetail.isChecked = !hookOff && sp().getBoolean("feat_detail_panel", true)
        rows.add(M3Ui.listRow(this, pal, R.drawable.ic_tune,
                Lang.t(this, "蓝牙详情页面板", "Bluetooth details panel"),
                Lang.t(this, "系统蓝牙详情页控制卡片",
                        "Controls in system Bluetooth settings"),
                swDetail, null))
        if (!hookOff) swDetail.setOnCheckedChangeListener { _, c ->
            sp().edit().putBoolean("feat_detail_panel", c).apply()
        }

        val swNotifAnc = m3Switch()
        swNotifAnc.isChecked = sp().getBoolean("feat_notif_anc", true)
        rows.add(M3Ui.listRow(this, pal, R.drawable.ic_anc_on,
                Lang.t(this, "通知栏降噪控制", "Notification ANC controls"),
                null,
                swNotifAnc, null))
        swNotifAnc.setOnCheckedChangeListener { _, c ->
            sp().edit().putBoolean("feat_notif_anc", c).apply()
            DeviceNotif.refreshAnc(this)
        }

        val swWind = m3Switch()
        swWind.isChecked = sp().getBoolean("show_wind", true)
        rows.add(M3Ui.listRow(this, pal, R.drawable.ic_air,
                Lang.t(this, "显示抗风噪按钮", "Wind-noise button"),
                null,
                swWind, null))
        swWind.setOnCheckedChangeListener { _, c -> sp().edit().putBoolean("show_wind", c).apply() }

        wrap.addView(M3Ui.groupCard(this, pal, *rows.toTypedArray()))

        if (hookOff) {
            // 置灰而非隐藏：用户需要知道存在该功能，以及当前为何不可用。
            for (r in rows) r.alpha = 0.45f
            for (sw in listOf(swOfficial, swDetail)) {
                sw.isEnabled = false
                sw.isClickable = false
            }
        }

        return buildPage(Lang.t(this, "系统集成", "System integration"),
                Lang.t(this, "接入系统界面与弹窗",
                        "System UI and popup options"),
                R.drawable.ic_tune, wrap)
    }

    // ── 5. 更新（3.2.11 新增）───────────────────────────────────

    /**
     * 联网检查更新。
     *
     * 与设置页共用同一份 SP（UpdateChecker 内部统一读写），两处必须双向同步 ——
     * 这里改了，设置页那一项也要跟着变。
     * 默认**关闭**：不替用户决定是否让应用联网。
     */
    private fun pageUpdate(): View {
        val wrap = LinearLayout(this)
        wrap.orientation = LinearLayout.VERTICAL

        val rows = ArrayList<View>()

        val swNet = m3Switch()
        swNet.isChecked = UpdateChecker.isEnabled(this)
        rows.add(M3Ui.listRow(this, pal, R.drawable.ic_settings_ethernet,
                Lang.t(this, "检查更新", "Check for updates"),
                Lang.t(this, "从 GitHub 获取新版本",
                        "Check GitHub releases"),
                swNet, null))
        wrap.addView(M3Ui.groupCard(this, pal, *rows.toTypedArray()))

        // 开关打开后才出现通道选择，避免默认关时摆一堆用不上的选项
        val chIdx = if (UpdateChecker.channel(this) == UpdateChecker.Channel.PRERELEASE) 1 else 0
        val rowChannel = M3Ui.dropdownRow(this, pal,
                Lang.t(this, "更新通道", "Update channel"),
                null,
                arrayOf(Lang.t(this, "正式版", "Stable"), Lang.t(this, "预发布", "Pre-release")),
                chIdx) { mi ->
            UpdateChecker.setChannel(this,
                    if (mi == 1) UpdateChecker.Channel.PRERELEASE else UpdateChecker.Channel.STABLE)
        }
        val chanHolder = LinearLayout(this)
        chanHolder.orientation = LinearLayout.VERTICAL
        chanHolder.visibility = if (swNet.isChecked) View.VISIBLE else View.GONE
        // 行本体没有背景，卡片由 groupCard 提供（与上面那行开关同一种视觉）
        chanHolder.addView(M3Ui.groupCard(this, pal, rowChannel),
                LinearLayout.LayoutParams(-1, -2))

        swNet.setOnCheckedChangeListener { _, checked ->
            UpdateChecker.setEnabled(this, checked)
            M3Ui.reveal(chanHolder, checked)
        }

        wrap.addView(spacer(dp(12)))
        wrap.addView(chanHolder, LinearLayout.LayoutParams(-1, -2))
        wrap.addView(spacer(dp(12)))
        wrap.addView(hint(Lang.t(this,
                "仅查询 GitHub 公开接口，不上传任何设备数据。",
                "Queries GitHub's public API only; no device data is sent.")))
        return buildPage(Lang.t(this, "更新", "Updates"),
                Lang.t(this, "新版本检查与更新通道",
                        "Update checks and release channel"),
                R.drawable.ic_refresh, wrap)
    }

    // ── 5. 耳机控制 ─────────────────────────────────────────────

    private fun pageHeadset(): View {
        val rows = arrayOf(
                M3Ui.listRow(this, pal, R.drawable.ic_anc_on,
                        Lang.t(this, "降噪控制", "Noise control"),
                        Lang.t(this, "在应用、通知栏与系统界面间同步切换档位",
                                "Switch modes across the app, notification, and system UI"),
                        null, null),
                M3Ui.listRow(this, pal, R.drawable.ic_track_full,
                        Lang.t(this, "空间音频", "Spatial audio"),
                        Lang.t(this, "开关与头部追踪模式同步到耳机",
                                "Toggle spatial audio and head tracking"),
                        null, null),
                M3Ui.listRow(this, pal, R.drawable.ic_gain_2,
                        Lang.t(this, "增益与指示灯", "Gain & indicator"),
                        Lang.t(this, "直接调节输出增益与耳机指示灯开关",
                                "Adjust output gain and indicator light"),
                        null, null),
                M3Ui.listRow(this, pal, R.drawable.ic_battery_full,
                        Lang.t(this, "电量信息", "Battery"),
                        Lang.t(this, "显示左右耳电量、设备地址与型号档案",
                                "View L/R battery, address, and model profile"),
                        null, null))
        return buildPage(Lang.t(this, "耳机控制", "Headset control"),
                Lang.t(this, "概览页集中管理耳机功能",
                        "Manage earbud controls on the overview page"),
                R.drawable.ic_headphones, M3Ui.groupCard(this, pal, *rows))
    }

    // ── 6. 适配与诊断 ───────────────────────────────────────────

    private fun pageTools(): View {
        val rows = arrayOf(
                M3Ui.listRow(this, pal, R.drawable.ic_tune,
                        Lang.t(this, "自定义映射", "Custom mapping"),
                        Lang.t(this, "修改档位设备码与追踪模式名称",
                                "Adjust level codes and tracking labels"),
                        null, null),
                M3Ui.listRow(this, pal, R.drawable.ic_image,
                        Lang.t("弹窗图标", "Popup icon"),
                        Lang.t(this, "替换 Google Fast Pair 弹窗中的耳机图标",
                                "Customize the earbud icon in Google Fast Pair"),
                        null, null),
                M3Ui.listRow(this, pal, R.drawable.ic_shield,
                        Lang.t(this, "权限检测", "Permission check"),
                        Lang.t(this, "检查蓝牙、通知与模块运行状态",
                                "Inspect Bluetooth, notification, and module status"),
                        null, null),
                M3Ui.listRow(this, pal, R.drawable.ic_description,
                        Lang.t(this, "导出日志", "Export logs"),
                        Lang.t(this, "打包诊断日志为 ZIP",
                                "Save diagnostics as ZIP"),
                        null, null))
        return buildPage(Lang.t(this, "适配与诊断", "Adaptation & tools"),
                Lang.t(this, "适配与排查工具",
                        "Adaptation and troubleshooting"),
                R.drawable.ic_description, M3Ui.groupCard(this, pal, *rows))
    }

    // ── 7. 欢迎使用 ─────────────────────────────────────────────

    private fun pageWelcome(): View {
        welcomeBox = LinearLayout(this)
        welcomeBox.orientation = LinearLayout.VERTICAL
        val page = buildPage(Lang.t(this, "准备就绪", "Ready"),
                Lang.t(this, "当前环境状态",
                        "Current status"),
                R.drawable.ic_check, welcomeBox)
        welcomeScroll = page as? ScrollView
        return page
    }

    /**
     * 刷新末页总览。
     *
     * 与权限页同源取数（[PermissionChecker] 含一次模块 PING 与一次 root 探测，必须离开主线程），
     * 只呈现结论，不重复列出每一项权限。
     */
    private fun refreshWelcome() {
        if (!::welcomeBox.isInitialized || welcomeLoading) return
        welcomeLoading = true
        // 3.2.10: 同权限页 —— 重建前记住滚动位置。
        val keepY = welcomeScroll?.scrollY ?: 0
        welcomeBox.removeAllViews()
        welcomeBox.addView(M3Ui.loadingRow(this, pal, Lang.t(this, "正在检查…", "Checking…")))
        val act = this
        Thread {
            val items = try {
                PermissionChecker.checkAll(act)
            } catch (t: Throwable) {
                emptyList<PermissionChecker.Item>()
            }
            val hookOk = try {
                EnvProbe.isFastPairHookActive(act)
            } catch (t: Throwable) {
                false
            }
            act.runOnUiThread {
                welcomeLoading = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                welcomeBox.removeAllViews()
                val missReq = PermissionChecker.countMissingRequired(items)
                val missOpt = PermissionChecker.countMissing(items) - missReq
                val reqTotal = items.count { it.required }
                val optTotal = items.size - reqTotal
                val rows = arrayOf(
                        summaryRow(Lang.t(act, "必要权限", "Required permissions"), missReq == 0,
                                if (missReq == 0)
                                    Lang.tf("已就绪（%d 项）", "All %d granted", reqTotal)
                                else
                                    Lang.tf("%d 项未开启",
                                            "%d pending", missReq)),
                        summaryRow(Lang.t(act, "可选权限", "Optional permissions"), missOpt == 0,
                                if (missOpt == 0)
                                    Lang.tf("已就绪（%d 项）", "All %d granted", optTotal)
                                else
                                    Lang.tf("%d 项未开启",
                                            "%d pending", missOpt)),
                        summaryRow(Lang.t(act, "FastPairHook 模块", "FastPairHook module"), hookOk,
                                if (hookOk)
                                    Lang.t(act, "已激活", "Active")
                                else
                                    Lang.t(act, "未激活（可在 LSPosed 中启用）",
                                            "Inactive (enable in LSPosed)")))
                welcomeBox.addView(M3Ui.groupCard(act, pal, *rows))
                restorePageScroll(welcomeScroll, keepY)
            }
        }.start()
    }

    /**
     * 3.2.10: 内容整块重建后把滚动位置接回去。
     *
     * removeAllViews() 会让 ScrollView 的内容高度瞬间归零，scrollY 被一起夹到 0 ——
     * 权限页每次 onResume 都会重建（从系统授权页返回就是一次），用户会看到整页跳回顶部。
     * 重建后的内容要先测量布局，scrollTo 才有意义，所以放到下一帧执行。
     */
    private fun restorePageScroll(sv: ScrollView?, y: Int) {
        if (sv == null || y <= 0) return
        sv.post { if (sv.scrollY != y) sv.scrollTo(0, y) }
    }

    private fun summaryRow(title: String, ok: Boolean, detail: String): View =
            M3Ui.listRow(this, pal, 0, title, detail, if (ok) readyBadge() else null, null)

    // ── 页码指示器（自绘） ──────────────────────────────────────

    /**
     * 页码指示器：当前页为长条，其余为圆点，整体水平居中。
     *
     * 用单个自绘 View 而不是一排子 View：既不依赖子视图测量时机，
     * 也不会因为页数变化引起额外的布局。
     */
    private inner class DotsView(ctx: Context) : View(ctx) {

        var pages = 0
        var current = 0

        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), dp(24))
        }

        override fun onDraw(canvas: android.graphics.Canvas) {
            if (pages <= 0) return
            val dot = dp(8).toFloat()
            val active = dp(28).toFloat()
            val gap = dp(10).toFloat()
            val r = dot / 2f
            var x = (width - (active + (pages - 1) * (dot + gap))) / 2f
            val cy = height / 2f
            for (i in 0 until pages) {
                val w = if (i == current) active else dot
                paint.color = if (i == current) pal.primary else pal.onVariant
                paint.alpha = if (i == current) 255 else 102
                canvas.drawRoundRect(x, cy - r, x + w, cy + r, r, r, paint)
                x += w + gap
            }
        }
    }

    // ── 分页适配器 ─────────────────────────────────────────────

    /**
     * 横向分页。每页的 itemViewType 即页序号，保证一页只对应一个视图实例，
     * 视图被复用时不会串页。
     */
    private inner class PagesAdapter(private val pages: List<View>) :
            RecyclerView.Adapter<PagesAdapter.VH>() {

        inner class VH(itemView: View) : RecyclerView.ViewHolder(itemView)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = pages[viewType]
            v.layoutParams = ViewGroup.LayoutParams(-1, -1)
            return VH(v)
        }

        override fun onBindViewHolder(holder: VH, position: Int) = Unit

        override fun getItemCount(): Int = pages.size

        override fun getItemViewType(position: Int): Int = position
    }

    // ── UI 小工具 ──────────────────────────────────────────────

    /** 当前应用版本名，取自包信息（不再硬编码，免得每次发版漏改这里）。 */
    private fun versionName(): String = try {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(packageName, 0).versionName ?: ""
    } catch (t: Throwable) {
        ""
    }

    private fun m3Switch(): MaterialSwitch {
        val sw = MaterialSwitch(this)
        M3Ui.standardSwitch(sw, pal)
        return sw
    }

    private fun body(text: String): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = 14f
        t.setTextColor(pal.onVariant)
        t.setLineSpacing(dp(5).toFloat(), 1f)
        return t
    }

    private fun hint(text: String): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = 14f
        t.setTextColor(pal.onVariant)
        t.setLineSpacing(dp(4).toFloat(), 1f)
        t.setPadding(dp(4), dp(4), dp(4), dp(10))
        return t
    }

    private fun spacer(h: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(1, h)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }

    companion object {
        private const val TAG = "Onboarding"

        /** 页数与各页序号（序号即内容分区，见类注释）。 */
        private const val PAGE_ABOUT = 0
        private const val PAGE_PERMS = 1
        private const val PAGE_COUNT = 8   // 3.2.11: 新增「更新」页

        /** 已看过引导（设置页底部的入口不受它限制，随时可重看）。 */
        const val KEY_DONE = "onboard_seen_v310"
    }
}
