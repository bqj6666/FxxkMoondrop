package com.fxxkmoondrop.secret

import android.Manifest
import android.app.Dialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import android.os.SystemClock

class OverviewFragment : Fragment() {

    private var svcStatus: TextView? = null
    private var statusIcon: ImageView? = null // alpha2.0 M3 英雄卡：官方图标（Material Icons）
    private var statusIconChip: android.widget.FrameLayout? = null // 指示器容器（圆角随状态）
    private var statusBadge: TextView? = null     // 英雄卡右侧徽章（当前蓝牙协议）
    /** alpha2.53: 当前编解码器缓存 + 查询节流（dumpsys 要百毫秒级，不能每次刷新都跑） */
    private var codecLabel: String? = null
    private var codecQuerying = false
    private var lastCodecQueryMs = 0L
    private var statusSub: TextView? = null       // 英雄卡副标题（版本动态）
    private var green = 0
    private var red = 0
    private var primaryColor = 0
    private var onPrimaryColor = 0
    private var onSurfaceColor = 0
    private var onContainerColor = 0
    private var containerColor = 0
    /** alpha2.53: 英雄卡前景色（卡片改强调色 primary 后，文字/图标走 onPrimary） */
    private var heroFg = 0

    /** alpha2.53: 手动刷新期间的线性进度条（BLE 重连要数秒，给了真实进度反馈） */
    /** 刷新按钮本体与其内部的官方 LoadingIndicator */
    private var refreshBtn: com.google.android.material.button.MaterialButton? = null
    private var refreshSpin: View? = null

    /** 用户已确认过的「被跳过设备」名单（3.3.2），关闭提示卡时写入。 */
    private val KEY_SKIPPED_ACK = "skipped_notice_ack"

    private val hideRefreshBar = Runnable { stopRefreshSpinner() }
    private var surfaceColor = 0
    private var onVariantColor = 0
    private var cardSurfaceColor = 0
    private var ancStatus: TextView? = null
    private var ancTitle: TextView? = null
    private var ancHint: TextView? = null
    private var ancBtnRow: LinearLayout? = null
    private var ancCardView: View? = null
    private var ancCardSpacer: View? = null
    private var gaiaStateVal: TextView? = null
    private var headsetStateVal: TextView? = null
    private var battVal: TextView? = null
    private var statusPanelView: BackdropBlurFrameLayout? = null
    private var appVersionText = ""
    private var connectGuideCard: View? = null
    private var connectGuideSpacer: View? = null
    private var devInfoCard: View? = null
    private var devInfoSpacer: View? = null
    private var heroPulseAnim: android.animation.ValueAnimator? = null
    private var dcControlCardWrapper: View? = null
    private var dcControlSpacer: View? = null
    private var dualCardWrapper: View? = null
    private var dualCardSpacer: View? = null
    private var dualSwitch: com.google.android.material.materialswitch.MaterialSwitch? = null
    private var dualStateSub: TextView? = null
    private var dualPeerBox: LinearLayout? = null
    private var dualTimeoutSlot: LinearLayout? = null
    private var dualPeerDialog: Dialog? = null
    private var lastDualPeersSnapshot: List<GaiaCommands.ConnectedPeer>? = null
    private var lastDualTimeoutShown: Int = Int.MIN_VALUE
    private var localBtAddr: String? = null
    private var localBtName: String? = null
    private var localBtQuerying = false
    private var localBtQueried = false
    private var voiceCardWrapper: View? = null
    private var voiceCardSpacer: View? = null
    private var voiceSwitch: com.google.android.material.materialswitch.MaterialSwitch? = null
    private var voiceStateSub: TextView? = null
    private var voiceVolumeRow: View? = null
    private var voiceVolumeSlider: com.google.android.material.slider.Slider? = null
    private var voiceVolumeVal: TextView? = null
    private var voiceSliderDragging = false
    private var touchCardWrapper: View? = null
    private var touchCardSpacer: View? = null
    private var touchSubTv: TextView? = null
    private var touchEarLeftBtn: TextView? = null
    private var touchEarRightBtn: TextView? = null
    private var touchSlotsContainer: LinearLayout? = null
    private var touchConflictTv: TextView? = null
    private var touchApplyBtn: View? = null
    private var touchResetBtn: View? = null
    private var touchSelectedEar = 0
    private var touchDraftVersion = 0
    private var touchDraftActions: IntArray? = null
    private var touchDraftDirty = false
    private var touchActionDialog: Dialog? = null
    private var lastTouchRenderKey: String? = null
    private var extraCardWrapper: View? = null
    private var extraCardSpacer: View? = null
    private var extraDualMicRow: View? = null
    private var extraDualMicSwitch: com.google.android.material.materialswitch.MaterialSwitch? = null
    private var extraAnc3WindRow: View? = null
    private var extraAnc3WindSwitch: com.google.android.material.materialswitch.MaterialSwitch? = null
    private var extraTouch4Row: View? = null
    private var extraTouch4Switch: com.google.android.material.materialswitch.MaterialSwitch? = null
    private var extraFindRow: View? = null
    private var extraFindLeftBtn: View? = null
    private var extraFindRightBtn: View? = null
    private var extraFindBothBtn: View? = null
    private var extraFindStopBtn: View? = null
    private var ancSwitchCardWrapper: View? = null
    private var ancSwitchCardSpacer: View? = null
    private var ancSwitchSubTv: TextView? = null
    private var ancSwitchOnSw: com.google.android.material.materialswitch.MaterialSwitch? = null
    private var ancSwitchOffSw: com.google.android.material.materialswitch.MaterialSwitch? = null
    private var ancSwitchTpSw: com.google.android.material.materialswitch.MaterialSwitch? = null
    private var ancSwitchOrderRow: View? = null
    private var ancSwitchOrderVal: TextView? = null
    private var ancSwitchOrderDialog: Dialog? = null
    private var overviewCardsHost: LinearLayout? = null
    private val overviewCardSlots = LinkedHashMap<String, LinearLayout>()
    private var lastOverviewLayoutSig: String? = null
    private var devNameVal: TextView? = null
    private var devMacVal: TextView? = null
    private var devProfileVal: TextView? = null
    private var battRow: View? = null
    private var battRowShown = false // alpha2.8: 电量行当前视觉状态（驱动出现/消失动画）
    private var ancBtns: Array<View?>? = null   // alpha1.20: 弹窗同款按钮 holder
    private var ancLabels: Array<TextView?>? = null

    /** 3.2.20: 各档位的**整列**（含图标与文字），用于按型号档案统一控制显隐。 */
    private var ancCols: Array<View?>? = null
    private var eqRow: View? = null   // 3.2.12: 均衡器入口行（按 9ECA 服务能力显隐）
    private var ancWindCol: View? = null
    /** 3.0.5: 自适应(4) 列。只有设备能力确证支持时显示（与设备详情页同规则）。 */
    private var ancAdaptCol: View? = null
    private var dcSwitchSyncing = false
    private var codecDialog: Dialog? = null
    private var codecDialogCodec: Int = -1
    @Volatile private var lastRefreshAncMs = 0L  // alpha2.28: refreshAnc 节流 // alpha2.26.2: 抗风按钮列（用户可选隐藏）
    private var ancMode = -1
    private var dcControlCard: LinearLayout? = null  // alpha2.31
    // alpha2.28: ANC icon drawable cache keyed by (mode, color)
    private var ancIconCache: HashMap<Long, android.graphics.drawable.Drawable>? = null
    @Volatile private var moonProcState = Lang.t("未知", "Unknown")
    private val autoRefreshHandler = Handler(Looper.getMainLooper())
    private val viewHandler = Handler(Looper.getMainLooper())

    private fun postToView(action: () -> Unit) {
        val owner = viewLifecycleOwnerLiveData.value ?: return
        viewHandler.post {
            if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) action()
        }
    }

    /** alpha1.36: HeadsetGate 异步补扫命中后推送 MAC（非阻塞链路闭环；onResume 注册 onStop 注销） */
    private val macUpdReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val mac = i.getStringExtra("mac") ?: return
            requireActivity().runOnUiThread {
                val gaia = GaiaBleClient.getInstance()
                if (!gaia.isConnected() && !gaia.isConnecting()) {
                    val generation = gaia.setCallback(gaiaUiCallback)
                    val appContext = c.applicationContext
                    Thread { gaia.forceReconnect(appContext, mac, gaiaUiCallback, generation) }.start()
                }
                updateStatus()
            }
        }
    }

    private val autoRefreshRunnable = object : Runnable {
        override fun run() {
            // alpha2.28: autoRefresh only fetches ANC mode; battery is polled by HeadsetDetectService every 30s when running
            refreshAnc(false, skipBattery = HeadsetDetectService.RUNNING)
            autoRefreshHandler.postDelayed(this, AUTO_REFRESH_MS)
        }
    }

    override fun onCreateView(inflater: LayoutInflater, containerView: ViewGroup?,
                              savedInstanceState: Bundle?): View? {
        super.onCreateView(inflater, containerView, savedInstanceState)
        Lang.refresh(requireContext())

        // ── Material You 主题（alpha2.2：统一 ThemeUtil.Palette → 动态/种子/AMOLED 全支持）──
        val pal0 = ThemeUtil.Palette(requireContext())
        primaryColor = pal0.primary
        onPrimaryColor = pal0.onPrimary
        val container = pal0.container
        val onContainer = pal0.onContainer
        val surface = pal0.surface
        val cardColor = pal0.card
        val onSurface = pal0.onSurface
        val onVariant = pal0.onVariant
        val outline = pal0.outline
        green = pal0.green
        red = pal0.red

        onSurfaceColor = onSurface
        onContainerColor = onContainer
        containerColor = container
        heroFg = pal0.onPrimary
        surfaceColor = surface
        onVariantColor = onVariant
        ancIconCache = null // alpha2.28: invalidate icon cache on theme change
        cardSurfaceColor = cardColor

        val root = LinearLayout(requireContext())
        root.orientation = LinearLayout.VERTICAL
        // alpha2.52: 页面边距 24 -> 16dp（对齐 LSPosed / M3 屏幕边距 16dp）
        root.setPadding(dp(16), dp(4), dp(16), dp(16))
        root.setBackgroundColor(M3Ui.pageBackgroundColor(requireContext(), pal0))

        // ── 官方 StatusHeader（毛玻璃胶囊卡 + 圆形指示器 + 呼吸 + 徽章）──
        // 状态行：指示器（44dp 圆形底）+ 文本 + 协议徽章
        val heroRow = LinearLayout(requireContext())
        heroRow.orientation = LinearLayout.HORIZONTAL
        heroRow.gravity = Gravity.CENTER_VERTICAL
        heroRow.setPadding(dp(20), dp(20), dp(20), dp(20))

        statusIconChip = android.widget.FrameLayout(requireContext())
        val chipBg = GradientDrawable()
        chipBg.shape = GradientDrawable.OVAL
        chipBg.setColor((pal0.onPrimary and 0x00FFFFFF) or 0x26000000)
        statusIconChip!!.background = chipBg
        statusIcon = ImageView(requireContext())
        statusIcon!!.setImageResource(R.drawable.ic_check)
        statusIcon!!.imageTintList = ColorStateList.valueOf(pal0.onPrimary)
        val silp = android.widget.FrameLayout.LayoutParams(dp(22), dp(22))
        silp.gravity = Gravity.CENTER
        statusIconChip!!.addView(statusIcon, silp)
        // 官方 Active 呼吸（1.0 -> 1.05, 1900ms REVERSE），由 updateRunStatus 按连接状态启停
        if (Motion.animationsEnabled(requireContext())) {
            val pulse = android.animation.ValueAnimator.ofFloat(1f, 1.05f)
            pulse.duration = 1900
            pulse.repeatCount = android.animation.ValueAnimator.INFINITE
            pulse.repeatMode = android.animation.ValueAnimator.REVERSE
            pulse.addUpdateListener { a ->
                val v = a.animatedValue as Float
                statusIconChip?.scaleX = v
                statusIconChip?.scaleY = v
            }
            heroPulseAnim = pulse
        }
        heroRow.addView(statusIconChip, LinearLayout.LayoutParams(dp(44), dp(44)))
        val chipLp = statusIconChip!!.layoutParams as LinearLayout.LayoutParams
        chipLp.marginEnd = dp(14)
        statusIconChip!!.layoutParams = chipLp
        // 文本列：状态词（titleMedium）+ 副标题（bodyMedium）
        val texts = LinearLayout(requireContext())
        texts.orientation = LinearLayout.VERTICAL
        texts.gravity = Gravity.START
        svcStatus = TextView(requireContext())
        svcStatus!!.textSize = 16f
        svcStatus!!.isSingleLine = true
        svcStatus!!.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        svcStatus!!.setTextColor(pal0.onPrimary)
        svcStatus!!.text = Lang.t("耳机未连接", "Earbuds disconnected")
        texts.addView(svcStatus)
        texts.addView(spacer(dp(4)))
        statusSub = TextView(requireContext())
        statusSub!!.textSize = 14f
        statusSub!!.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        statusSub!!.setTextColor((pal0.onPrimary and 0x00FFFFFF) or 0xB3000000.toInt())
        statusSub!!.isSingleLine = true
        statusSub!!.gravity = Gravity.START
        appVersionText = try {
            val pi = requireContext().packageManager.getPackageInfo(requireContext().packageName, 0)
            // 3.0.3: 去掉 "Alpha" 后缀，直接显示正式版本号（V3.0.3）
            val raw = (pi.versionName ?: "").removePrefix("alpha")
            if (raw.isNotEmpty()) "V$raw" else ""
        } catch (_: Exception) {
            ""
        }
        statusSub!!.text = appVersionText
        texts.addView(statusSub, LinearLayout.LayoutParams(-2, -2))

        heroRow.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))

        // 右侧徽章 pill（API，动态获取）
        statusBadge = TextView(requireContext())
        statusBadge!!.text = badgeText()
        statusBadge!!.textSize = 12f
        statusBadge!!.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        statusBadge!!.setTextColor(primaryColor)
        statusBadge!!.gravity = Gravity.CENTER
        statusBadge!!.setPadding(dp(10), dp(5), dp(10), dp(5))
        val bdg = GradientDrawable()
        bdg.cornerRadius = dp(20).toFloat()
        bdg.setColor(onPrimaryColor)
        statusBadge!!.background = bdg
        val blp = LinearLayout.LayoutParams(-2, -2)
        blp.marginStart = dp(6)
        heroRow.addView(statusBadge, blp)

        val statusPanel = M3Ui.wrapInTintedCard(
            requireContext(),
            pal0,
            heroRow,
            pal0.primary,
            M3Ui.RADIUS_CARD,
            minBlurAlpha = 145
        )
        statusPanelView = statusPanel
        // 抽屉模式下英雄卡在抽屉里（banner 下方），概览页不重复显示；
        // 悬浮导航栏模式没有抽屉，英雄卡回到概览页顶部。
        val floatingNav = requireContext().getSharedPreferences("cfg", 0).getInt("nav_mode", 1) == 1
        if (floatingNav) {
            // 必须真正 addView 进布局：早先那版把 addView 改成只设 visibility，
            // 视图从未进入视图树，所以即使设为 VISIBLE 也看不到。
            root.addView(statusPanel, lp(false))
        }

        root.addView(spacer(dp(16)))

        // ── alpha2.41.10: 主界面「开始/停止后台监听」按钮已移除 ──
        // 监听启停统一由 设置 → 行为 → 后台监听 总开关控制，避免两处重复入口。

        // ── 可自定义排序与显隐的卡片宿主容器（参考 Pixel Watch「管理小工具」）──
        val cardsHost = LinearLayout(requireContext())
        cardsHost.orientation = LinearLayout.VERTICAL
        overviewCardsHost = cardsHost
        overviewCardSlots.clear()
        lastOverviewLayoutSig = null
        root.addView(cardsHost, lp(false))

        fun makeCardSlot(cardId: String): LinearLayout {
            val slot = LinearLayout(requireContext())
            slot.orientation = LinearLayout.VERTICAL
            slot.tag = "overview_slot_$cardId"
            overviewCardSlots[cardId] = slot
            return slot
        }

        // ── alpha2.4: 运行状态面板（GAIA 连接 / 耳机连接 / 左右耳电量）──
        val statusSlot = makeCardSlot(OverviewLayoutPrefs.CARD_STATUS_PANEL)
        buildStatusPanel(statusSlot)

        // ── alpha2.52: 设备信息卡（设备名称 / 设备地址 / 型号档案）——
        val devInfoSlot = makeCardSlot(OverviewLayoutPrefs.CARD_DEVICE_INFO)
        val devSp = spacer(dp(12))
        devSp.visibility = View.GONE
        devInfoSpacer = devSp
        devInfoSlot.addView(devSp)
        buildDeviceInfoCard(devInfoSlot, includeDeviceName = !floatingNav)

        // ── 降噪控制（GAIA 直连，整块收入毛玻璃卡片保证背景图上文字与按钮清晰可读）──
        val ancSlot = makeCardSlot(OverviewLayoutPrefs.CARD_ANC_CONTROL)
        val ancSp = spacer(dp(12))
        ancCardSpacer = ancSp
        ancSlot.addView(ancSp)

        val ancBox = LinearLayout(requireContext())
        ancBox.orientation = LinearLayout.VERTICAL
        ancBox.clipChildren = false
        ancBox.clipToPadding = false
        ancBox.setPadding(dp(12), dp(14), dp(12), dp(14))

        ancTitle = TextView(requireContext())
        ancTitle!!.text = Lang.t("降噪控制", "Noise Control")
        ancTitle!!.textSize = 14f
        ancTitle!!.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        ancTitle!!.setTextColor(pal0.primary)
        ancTitle!!.setPadding(dp(4), 0, dp(4), dp(10))
        ancBox.addView(ancTitle, lp(false))
        // alpha2.7: 始终显示，未连接时按钮禁用（视觉置灰）
        ancTitle!!.visibility = View.VISIBLE

        // alpha1.20: 弹窗同款三按钮（圆形按钮 + 图标 + 小字），高亮=当前模式（与 Google 弹窗一致）
        // 3.0.5: 4 -> 5 列。自适应列初始隐藏，由 updateAncStatus 按设备能力决定可见性
        // （与设备详情页面板同一规则：能力未确证支持就不出现，避免点了没反应的空档位）。
        ancBtns = arrayOfNulls(5)
        ancLabels = arrayOfNulls(5)
        ancCols = arrayOfNulls(5)   // 3.2.20: 记录整列，供按档案收敛档位
        val ancRow = LinearLayout(requireContext())
        ancRow.orientation = LinearLayout.HORIZONTAL
        ancRow.gravity = Gravity.CENTER
        ancRow.clipChildren = false
        ancRow.clipToPadding = false
        ancRow.setPadding(0, 0, 0, 0)
        // alpha2.52: 走统一卡片外观（AMOLED 纯黑下带发丝描边，避免卡片与背景同色"消失"）

        // 出场顺序与通知栏按钮同源（[AncProfileLib.ANC_UI_ORDER]）：降噪 / 关闭 / 通透 打头，
        // 自适应、抗风随后。数组仍按档位 id 索引，这里只改列的先后。
        // 直播(5) 在主界面没有槽位，仍只在通知里出现。
        for (modeId in AncProfileLib.ANC_UI_ORDER) {
            if (modeId > 4) continue
            val fm = modeId
            val col = LinearLayout(requireContext())
            col.orientation = LinearLayout.VERTICAL
            col.gravity = Gravity.CENTER_VERTICAL
            // 官方 MaterialButton 只负责**形状 / 状态层 / 按压形变**，图标用一张居中的 ImageView 叠上去。
            // 之前把自绘 drawable 塞进 MaterialButton.icon，走的是「文字前图标」布局：
            // 没有文字时图标会被 paddingStart 顶到左边（也就是这次看到的“偏左、不在正中”）。
            // 叠一层 ImageView + Gravity.CENTER，位置就是几何中心，与图标尺寸、padding 全部解耦。
            val holder = android.widget.FrameLayout(requireContext())
            val btn = com.google.android.material.button.MaterialButton(requireContext(), null,
                    com.google.android.material.R.attr.materialIconButtonStyle)
            btn.text = ""
            btn.isCheckable = true
            btn.isChecked = false
            btn.minWidth = 0
            btn.minimumWidth = 0
            btn.insetLeft = 0
            btn.insetRight = 0
            btn.insetTop = 0
            btn.insetBottom = 0
            btn.setPadding(0, 0, 0, 0)
            btn.tag = "anc_btn"
            btn.contentDescription = AncProfileLib.modeNamesFull(requireContext())[fm]
            // 这四个按钮是内联建的不是 M3Ui.iconToggle，之前漏了按压形变（用户反馈「增益有、降噪没有」）
            M3Ui.attachPressMorph(requireContext(), btn, 28f, 12f, checkedDp = 16f)
            // 未选中 = surfaceContainer 圆底 / 选中 = primary 底（M3 filled icon button toggle 的配色）
            btn.backgroundTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(primaryColor, containerColor))
            btn.setOnClickListener {
                AncBridge.setAncMode(fm, "overview")
                ancMode = fm
                updateAncStatus()
            }
            holder.addView(btn, android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT))
            val icon = ImageView(requireContext())
            icon.tag = "fxxk_main_icon"
            icon.isClickable = false          // 触摸交给底下的按钮，图标只负责画
            icon.setImageDrawable(buildMainModeIcon(fm, dp(18), onContainerColor))
            // Expressive：档位做成「图标 + 文字」的胶囊，而不是圆钮加一行游离标签
            val inner = LinearLayout(requireContext())
            inner.orientation = LinearLayout.HORIZONTAL
            inner.gravity = Gravity.CENTER
            inner.isClickable = false
            inner.addView(icon, LinearLayout.LayoutParams(dp(18), dp(18)))
            val lbl = TextView(requireContext())
            lbl.text = AncProfileLib.modeNamesFull(requireContext())[fm]
            lbl.textSize = 12f
            lbl.gravity = Gravity.CENTER
            lbl.isSingleLine = true
            lbl.isClickable = false
            lbl.setTextColor(onContainerColor)
            ancLabels!![fm] = lbl
            val llp = LinearLayout.LayoutParams(-2, -2)
            llp.marginStart = dp(5)
            inner.addView(lbl, llp)
            holder.addView(inner, android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            ancBtns!![fm] = holder
            if (fm == 3) ancWindCol = col // alpha2.26.2: 记录抗风列用于按需隐藏
            if (fm == 4) ancAdaptCol = col // 3.0.5: 记录自适应列用于按能力隐藏
            ancCols!![fm] = col         // 3.2.20: 统一显隐用
            // 胶囊档位：撑满所在列（高 56dp，圆角由按钮自身形状给足），触摸区 ≥ 48dp
            col.addView(holder, LinearLayout.LayoutParams(-1, dp(56)))
            val clp2 = LinearLayout.LayoutParams(0, -2, 1f)
            clp2.leftMargin = dp(3); clp2.rightMargin = dp(3)
            ancRow.addView(col, clp2)
        }
        ancBtnRow = ancRow
        ancBox.addView(ancBtnRow, lp(false))
        ancBtnRow!!.visibility = View.VISIBLE // alpha2.7: 始终显示，未连接时按钮禁用
        val hintTv = TextView(requireContext())
        hintTv.text = Lang.t("连接耳机后可切换", "Connect earbuds to switch")
        hintTv.textSize = 12f
        hintTv.setTextColor(onVariant)
        hintTv.setPadding(dp(4), dp(8), dp(4), 0)
        ancHint = hintTv
        ancBox.addView(hintTv, lp(false))
        val ancCard = M3Ui.wrapInCard(requireContext(), pal0, ancBox)
        ancCardView = ancCard
        ancSlot.addView(ancCard, lp(false))
        // alpha2.26.2: 按用户设置应用抗风按钮可见性
        val showWindInit = requireContext().getSharedPreferences("cfg", 0)
                .getBoolean("show_wind", true)
        ancWindCol?.visibility = if (showWindInit) View.VISIBLE else View.GONE
        ancAdaptCol?.visibility = View.GONE // 3.0.5: 等能力上报再决定

        ancSlot.addView(spacer(dp(12)))

        // ── 3.2.12: 均衡器入口 ──
        // 均衡器走 9ECA 私有协议，只有蓝讯 / 中科系主控的型号才提供该服务（高通 GAIA 系没有）。
        // 与降噪区块同一条规则：能力不确证就整行隐藏 —— 摆一个点进去说「不支持」的入口，
        // 不如干脆不显示。显隐由 updateAncStatus 里的 refreshEqEntry 决定，这里先建好藏着。
        val eqBox = LinearLayout(requireContext())
        eqBox.orientation = LinearLayout.VERTICAL
        eqBox.addView(M3Ui.groupCard(requireActivity(), pal0,
                M3Ui.listRow(requireActivity(), pal0, R.drawable.ic_anc_on,
                        Lang.t("均衡器", "Equalizer"),
                        Lang.t("5 段参数均衡", "5-band parametric EQ"),
                        M3Ui.chevron(requireContext(), pal0.onVariant)) {
                    startActivity(Intent(requireContext(), EqEditorActivity::class.java))
                }), LinearLayout.LayoutParams(-1, -2))
        eqBox.visibility = View.GONE
        eqRow = eqBox
        ancSlot.addView(eqRow, lp(false))

        ancSlot.addView(spacer(dp(8)))

        // alpha2.32: 扩展设备控制（空间音频/增益/LED）—— 圆形图标按钮 + 型号档案
        val dcCard = LinearLayout(requireContext())
        dcCard.orientation = LinearLayout.VERTICAL
        dcCard.setPadding(dp(16), dp(16), dp(16), dp(16))   // M3：卡片内容内边距 16dp（原 10/12 是散值）


        // 空间音频行（总开关）
        val dcSpatialRow = LinearLayout(requireContext())
        dcSpatialRow.orientation = LinearLayout.HORIZONTAL
        dcSpatialRow.gravity = Gravity.CENTER_VERTICAL
        dcSpatialRow.tag = "dc_spatial_row"
        val sLabel = TextView(requireContext())
        sLabel.text = Lang.t("空间音频", "Spatial Audio")
        sLabel.textSize = 14f
        sLabel.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        sLabel.setTextColor(onSurfaceColor)
        dcSpatialRow.addView(sLabel, LinearLayout.LayoutParams(-2, -2))
        dcSpatialRow.addView(View(requireContext()), LinearLayout.LayoutParams(0, 1, 1f))
        val spatialSwitch = com.google.android.material.materialswitch.MaterialSwitch(requireContext())
        spatialSwitch.tag = "dc_spatial_switch"
        spatialSwitch.contentDescription = Lang.t("空间音频", "Spatial Audio")
        M3Ui.standardSwitch(spatialSwitch, pal0)
        spatialSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (!dcSwitchSyncing) {
                DeviceControlBridge.setSpatialEnabled(isChecked)
                refreshDcHighlight()
            }
        }
        dcSpatialRow.addView(spatialSwitch, LinearLayout.LayoutParams(-2, -2))
        dcCard.addView(dcSpatialRow, LinearLayout.LayoutParams(-1, -2))

        // 空间追踪子模式行
        dcCard.addView(spacer(dp(6)))
        val dcTrackingRow = LinearLayout(requireContext())
        dcTrackingRow.orientation = LinearLayout.HORIZONTAL
        dcTrackingRow.gravity = Gravity.CENTER_VERTICAL
        dcTrackingRow.tag = "dc_tracking_row"
        val tLabel = TextView(requireContext())
        tLabel.text = Lang.t("追踪模式", "Tracking Mode")
        tLabel.textSize = 14f
        tLabel.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        tLabel.setTextColor(onSurfaceColor)
        dcTrackingRow.addView(tLabel, LinearLayout.LayoutParams(-2, -2))
        dcTrackingRow.addView(View(requireContext()), LinearLayout.LayoutParams(0, 1, 1f))
        for (tm in 0..2) {
            val col = LinearLayout(requireContext())
            col.orientation = LinearLayout.VERTICAL
            col.gravity = Gravity.CENTER
            val holder = M3Ui.iconToggle(requireContext(), pal0,
                    DcIcons.build(requireContext(), 0, tm, dp(24), onContainerColor), 48, 24)
            holder.tag = "dc_btn_spatial_" + tm
            val trackBtn = holder.findViewWithTag<View>("it_btn")
            trackBtn?.contentDescription = Lang.t("追踪模式", "Tracking Mode") + ": " +
                    DeviceControlBridge.trackingLabels()[tm]
            trackBtn?.setOnClickListener {
                DeviceControlBridge.setTrackingModeByUser(tm)
                refreshDcHighlight()
            }
            val sz = dp(48)
            col.addView(holder, LinearLayout.LayoutParams(sz, sz))
            val lbl = TextView(requireContext())
            lbl.text = DeviceControlBridge.trackingLabels()[tm]
            lbl.textSize = 12f
            lbl.gravity = Gravity.CENTER
            lbl.isSingleLine = true
            lbl.setTextColor(onVariantColor)
            col.addView(lbl, LinearLayout.LayoutParams(-1, -2))
            val lp = LinearLayout.LayoutParams(-2, -2)
            lp.setMargins(dp(4), 0, dp(4), 0)
            dcTrackingRow.addView(col, lp)
        }
        dcCard.addView(dcTrackingRow, LinearLayout.LayoutParams(-1, -2))

        // 增益行
        dcCard.addView(spacer(dp(8)))
        val dcGainRow = LinearLayout(requireContext())
        dcGainRow.orientation = LinearLayout.HORIZONTAL
        dcGainRow.gravity = Gravity.CENTER_VERTICAL
        dcGainRow.tag = "dc_gain_row"
        val gLabel = TextView(requireContext())
        gLabel.text = Lang.t("增益", "Gain")
        gLabel.textSize = 14f
        gLabel.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gLabel.setTextColor(onSurfaceColor)
        dcGainRow.addView(gLabel, LinearLayout.LayoutParams(-2, -2))
        dcGainRow.addView(View(requireContext()), LinearLayout.LayoutParams(0, 1, 1f))
        for (gm in 0 until DeviceControlBridge.gainCount()) {
            val col = LinearLayout(requireContext())
            col.orientation = LinearLayout.VERTICAL
            col.gravity = Gravity.CENTER
            val holder = M3Ui.iconToggle(requireContext(), pal0,
                    DcIcons.build(requireContext(), 1, gm, dp(24), onContainerColor), 48, 24)
            holder.tag = "dc_btn_gain_" + gm
            val gainBtn = holder.findViewWithTag<View>("it_btn")
            gainBtn?.contentDescription = Lang.t("增益", "Gain") + ": " +
                    DeviceControlBridge.gainLabels()[gm]
            gainBtn?.setOnClickListener {
                DeviceControlBridge.setGain(gm)
                refreshDcHighlight()
            }
            val sz = dp(48)
            col.addView(holder, LinearLayout.LayoutParams(sz, sz))
            val lbl = TextView(requireContext())
            lbl.text = DeviceControlBridge.gainLabels()[gm]
            lbl.textSize = 12f
            lbl.gravity = Gravity.CENTER
            lbl.isSingleLine = true
            lbl.setTextColor(onVariantColor)
            col.addView(lbl, LinearLayout.LayoutParams(-1, -2))
            val lp = LinearLayout.LayoutParams(-2, -2)
            lp.setMargins(dp(4), 0, dp(4), 0)
            dcGainRow.addView(col, lp)
        }
        dcCard.addView(dcGainRow, LinearLayout.LayoutParams(-1, -2))

        // 指示灯行
        dcCard.addView(spacer(dp(8)))
        val dcLedRow = LinearLayout(requireContext())
        dcLedRow.orientation = LinearLayout.HORIZONTAL
        dcLedRow.gravity = Gravity.CENTER_VERTICAL
        dcLedRow.tag = "dc_led_row"
        val lLabel = TextView(requireContext())
        lLabel.text = Lang.t("指示灯", "Indicator")
        lLabel.textSize = 14f
        lLabel.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        lLabel.setTextColor(onSurfaceColor)
        dcLedRow.addView(lLabel, LinearLayout.LayoutParams(-2, -2))
        dcLedRow.addView(View(requireContext()), LinearLayout.LayoutParams(0, 1, 1f))
        val ledNames = arrayOf(Lang.t("开", "On"), Lang.t("关", "Off"))
        for (lm in 0..1) {
            val col = LinearLayout(requireContext())
            col.orientation = LinearLayout.VERTICAL
            col.gravity = Gravity.CENTER
            val holder = M3Ui.iconToggle(requireContext(), pal0,
                    DcIcons.build(requireContext(), 2, lm, dp(24), onContainerColor), 48, 24)
            holder.tag = "dc_btn_led_" + lm
            val ledBtn = holder.findViewWithTag<View>("it_btn")
            ledBtn?.contentDescription = Lang.t("指示灯", "Indicator") + ": " + ledNames[lm]
            ledBtn?.setOnClickListener {
                DeviceControlBridge.setLed(if (lm == 0) 1 else 0)
                refreshDcHighlight()
            }
            val sz = dp(48)
            col.addView(holder, LinearLayout.LayoutParams(sz, sz))
            val lbl = TextView(requireContext())
            lbl.text = ledNames[lm]
            lbl.textSize = 12f
            lbl.gravity = Gravity.CENTER
            lbl.isSingleLine = true
            lbl.setTextColor(onVariantColor)
            col.addView(lbl, LinearLayout.LayoutParams(-1, -2))
            val lp = LinearLayout.LayoutParams(-2, -2)
            lp.setMargins(dp(4), 0, dp(4), 0)
            dcLedRow.addView(col, lp)
        }
        dcCard.addView(dcLedRow, LinearLayout.LayoutParams(-1, -2))

        // Codec 开关行（GAIA feature 0x10，仅在耳机回应对应 GET 命令后显示）
        for (codec in CodecState.ALL) {
            val tagPrefix = codecTagPrefix(codec)
            val dcCodecSpacer = spacer(dp(8))
            dcCodecSpacer.tag = "dc_${tagPrefix}_spacer"
            dcCard.addView(dcCodecSpacer)
            val dcCodecRow = LinearLayout(requireContext())
            dcCodecRow.orientation = LinearLayout.HORIZONTAL
            dcCodecRow.gravity = Gravity.CENTER_VERTICAL
            dcCodecRow.tag = "dc_${tagPrefix}_row"
            val codecLbl = TextView(requireContext())
            val codecName = ControlPanel.codecLabel(requireContext(), codec)
            codecLbl.text = codecName
            codecLbl.textSize = 14f
            codecLbl.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            codecLbl.setTextColor(onSurfaceColor)
            dcCodecRow.addView(codecLbl, LinearLayout.LayoutParams(-2, -2))
            dcCodecRow.addView(View(requireContext()), LinearLayout.LayoutParams(0, 1, 1f))
            val codecSw = com.google.android.material.materialswitch.MaterialSwitch(requireContext())
            codecSw.tag = "dc_${tagPrefix}_switch"
            codecSw.contentDescription = codecName
            M3Ui.standardSwitch(codecSw, pal0)
            codecSw.setOnCheckedChangeListener { _, isChecked ->
                if (!dcSwitchSyncing) {
                    confirmCodecToggle(codec, isChecked)
                }
            }
            dcCodecRow.addView(codecSw, LinearLayout.LayoutParams(-2, -2))
            dcCard.addView(dcCodecRow, LinearLayout.LayoutParams(-1, -2))
        }

        val dcSlot = makeCardSlot(OverviewLayoutPrefs.CARD_DC_CONTROL)
        val dcWrap = M3Ui.wrapInCard(requireContext(), pal0, dcCard)
        dcWrap.visibility = View.GONE
        dcControlCardWrapper = dcWrap
        dcSlot.addView(dcWrap, lp(false))
        dcControlCard = dcCard
        val dcSp = spacer(dp(8))
        dcSp.visibility = View.GONE
        dcControlSpacer = dcSp
        dcSlot.addView(dcSp)

        // 双设备连接（ONEBRINGTWO = 20）：仅在 DeviceFeatures.supports(20) 为 true 时显示
        buildDualDeviceCard(makeCardSlot(OverviewLayoutPrefs.CARD_DUAL_DEVICE), pal0)

        // 提示音（VOICE = 14）：开关 + 音量滑条（仅在设备支持或有真实回包时显示）
        buildVoiceCard(makeCardSlot(OverviewLayoutPrefs.CARD_VOICE_PROMPT), pal0)

        // 触控设置（TOUCHV4 = 31 / TOUCHV3 = 26 / TOUCHV2 = 22）：按优先级显示单张卡片
        buildTouchCard(makeCardSlot(OverviewLayoutPrefs.CARD_TOUCH_GESTURE), pal0)

        // ANC 按键设置 / 切换顺序（SWITCH_CONF 5B）：仅在收到合法 5B 配置时显示
        buildAncSwitchConfCard(makeCardSlot(OverviewLayoutPrefs.CARD_ANC_SWITCH_CONF), pal0)

        // 扩展 GAIA 特性（35/33/31/34）：仅在对应 Feature 被设备上报支持时显示
        buildExtraFeaturesCard(makeCardSlot(OverviewLayoutPrefs.CARD_EXTRA_FEATURES), pal0)

        applyOverviewCardLayout(force = true)

        // 3.3.2: 设备被跳过时的主动提示（issue #12 教训）。
        //
        // 此前拉黑是**静默**的：界面看不出异常，用户只看到「连不上」，
        // 自然不会想到去点「刷新状态」自救。
        // 3.2.20: 两个来源都要提示 ——
        //   rejectedNames   = 协议指纹已证伪
        //   exhaustedNames  = 探测预算用尽（刻意不写 rejected，见 ProbeBudget 说明）
        // 只提示后者之一都会让用户「看不出为什么要点刷新」。
        val skipped = unackedSkipped(
            (DeviceMatcher.rejectedNames(requireContext()) + ProbeBudget.exhaustedNames())
                .distinct()
        )
        if (skipped.isNotEmpty()) {
            root.addView(makeSkippedNotice(skipped))
            root.addView(spacer(dp(8)))
        }

        // alpha2.52: 点击后短暂禁用，防止连点重复触发刷新
        val refreshBox = android.widget.FrameLayout(requireContext())
        val refreshBtn = M3Ui.actionButton(
                requireContext(),
                Lang.t("刷新状态", "Refresh"),
                R.drawable.ic_refresh,
                pal0.secondaryContainer,
                pal0.onSecondaryContainer,
                View.OnClickListener {
                    showRefreshBar()
                    // 用户明确点刷新：支持列表强制重读一次（连接后已读过一次）
                    runCatching { GaiaBleClient.getInstance().requestSupportedFeatures(force = true) }
                    refreshAnc()
                },
                medium = false)
        refreshBtn.minWidth = dp(148)
        refreshBtn.minimumWidth = dp(148)
        refreshBox.addView(refreshBtn, android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT))
        val refreshSpin = com.google.android.material.loadingindicator.LoadingIndicator(requireContext())
        refreshSpin.indicatorSize = dp(20)
        refreshSpin.setIndicatorColor(pal0.onSecondaryContainer)
        refreshSpin.visibility = View.GONE
        refreshBox.addView(refreshSpin, android.widget.FrameLayout.LayoutParams(
                dp(20), dp(20), Gravity.CENTER))
        this.refreshBtn = refreshBtn
        this.refreshSpin = refreshSpin
        root.addView(refreshBox, LinearLayout.LayoutParams(-2, -2).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(8)
        })

        val manageCardsBtn = M3Ui.textActionButton(
            requireContext(),
            pal0,
            Lang.t("管理卡片", "管理卡片", "Manage cards")
        ) {
            startActivity(Intent(requireContext(), OverviewCardsActivity::class.java))
        }
        manageCardsBtn.textSize = 13f
        root.addView(manageCardsBtn, LinearLayout.LayoutParams(-2, -2).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(2)
        })

        val guideSp = spacer(dp(16))
        connectGuideSpacer = guideSp
        root.addView(guideSp)

        val guideInner = LinearLayout(requireContext())
        guideInner.orientation = LinearLayout.VERTICAL
        guideInner.gravity = Gravity.CENTER_HORIZONTAL
        guideInner.setPadding(dp(20), dp(20), dp(20), dp(20))

        val guideChip = android.widget.FrameLayout(requireContext())
        guideChip.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(pal0.secondaryContainer)
        }
        val guideIc = ImageView(requireContext())
        guideIc.setImageResource(R.drawable.ic_bluetooth)
        guideIc.imageTintList = ColorStateList.valueOf(pal0.onSecondaryContainer)
        guideChip.addView(guideIc, android.widget.FrameLayout.LayoutParams(
                dp(24), dp(24), Gravity.CENTER))
        guideInner.addView(guideChip, LinearLayout.LayoutParams(dp(48), dp(48)))
        guideInner.addView(spacer(dp(12)))

        val guideTitle = TextView(requireContext())
        guideTitle.text = Lang.t("尚未连接耳机", "No earbuds connected")
        guideTitle.textSize = 16f
        guideTitle.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        guideTitle.setTextColor(pal0.onSurface)
        guideTitle.gravity = Gravity.CENTER
        guideInner.addView(guideTitle, LinearLayout.LayoutParams(-2, -2))
        guideInner.addView(spacer(dp(6)))

        val guideSub = TextView(requireContext())
        guideSub.text = Lang.t(
                "连接水月雨耳机后，这里会显示电量与控制项。",
                "Connect your Moondrop earbuds to view battery and controls.")
        guideSub.textSize = 13f
        guideSub.setTextColor(pal0.onVariant)
        guideSub.gravity = Gravity.CENTER
        guideSub.setLineSpacing(dp(2).toFloat(), 1.2f)
        guideInner.addView(guideSub, LinearLayout.LayoutParams(-1, -2))
        guideInner.addView(spacer(dp(14)))

        val guideBtn = M3Ui.tonalButton(requireActivity(), pal0,
                Lang.t("打开蓝牙设置", "Open Bluetooth settings")) {
            runCatching { startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)) }
        }
        guideInner.addView(guideBtn, LinearLayout.LayoutParams(-2, -2))

        val guideCard = M3Ui.wrapInCard(requireContext(), pal0, guideInner)
        connectGuideCard = guideCard
        root.addView(guideCard, lp(false))

        root.addView(spacer(dp(16)))

        // alpha2.53: M3 TopAppBar —— 概览页使用中号展开高度，减少首屏顶部留白
        val page = M3Ui.largeHeaderPage(requireActivity(), pal0, "MoonEar",
                expandedDp = M3Ui.HEADER_MEDIUM_DP)
        page.sv.addView(root)

        // 菜单键由 MainActivity 统一提供（覆盖在 content 之上，所有 tab 常驻），
        // 页面内不再各自添加，避免两个入口叠在一起。

        val outer = LinearLayout(requireContext())
        outer.orientation = LinearLayout.VERTICAL
        outer.setBackgroundColor(M3Ui.pageBackgroundColor(requireContext(), pal0))

        outer.addView(page.container, LinearLayout.LayoutParams(-1, 0, 1f))

        // alpha1.4: 注册后台服务状态广播（电量/降噪更新）
        try {
            val sf = IntentFilter("com.fxxkmoondrop.secret.STATE_UPDATED")
            HookIpc.registerInternal(requireContext(), stateReceiver, sf)
        } catch (_: Exception) { }

        // alpha1.20: 绑定广播上下文 + 响应 GMS 弹窗模式请求（高亮同步通道）
        AncBridge.bind(requireContext())
        try {
            val rf = IntentFilter(AncBridge.ACTION_FP_MODE_REQUEST)
            HookIpc.registerInternal(requireContext(), modeRequestReceiver, rf)
        } catch (_: Exception) { }

        refreshAnc()
        // alpha2.31: 刷新设备控制高亮
        refreshDcHighlight()
        dumpDynColors(if (isDark()) "DARK" else "LIGHT")
        requestNeededPermissions()
        updateStatus()
        return outer
    }

    private fun dumpDynColors(tag: String) {
        val names = arrayOf("system_accent1_400", "system_accent1_400_dark", "system_accent1_400_light",
                "system_accent1_50", "system_accent1_100", "system_accent1_200", "system_accent1_700",
                "system_accent1_800", "system_accent1_900",
                "system_neutral1_0", "system_neutral1_10", "system_neutral1_50", "system_neutral1_100",
                "system_neutral1_900", "system_neutral1_1000")
        val sb = StringBuilder("DYN " + tag + ": ")
        for (n in names) {
            val id = resources.getIdentifier(n, "color", "android")
            var v = 0
            if (id != 0) {
                try { v = resources.getColor(id, requireContext().theme) } catch (_: Exception) { }
            }
            sb.append(n).append("=").append(if (id != 0) ("#" + Integer.toHexString(v)) else "MISS").append(" ")
        }
        android.util.Log.d("MoondropMonet", sb.toString())
    }

    /** alpha2.0: 主题架构官方化——模式/动态色/AMOLED/种子色全部走 ThemeUtil（SP 设置） */
    private fun isDark(): Boolean = ThemeUtil.isDark(requireContext())

    private fun dyn(resName: String, fallback: Int): Int = ThemeUtil.dyn(requireContext(), resName, fallback)

    private fun lp(center: Boolean): LinearLayout.LayoutParams {
        val p = LinearLayout.LayoutParams(-1, -2)
        if (center) p.gravity = Gravity.CENTER_HORIZONTAL
        return p
    }

    /**
     * alpha2.32: 刷新扩展设备控制按钮。
     * - 按型号档案（AncProfileLib.resolveDc）决定行可见性
     * - 未连接时灰禁用
     * - 连接后按当前状态高亮
     */
    private fun refreshDcHighlight() {
        val card = dcControlCard ?: return
        val gaia = GaiaBleClient.getInstance()
        val connected = try { gaia.isConnected() } catch (e: Exception) { false }
        val devName = if (connected) gaia.getConnectedDeviceName() else null
        val profile = AncProfileLib.resolveDc(devName)

        val spatialOn = DeviceControlBridge.isSpatialOn()
        val sMode = DeviceControlBridge.spatialUiMode()
        val gLevel = DeviceControlBridge.getGainLevel()
        val ledOn = DeviceControlBridge.getLedState() == 1
        val gaiaReady = try { gaia.isGaiaReady() } catch (_: Exception) { false }
        val activeDialogCodec = codecDialogCodec
        if (!connected || !gaiaReady || activeDialogCodec < 0 || !DeviceControlBridge.isCodecKnown(activeDialogCodec)) {
            dismissCodecDialog()
        }
        val greyColor = onVariantColor

        val spatialRow = card.findViewWithTag<LinearLayout>("dc_spatial_row")
        val trackingRow = card.findViewWithTag<LinearLayout>("dc_tracking_row")
        val gainRow = card.findViewWithTag<LinearLayout>("dc_gain_row")
        val ledRow = card.findViewWithTag<LinearLayout>("dc_led_row")
        spatialRow?.visibility = if (connected && profile.hasSpatial) View.VISIBLE else View.GONE
        trackingRow?.visibility = if (connected && profile.hasSpatial) View.VISIBLE else View.GONE
        val hasGain = profile.hasGain && (0 until DeviceControlBridge.gainCount()).any {
            DeviceControlBridge.gainDeviceCode(it) != null
        }
        gainRow?.visibility = if (connected && hasGain) View.VISIBLE else View.GONE
        ledRow?.visibility = if (connected && profile.hasLed) View.VISIBLE else View.GONE

        var prevVisible = profile.hasSpatial || hasGain || profile.hasLed
        var anyCodecKnown = false
        val anyCodecPending = DeviceControlBridge.isAnyCodecPending()
        for (codec in CodecState.ALL) {
            val known = DeviceControlBridge.isCodecKnown(codec)
            val on = DeviceControlBridge.isCodecOn(codec)
            if (known) anyCodecKnown = true
            val prefix = codecTagPrefix(codec)
            val spacer = card.findViewWithTag<View>("dc_${prefix}_spacer")
            val row = card.findViewWithTag<LinearLayout>("dc_${prefix}_row")
            val rowVisible = connected && known
            row?.visibility = if (rowVisible) View.VISIBLE else View.GONE
            spacer?.visibility = if (rowVisible && prevVisible) View.VISIBLE else View.GONE
            if (rowVisible) prevVisible = true

            val codecSwitch = card.findViewWithTag<com.google.android.material.materialswitch.MaterialSwitch>("dc_${prefix}_switch")
            codecSwitch?.let { sw ->
                sw.isEnabled = connected && gaiaReady && known && !anyCodecPending
                if (sw.isChecked != on) {
                    dcSwitchSyncing = true
                    try { sw.isChecked = on } finally { dcSwitchSyncing = false }
                }
            }
        }

        // alpha2.38.8: 未连接或无 DC 功能时隐藏整个卡片（含外层 MaterialCardView 壳与间距）
        val anyDcVisible = connected && (profile.hasSpatial || hasGain || profile.hasLed || anyCodecKnown)
        val dcVis = if (anyDcVisible) View.VISIBLE else View.GONE
        card.visibility = dcVis
        dcControlCardWrapper?.visibility = dcVis
        dcControlSpacer?.visibility = dcVis
        refreshDualDeviceCard(connected, gaiaReady)
        refreshVoiceCard(connected, gaiaReady)
        refreshTouchCard(connected, gaiaReady)
        refreshAncSwitchConfCard(connected, gaiaReady)
        refreshExtraFeaturesCard(connected, gaiaReady)

        val spSwitch = card.findViewWithTag<com.google.android.material.materialswitch.MaterialSwitch>("dc_spatial_switch")
        spSwitch?.let { sw ->
            sw.isEnabled = connected
            if (sw.isChecked != spatialOn) {
                dcSwitchSyncing = true
                try { sw.isChecked = spatialOn } finally { dcSwitchSyncing = false }
                sw.setOnCheckedChangeListener { _, isChecked ->
                    if (!dcSwitchSyncing) {
                        DeviceControlBridge.setSpatialEnabled(isChecked)
                        refreshDcHighlight()
                    }
                }
            }
        }

        if (card.childCount >= 7) {
            card.getChildAt(1)?.visibility = if (connected && profile.hasSpatial) View.VISIBLE else View.GONE
            card.getChildAt(3)?.visibility = if (connected && profile.hasSpatial && hasGain) View.VISIBLE else View.GONE
            card.getChildAt(5)?.visibility = if (connected && (profile.hasSpatial || hasGain) && profile.hasLed) View.VISIBLE else View.GONE
        }

        for (i in 0 until card.childCount) {
            val row = card.getChildAt(i) as? LinearLayout ?: continue
            val rowTag = row.tag as? String ?: ""
            if (!rowTag.startsWith("dc_")) continue
            for (j in 0 until row.childCount) {
                val col = row.getChildAt(j) as? LinearLayout ?: continue
                for (k in 0 until col.childCount) {
                    val holder = col.getChildAt(k) as? android.widget.FrameLayout ?: continue
                    val tag = holder.tag as? String ?: continue
                    if (!tag.startsWith("dc_btn_")) continue
                    val btn = holder.findViewWithTag<View>("it_btn")
                            as? com.google.android.material.button.MaterialButton
                    val iv = holder.findViewWithTag<View>("it_img") as? ImageView
                    val parts = tag.substring(7).split("_")
                    if (parts.size != 2) continue
                    val feature = parts[0]
                    val idx = parts[1].toInt()
                    val available = feature != "gain" || DeviceControlBridge.gainDeviceCode(idx) != null
                    col.visibility = if (available) View.VISIBLE else View.GONE
                    val label = when (feature) {
                        "spatial" -> DeviceControlBridge.trackingLabels().getOrNull(idx)
                        "gain" -> DeviceControlBridge.gainLabels().getOrNull(idx)
                        else -> null
                    }
                    if (label != null) {
                        for (n in 0 until col.childCount) (col.getChildAt(n) as? TextView)?.text = label
                    }
                    val active = when (feature) {
                        "spatial" -> spatialOn && idx == sMode
                        "gain" -> idx == gLevel
                        "led" -> idx == if (ledOn) 0 else 1
                        else -> false
                    }
                    val featType = when (feature) { "spatial" -> 0; "gain" -> 1; "led" -> 2; else -> 0 }
                    // 空间音频总开关关着时，追踪档位整组不可选
                    val enabled = connected && available && !(feature == "spatial" && !spatialOn)
                    // 状态全部交给官方控件：isChecked 驱动容器色，isEnabled 走官方 disabled 视觉。
                    // 不再手绘 OVAL 圆底/描边，也不再自己压 alpha。
                    btn?.isChecked = active
                    btn?.isEnabled = enabled
                    iv?.alpha = if (enabled) 1f else 0.38f
                    iv?.setImageDrawable(DcIcons.build(requireContext(), featType, idx, dp(24),
                            if (active) onPrimaryColor else if (enabled) onContainerColor else onVariantColor))
                }
            }
        }
    }

    private fun spacer(h: Int): View {
        val v = View(requireContext())
        v.layoutParams = LinearLayout.LayoutParams(1, h)
        return v
    }

    /** alpha2.52: 点击后短暂禁用并置灰，防止重复触发（默认 1.5 秒后恢复） */
    private fun guardClicks(v: View, ms: Long = 1500L, action: () -> Unit) =
            object : View.OnClickListener {
                override fun onClick(w: View?) {
                    if (!v.isEnabled) return
                    v.isEnabled = false
                    v.alpha = 0.45f
                    action()
                    v.postDelayed({
                        v.isEnabled = true
                        v.alpha = 1f
                    }, ms)
                }
            }

    /** alpha2.52: [debounceMs] > 0 时点击后短暂禁用并置灰，防止连点重复触发 */
    /**
     * 「有设备被跳过检测」提示卡。
     *
     * 只在有**尚未确认**的被跳过设备时出现；右上角可手动关闭。
     * 关闭后记住这些设备名，不再重复打扰；若之后又出现**新的**被跳过设备，
     * 会重新提示（自动只列新的那部分）。
     *
     * 用文字标题而非符号：项目 UI 不放 emoji / 装饰性符号。
     */
    private fun makeSkippedNotice(names: List<String>): View {
        val ctx = requireContext()
        val scheme = ThemeUtil.Palette(ctx)

        val box = LinearLayout(ctx)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(16), dp(14), dp(16), dp(14))


        // 标题行：标题（占满剩余宽度）+ 关闭按钮
        val header = LinearLayout(ctx)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL

        val title = TextView(ctx)
        title.text = Lang.t("已跳过部分设备", "Devices skipped")
        title.textSize = 14f
        title.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        title.setTextColor(red)
        header.addView(title, LinearLayout.LayoutParams(0, -2, 1f))

        val close = ImageView(ctx)
        close.setImageResource(R.drawable.ic_close)
        close.imageTintList = ColorStateList.valueOf(onVariantColor)
        close.contentDescription = Lang.t("关闭提示", "Dismiss")
        close.setPadding(dp(4), dp(4), dp(4), dp(4))
        header.addView(close, LinearLayout.LayoutParams(dp(28), dp(28)))
        box.addView(header)
        val desc = TextView(ctx)
        desc.text = Lang.t(
            names.joinToString("、") + " 暂未识别，点「刷新状态」可重试。",
            names.joinToString(", ") + " skipped. Tap Refresh to retry.")
        desc.textSize = 13f
        desc.setTextColor(onVariantColor)
        desc.setPadding(0, dp(4), 0, 0)
        box.addView(desc)
        val card = M3Ui.wrapInCard(ctx, scheme, box)
        close.setOnClickListener {
            ackSkipped(names)
            card.visibility = View.GONE
        }
        return card
    }

    /** 记下用户已确认过的被跳过设备名，之后同一设备不再重复提示。 */
    private fun ackSkipped(names: List<String>) {
        try {
            requireContext().getSharedPreferences("cfg", Context.MODE_PRIVATE)
                .edit().putString(KEY_SKIPPED_ACK, names.joinToString("|")).apply()
        } catch (_: Throwable) { /* 存不下就下次再提示，不影响功能 */ }
    }

    /** 从全部被跳过设备里，筛出**用户还没确认过**的那些 —— 只有这些值得提示。 */
    private fun unackedSkipped(all: List<String>): List<String> {
        if (all.isEmpty()) return emptyList()
        val ack = try {
            requireContext().getSharedPreferences("cfg", Context.MODE_PRIVATE)
                .getString(KEY_SKIPPED_ACK, null)
                ?.split("|")?.filter { it.isNotEmpty() }?.toSet()
                ?: emptySet()
        } catch (_: Throwable) { emptySet<String>() }
        return all.filter { it !in ack }
    }

    private fun makeButton(text: String, iconRes: Int, bgColor: Int, textColor: Int,
                           debounceMs: Long = 0L, l: View.OnClickListener): MaterialButton {
        // alpha2.0: 官方 MaterialButton（Material3 按钮）+ 官方 Material Icons 图标
        // 交给官方 expressive 按钮：尺寸档（视觉 40dp + 4dp inset = 48dp 触摸区）、
        // 圆角、按压缩放形变全由 materialSizeOverlay / shape state list 决定。
        // 旧实现把 insetTop/Bottom 归零又手写 cornerRadius，触摸区只剩 40dp，还盖掉了形变。
        val b = M3Ui.actionButton(requireContext(), text, iconRes, bgColor, textColor, l, medium = true)
        b.elevation = if (bgColor == primaryColor) dp(1).toFloat() else 0f
        if (debounceMs > 0L) b.setOnClickListener(guardClicks(b, debounceMs) { l.onClick(b) })
        return b
    }

    private fun scanBonded(): String {
        try {
            if (Build.VERSION.SDK_INT >= 31
                    && requireContext().checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                    != PackageManager.PERMISSION_GRANTED) {
                return Lang.t("缺少蓝牙权限，无法扫描", "Missing BLUETOOTH permission, cannot scan")
            }
            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (adapter == null) return Lang.t("此设备无蓝牙", "No Bluetooth on this device")
            val bonded = adapter.bondedDevices
            val sb = StringBuilder()
            if (bonded != null) {
                for (d in bonded) {
                    val nm = d.name
                    if (nm != null && DeviceMatcher.isMoondrop(nm)) {
                        sb.append(nm).append(" · ").append(d.address).append("\n")
                    }
                }
            }
            if (sb.length == 0) return Lang.t("未找到已配对的 Moondrop 设备", "No paired Moondrop device found")
            return sb.toString().trim()
        } catch (e: Exception) {
            return Lang.t("扫描失败: ", "Scan failed: ") + e.message
        }
    }

    private fun requestNeededPermissions() {
        val missing = arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN).filter {
            requireContext().checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }.toMutableList()
        if (Build.VERSION.SDK_INT >= 33 && requireContext().checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 1)
    }

    /** 自动检查：仅在权限缺失时弹窗告知（启动时调用，子线程执行避免阻塞 UI） */
    private fun autoCheckPermissions() {
        val appContext = requireContext().applicationContext
        val owner = viewLifecycleOwner
        Thread {
            val items = PermissionChecker.checkAll(appContext)
            viewHandler.post {
                if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
                        PermissionChecker.countMissing(items) > 0) {
                    showPermissionDialog(items)
                }
            }
        }.start()
    }

    /** 权限自检（按钮）：子线程执行 + 弹窗告知 */
    /** alpha1.35: 权限检测改为整页二级界面（PermissionActivity），替代原 Dialog 浮窗 */
    private fun checkAndShowPermissions() {
        try {
            requireActivity().startActivity(Intent(requireContext(), PermissionActivity::class.java))
        } catch (t: Throwable) {
            android.util.Log.w("Fxxk", "open permissions: " + t.message)
        }
    }

    /** 权限自检结果弹窗：缺失项可点击直接跳转授权
     *  alpha1.13: 自绘 Material 卡片（动态取色 + 深浅色），与连接弹窗视觉统一 */
    private fun showPermissionDialog(items: List<PermissionChecker.Item>) {
        val missing = PermissionChecker.countMissing(items)
        val pal = ThemeUtil.Palette(requireContext())
        val (dlg, cardBody) = M3Ui.materialDialog(requireContext(), pal.primary, pal.card)
        val onSurf = pal.onSurface
        val onVariant = pal.onVariant

        // 标题：缺失用主题色，全就绪用绿色（M3Ui.dialogTitle 左对齐 + 22sp titleLarge）
        val head = M3Ui.dialogTitle(
                requireContext(),
                if (missing == 0) Lang.t("所有必要权限均已就绪", "All required permissions ready")
                else Lang.t("发现 ", "Found ") + missing + Lang.t(" 项权限缺失", " permission(s) missing"),
                if (missing == 0) pal.green else pal.primary)
        cardBody.addView(head, lp(false))
        cardBody.addView(spacer(dp(10)))

        // 权限列表（ScrollView 防内容溢出）
        val sv = ScrollView(requireContext())
        val box = LinearLayout(requireContext())
        box.orientation = LinearLayout.VERTICAL
        for (per in items) {
            val row = LinearLayout(requireContext())
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(dp(8), dp(10), dp(8), dp(10))

            val dot = TextView(requireContext())
            dot.text = if (per.ok) "✔" else "✘"
            dot.textSize = 16f
            dot.typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
            dot.setTextColor(if (per.ok) pal.green else pal.red)
            row.addView(dot, LinearLayout.LayoutParams(dp(34), -2))

            val col = LinearLayout(requireContext())
            col.orientation = LinearLayout.VERTICAL
            val name = TextView(requireContext())
            name.text = per.name + (if (per.ok) "" else (if (per.action == PermissionChecker.ACTION_NONE) Lang.t("（需手动处理）", " (manual required)") else Lang.t("（点击修复）", " (tap to fix)")))
            name.textSize = 16f
            name.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            name.setTextColor(onSurf)
            col.addView(name, LinearLayout.LayoutParams(-2, -2))
            val detail = TextView(requireContext())
            detail.text = per.detail
            detail.textSize = 12f
            detail.setTextColor(onVariant)
            col.addView(detail, LinearLayout.LayoutParams(-2, -2))
            row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))

            if (!per.ok) {
                val bg = GradientDrawable()
                bg.setColor(if (isDark()) 0x14FFFFFF else 0x0A000000)
                bg.cornerRadius = dp(12).toFloat()
                row.background = M3Ui.pressRipple(requireContext(), bg)
                row.setOnClickListener { fixPermission(per) }
            }
            box.addView(row, lp(false))
        }
        sv.addView(box, FrameLayout.LayoutParams(-1, -2))
        cardBody.addView(sv, LinearLayout.LayoutParams(-1, -2))

        val btnRow = LinearLayout(requireContext())
        btnRow.gravity = Gravity.END
        btnRow.addView(M3Ui.textButton(
                requireContext(),
                pal,
                if (missing == 0) Lang.t("知道了", "Got it") else Lang.t("稍后处理", "Later")) { dlg.dismiss() })
        cardBody.addView(btnRow, lp(false))

        dlg.setCanceledOnTouchOutside(true)
        dlg.show()
    }

    /** 跳转授权：运行时权限 / 电池优化 / 打开 App */
    private fun fixPermission(it: PermissionChecker.Item) {
        try {
            when (it.action) {
                PermissionChecker.ACTION_RUNTIME -> {
                    if (it.requestCode == 1) {
                        requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN), 1)
                    } else if (it.requestCode == 2) {
                        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
                    }
                }
                // 3.0.5: 一键申请电池优化白名单（无需 Root）
                PermissionChecker.ACTION_BATTERY -> KeepAlive.requestWhitelist(requireActivity())
                else -> toast(it.detail)
            }
        } catch (e: Exception) {
            toast(Lang.t("跳转失败: ", "Open failed: ") + e.message)
        }
    }

    private fun updateStatus() {
        refreshCodecBadge()
        updateRunStatus()
        updateStatusPanel()
    }

    private fun serviceShortState(svcRunning: Boolean, waiting: Boolean): String = when {
        svcRunning -> Lang.t("服务运行中", "Service running")
        waiting -> Lang.t("等待耳机连接", "Waiting for earbuds")
        else -> Lang.t("监听未运行", "Monitor not running")
    }

    /** 根据真实耳机/GAIA 连接态与监听状态统一更新英雄卡文案、配色、图标与徽章。 */
    private fun updateRunStatus() {
        val ctx = context ?: return
        val svcRunning = HeadsetDetectService.RUNNING ||
                ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).getBoolean("enable", true)
        val waiting = !HeadsetDetectService.RUNNING &&
                KeepAlive.enabled(ctx) && !KeepAlive.shouldRecover(ctx)
        val realConn = HeadsetGate.getConnectedMac(ctx) != null
        val gaia = GaiaBleClient.getInstance()
        val gaiaConn = gaia.isConnected()
        val sim = GaiaBleClient.isSimConnected()
        val anyConn = realConn || gaiaConn || sim

        val pal = ThemeUtil.Palette(ctx)
        val cardBg: Int
        val fg: Int
        val iconRes: Int
        val headline: String
        val svcSummary = serviceShortState(svcRunning, waiting)
        val verSuffix = if (appVersionText.isNotEmpty()) " · $appVersionText" else ""
        val subtitle: String

        when {
            anyConn -> {
                cardBg = pal.primary
                fg = pal.onPrimary
                iconRes = R.drawable.ic_headphones
                headline = gaia.getConnectedDeviceName()?.takeIf { it.isNotBlank() }
                        ?: if (sim) Lang.t("已连接（模拟）", "Connected (simulated)")
                        else Lang.t("耳机已连接", "Earbuds connected")
                subtitle = "$svcSummary$verSuffix"
            }
            svcRunning || waiting -> {
                cardBg = pal.secondaryContainer
                fg = pal.onSecondaryContainer
                iconRes = R.drawable.ic_headphones
                headline = Lang.t("耳机未连接", "Earbuds disconnected")
                subtitle = "$svcSummary$verSuffix"
            }
            else -> {
                cardBg = pal.errorContainer
                fg = pal.onErrorContainer
                iconRes = R.drawable.ic_block
                headline = Lang.t("监听未运行", "Monitor not running")
                subtitle = "${Lang.t("后台监听已关闭", "Background monitor off")}$verSuffix"
            }
        }

        heroFg = fg
        statusPanelView?.let { panel ->
            panel.frostedBaseColor = cardBg
            panel.frostedMinAlpha = if (anyConn) 145 else 0
            panel.refreshFrostedLook(pal)
        }
        statusIcon?.let {
            it.setImageResource(iconRes)
            it.imageTintList = ColorStateList.valueOf(fg)
        }
        statusIconChip?.let {
            val g = GradientDrawable()
            g.shape = GradientDrawable.OVAL
            g.setColor((fg and 0x00FFFFFF) or 0x26000000)
            it.background = g
        }
        svcStatus?.text = headline
        svcStatus?.setTextColor(fg)
        statusSub?.text = subtitle
        statusSub?.setTextColor((fg and 0x00FFFFFF) or 0xCC000000.toInt())

        val link = linkTypeLabel()
        statusBadge?.let { b ->
            if (anyConn && link != null) {
                b.text = badgeText()
                b.setTextColor(cardBg)
                (b.background as? GradientDrawable)?.setColor(fg)
                b.visibility = View.VISIBLE
            } else {
                b.visibility = View.GONE
            }
        }

        heroPulseAnim?.let { anim ->
            if (anyConn && Motion.animationsEnabled(ctx)) {
                if (!anim.isStarted) anim.start()
                else if (anim.isPaused) anim.resume()
            } else {
                if (anim.isRunning) anim.pause()
                statusIconChip?.scaleX = 1f
                statusIconChip?.scaleY = 1f
            }
        }
    }

    /** 官方 compositeOver：把半透明 src 叠在 dst 上（Compose compositeOverSurface 的 View 版） */
    private fun mixOver(src: Int, dst: Int): Int {
        val a = (src ushr 24) and 0xFF
        if (a == 0) return dst
        val inv = 255 - a
        val r = (((src ushr 16) and 0xFF) * a + (((dst ushr 16) and 0xFF) * inv)) / 255
        val g = (((src ushr 8) and 0xFF) * a + (((dst ushr 8) and 0xFF) * inv)) / 255
        val b = ((src and 0xFF) * a + ((dst and 0xFF) * inv)) / 255
        return 0xFF000000.toInt() or (r shl 16) or (g shl 8) or b
    }

    private fun applyOverviewCardLayout(force: Boolean = false) {
        val ctx = context ?: return
        val host = overviewCardsHost ?: return
        val order = OverviewLayoutPrefs.loadOrder(ctx)
        val hidden = OverviewLayoutPrefs.loadHidden(ctx)
        val sig = OverviewLayoutPrefs.layoutSignature(order, hidden)
        if (!force && sig == lastOverviewLayoutSig) return
        lastOverviewLayoutSig = sig
        host.removeAllViews()
        for (id in order) {
            val slot = overviewCardSlots[id] ?: continue
            slot.visibility = if (id in hidden) View.GONE else View.VISIBLE
            host.addView(slot, lp(false))
        }
    }

    override fun onResume() {
        super.onResume()
        applyOverviewCardLayout()
        GaiaBleClient.getInstance().setCallback(gaiaUiCallback)
        try {
            HookIpc.registerInternal(requireContext(), macUpdReceiver,
                    IntentFilter(HeadsetGate.ACTION_MAC_UPDATED))
        } catch (_: Exception) { }
        updateStatus()
        refreshAnc()
        // Apply edits even when the shared connection never disconnected.
        DeviceControlBridge.refreshProfile(requireContext())
        refreshDcHighlight()
        // alpha2.33: DC 状态变化监听（空间/增益/LED 回包后刷新 UI）
        DeviceControlBridge.setStateListener {
            postToView { refreshDcHighlight() }
        }
        // alpha2.26.2: 每次回到前台按最新设置应用抗风按钮可见性（设置页切换后返回即时生效）
        try {
            val sw = requireContext().getSharedPreferences("cfg", 0)
                    .getBoolean("show_wind", true)
            ancWindCol?.visibility = if (sw) View.VISIBLE else View.GONE
        } catch (_: Exception) { }
        // alpha1.11: 前台自动刷新耳机信息（30 秒一次）
        autoRefreshHandler.removeCallbacks(autoRefreshRunnable)
        autoRefreshHandler.postDelayed(autoRefreshRunnable, AUTO_REFRESH_MS)
    }

    override fun onStop() {
        dismissCodecDialog()
        dismissDualPeerDialog()
        super.onStop()
        GaiaBleClient.instance?.releaseCallback(gaiaUiCallback)
        try {
            requireContext().unregisterReceiver(macUpdReceiver)
        } catch (_: Exception) { }
        autoRefreshHandler.removeCallbacks(autoRefreshRunnable)
        viewHandler.removeCallbacksAndMessages(null)
        codecQuerying = false
        DeviceControlBridge.setStateListener(null)
    }

    /** 3.0.4: 统一走 RootShell（su / kp 自适应）；失败返回 null。 */
    private fun runRoot(cmd: String): String? = RootShell.exec(cmd)

    override fun onDestroyView() {
        heroPulseAnim?.cancel()
        heroPulseAnim = null
        dismissCodecDialog()
        dismissDualPeerDialog()
        viewHandler.removeCallbacksAndMessages(null)
        autoRefreshHandler.removeCallbacks(autoRefreshRunnable)
        refreshBtn?.removeCallbacks(hideRefreshBar)
        refreshBtn = null
        refreshSpin = null
        statusPanelView = null
        ancHint = null
        connectGuideCard = null
        connectGuideSpacer = null
        devInfoCard = null
        devInfoSpacer = null
        dcControlCard = null
        dcControlCardWrapper = null
        dcControlSpacer = null
        dualCardWrapper = null
        dualCardSpacer = null
        dualSwitch = null
        dualStateSub = null
        dualPeerBox = null
        dualTimeoutSlot = null
        lastDualPeersSnapshot = null
        lastDualTimeoutShown = Int.MIN_VALUE
        localBtQuerying = false
        voiceCardWrapper = null
        voiceCardSpacer = null
        voiceSwitch = null
        voiceStateSub = null
        voiceVolumeRow = null
        voiceVolumeSlider = null
        voiceVolumeVal = null
        voiceSliderDragging = false
        dismissTouchActionDialog()
        touchCardWrapper = null
        touchCardSpacer = null
        touchSubTv = null
        touchEarLeftBtn = null
        touchEarRightBtn = null
        touchSlotsContainer = null
        touchConflictTv = null
        touchApplyBtn = null
        touchResetBtn = null
        touchDraftActions = null
        touchDraftDirty = false
        touchDraftVersion = 0
        lastTouchRenderKey = null
        extraCardWrapper = null
        extraCardSpacer = null
        extraDualMicRow = null
        extraDualMicSwitch = null
        extraAnc3WindRow = null
        extraAnc3WindSwitch = null
        extraTouch4Row = null
        extraTouch4Switch = null
        extraFindRow = null
        extraFindLeftBtn = null
        extraFindRightBtn = null
        extraFindBothBtn = null
        extraFindStopBtn = null
        ancSwitchOrderDialog?.dismiss()
        ancSwitchOrderDialog = null
        ancSwitchCardWrapper = null
        ancSwitchCardSpacer = null
        ancSwitchSubTv = null
        ancSwitchOnSw = null
        ancSwitchOffSw = null
        ancSwitchTpSw = null
        ancSwitchOrderRow = null
        ancSwitchOrderVal = null
        overviewCardsHost = null
        overviewCardSlots.clear()
        lastOverviewLayoutSig = null
        codecQuerying = false
        super.onDestroyView()
        DeviceControlBridge.setStateListener(null)
        try { requireContext().unregisterReceiver(ancModeReceiver) } catch (_: Exception) { }
        try { requireContext().unregisterReceiver(stateReceiver) } catch (_: Exception) { }
        try { requireContext().unregisterReceiver(modeRequestReceiver) } catch (_: Exception) { }
    }

    /** alpha1.4: 后台服务 GAIA 状态广播（电量/降噪更新） */
    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            requireActivity().runOnUiThread {
                hideRefreshBar.run()
                updateAncStatus()
                // alpha2.32: STATE_UPDATED 到来时连接已就绪，刷新 DC 按钮启用状态
                refreshDcHighlight()
            }
        }
    }

    private val ancModeReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val mode = i.getIntExtra("mode", -1)
            if (mode >= 0 && mode < ANC_NAMES.size) {
                ancMode = mode
                requireActivity().runOnUiThread { updateAncStatus() }
            }
        }
    }

    /** alpha1.20: GMS 弹窗请求当前模式 -> 回发 MODE_STATE（弹窗按钮高亮同步） */
    private val modeRequestReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            AncBridge.sendModeState()
            // alpha2.22: 一并回发 ANC 能力状态，驱动弹窗降噪按钮三态
            AncBridge.sendAncStatus(GaiaBleClient.getInstance().ancCapabilityStatus())
        }
    }

    /** alpha1.20: 主界面模式按钮图标（与 Google 弹窗同款绘制：电源/波浪/耳朵），颜色动态 */
    private fun buildMainModeIcon(mode: Int, px: Int, color: Int): android.graphics.drawable.Drawable? {
        // alpha2.52: 统一走 M3Ui 的 Material Symbols 矢量图标（主界面 / GMS 弹窗 / hook 面板同源）
        val cacheKey = (mode.toLong() shl 32) or (color.toLong() and 0xFFFFFFFFL)
        val cache = ancIconCache ?: HashMap<Long, android.graphics.drawable.Drawable>().also {
            ancIconCache = it
        }
        cache[cacheKey]?.let { return it }
        val drawable = M3Ui.ancModeDrawable(requireContext(), mode, px, color) ?: return null
        cache[cacheKey] = drawable
        return drawable
    }

    /** alpha2.53: 刷新进度条显隐（超时兜底，避免状态回包丢失时长亮） */
    /**
     * 点击刷新的加载反馈：把按钮文字换成官方 LoadingIndicator，刷新结果回来自动复原。
     * 位置就在按钮里面（替代原先挂在页面顶部、跟触发点分离的 linear 进度条）。
     */
    private fun showRefreshBar() {
        val b = refreshBtn ?: return
        val spin = refreshSpin ?: return
        b.text = ""
        b.icon = null
        b.isEnabled = false          // 加载期间保持禁用：整块按钮不可点，也不会被误判为「可再点一次」
        spin.visibility = View.VISIBLE
        b.removeCallbacks(hideRefreshBar)
        b.postDelayed(hideRefreshBar, 6000L)
    }

    /** 复原按钮文案与图标（刷新完成/超时都走这里） */
    private fun stopRefreshSpinner() {
        val b = refreshBtn ?: return
        if (b.text.isNullOrEmpty()) b.text = Lang.t("刷新状态", "Refresh")
        if (b.icon == null) b.icon = androidx.core.content.ContextCompat.getDrawable(
                requireContext(), R.drawable.ic_refresh)
        refreshSpin?.visibility = View.GONE
        b.isEnabled = true
    }

    /**
     * alpha2.53: 当前耳机实际在用的蓝牙协议（原先是固定显示 API 级别，与设备无关）。
     *
     * 用公开的 AudioManager 输出设备类型判定，不做私有 API 猜测：
     *  LE Audio（TYPE_BLE_HEADSET / TYPE_BLE_SPEAKER，API 31+）
     *  > A2DP 经典音频 > 仅 GAIA BLE 数据链路 > 未连接
     */
    /**
     * alpha2.53: 当前耳机在用的蓝牙音频编解码器（原先是固定显示 API 级别，与设备无关）。
     *
     * 编解码信息只有系统侧蓝牙栈知道（BluetoothA2dp.getCodecStatus 是 @SystemApi，
     * 需要 BLUETOOTH_PRIVILEGED，普通应用拿不到），因此走已有的 Root 通道读 dumpsys。
     * 读不到时退回链路类型，再退到「未连接」，任何情况下不空着。
     */
    private fun refreshCodecBadge() {
        // 无链路时不查（dumpsys 也在百毫秒级），并顺手清掉可能存在的过期值
        if (linkTypeLabel() == null) {
            codecLabel = null
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (codecQuerying || now - lastCodecQueryMs < 5000L) return
        codecQuerying = true
        lastCodecQueryMs = now
        val owner = viewLifecycleOwner
        Thread {
            var name: String? = null
            try {
                // 免 root 不发起 su：拿不到编解码器就退回链路类型，不影响功能
                if (!RootShell.isAvailable()) return@Thread
                val out = runRoot("dumpsys bluetooth_manager | grep -m1 'mCodecConfig:'")
                name = Regex("codecName:([A-Za-z0-9 ]+)").find(out ?: "")?.groupValues?.get(1)?.trim()
            } finally {
                viewHandler.post {
                    codecQuerying = false
                    if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                        val link = linkTypeLabel()
                        if (link != null && !name.isNullOrEmpty()) codecLabel = name
                        statusBadge?.let {
                            it.text = badgeText()
                            it.visibility = if (link != null) View.VISIBLE else View.GONE
                        }
                    }
                }
            }
        }.start()
    }

    /**
     * 徽章文案：编解码器 > 链路类型 > 未连接。
     *
     * 断开时必须把缓存的编解码器一起丢掉 —— 否则耳机断连后徽章仍停留在
     * 「LDAC」这种已失效的值上（实测踩到）。
     */
    private fun badgeText(): String {
        val link = linkTypeLabel()
        if (link == null) {
            codecLabel = null
            return Lang.t("未连接", "Not connected")
        }
        codecLabel?.let { if (it.isNotEmpty()) return it }
        return link
    }

    /**
     * 链路类型：系统侧标记语义（ACL BR/EDR / LE / LE Audio）。
     *
     * 无任何链路时返回 **null**（而不是「未连接」字符串）—— 调用方要据此判断
     * 「是不是该把缓存的编解码器丢掉」，用字符串比较会很脆。
     */
    private fun linkTypeLabel(): String? {
        return try {
            val am = requireContext().getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
            val types = am.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS).map { it.type }.toSet()
            when {
                Build.VERSION.SDK_INT >= 31 &&
                        (android.media.AudioDeviceInfo.TYPE_BLE_HEADSET in types ||
                                android.media.AudioDeviceInfo.TYPE_BLE_SPEAKER in types) -> "LE Audio"
                android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP in types ||
                        android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO in types -> "ACL"
                GaiaBleClient.getInstance().isConnected() -> "LE"
                else -> null
            }
        } catch (_: Throwable) { null }
    }

    private fun refreshAnc() {
        // alpha2.52: 用户主动点「刷新状态」= 明确要求重试。
        // 清空探测失败名单，让此前被判定为「无 GAIA/9ECA」的设备重新走一遍
        // 协议指纹探测（HeadsetDetectService 下一轮轮询内放行，最长约 5 秒）。
        DeviceMatcher.clearRejected(requireContext())
        // 3.3.2: 同时重置探测预算 —— 否则「用满即停」之后用户点刷新也不会有任何反应，
        // 按钮看起来是坏的。用户显式要求重试 = 重新给一轮额度。
        ProbeBudget.reset()
        refreshAnc(true, force = true)
    }

    /** alpha1.11: showToast=false 供自动刷新调用（未连接时不打扰）
     *  alpha2.28: 加 3 秒节流，防止 onResume/广播/autoRefresh 短时间内重复触发 forceReconnect */
    private fun refreshAnc(showToast: Boolean, skipBattery: Boolean = false, force: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastRefreshAncMs < 3000) return
        lastRefreshAncMs = now
        val gaia = GaiaBleClient.getInstance()
        val conn = gaia.isConnected()
        ancMode = AncBridge.getCurrentMode()
        moonProcState = serviceState()
        updateAncStatus()
        updateBatteryStatus()
        if (conn) {
            AncBridge.fetchAncMode()
            if (!skipBattery) gaia.fetchBatteryLevels()
            try { DeviceControlBridge.fetchAll() } catch (_: Exception) { }
        } else {
            val mac = HeadsetGate.getConnectedMac(requireContext())
            if (mac != null && (force || !gaia.isConnecting())) {
                val generation = gaia.setCallback(gaiaUiCallback)
                // alpha1.4: 前台刷新强制重连（重新解析 LE 地址/扫描）
                // alpha1.36: 移出主线程（原主线程 BLE 重连 + 阻塞探测导致 ANR）
                val appContext = requireContext().applicationContext
                Thread { gaia.forceReconnect(appContext, mac, gaiaUiCallback, generation) }.start()
            } else if (showToast) {
                // alpha1.35: 移除"未检测到 Moondrop 耳机"toast（用户反馈打扰）
            }
        }
    }

    private fun updateAncStatus() {
        updateRunStatus()
        // alpha2.53: 徽章随连接状态同步刷新（未连接时隐藏，不再与未连接提示重复）。
        refreshCodecBadge()
        val link = linkTypeLabel()
        statusBadge?.let {
            it.text = badgeText()
            it.visibility = if (link != null) View.VISIBLE else View.GONE
        }
        // alpha1.4: 降噪控制区块仅随真实耳机连接显示（模拟按钮不影响）
        val realConnected = HeadsetGate.getConnectedMac(requireContext()) != null
        // 3.2.10: 判据修正 —— 等待 GAIA 服务发现真正就绪再解锁降噪按钮。
        val gaiaReady = try {
            GaiaBleClient.getInstance().isGaiaReady()
        } catch (_: Throwable) {
            false
        }
        val ancEnabled = realConnected && gaiaReady
        val showAncBlock = !realConnected || try {
            GaiaBleClient.getInstance().ancCapabilityStatus() != 2
        } catch (_: Throwable) {
            true
        }
        ancCardView?.visibility = if (showAncBlock) View.VISIBLE else View.GONE
        ancCardSpacer?.visibility = if (showAncBlock) View.VISIBLE else View.GONE
        ancTitle?.let {
            it.visibility = if (showAncBlock) View.VISIBLE else View.GONE
            it.alpha = 1f
        }
        ancBtnRow?.let { it.visibility = if (showAncBlock) View.VISIBLE else View.GONE }
        ancHint?.visibility = if (showAncBlock && !ancEnabled) View.VISIBLE else View.GONE
        // 3.2.12: 均衡器入口仅在 Moondrop 设备出现
        eqRow?.let {
            val isMd = try {
                DeviceMatcher.isMoondrop(GaiaBleClient.getInstance().getConnectedDeviceName())
            } catch (_: Throwable) {
                false
            }
            it.visibility = if (isMd) View.VISIBLE else View.GONE
        }
        ancCols?.let { cols ->
            val uiModes = try {
                GaiaBleClient.getInstance().supportedUiModes()
            } catch (_: Throwable) {
                IntArray(0)
            }
            val windByUser = try {
                requireContext().getSharedPreferences("cfg", Context.MODE_PRIVATE)
                    .getBoolean("show_wind", true)
            } catch (_: Exception) {
                true
            }
            for (i in cols.indices) {
                val col = cols[i] ?: continue
                val supported = uiModes.isEmpty() || uiModes.contains(i)
                val byUser = if (i == 3) windByUser else true
                val needsConn = if (i == 4) realConnected else true
                col.visibility = if (supported && byUser && needsConn) View.VISIBLE else View.GONE
            }
        }
        ancBtnRow?.let { row ->
            val visibleCols = ArrayList<LinearLayout>()
            for (ci in 0 until row.childCount) {
                val col = row.getChildAt(ci) as? LinearLayout ?: continue
                if (col.visibility == View.VISIBLE) visibleCols.add(col)
            }
            for (vi in visibleCols.indices) {
                val col = visibleCols[vi]
                val clp = col.layoutParams as? LinearLayout.LayoutParams ?: continue
                val wantL = if (vi == 0) 0 else dp(3)
                val wantR = if (vi == visibleCols.lastIndex) 0 else dp(3)
                if (clp.leftMargin != wantL || clp.rightMargin != wantR) {
                    clp.leftMargin = wantL
                    clp.rightMargin = wantR
                    col.layoutParams = clp
                }
            }
        }
        val disBg = (onSurfaceColor and 0x00FFFFFF) or 0x1A000000
        val disFg = (onSurfaceColor and 0x00FFFFFF) or 0x8A000000.toInt()
        ancBtns?.let { btns ->
            for (i in btns.indices) {
                val hol = btns[i] ?: continue
                hol.isEnabled = ancEnabled
                val sel = ancEnabled && (i == ancMode)
                val mb = hol.findViewWithTag<View>("anc_btn")
                        as? com.google.android.material.button.MaterialButton
                mb?.isChecked = sel
                mb?.isEnabled = ancEnabled
                mb?.backgroundTintList = if (ancEnabled) {
                    ColorStateList(
                            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                            intArrayOf(primaryColor, containerColor))
                } else {
                    ColorStateList.valueOf(disBg)
                }
                val fg = if (!ancEnabled) disFg else if (sel) onPrimaryColor else onContainerColor
                val iv = hol.findViewWithTag<View>("fxxk_main_icon") as? ImageView
                iv?.alpha = 1f
                iv?.setImageDrawable(buildMainModeIcon(i, dp(18), fg))
                ancLabels?.get(i)?.let {
                    it.alpha = 1f
                    it.setTextColor(fg)
                }
            }
        }
        AncBridge.sendModeState() // alpha1.20: 把当前模式同步给 GMS 弹窗（按钮高亮）
        updateStatusPanel()
    }

    /** 降噪控制服务真实状态：监听服务运行中即为运行（模拟按钮不影响） */
    private fun serviceState(): String =
            if (HeadsetDetectService.RUNNING ||
                    requireContext().getSharedPreferences("cfg", Context.MODE_PRIVATE).getBoolean("enable", true))
                Lang.t("运行中", "Running") else Lang.t("未运行", "Not running")

    /** alpha2.4: 左右耳电量 → 运行状态面板（与弹窗同源 BatteryStore）
     *  alpha2.52: 显隐判据绑定耳机「实时连接态」，与同一卡片内「耳机连接」行完全一致。
     *  原先只看 gaia.deviceAddress —— 那是最后锁定的地址，耳机断开后可能被 GATT
     *  重连逻辑保活，于是未连接时电量行仍残留显示。
     *  @param connectedMac 面板路径传入已算好的连接态；省略则实时查询
     *                      （HeadsetGate.getConnectedMac 主线程走非阻塞 quickScan） */
    private fun updateBatteryStatus(
            connectedMac: String? = HeadsetGate.getConnectedMac(requireContext()),
            sim: Boolean = GaiaBleClient.isSimConnected()) {
        val bVal = battVal ?: return
        val gaia = GaiaBleClient.getInstance()
        val gaiaConn = try { gaia.isConnected() } catch (_: Exception) { false }
        val active = connectedMac != null || gaiaConn || sim
        val text: String
        if (active) {
            val primary = if (sim && connectedMac == null && !gaiaConn) SIM_MAC
                else (gaia.deviceAddress ?: connectedMac)
            val secondary = if (connectedMac != null && !connectedMac.equals(primary, ignoreCase = true))
                connectedMac else null
            val snap = BatteryStore.resolve(primary, secondary)
            text = when {
                snap.hasGaia && (snap.left > 0 || snap.right > 0) -> {
                    val lTxt = if (snap.left > 0) "${snap.left}%" else Lang.t("未连接", "Not connected")
                    val rTxt = if (snap.right > 0) "${snap.right}%" else Lang.t("未连接", "Not connected")
                    Lang.t("左耳 ", "L ") + lTxt + "  ·  " + Lang.t("右耳 ", "R ") + rTxt
                }
                snap.system > 0 -> "${snap.system}%"
                else -> "--%"
            }
        } else {
            text = "--%"
        }
        bVal.text = text
        // alpha2.8: 左右耳电量行出现/消失动画（Material fade+slide）
        battRow?.let { row ->
            if (active != battRowShown || !row.isLaidOut) {
                battRowShown = active
                M3Ui.setRowVisible(row, active, animate = row.isLaidOut)
            }
        }
    }

    /** alpha2.4: 运行状态面板（GAIA 连接 / 耳机连接 / 左右耳电量；分组卡官方样式） */
    private fun buildStatusPanel(root: LinearLayout) {
        val pal = ThemeUtil.Palette(requireContext())
        val rowGaia = makeStatusRow(R.drawable.ic_bluetooth, Lang.t("GAIA 状态", "GAIA Status"), 0)
        val rowHeadset = makeStatusRow(R.drawable.ic_headphones, Lang.t("耳机连接", "Earbud Connection"), 1)
        val rowBatt = makeStatusRow(R.drawable.ic_battery_full, Lang.t("左右耳电量", "L/R Battery"), 2)
        battRowShown = false
        rowBatt.visibility = View.GONE
        battRow = rowBatt
        root.addView(M3Ui.groupCard(requireActivity(), pal, rowGaia, rowHeadset, rowBatt), lp(false))
    }

    private fun makeStatusRow(iconRes: Int, title: String, which: Int): LinearLayout {
        val row = LinearLayout(requireContext())
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        // M3 单行列表规范：行高 56dp（垂直内边距 8dp，由 minimumHeight 撑住），水平 16dp
        row.setPadding(dp(16), dp(8), dp(16), dp(8))
        row.minimumHeight = dp(56)
        val p0 = ThemeUtil.Palette(requireContext())
        val (chipBgCol, chipFgCol) = M3Ui.iconChipColors(p0, iconRes)
        val iconChip = android.widget.FrameLayout(requireContext())
        iconChip.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(chipBgCol)
        }
        val ic = ImageView(requireContext())
        ic.setImageResource(iconRes)
        ic.imageTintList = ColorStateList.valueOf(chipFgCol)
        iconChip.addView(ic, android.widget.FrameLayout.LayoutParams(
                dp(22), dp(22), Gravity.CENTER))
        val ilp = LinearLayout.LayoutParams(dp(40), dp(40))
        ilp.marginEnd = dp(16)
        row.addView(iconChip, ilp)
        val t = TextView(requireContext())
        t.text = title
        t.textSize = 15f
        t.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        t.setTextColor(onSurfaceColor)
        row.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        // 值用胶囊 chip 承载（Expressive 的信息呈现方式），比裸文字更符合规范
        val valTv = TextView(requireContext())
        valTv.textSize = 13f
        valTv.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        valTv.setTextColor(p0.onSecondaryContainer)
        valTv.gravity = Gravity.CENTER
        valTv.isSingleLine = true
        valTv.setPadding(dp(10), dp(4), dp(10), dp(4))
        val chipBg = GradientDrawable()
        chipBg.cornerRadius = dp(14).toFloat()
        chipBg.setColor(p0.secondaryContainer)
        valTv.background = chipBg
        row.addView(valTv, LinearLayout.LayoutParams(-2, -2))
        when (which) {
            0 -> gaiaStateVal = valTv
            1 -> headsetStateVal = valTv
            2 -> battVal = valTv
            3 -> devNameVal = valTv
            4 -> devMacVal = valTv
            else -> devProfileVal = valTv
        }
        return row
    }

    /**
     * alpha2.52: 设备信息卡（设备名称 / 设备地址 / 型号档案）。
     * 行结构与状态卡一致（M3 单行列表规范），数据全部来自既有来源，未连接时隐藏。
     */
    private fun buildDeviceInfoCard(root: LinearLayout, includeDeviceName: Boolean = true) {
        val pal = ThemeUtil.Palette(requireContext())
        val rows = ArrayList<View>(3)
        if (includeDeviceName) {
            rows.add(makeStatusRow(R.drawable.ic_devices, Lang.t("设备名称", "Device name"), 3))
        } else {
            devNameVal = null
        }
        rows.add(makeStatusRow(R.drawable.ic_settings_ethernet, Lang.t("设备地址", "Device address"), 4))
        rows.add(makeStatusRow(R.drawable.ic_tune, Lang.t("型号档案", "Model profile"), 5))
        val card = M3Ui.groupCard(requireActivity(), pal, *rows.toTypedArray())
        card.visibility = View.GONE
        devInfoCard = card
        root.addView(card, lp(false))
    }

    private val DASH = "—"

    private fun applyStatusChip(tv: TextView?, active: Boolean, pal: ThemeUtil.Palette) {
        tv ?: return
        val bg = tv.background as? GradientDrawable
        if (active) {
            bg?.setColor(pal.container)
            bg?.setStroke(0, 0)
            tv.setTextColor(pal.onContainer)
        } else {
            bg?.setColor(pal.surfaceContainerHighest)
            bg?.setStroke(M3Ui.hairline(requireContext()), pal.cardStroke)
            tv.setTextColor(pal.onVariant)
        }
    }

    /** alpha2.4: 刷新运行状态面板（GAIA / 耳机 / 电量） */
    private fun updateStatusPanel() {
        val gVal = gaiaStateVal ?: return
        val gaia = GaiaBleClient.getInstance()
        val g = gaia.isConnected()
        val pNow = ThemeUtil.Palette(requireContext())
        gVal.text = if (g) Lang.t("已连接", "Connected") else Lang.t("未连接", "Not connected")
        applyStatusChip(gVal, g, pNow)
        val mac = HeadsetGate.getConnectedMac(requireContext())
        val sim = GaiaBleClient.isSimConnected()
        val hs = if (mac != null) Lang.t("已连接", "Connected") else (if (sim) Lang.t("已连接（模拟）", "Connected (simulated)") else Lang.t("未连接", "Not connected"))
        headsetStateVal?.text = hs
        applyStatusChip(headsetStateVal, mac != null || sim, pNow)
        // alpha2.52: 设备信息卡与间距仅在 GAIA 已连接时显示
        devInfoCard?.visibility = if (g) View.VISIBLE else View.GONE
        devInfoSpacer?.visibility = if (g) View.VISIBLE else View.GONE
        val anyConn = g || mac != null || sim
        connectGuideCard?.visibility = if (anyConn) View.GONE else View.VISIBLE
        connectGuideSpacer?.visibility = if (anyConn) View.GONE else View.VISIBLE
        val dn = GaiaBleClient.getInstance().getConnectedDeviceName()
        devNameVal?.text = dn ?: DASH
        devMacVal?.text = mac ?: DASH
        devProfileVal?.text = AncProfileLib.matchedProfileName(dn)
        updateBatteryStatus(mac, sim)
    }

    private val gaiaUiCallback = object : GaiaBleClient.Callback {
        override fun onConnected(address: String) {
            postToView {
                moonProcState = serviceState()
                ancMode = AncBridge.getCurrentMode()
                updateAncStatus()
                updateBatteryStatus()
                // alpha1.4: 延迟等 notification descriptor 写完后请求
                viewHandler.postDelayed({
                    AncBridge.fetchAncMode()
                    GaiaBleClient.getInstance().fetchBatteryLevels()
                    val g = GaiaBleClient.getInstance(); g.setDcBridge(DeviceControlBridge); DeviceControlBridge.applyProfile(AncProfileLib.resolveDc(g.getConnectedDeviceName())); DeviceControlBridge.fetchAll()
                    refreshDcHighlight()
                }, 800)
                // alpha2.31.1: 二次刷新等能力探测完成
                viewHandler.postDelayed({
                    refreshDcHighlight()
                }, 2500)
            }
        }

        override fun onDisconnected(address: String) {
            DeviceNotif.cancelAll(GaiaBleClient.getInstance().getContext())
            postToView {
                moonProcState = serviceState()
                updateAncStatus()
                updateBatteryStatus()
                refreshDcHighlight()
            }
        }

        override fun onBatteryLevel(batteryId: Int, level: Int) {
            // Shared updates must survive navigation, even if the view refresh is discarded.
            val gaia = GaiaBleClient.getInstance()
            val addr = gaia.deviceAddress
            if (addr != null) {
                BatteryStore.setGaiaLevel(addr, batteryId, level)
                PopupGate.flushPendingIfReady()
            }
            DeviceNotif.refreshBattery(gaia.getContext())
            postToView { updateBatteryStatus() }
        }

        override fun onAncMode(mode: Int) {
            postToView {
                ancMode = mode
                updateAncStatus()
            }
        }

        override fun onError(message: String) {
            // alpha2.26.8: Fragment 已 detach 时只记日志，不触碰 UI
            if (!isAdded) return
        }
    }

    private fun toast(msg: String) {
        Toast.makeText(requireContext(), msg, Toast.LENGTH_LONG).show()
    }


    /** 弹窗小按钮：filled=true 实心主色，false 浅色容器色 */
    private fun makeSmallButton(text: String, filled: Boolean,
                                onClick: View.OnClickListener): TextView {
        val b = TextView(requireContext())
        b.text = text
        b.textSize = 14f
        b.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        b.gravity = Gravity.CENTER
        b.setPadding(dp(24), dp(11), dp(24), dp(11))
        val g = GradientDrawable()
        g.setColor(if (filled) primaryColor else containerColor)
        g.cornerRadius = dp(20).toFloat()   // 与弹窗里另一颗按钮统一：40dp 高 -> 全圆 20dp
        // M3 统一状态层：不再区分「填充/未填充」两套写死的白色/黑色蒙层
        val rd = M3Ui.pressRipple(requireContext(), g)
        b.background = rd
        b.setTextColor(if (filled) onPrimaryColor else onContainerColor)
        b.setOnClickListener(onClick)
        return b
    }

    /** Material 风格文字按钮（圆角 tonal 底 + 涟漪） */
    private fun makeMaterialTextButton(text: String, color: Int,
                                       onClick: View.OnClickListener): TextView {
        val b = TextView(requireContext())
        b.text = text
        b.textSize = 14f
        b.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        b.gravity = Gravity.CENTER
        b.setPadding(dp(24), dp(11), dp(24), dp(11))
        val g = GradientDrawable()
        g.setColor(0x14000000)
        g.cornerRadius = dp(20).toFloat()   // 同上，22/24 两种圆角是历史遗留，统一成全圆
        val rd = RippleDrawable(
                ColorStateList.valueOf(0x1F000000), g, null)
        b.background = rd
        b.setTextColor(color)
        b.setOnClickListener(onClick)
        return b
    }

    private fun codecTagPrefix(codec: Int): String = when (codec) {
        CodecState.LDAC -> "ldac"
        CodecState.LHDC -> "lhdc"
        CodecState.LC3 -> "lc3"
        else -> "codec_$codec"
    }

    private fun codecLabel(codec: Int): String = when (codec) {
        CodecState.LDAC -> "LDAC"
        CodecState.LHDC -> "LHDC"
        CodecState.LC3 -> "LC3"
        else -> "Codec $codec"
    }

    private fun dismissCodecDialog() {
        val dialog = codecDialog
        codecDialog = null
        codecDialogCodec = -1
        dialog?.dismiss()
    }

    /** 切换编解码器前弹出确认框：与官方 Moondrop Link 一致，提示耳机将重启并自动重连。 */
    private fun confirmCodecToggle(codec: Int, targetEnabled: Boolean) {
        refreshDcHighlight()
        val ctx = context ?: return
        val gaia = GaiaBleClient.getInstance()
        if (!isResumed || view == null || codecDialog != null || !gaia.isGaiaReady() ||
                !DeviceControlBridge.isCodecKnown(codec) || DeviceControlBridge.isAnyCodecPending()) return
        val generation = gaia.getConnectionGeneration()
        val label = codecLabel(codec)
        val dialog = MaterialAlertDialogBuilder(ctx)
                .setTitle(if (targetEnabled) Lang.t("开启 $label", "Enable $label")
                        else Lang.t("关闭 $label", "Disable $label"))
                .setMessage(Lang.t(
                        "切换 $label 会重启耳机并自动重连，是否继续？",
                        "Switching $label restarts and reconnects the earbuds. Continue?"))
                .setPositiveButton(Lang.t("确认", "Confirm")) { _, _ ->
                    if (isResumed && view != null) {
                        DeviceControlBridge.setCodecEnabled(codec, targetEnabled, generation)
                    }
                }
                .setNegativeButton(Lang.t("取消", "Cancel"), null)
                .create()
        codecDialog = dialog
        codecDialogCodec = codec
        dialog.setOnDismissListener {
            if (codecDialog === dialog) {
                codecDialog = null
                codecDialogCodec = -1
            }
            if (view != null) refreshDcHighlight()
        }
        M3Blur.applyAlertDialogBlur(dialog, ThemeUtil.Palette(ctx))
        dialog.show()
    }

    private fun md3eDivider(ctx: Context, pal: ThemeUtil.Palette, topDp: Int = 0, bottomDp: Int = 0): View {
        val d = View(ctx)
        d.setBackgroundColor(M3Blur.dividerColor(pal, 0.75f))
        val dlp = LinearLayout.LayoutParams(-1, M3Ui.hairline(ctx))
        dlp.topMargin = dp(topDp)
        dlp.bottomMargin = dp(bottomDp)
        d.layoutParams = dlp
        return d
    }

    private fun md3eCardHeader(
        ctx: Context,
        pal: ThemeUtil.Palette,
        iconRes: Int,
        titleText: String,
        subText: String?,
        trailing: View? = null
    ): Pair<LinearLayout, TextView> {
        val header = LinearLayout(ctx)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL

        val (chipBg, chipFg) = M3Ui.iconChipColors(pal, iconRes)
        val iconChip = FrameLayout(ctx)
        iconChip.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(chipBg)
        }
        val ic = ImageView(ctx)
        ic.setImageResource(iconRes)
        ic.imageTintList = ColorStateList.valueOf(chipFg)
        iconChip.addView(ic, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        val ilp = LinearLayout.LayoutParams(dp(40), dp(40))
        ilp.marginEnd = dp(14)
        header.addView(iconChip, ilp)

        val titleCol = LinearLayout(ctx)
        titleCol.orientation = LinearLayout.VERTICAL
        val title = TextView(ctx)
        title.text = titleText
        title.textSize = 16f
        title.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        title.setTextColor(pal.onSurface)
        titleCol.addView(title, LinearLayout.LayoutParams(-2, -2))

        val sub = TextView(ctx)
        sub.text = subText.orEmpty()
        sub.textSize = 12f
        sub.setTextColor(pal.onVariant)
        sub.setPadding(0, dp(2), 0, 0)
        sub.visibility = if (subText.isNullOrEmpty()) View.GONE else View.VISIBLE
        titleCol.addView(sub, LinearLayout.LayoutParams(-1, -2))
        header.addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f))

        if (trailing != null) {
            val tlp = LinearLayout.LayoutParams(-2, -2)
            tlp.marginStart = dp(12)
            header.addView(trailing, tlp)
        }
        return header to sub
    }

    private fun md3eChevron(ctx: Context, pal: ThemeUtil.Palette): TextView {
        return TextView(ctx).apply {
            text = "›"
            textSize = 20f
            setTextColor(pal.onVariant)
            setPadding(dp(8), 0, 0, dp(2))
            includeFontPadding = false
        }
    }

    private fun buildDualDeviceCard(root: LinearLayout, pal: ThemeUtil.Palette) {
        val ctx = requireContext()
        val box = LinearLayout(ctx)
        box.orientation = LinearLayout.VERTICAL
        box.tag = "dual_device_card"
        box.setPadding(dp(16), dp(16), dp(16), dp(12))

        val sw = com.google.android.material.materialswitch.MaterialSwitch(ctx)
        sw.tag = "dual_device_switch"
        sw.contentDescription = Lang.t("双设备连接", "雙裝置連線", "Dual device")
        M3Ui.standardSwitch(sw, pal)
        sw.setOnCheckedChangeListener { _, isChecked ->
            if (!dcSwitchSyncing) {
                DeviceControlBridge.setDualDeviceEnabled(isChecked)
            }
        }
        dualSwitch = sw
        val (header, sub) = md3eCardHeader(
            ctx,
            pal,
            R.drawable.ic_devices,
            Lang.t("双设备连接", "雙裝置連線", "Dual device"),
            Lang.t("读取中…", "讀取中…", "Loading…"),
            sw
        )
        dualStateSub = sub
        box.addView(header, lp(false))

        box.addView(md3eDivider(ctx, pal, topDp = 14, bottomDp = 10))

        val peersTitle = TextView(ctx)
        peersTitle.text = Lang.t("已连接设备", "已連線裝置", "Connected devices")
        peersTitle.textSize = 12f
        peersTitle.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        peersTitle.setTextColor(pal.primary)
        peersTitle.setPadding(dp(2), 0, 0, dp(2))
        box.addView(peersTitle, lp(false))

        val peerBox = LinearLayout(ctx)
        peerBox.orientation = LinearLayout.VERTICAL
        peerBox.tag = "dual_device_peers"
        peerBox.setPadding(0, dp(4), 0, dp(4))
        dualPeerBox = peerBox
        box.addView(peerBox, lp(false))

        box.addView(md3eDivider(ctx, pal, topDp = 4, bottomDp = 2))

        val timeoutSlot = LinearLayout(ctx)
        timeoutSlot.orientation = LinearLayout.VERTICAL
        timeoutSlot.tag = "dual_device_timeout_slot"
        dualTimeoutSlot = timeoutSlot
        box.addView(timeoutSlot, lp(false))

        val wrap = M3Ui.wrapInCard(ctx, pal, box)
        wrap.visibility = View.GONE
        dualCardWrapper = wrap
        root.addView(wrap, lp(false))

        val sp = spacer(dp(8))
        sp.visibility = View.GONE
        dualCardSpacer = sp
        root.addView(sp)
    }

    private fun refreshDualDeviceCard(connected: Boolean, gaiaReady: Boolean) {
        val wrap = dualCardWrapper ?: return
        val gaia = GaiaBleClient.getInstance()
        val supported = connected && (
            DeviceFeatures.supports(GaiaCommands.F_ONEBRINGTWO) ||
                gaia.hasFeature(GaiaCommands.F_ONEBRINGTWO) ||
                DeviceControlBridge.isDualDeviceStateKnown() ||
                DeviceControlBridge.isDualDeviceTimeoutKnown() ||
                DeviceControlBridge.getDualDevicePeers().isNotEmpty()
        )
        val vis = if (supported) View.VISIBLE else View.GONE
        wrap.visibility = vis
        dualCardSpacer?.visibility = vis
        if (!supported) {
            dismissDualPeerDialog()
            lastDualPeersSnapshot = null
            lastDualTimeoutShown = Int.MIN_VALUE
            return
        }

        val stateKnown = DeviceControlBridge.isDualDeviceStateKnown()
        val enabled = DeviceControlBridge.isDualDeviceEnabled()
        dualStateSub?.text = when {
            !stateKnown -> Lang.t("读取中…", "讀取中…", "Loading…")
            enabled -> Lang.t("已开启", "已開啟", "On")
            else -> Lang.t("已关闭", "已關閉", "Off")
        }
        dualSwitch?.let { sw ->
            sw.isEnabled = gaiaReady && stateKnown
            if (sw.isChecked != enabled) {
                dcSwitchSyncing = true
                try { sw.isChecked = enabled } finally { dcSwitchSyncing = false }
            }
        }

        val peers = DeviceControlBridge.getDualDevicePeers()
        if (lastDualPeersSnapshot != peers) {
            lastDualPeersSnapshot = peers.toList()
            rebuildDualPeers(peers, gaiaReady)
        } else {
            dualPeerBox?.let { box ->
                for (i in 0 until box.childCount) {
                    box.getChildAt(i).findViewWithTag<View>("dual_peer_disconnect")?.let { btn ->
                        btn.isEnabled = gaiaReady
                        btn.alpha = if (gaiaReady) 1f else 0.45f
                    }
                }
            }
        }

        val timeout = DeviceControlBridge.getDualDeviceTimeout()
        if (lastDualTimeoutShown != timeout) {
            lastDualTimeoutShown = timeout
            rebuildDualTimeoutRow(timeout, gaiaReady)
        } else {
            dualTimeoutSlot?.getChildAt(0)?.let { row ->
                row.isEnabled = gaiaReady
                row.alpha = if (gaiaReady) 1f else 0.45f
            }
        }
    }

    private fun lookupBondedNamesByMac(ctx: Context): Map<String, String> {
        val out = HashMap<String, String>()
        try {
            val adapter = BluetoothAdapter.getDefaultAdapter() ?: return out
            for (d in adapter.bondedDevices ?: return out) {
                val addr = d.address?.trim()?.uppercase() ?: continue
                val alias = if (Build.VERSION.SDK_INT >= 30) {
                    try { d.alias } catch (_: Throwable) { null }
                } else null
                val name = alias?.takeIf { it.isNotBlank() } ?: d.name?.takeIf { it.isNotBlank() }
                if (name != null) out[addr] = name
            }
        } catch (_: SecurityException) {
        } catch (_: Throwable) { }
        return out
    }

    private fun resolveLocalDeviceName(ctx: Context): String? {
        localBtName?.takeIf { it.isNotBlank() }?.let { return it }
        try {
            Settings.Global.getString(ctx.contentResolver, Settings.Global.DEVICE_NAME)
                ?.takeIf { it.isNotBlank() }?.let { return it }
        } catch (_: Throwable) { }
        try {
            BluetoothAdapter.getDefaultAdapter()?.name
                ?.takeIf { it.isNotBlank() }?.let { return it }
        } catch (_: SecurityException) {
        } catch (_: Throwable) { }
        return Build.MODEL?.takeIf { it.isNotBlank() }
    }

    private fun displayNameForPeer(
        ctx: Context,
        peer: GaiaCommands.ConnectedPeer,
        bonded: Map<String, String> = lookupBondedNamesByMac(ctx)
    ): String? = DualDeviceState.resolvePeerName(
        peer = peer,
        bondedNamesByMac = bonded,
        localBtAddress = localBtAddr,
        localDeviceName = resolveLocalDeviceName(ctx)
    )

    private fun ensureLocalBtAddress(ctx: Context) {
        if (localBtAddr != null || localBtQueried || localBtQuerying) return
        localBtQuerying = true
        val appCtx = ctx.applicationContext
        val owner = viewLifecycleOwnerLiveData.value ?: run {
            localBtQuerying = false
            return
        }
        Thread {
            var addr: String? = null
            var name: String? = null
            try {
                val secureAddr = try {
                    Settings.Secure.getString(appCtx.contentResolver, "bluetooth_address")
                } catch (_: Throwable) { null }
                if (!secureAddr.isNullOrBlank() && secureAddr != "02:00:00:00:00:00") {
                    addr = secureAddr.trim().uppercase()
                }
                if (addr == null && RootShell.isAvailable()) {
                    val out = runRoot("dumpsys bluetooth_manager | grep -m2 -E 'Address:|Name:'")
                    if (!out.isNullOrBlank()) {
                        val mAddr = Regex("Address:\\s*([0-9A-Fa-f]{2}(?::[0-9A-Fa-f]{2}){5})")
                            .find(out)?.groupValues?.get(1)?.uppercase()
                        if (mAddr != null && mAddr != "02:00:00:00:00:00") addr = mAddr
                        name = Regex("Name:\\s*(.+)")
                            .find(out)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }
                    }
                }
            } finally {
                viewHandler.post {
                    localBtQuerying = false
                    localBtQueried = true
                    if (!addr.isNullOrBlank()) localBtAddr = addr
                    if (!name.isNullOrBlank()) localBtName = name
                    if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
                        addr != null
                    ) {
                        val peers = lastDualPeersSnapshot ?: DeviceControlBridge.getDualDevicePeers()
                        if (peers.isNotEmpty()) {
                            val ready = try { GaiaBleClient.getInstance().isGaiaReady() } catch (_: Exception) { false }
                            rebuildDualPeers(peers, ready)
                        }
                    }
                }
            }
        }.start()
    }

    private fun rebuildDualPeers(peers: List<GaiaCommands.ConnectedPeer>, gaiaReady: Boolean) {
        val box = dualPeerBox ?: return
        val act = activity ?: return
        val ctx = act
        val pal = ThemeUtil.Palette(ctx)
        box.removeAllViews()
        if (peers.isEmpty()) {
            val empty = TextView(ctx)
            empty.text = Lang.t("暂无已连接设备", "暫無已連線裝置", "No connected devices")
            empty.textSize = 13f
            empty.setTextColor(pal.onVariant)
            empty.setPadding(dp(2), dp(8), 0, dp(8))
            box.addView(empty, lp(false))
            return
        }
        val bonded = lookupBondedNamesByMac(ctx)
        var hasUnresolved = false
        for ((index, peer) in peers.withIndex()) {
            if (index > 0) {
                box.addView(md3eDivider(ctx, pal, topDp = 2, bottomDp = 2))
            }
            val row = LinearLayout(ctx)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.minimumHeight = dp(56)
            row.setPadding(dp(2), dp(6), dp(2), dp(6))

            val (chipBg, chipFg) = M3Ui.iconChipColors(pal, R.drawable.ic_devices)
            val iconChip = FrameLayout(ctx)
            iconChip.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(chipBg)
            }
            val ic = ImageView(ctx)
            ic.setImageResource(R.drawable.ic_devices)
            ic.imageTintList = ColorStateList.valueOf(chipFg)
            iconChip.addView(ic, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
            val ilp = LinearLayout.LayoutParams(dp(36), dp(36))
            ilp.marginEnd = dp(12)
            row.addView(iconChip, ilp)

            val mac = peer.macString()
            val resolvedName = displayNameForPeer(ctx, peer, bonded)
            if (resolvedName == null) hasUnresolved = true
            val displayName = resolvedName ?: Lang.t("未知设备", "未知裝置", "Unknown device")
            val textCol = LinearLayout(ctx)
            textCol.orientation = LinearLayout.VERTICAL
            val nameTv = TextView(ctx)
            nameTv.text = displayName
            nameTv.textSize = 14f
            nameTv.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            nameTv.setTextColor(pal.onSurface)
            nameTv.isSingleLine = true
            textCol.addView(nameTv, LinearLayout.LayoutParams(-1, -2))

            val macTv = TextView(ctx)
            macTv.text = mac
            macTv.textSize = 12f
            macTv.setTextColor(pal.onVariant)
            macTv.isSingleLine = true
            textCol.addView(macTv, LinearLayout.LayoutParams(-1, -2))
            row.addView(textCol, LinearLayout.LayoutParams(0, -2, 1f))

            val disconnectBtn = M3Ui.tonalButton(
                act,
                pal,
                Lang.t("断开", "中斷", "Disconnect")
            ) {
                confirmDisconnectPeer(peer)
            }
            disconnectBtn.tag = "dual_peer_disconnect"
            disconnectBtn.textSize = 12f
            disconnectBtn.setPadding(dp(14), 0, dp(14), 0)
            disconnectBtn.minimumWidth = 0
            disconnectBtn.insetTop = dp(4)
            disconnectBtn.insetBottom = dp(4)
            disconnectBtn.isEnabled = gaiaReady
            disconnectBtn.alpha = if (gaiaReady) 1f else 0.45f
            val blp = LinearLayout.LayoutParams(-2, dp(40))
            blp.marginStart = dp(8)
            row.addView(disconnectBtn, blp)
            box.addView(row, lp(false))
        }
        if (hasUnresolved) {
            ensureLocalBtAddress(ctx)
        }
    }

    private fun rebuildDualTimeoutRow(timeout: Int, gaiaReady: Boolean) {
        val slot = dualTimeoutSlot ?: return
        val act = activity ?: return
        val pal = ThemeUtil.Palette(act)
        slot.removeAllViews()
        val items = arrayOf(
            Lang.t("关闭", "關閉", "Off"),
            Lang.t("5 分钟", "5 分鐘", "5 min"),
            Lang.t("10 分钟", "10 分鐘", "10 min"),
            Lang.t("30 分钟", "30 分鐘", "30 min"),
            Lang.t("60 分钟", "60 分鐘", "60 min")
        )
        val selected = if (timeout in items.indices) timeout else -1
        val row = M3Ui.dropdownRow(
            act,
            pal,
            Lang.t("断连超时", "斷線逾時", "Disconnect timeout"),
            null,
            items,
            selected
        ) { pick ->
            DeviceControlBridge.setDualDeviceTimeout(pick)
        }
        if (selected < 0) {
            M3Ui.setDropdownValue(row, if (timeout >= 0) timeout.toString() else DASH)
        }
        row.setPadding(dp(2), dp(6), dp(2), dp(2))
        row.isEnabled = gaiaReady
        row.alpha = if (gaiaReady) 1f else 0.45f
        slot.addView(row, lp(false))
    }

    private fun dismissDualPeerDialog() {
        val dialog = dualPeerDialog
        dualPeerDialog = null
        dialog?.dismiss()
    }

    private fun confirmDisconnectPeer(peer: GaiaCommands.ConnectedPeer) {
        val ctx = context ?: return
        val gaia = GaiaBleClient.getInstance()
        if (!isResumed || view == null || dualPeerDialog != null || !gaia.isGaiaReady()) return
        val label = displayNameForPeer(ctx, peer) ?: peer.macString()
        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle(Lang.t("断开设备", "中斷裝置連線", "Disconnect device"))
            .setMessage(Lang.t(
                "确认断开 $label（${peer.macString()}）？",
                "確定中斷 $label（${peer.macString()}）？",
                "Disconnect $label (${peer.macString()})?"
            ))
            .setPositiveButton(Lang.t("确认", "確認", "Confirm")) { _, _ ->
                if (isResumed && view != null) {
                    DeviceControlBridge.disconnectDualDevicePeer(peer.addressCopy())
                }
            }
            .setNegativeButton(Lang.t("取消", "取消", "Cancel"), null)
            .create()
        dualPeerDialog = dialog
        dialog.setOnDismissListener {
            if (dualPeerDialog === dialog) dualPeerDialog = null
        }
        M3Blur.applyAlertDialogBlur(dialog, ThemeUtil.Palette(ctx))
        dialog.show()
    }

    private fun buildVoiceCard(root: LinearLayout, pal: ThemeUtil.Palette) {
        val ctx = requireContext()
        val box = LinearLayout(ctx)
        box.orientation = LinearLayout.VERTICAL
        box.tag = "voice_prompt_card"
        box.setPadding(dp(16), dp(16), dp(16), dp(12))

        val sw = com.google.android.material.materialswitch.MaterialSwitch(ctx)
        sw.tag = "voice_prompt_switch"
        sw.contentDescription = Lang.t("提示音开关", "提示音開關", "Prompt tone switch")
        M3Ui.standardSwitch(sw, pal)
        sw.setOnCheckedChangeListener { _, isChecked ->
            if (!dcSwitchSyncing) {
                DeviceControlBridge.setVoiceEnabled(isChecked)
            }
        }
        voiceSwitch = sw
        val (header, sub) = md3eCardHeader(
            ctx,
            pal,
            R.drawable.ic_headphones,
            Lang.t("提示音", "提示音", "Prompt tone"),
            Lang.t("读取中…", "讀取中…", "Loading…"),
            sw
        )
        voiceStateSub = sub
        box.addView(header, lp(false))

        val volWrap = LinearLayout(ctx)
        volWrap.orientation = LinearLayout.VERTICAL
        volWrap.tag = "voice_volume_row"
        volWrap.visibility = View.GONE

        volWrap.addView(md3eDivider(ctx, pal, topDp = 14, bottomDp = 10))

        val volHeader = LinearLayout(ctx)
        volHeader.orientation = LinearLayout.HORIZONTAL
        volHeader.gravity = Gravity.CENTER_VERTICAL
        val volTitle = TextView(ctx)
        volTitle.text = Lang.t("音量", "音量", "Volume")
        volTitle.textSize = 14f
        volTitle.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        volTitle.setTextColor(pal.onSurface)
        volHeader.addView(volTitle, LinearLayout.LayoutParams(0, -2, 1f))

        val volVal = TextView(ctx)
        volVal.text = "—"
        volVal.textSize = 12f
        volVal.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        volVal.setTextColor(pal.onSecondaryContainer)
        volVal.fontFeatureSettings = "tnum"
        volVal.setPadding(dp(10), dp(3), dp(10), dp(3))
        volVal.background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(pal.secondaryContainer)
        }
        voiceVolumeVal = volVal
        volHeader.addView(volVal, LinearLayout.LayoutParams(-2, -2))
        volWrap.addView(volHeader, lp(false))

        val slider = com.google.android.material.slider.Slider(ctx)
        slider.tag = "voice_volume_slider"
        slider.valueFrom = 0f
        slider.valueTo = GaiaCommands.VOICE_VOLUME_MAX.toFloat()
        slider.stepSize = 1f
        slider.value = 50f
        slider.isTickVisible = false
        slider.contentDescription = Lang.t("音量", "音量", "Volume")
        slider.setLabelFormatter { v -> "${v.toInt()}%" }
        // Prevent MainActivity full-screen swipe and parent scroll interception while dragging the slider.
        slider.setOnTouchListener { v, ev ->
            val main = activity as? MainActivity
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    main?.setSwipeSuppressed(true)
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_UP -> {
                    main?.setSwipeSuppressed(false)
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                }
                MotionEvent.ACTION_CANCEL -> {
                    main?.setSwipeSuppressed(false)
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    voiceSliderDragging = false
                }
            }
            false
        }
        slider.addOnChangeListener { _, v, fromUser ->
            if (fromUser) {
                voiceVolumeVal?.text = "${v.toInt()}%"
            }
        }
        slider.addOnSliderTouchListener(object : com.google.android.material.slider.Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(s: com.google.android.material.slider.Slider) {
                (activity as? MainActivity)?.setSwipeSuppressed(true)
                s.parent?.requestDisallowInterceptTouchEvent(true)
                voiceSliderDragging = true
            }

            override fun onStopTrackingTouch(s: com.google.android.material.slider.Slider) {
                (activity as? MainActivity)?.setSwipeSuppressed(false)
                s.parent?.requestDisallowInterceptTouchEvent(false)
                voiceSliderDragging = false
                DeviceControlBridge.setVoiceVolume(s.value.toInt())
            }
        })
        voiceVolumeSlider = slider
        val slLp = LinearLayout.LayoutParams(-1, -2)
        slLp.topMargin = dp(4)
        volWrap.addView(slider, slLp)

        voiceVolumeRow = volWrap
        box.addView(volWrap, lp(false))

        val wrap = M3Ui.wrapInCard(ctx, pal, box)
        wrap.visibility = View.GONE
        voiceCardWrapper = wrap
        root.addView(wrap, lp(false))

        val sp = spacer(dp(8))
        sp.visibility = View.GONE
        voiceCardSpacer = sp
        root.addView(sp)
    }

    private fun refreshVoiceCard(connected: Boolean, gaiaReady: Boolean) {
        val wrap = voiceCardWrapper ?: return
        val gaia = GaiaBleClient.getInstance()
        val conf = DeviceControlBridge.getVoiceConf()
        val supported = connected && (
            conf != null ||
                DeviceFeatures.supports(GaiaCommands.F_VOICE) ||
                gaia.hasFeature(GaiaCommands.F_VOICE)
        )
        val vis = if (supported) View.VISIBLE else View.GONE
        wrap.visibility = vis
        voiceCardSpacer?.visibility = vis
        if (!supported) {
            voiceSliderDragging = false
            return
        }

        val known = conf != null
        val enabled = conf?.enabled == true
        voiceStateSub?.text = when {
            !known -> Lang.t("读取中…", "讀取中…", "Loading…")
            enabled -> Lang.t("已开启", "已開啟", "On")
            else -> Lang.t("已关闭", "已關閉", "Off")
        }
        voiceSwitch?.let { sw ->
            sw.isEnabled = gaiaReady && known
            if (sw.isChecked != enabled) {
                dcSwitchSyncing = true
                try { sw.isChecked = enabled } finally { dcSwitchSyncing = false }
            }
        }

        val showVol = conf?.hasVolume == true
        voiceVolumeRow?.visibility = if (showVol) View.VISIBLE else View.GONE
        if (conf != null && conf.hasVolume && !voiceSliderDragging) {
            val vol = conf.volume.coerceIn(0, GaiaCommands.VOICE_VOLUME_MAX)
            voiceVolumeSlider?.let { sl ->
                sl.isEnabled = gaiaReady
                if (sl.value.toInt() != vol) {
                    sl.value = vol.toFloat()
                }
            }
            voiceVolumeVal?.text = "$vol%"
        }
    }

    private fun buildTouchCard(root: LinearLayout, pal: ThemeUtil.Palette) {
        val act = requireActivity()
        val ctx = act
        val box = LinearLayout(ctx)
        box.orientation = LinearLayout.VERTICAL
        box.tag = "touch_gesture_card"
        box.setPadding(dp(16), dp(16), dp(16), dp(12))

        val (header, sub) = md3eCardHeader(
            ctx,
            pal,
            R.drawable.ic_sensors,
            Lang.t("触控设置", "觸控設定", "Touch controls"),
            Lang.t("读取中…", "讀取中…", "Loading…")
        )
        touchSubTv = sub
        box.addView(header, lp(false))

        val earRow = LinearLayout(ctx)
        earRow.orientation = LinearLayout.HORIZONTAL
        earRow.gravity = Gravity.CENTER_VERTICAL
        val earLp = LinearLayout.LayoutParams(-1, -2)
        earLp.topMargin = dp(14)
        earLp.bottomMargin = dp(8)

        val leftBtn = TextView(ctx)
        leftBtn.tag = "touch_ear_left"
        leftBtn.text = Lang.t("左耳", "左耳", "Left")
        leftBtn.textSize = 14f
        leftBtn.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        leftBtn.gravity = Gravity.CENTER
        leftBtn.minimumHeight = dp(42)
        leftBtn.setOnClickListener {
            if (touchSelectedEar != 0) {
                touchSelectedEar = 0
                val ready = try { GaiaBleClient.getInstance().isGaiaReady() } catch (_: Exception) { false }
                renderTouchCard(ready, force = true)
            }
        }
        val rightBtn = TextView(ctx)
        rightBtn.tag = "touch_ear_right"
        rightBtn.text = Lang.t("右耳", "右耳", "Right")
        rightBtn.textSize = 14f
        rightBtn.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        rightBtn.gravity = Gravity.CENTER
        rightBtn.minimumHeight = dp(42)
        rightBtn.setOnClickListener {
            if (touchSelectedEar != 1) {
                touchSelectedEar = 1
                val ready = try { GaiaBleClient.getInstance().isGaiaReady() } catch (_: Exception) { false }
                renderTouchCard(ready, force = true)
            }
        }
        touchEarLeftBtn = leftBtn
        touchEarRightBtn = rightBtn
        val leftLp = LinearLayout.LayoutParams(0, -2, 1f)
        leftLp.marginEnd = dp(2)
        val rightLp = LinearLayout.LayoutParams(0, -2, 1f)
        rightLp.marginStart = dp(2)
        earRow.addView(leftBtn, leftLp)
        earRow.addView(rightBtn, rightLp)
        box.addView(earRow, earLp)

        val slotsBox = LinearLayout(ctx)
        slotsBox.orientation = LinearLayout.VERTICAL
        slotsBox.tag = "touch_slots_container"
        touchSlotsContainer = slotsBox
        box.addView(slotsBox, lp(false))

        val conflict = TextView(ctx)
        conflict.textSize = 12f
        conflict.setTextColor(pal.onTertiaryContainer)
        conflict.setPadding(dp(12), dp(8), dp(12), dp(8))
        conflict.background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor((pal.tertiaryContainer and 0x00FFFFFF) or 0xB8000000.toInt())
        }
        conflict.visibility = View.GONE
        val cfLp = LinearLayout.LayoutParams(-1, -2)
        cfLp.topMargin = dp(8)
        cfLp.bottomMargin = dp(4)
        touchConflictTv = conflict
        box.addView(conflict, cfLp)

        box.addView(md3eDivider(ctx, pal, topDp = 10, bottomDp = 8))

        val btnRow = LinearLayout(ctx)
        btnRow.orientation = LinearLayout.HORIZONTAL
        btnRow.gravity = Gravity.END or Gravity.CENTER_VERTICAL

        val resetBtn = M3Ui.textActionButton(ctx, pal, Lang.t("重置", "重置", "Reset")) {
            val ver = touchDraftVersion
            val defaults = touchDefaultActionsFor(ver) ?: return@textActionButton
            val cur = touchCurrentActionsFor(ver)
            touchDraftActions = defaults.copyOf()
            touchDraftDirty = cur == null || !defaults.contentEquals(cur)
            val ready = try { GaiaBleClient.getInstance().isGaiaReady() } catch (_: Exception) { false }
            renderTouchCard(ready, force = true)
            Toast.makeText(
                ctx,
                Lang.t("已载入默认，点击应用生效", "已載入預設，點擊套用生效", "Defaults loaded"),
                Toast.LENGTH_SHORT
            ).show()
        }
        resetBtn.tag = "touch_reset_btn"
        touchResetBtn = resetBtn

        val applyBtn = M3Ui.filledButton(act, pal, Lang.t("应用", "套用", "Apply")) {
            val ver = touchDraftVersion
            val draft = touchDraftActions ?: return@filledButton
            if (!GaiaBleClient.getInstance().isGaiaReady()) return@filledButton
            when (ver) {
                2 -> DeviceControlBridge.setTouch2CurrentActions(draft.copyOf())
                3 -> DeviceControlBridge.setTouch3CurrentActions(draft.copyOf())
                4 -> DeviceControlBridge.setTouch4CurrentActions(draft.copyOf())
                else -> return@filledButton
            }
            touchDraftDirty = false
            renderTouchCard(true, force = true)
        }
        applyBtn.tag = "touch_apply_btn"
        touchApplyBtn = applyBtn

        val resetLp = LinearLayout.LayoutParams(-2, -2)
        resetLp.marginEnd = dp(8)
        btnRow.addView(resetBtn, resetLp)
        btnRow.addView(applyBtn, LinearLayout.LayoutParams(-2, -2))
        box.addView(btnRow, lp(false))

        val wrap = M3Ui.wrapInCard(ctx, pal, box)
        wrap.visibility = View.GONE
        touchCardWrapper = wrap
        root.addView(wrap, lp(false))

        val sp = spacer(dp(8))
        sp.visibility = View.GONE
        touchCardSpacer = sp
        root.addView(sp)
    }

    private fun resolveTouchVersion(gaia: GaiaBleClient): Int {
        if (DeviceControlBridge.getTouch4CurrentActions() != null) return 4
        if (DeviceControlBridge.getTouch3CurrentActions() != null) return 3
        if (DeviceControlBridge.getTouch2CurrentActions() != null) return 2
        if (DeviceFeatures.supports(GaiaCommands.F_TOUCHV4) || gaia.hasFeature(GaiaCommands.F_TOUCHV4)) return 4
        if (DeviceFeatures.supports(GaiaCommands.F_TOUCHV3) || gaia.hasFeature(GaiaCommands.F_TOUCHV3)) return 3
        if (DeviceFeatures.supports(GaiaCommands.F_TOUCHV2) || gaia.hasFeature(GaiaCommands.F_TOUCHV2)) return 2
        return 0
    }

    private fun touchCurrentActionsFor(version: Int): IntArray? = when (version) {
        2 -> DeviceControlBridge.getTouch2CurrentActions()
        3 -> DeviceControlBridge.getTouch3CurrentActions()
        4 -> DeviceControlBridge.getTouch4CurrentActions()
        else -> null
    }

    private fun touchDefaultActionsFor(version: Int): IntArray? = when (version) {
        2 -> DeviceControlBridge.getTouch2DefaultActions()
        3 -> DeviceControlBridge.getTouch3DefaultActions()
        4 -> DeviceControlBridge.getTouch4DefaultActions()
        else -> null
    }

    private fun touchSlotLabel(slotPair: Int): String = when (slotPair) {
        0 -> Lang.t("单击", "單擊", "Single tap")
        1 -> Lang.t("双击", "雙擊", "Double tap")
        2 -> Lang.t("三击", "三擊", "Triple tap")
        3 -> Lang.t("长按 1 秒", "長按 1 秒", "Long press 1s")
        4 -> Lang.t("长按 3 秒", "長按 3 秒", "Long press 3s")
        5 -> Lang.t("双击（扩展）", "雙擊（擴展）", "Double tap (ext)")
        6 -> Lang.t("三击（扩展）", "三擊（擴展）", "Triple tap (ext)")
        else -> "#${slotPair + 1}"
    }

    private fun touchActionLabel(code: Int): String = when (code) {
        0 -> Lang.t("无", "無", "None")
        1 -> Lang.t("播放/暂停", "播放/暫停", "Play/Pause")
        2 -> Lang.t("上一曲", "上一曲", "Previous track")
        3 -> Lang.t("下一曲", "下一曲", "Next track")
        4 -> Lang.t("音量+", "音量+", "Volume+")
        5 -> Lang.t("音量-", "音量-", "Volume-")
        6 -> Lang.t("语音助手", "語音助手", "Voice assistant")
        7 -> Lang.t("降噪切换", "降噪切換", "ANC toggle")
        else -> Lang.t(
            "未知 (0x${code.toString(16).uppercase()})",
            "未知 (0x${code.toString(16).uppercase()})",
            "Unknown (0x${code.toString(16).uppercase()})"
        )
    }

    private fun refreshTouchCard(connected: Boolean, gaiaReady: Boolean) {
        val wrap = touchCardWrapper ?: return
        val gaia = GaiaBleClient.getInstance()
        val version = if (connected) resolveTouchVersion(gaia) else 0
        val vis = if (version > 0) View.VISIBLE else View.GONE
        wrap.visibility = vis
        touchCardSpacer?.visibility = vis
        if (version == 0) {
            dismissTouchActionDialog()
            touchDraftVersion = 0
            touchDraftActions = null
            touchDraftDirty = false
            lastTouchRenderKey = null
            return
        }

        if (touchDraftVersion != version) {
            dismissTouchActionDialog()
            touchDraftVersion = version
            touchDraftDirty = false
            touchDraftActions = null
        }
        val cur = touchCurrentActionsFor(version)
        if (!touchDraftDirty || touchDraftActions == null) {
            touchDraftActions = cur?.copyOf()
        }
        renderTouchCard(gaiaReady, force = false)
    }

    private fun renderTouchCard(gaiaReady: Boolean, force: Boolean) {
        val ctx = context ?: return
        val slotsBox = touchSlotsContainer ?: return
        val pal = ThemeUtil.Palette(ctx)
        val version = touchDraftVersion
        val draft = touchDraftActions
        val defaults = touchDefaultActionsFor(version)
        val hasDefaults = defaults != null
        val key = "$version|$touchSelectedEar|$gaiaReady|$touchDraftDirty|$hasDefaults|${draft?.joinToString(",") ?: "null"}"
        if (!force && key == lastTouchRenderKey) return
        lastTouchRenderKey = key

        touchSubTv?.text = when {
            draft == null -> Lang.t("读取中…", "讀取中…", "Loading…")
            touchDraftDirty -> Lang.t("未保存", "未儲存", "Unsaved")
            else -> Lang.t("点击修改", "點擊修改", "Tap to edit")
        }

        fun styleEarBtn(btn: TextView?, isLeft: Boolean, selected: Boolean) {
            btn ?: return
            val outer = dp(21).toFloat()
            val inner = if (selected) outer else dp(6).toFloat()
            val radii = if (isLeft) {
                floatArrayOf(outer, outer, inner, inner, inner, inner, outer, outer)
            } else {
                floatArrayOf(inner, inner, outer, outer, outer, outer, inner, inner)
            }
            val bg = GradientDrawable().apply {
                cornerRadii = radii
                setColor(if (selected) pal.secondaryContainer else pal.surfaceContainerHighest)
            }
            val mask = GradientDrawable().apply {
                cornerRadii = radii
                setColor(0xFFFFFFFF.toInt())
            }
            btn.background = RippleDrawable(
                ColorStateList.valueOf((pal.primary and 0x00FFFFFF) or 0x1F000000),
                bg,
                mask
            )
            btn.setTextColor(if (selected) pal.onSecondaryContainer else pal.onVariant)
            btn.alpha = if (draft != null) 1f else 0.55f
        }
        styleEarBtn(touchEarLeftBtn, isLeft = true, selected = touchSelectedEar == 0)
        styleEarBtn(touchEarRightBtn, isLeft = false, selected = touchSelectedEar == 1)

        slotsBox.removeAllViews()
        if (draft != null) {
            val pairCount = draft.size / 2
            val ear = touchSelectedEar
            for (pair in 0 until pairCount) {
                if (pair > 0) {
                    slotsBox.addView(md3eDivider(ctx, pal))
                }
                val idx = pair * 2 + ear
                val actionCode = draft[idx]
                val row = LinearLayout(ctx)
                row.orientation = LinearLayout.HORIZONTAL
                row.gravity = Gravity.CENTER_VERTICAL
                row.minimumHeight = dp(52)
                row.setPadding(dp(6), dp(8), dp(6), dp(8))
                row.isEnabled = gaiaReady
                row.background = M3Ui.roundedPressRipple(ctx, pal, 12, 12)
                val at = intArrayOf(0, 0)
                var hasAt = false
                row.setOnTouchListener { _, ev ->
                    if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                        at[0] = ev.rawX.toInt()
                        at[1] = ev.rawY.toInt()
                        hasAt = true
                    }
                    false
                }
                row.setOnClickListener { v ->
                    if (!gaiaReady) return@setOnClickListener
                    if (!hasAt || v.width == 0) {
                        val loc = IntArray(2)
                        v.getLocationOnScreen(loc)
                        at[0] = loc[0] + v.width - dp(24)
                        at[1] = loc[1] + v.height / 2
                    }
                    showTouchActionPicker(v, pair, ear, at[0], at[1])
                }

                val nameTv = TextView(ctx)
                nameTv.text = touchSlotLabel(pair)
                nameTv.textSize = 14f
                nameTv.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                nameTv.setTextColor(pal.onSurface)
                row.addView(nameTv, LinearLayout.LayoutParams(0, -2, 1f))

                val valTv = TextView(ctx)
                valTv.text = touchActionLabel(actionCode)
                valTv.textSize = 12f
                valTv.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                valTv.setPadding(dp(10), dp(4), dp(10), dp(4))
                val active = actionCode != 0
                valTv.setTextColor(if (active) pal.onContainer else pal.onVariant)
                valTv.background = GradientDrawable().apply {
                    cornerRadius = dp(12).toFloat()
                    setColor(if (active) pal.container else pal.surfaceContainerHighest)
                }
                valTv.alpha = if (gaiaReady) 1f else 0.55f
                row.addView(valTv, LinearLayout.LayoutParams(-2, -2))
                row.addView(md3eChevron(ctx, pal))

                slotsBox.addView(row, lp(false))
            }

            val lp1s = if (draft.size > 6 + ear) draft[6 + ear] else 0
            val lp3s = if (draft.size > 8 + ear) draft[8 + ear] else 0
            if (lp1s != 0 && lp3s != 0) {
                touchConflictTv?.visibility = View.VISIBLE
                touchConflictTv?.text = Lang.t(
                    "长按 1s/3s 均已设置，以固件为准",
                    "長按 1s/3s 皆已設定，以韌體為準",
                    "Both 1s/3s set; firmware decides"
                )
            } else {
                touchConflictTv?.visibility = View.GONE
            }
        } else {
            touchConflictTv?.visibility = View.GONE
        }

        val canReset = gaiaReady && hasDefaults
        touchResetBtn?.isEnabled = canReset
        touchResetBtn?.alpha = if (canReset) 1f else 0.45f

        val canApply = gaiaReady && draft != null && touchDraftDirty
        touchApplyBtn?.isEnabled = canApply
        touchApplyBtn?.alpha = if (canApply) 1f else 0.45f
    }

    private fun dismissTouchActionDialog() {
        val dialog = touchActionDialog
        touchActionDialog = null
        dialog?.dismiss()
    }

    private fun showTouchActionPicker(anchor: View, slotPair: Int, ear: Int, rawX: Int, rawY: Int) {
        val ctx = context ?: return
        val draft = touchDraftActions ?: return
        if (!isResumed || view == null) return
        val idx = slotPair * 2 + ear
        if (idx !in draft.indices) return
        val current = draft[idx]
        val items = Array(8) { touchActionLabel(it) }
        val checked = if (current in 0..7) current else -1
        M3Ui.showMenuAt(anchor, ThemeUtil.Palette(ctx), items, checked, { which ->
            if (which in 0..7 && which != current) {
                val updated = draft.copyOf()
                updated[idx] = which
                touchDraftActions = updated
                touchDraftDirty = true
                val ready = try { GaiaBleClient.getInstance().isGaiaReady() } catch (_: Exception) { false }
                renderTouchCard(ready, force = true)
            }
        }, rawX, rawY)
    }

    private fun ancSwitchOrderLabel(order: Int): String = when (order) {
        GaiaCommands.SWITCH_ORDER_ON_OFF_TP -> Lang.t("降噪 → 关闭 → 透传", "降噪 → 關閉 → 透傳", "ANC → Off → Transparency")
        GaiaCommands.SWITCH_ORDER_OFF_ON_TP -> Lang.t("关闭 → 降噪 → 透传", "關閉 → 降噪 → 透傳", "Off → ANC → Transparency")
        GaiaCommands.SWITCH_ORDER_TP_ON_OFF -> Lang.t("透传 → 降噪 → 关闭", "透傳 → 降噪 → 關閉", "Transparency → ANC → Off")
        GaiaCommands.SWITCH_ORDER_ON_TP_OFF -> Lang.t("降噪 → 透传 → 关闭", "降噪 → 透傳 → 關閉", "ANC → Transparency → Off")
        GaiaCommands.SWITCH_ORDER_OFF_TP_ON -> Lang.t("关闭 → 透传 → 降噪", "關閉 → 透傳 → 降噪", "Off → Transparency → ANC")
        GaiaCommands.SWITCH_ORDER_TP_OFF_ON -> Lang.t("透传 → 关闭 → 降噪", "透傳 → 關閉 → 降噪", "Transparency → Off → ANC")
        else -> Lang.t("未设置", "未設定", "Unset")
    }

    private fun buildAncSwitchConfCard(root: LinearLayout, pal: ThemeUtil.Palette) {
        val ctx = requireContext()
        val box = LinearLayout(ctx)
        box.orientation = LinearLayout.VERTICAL
        box.tag = "anc_switch_conf_card"
        box.setPadding(dp(16), dp(16), dp(16), dp(12))

        val (header, sub) = md3eCardHeader(
            ctx,
            pal,
            R.drawable.ic_tune,
            Lang.t("ANC 按键设置", "ANC 按鍵設定", "ANC button settings"),
            null
        )
        ancSwitchSubTv = sub
        box.addView(header, lp(false))

        box.addView(md3eDivider(ctx, pal, topDp = 14, bottomDp = 4))

        var firstFlag = true
        fun addFlagRow(
            tag: String,
            label: String,
            updater: (GaiaCommands.AncSwitchConf, Int) -> GaiaCommands.AncSwitchConf
        ): com.google.android.material.materialswitch.MaterialSwitch {
            if (!firstFlag) {
                box.addView(md3eDivider(ctx, pal))
            }
            firstFlag = false
            val row = LinearLayout(ctx)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.minimumHeight = dp(52)
            row.setPadding(dp(6), dp(4), dp(2), dp(4))
            row.background = M3Ui.roundedPressRipple(ctx, pal, 12, 12)
            row.tag = tag
            val tv = TextView(ctx)
            tv.text = label
            tv.textSize = 14f
            tv.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            tv.setTextColor(pal.onSurface)
            row.addView(tv, LinearLayout.LayoutParams(0, -2, 1f))
            val sw = com.google.android.material.materialswitch.MaterialSwitch(ctx)
            sw.contentDescription = label
            M3Ui.standardSwitch(sw, pal)
            sw.setOnCheckedChangeListener { _, isChecked ->
                if (!dcSwitchSyncing) {
                    val cur = DeviceControlBridge.getAncSwitchConf() ?: return@setOnCheckedChangeListener
                    val v = if (isChecked) GaiaCommands.SWITCH_CONF_ENABLED else GaiaCommands.SWITCH_CONF_DISABLED
                    DeviceControlBridge.setAncSwitchConf(updater(cur, v))
                }
            }
            row.setOnClickListener { if (sw.isEnabled) sw.toggle() }
            row.addView(sw, LinearLayout.LayoutParams(-2, -2))
            box.addView(row, lp(false))
            return sw
        }

        // Note: byte[0] (STATE) is kept verbatim on writes, but omitted from UI because firmware reverts 0->1.
        ancSwitchOnSw = addFlagRow(
            "anc_switch_on_row",
            Lang.t("降噪", "降噪", "ANC")
        ) { c, v -> c.copy(ancOn = v) }
        ancSwitchOffSw = addFlagRow(
            "anc_switch_off_row",
            Lang.t("关闭", "關閉", "Off")
        ) { c, v -> c.copy(ancOff = v) }
        ancSwitchTpSw = addFlagRow(
            "anc_switch_tp_row",
            Lang.t("透传", "透傳", "Transparency")
        ) { c, v -> c.copy(tp = v) }

        box.addView(md3eDivider(ctx, pal, topDp = 4, bottomDp = 4))

        val orderRow = LinearLayout(ctx)
        orderRow.orientation = LinearLayout.HORIZONTAL
        orderRow.gravity = Gravity.CENTER_VERTICAL
        orderRow.minimumHeight = dp(52)
        orderRow.setPadding(dp(6), dp(6), dp(4), dp(6))
        orderRow.background = M3Ui.roundedPressRipple(ctx, pal, 12, 12)
        orderRow.tag = "anc_switch_order_row"
        orderRow.isClickable = true
        orderRow.isFocusable = true
        val orderLabel = TextView(ctx)
        orderLabel.text = Lang.t("切换顺序", "切換順序", "Cycle order")
        orderLabel.textSize = 14f
        orderLabel.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        orderLabel.setTextColor(pal.onSurface)
        orderRow.addView(orderLabel, LinearLayout.LayoutParams(0, -2, 1f))
        val orderVal = TextView(ctx)
        orderVal.textSize = 12f
        orderVal.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        orderVal.setTextColor(pal.onSecondaryContainer)
        orderVal.setPadding(dp(10), dp(4), dp(10), dp(4))
        orderVal.background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(pal.secondaryContainer)
        }
        ancSwitchOrderVal = orderVal
        orderRow.addView(orderVal, LinearLayout.LayoutParams(-2, -2))
        orderRow.addView(md3eChevron(ctx, pal))
        val orderAt = intArrayOf(0, 0)
        var hasOrderAt = false
        orderRow.setOnTouchListener { _, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                orderAt[0] = ev.rawX.toInt()
                orderAt[1] = ev.rawY.toInt()
                hasOrderAt = true
            }
            false
        }
        orderRow.setOnClickListener { v ->
            if (!GaiaBleClient.getInstance().isGaiaReady()) return@setOnClickListener
            if (!hasOrderAt || v.width == 0) {
                val loc = IntArray(2)
                v.getLocationOnScreen(loc)
                orderAt[0] = loc[0] + v.width - dp(24)
                orderAt[1] = loc[1] + v.height / 2
            }
            showAncSwitchOrderMenu(v, orderAt[0], orderAt[1])
        }
        ancSwitchOrderRow = orderRow
        box.addView(orderRow, lp(false))

        val wrap = M3Ui.wrapInCard(ctx, pal, box)
        wrap.visibility = View.GONE
        ancSwitchCardWrapper = wrap
        root.addView(wrap, lp(false))

        val sp = spacer(dp(8))
        sp.visibility = View.GONE
        ancSwitchCardSpacer = sp
        root.addView(sp)
    }

    private fun refreshAncSwitchConfCard(connected: Boolean, gaiaReady: Boolean) {
        val wrap = ancSwitchCardWrapper ?: return
        val conf = if (connected) DeviceControlBridge.getAncSwitchConf() else null
        val vis = if (conf != null) View.VISIBLE else View.GONE
        wrap.visibility = vis
        ancSwitchCardSpacer?.visibility = vis
        if (conf == null) {
            ancSwitchOrderDialog?.dismiss()
            ancSwitchOrderDialog = null
            return
        }
        ancSwitchSubTv?.visibility = View.GONE

        fun syncSw(sw: com.google.android.material.materialswitch.MaterialSwitch?, raw: Int) {
            val checked = raw == GaiaCommands.SWITCH_CONF_ENABLED
            sw?.let { s ->
                s.isEnabled = gaiaReady
                if (s.isChecked != checked) {
                    dcSwitchSyncing = true
                    try { s.isChecked = checked } finally { dcSwitchSyncing = false }
                }
            }
        }
        syncSw(ancSwitchOnSw, conf.ancOn)
        syncSw(ancSwitchOffSw, conf.ancOff)
        syncSw(ancSwitchTpSw, conf.tp)
        ancSwitchOrderRow?.isEnabled = gaiaReady
        ancSwitchOrderRow?.alpha = if (gaiaReady) 1f else 0.45f
        ancSwitchOrderVal?.text = ancSwitchOrderLabel(conf.order)
    }

    private fun showAncSwitchOrderMenu(anchor: View, rawX: Int, rawY: Int) {
        val ctx = context ?: return
        val cur = DeviceControlBridge.getAncSwitchConf() ?: return
        if (!isResumed || view == null) return
        val labels = Array(6) { idx -> ancSwitchOrderLabel(idx) }
        val checked = if (cur.order in 0..5) cur.order else -1
        M3Ui.showMenuAt(anchor, ThemeUtil.Palette(ctx), labels, checked, { which ->
            if (which in 0..5 && which != cur.order) {
                DeviceControlBridge.setAncSwitchConf(cur.copy(order = which))
            }
        }, rawX, rawY)
    }

    private fun buildExtraFeaturesCard(root: LinearLayout, pal: ThemeUtil.Palette) {
        val act = requireActivity()
        val ctx = act
        val box = LinearLayout(ctx)
        box.orientation = LinearLayout.VERTICAL
        box.tag = "extra_features_card"
        box.setPadding(dp(16), dp(16), dp(16), dp(12))

        val (header, _) = md3eCardHeader(
            ctx,
            pal,
            R.drawable.ic_bolt,
            Lang.t("更多功能", "更多功能", "More controls"),
            null
        )
        box.addView(header, lp(false))
        box.addView(md3eDivider(ctx, pal, topDp = 14, bottomDp = 4))

        fun addSwitchRow(
            tag: String,
            label: String,
            onToggle: (Boolean) -> Unit
        ): Pair<LinearLayout, com.google.android.material.materialswitch.MaterialSwitch> {
            val row = LinearLayout(ctx)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.minimumHeight = dp(52)
            row.setPadding(dp(6), dp(4), dp(2), dp(4))
            row.background = M3Ui.roundedPressRipple(ctx, pal, 12, 12)
            row.tag = tag
            val tv = TextView(ctx)
            tv.text = label
            tv.textSize = 14f
            tv.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            tv.setTextColor(pal.onSurface)
            row.addView(tv, LinearLayout.LayoutParams(0, -2, 1f))
            val sw = com.google.android.material.materialswitch.MaterialSwitch(ctx)
            sw.contentDescription = label
            M3Ui.standardSwitch(sw, pal)
            sw.setOnCheckedChangeListener { _, isChecked ->
                if (!dcSwitchSyncing) onToggle(isChecked)
            }
            row.setOnClickListener { if (sw.isEnabled) sw.toggle() }
            row.addView(sw, LinearLayout.LayoutParams(-2, -2))
            row.visibility = View.GONE
            box.addView(row, lp(false))
            return row to sw
        }

        val (dmRow, dmSw) = addSwitchRow(
            "extra_dual_mic_row",
            Lang.t("双麦降噪", "雙麥降噪", "Dual-mic ENC")
        ) { on -> DeviceControlBridge.setDualMicEncEnabled(on) }
        extraDualMicRow = dmRow
        extraDualMicSwitch = dmSw

        val (awRow, awSw) = addSwitchRow(
            "extra_anc3_wind_row",
            Lang.t("抗风噪", "抗風噪", "Anti-wind")
        ) { on -> DeviceControlBridge.setAnc3AntiWindEnabled(on) }
        extraAnc3WindRow = awRow
        extraAnc3WindSwitch = awSw

        val (t4Row, t4Sw) = addSwitchRow(
            "extra_touch4_knock_row",
            Lang.t("敲击控制", "敲擊控制", "Knock control")
        ) { on -> DeviceControlBridge.setTouch4KnockEnabled(on) }
        extraTouch4Row = t4Row
        extraTouch4Switch = t4Sw

        val findRow = LinearLayout(ctx)
        findRow.orientation = LinearLayout.VERTICAL
        findRow.setPadding(dp(2), dp(8), dp(2), dp(2))
        findRow.tag = "extra_find_earbud_row"
        val findTv = TextView(ctx)
        findTv.text = Lang.t("查找耳机", "尋找耳機", "Find earbud")
        findTv.textSize = 14f
        findTv.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        findTv.setTextColor(pal.onSurface)
        findTv.setPadding(dp(4), 0, 0, dp(8))
        findRow.addView(findTv, LinearLayout.LayoutParams(-2, -2))

        val findBtns = LinearLayout(ctx)
        findBtns.orientation = LinearLayout.HORIZONTAL
        findBtns.gravity = Gravity.CENTER_VERTICAL
        fun styleFindBtn(b: MaterialButton, gapEndDp: Int) {
            b.textSize = 12f
            b.minimumWidth = 0
            b.setPadding(dp(8), 0, dp(8), 0)
            b.insetTop = dp(2)
            b.insetBottom = dp(2)
            val blp = LinearLayout.LayoutParams(0, dp(42), 1f)
            if (gapEndDp > 0) blp.marginEnd = dp(gapEndDp)
            findBtns.addView(b, blp)
        }
        val leftBtn = M3Ui.tonalButton(act, pal, Lang.t("左耳", "左耳", "Left")) {
            DeviceControlBridge.findEarbudRing(GaiaConstants.FIND_TARGET_LEFT)
        }
        val rightBtn = M3Ui.tonalButton(act, pal, Lang.t("右耳", "右耳", "Right")) {
            DeviceControlBridge.findEarbudRing(GaiaConstants.FIND_TARGET_RIGHT)
        }
        val bothBtn = M3Ui.tonalButton(act, pal, Lang.t("双耳", "雙耳", "Both")) {
            DeviceControlBridge.findEarbudRing(GaiaConstants.FIND_TARGET_BOTH)
        }
        val stopBtn = M3Ui.textActionButton(ctx, pal, Lang.t("停止", "停止", "Stop")) {
            DeviceControlBridge.findEarbudStop()
        }
        leftBtn.tag = "extra_find_left_btn"
        rightBtn.tag = "extra_find_right_btn"
        bothBtn.tag = "extra_find_both_btn"
        stopBtn.tag = "extra_find_stop_btn"
        extraFindLeftBtn = leftBtn
        extraFindRightBtn = rightBtn
        extraFindBothBtn = bothBtn
        extraFindStopBtn = stopBtn
        styleFindBtn(leftBtn, 6)
        styleFindBtn(rightBtn, 6)
        styleFindBtn(bothBtn, 6)
        styleFindBtn(stopBtn, 0)
        findRow.addView(findBtns, lp(false))
        findRow.visibility = View.GONE
        extraFindRow = findRow
        box.addView(findRow, lp(false))

        val wrap = M3Ui.wrapInCard(ctx, pal, box)
        wrap.visibility = View.GONE
        extraCardWrapper = wrap
        root.addView(wrap, lp(false))

        val sp = spacer(dp(8))
        sp.visibility = View.GONE
        extraCardSpacer = sp
        root.addView(sp)
    }

    private fun refreshExtraFeaturesCard(connected: Boolean, gaiaReady: Boolean) {
        val wrap = extraCardWrapper ?: return
        val gaia = GaiaBleClient.getInstance()
        val showDualMic = connected && (
            DeviceFeatures.supports(GaiaCommands.F_DUAL_MIC_ENC) ||
                gaia.hasFeature(GaiaCommands.F_DUAL_MIC_ENC) ||
                DeviceControlBridge.isDualMicEncKnown()
        )
        val showAnc3Wind = connected && (
            DeviceFeatures.supports(GaiaCommands.F_ANC_V3) ||
                gaia.hasFeature(GaiaCommands.F_ANC_V3) ||
                DeviceControlBridge.isAnc3AntiWindKnown()
        )
        val showTouch4 = connected && (
            DeviceFeatures.supports(GaiaCommands.F_TOUCHV4) ||
                gaia.hasFeature(GaiaCommands.F_TOUCHV4) ||
                DeviceControlBridge.isTouch4KnockKnown()
        )
        val showFind = connected && (
            DeviceFeatures.supports(GaiaCommands.F_FIND_EARBUD) ||
                gaia.hasFeature(GaiaCommands.F_FIND_EARBUD)
        )
        val anyVisible = showDualMic || showAnc3Wind || showTouch4 || showFind
        val vis = if (anyVisible) View.VISIBLE else View.GONE
        wrap.visibility = vis
        extraCardSpacer?.visibility = vis
        if (!anyVisible) return

        fun syncSwitch(
            row: View?,
            sw: com.google.android.material.materialswitch.MaterialSwitch?,
            visible: Boolean,
            known: Boolean,
            on: Boolean
        ) {
            row?.visibility = if (visible) View.VISIBLE else View.GONE
            sw?.let { s ->
                s.isEnabled = gaiaReady && known
                if (s.isChecked != on) {
                    dcSwitchSyncing = true
                    try { s.isChecked = on } finally { dcSwitchSyncing = false }
                }
            }
        }

        syncSwitch(
            extraDualMicRow, extraDualMicSwitch, showDualMic,
            DeviceControlBridge.isDualMicEncKnown(), DeviceControlBridge.isDualMicEncOn()
        )
        syncSwitch(
            extraAnc3WindRow, extraAnc3WindSwitch, showAnc3Wind,
            DeviceControlBridge.isAnc3AntiWindKnown(), DeviceControlBridge.isAnc3AntiWindOn()
        )
        syncSwitch(
            extraTouch4Row, extraTouch4Switch, showTouch4,
            DeviceControlBridge.isTouch4KnockKnown(), DeviceControlBridge.isTouch4KnockOn()
        )
        extraFindRow?.visibility = if (showFind) View.VISIBLE else View.GONE
        val findAlpha = if (gaiaReady) 1f else 0.45f
        listOf(extraFindLeftBtn, extraFindRightBtn, extraFindBothBtn, extraFindStopBtn).forEach { b ->
            b?.isEnabled = gaiaReady
            b?.alpha = findAlpha
        }
    }

    /** 3.3.0: M3 官方 MaterialAlertDialogBuilder（标题/正文/按钮交给官方组件）。 */
    private fun showSimpleDialog(t: String, m: String) {
        M3Blur.showAlertDialog(
                MaterialAlertDialogBuilder(requireContext())
                        .setTitle(t)
                        .setMessage(m)
                        .setPositiveButton(Lang.t("知道了", "Got it"), null))
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val AUTO_REFRESH_MS = 30000L
        private val ANC_NAMES = AncProfileLib.ANC_MODE_NAMES_FULL
        private const val SIM_MAC = "AA:BB:CC:DD:EE:FF"
        private const val SIM_NAME = "Moondrop Golden Ages 2"
    }
}
