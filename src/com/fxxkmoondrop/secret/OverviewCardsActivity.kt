package com.fxxkmoondrop.secret

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton

/**
 * 概览卡片管理：左侧拖拽手柄实时排序、右侧隐藏/恢复，外观与全应用 M3 Expressive 分段毛玻璃卡片同源。
 */
class OverviewCardsActivity : BaseActivity() {

    private data class CardMeta(
        val id: String,
        val iconRes: Int,
        val title: () -> String,
        val category: () -> String
    )

    private lateinit var pal: ThemeUtil.Palette
    private lateinit var scrollView: ScrollView
    private lateinit var body: LinearLayout
    private lateinit var visibleHost: LinearLayout
    private lateinit var hiddenSection: LinearLayout
    private lateinit var hiddenHost: LinearLayout
    private lateinit var order: MutableList<String>
    private lateinit var hidden: MutableSet<String>

    private val cardMetas: Map<String, CardMeta> = listOf(
        CardMeta(
            OverviewLayoutPrefs.CARD_STATUS_PANEL,
            R.drawable.ic_battery_full,
            { Lang.t("状态与电量", "狀態與電量", "Status & battery") },
            { Lang.t("状态", "狀態", "Status") }
        ),
        CardMeta(
            OverviewLayoutPrefs.CARD_DEVICE_INFO,
            R.drawable.ic_info,
            { Lang.t("设备信息", "裝置資訊", "Device info") },
            { Lang.t("设备", "裝置", "Device") }
        ),
        CardMeta(
            OverviewLayoutPrefs.CARD_ANC_CONTROL,
            R.drawable.ic_anc_on,
            { Lang.t("降噪控制", "降噪控制", "Noise control") },
            { Lang.t("降噪", "降噪", "ANC") }
        ),
        CardMeta(
            OverviewLayoutPrefs.CARD_DC_CONTROL,
            R.drawable.ic_tune,
            { Lang.t("设备控制", "裝置控制", "Device controls") },
            { Lang.t("控制", "控制", "Controls") }
        ),
        CardMeta(
            OverviewLayoutPrefs.CARD_DUAL_DEVICE,
            R.drawable.ic_devices,
            { Lang.t("双设备连接", "雙裝置連線", "Dual device") },
            { Lang.t("连接", "連線", "Link") }
        ),
        CardMeta(
            OverviewLayoutPrefs.CARD_VOICE_PROMPT,
            R.drawable.ic_volume_up,
            { Lang.t("提示音", "提示音", "Prompt tone") },
            { Lang.t("音频", "音訊", "Audio") }
        ),
        CardMeta(
            OverviewLayoutPrefs.CARD_TOUCH_GESTURE,
            R.drawable.ic_touch_app,
            { Lang.t("触控设置", "觸控設定", "Touch controls") },
            { Lang.t("交互", "互動", "Gesture") }
        ),
        CardMeta(
            OverviewLayoutPrefs.CARD_ANC_SWITCH_CONF,
            R.drawable.ic_toggle_on,
            { Lang.t("ANC 按键设置", "ANC 按鍵設定", "ANC button") },
            { Lang.t("按键", "按鍵", "Button") }
        ),
        CardMeta(
            OverviewLayoutPrefs.CARD_EXTRA_FEATURES,
            R.drawable.ic_bolt,
            { Lang.t("更多功能", "更多功能", "More controls") },
            { Lang.t("扩展", "擴展", "Extra") }
        )
    ).associateBy { it.id }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pal = ThemeUtil.Palette(this)
        order = OverviewLayoutPrefs.loadOrder(this).toMutableList()
        hidden = OverviewLayoutPrefs.loadHidden(this).toMutableSet()

        val page = M3Ui.largeHeaderPageWithBack(
            this,
            pal,
            Lang.t("管理卡片", "管理卡片", "Manage cards")
        ) { finish() }
        scrollView = page.sv
        scrollView.clipToPadding = false

        body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        body.clipChildren = false
        body.clipToPadding = false
        val basePadB = dp(28)
        body.setPadding(dp(12), dp(8), dp(12), basePadB)
        ViewCompat.setOnApplyWindowInsetsListener(body) { v, insets ->
            val navBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            v.setPadding(dp(12), dp(8), dp(12), basePadB + navBottom)
            insets
        }

        val topBar = LinearLayout(this)
        topBar.orientation = LinearLayout.HORIZONTAL
        topBar.gravity = Gravity.CENTER_VERTICAL
        topBar.setPadding(dp(4), dp(2), dp(4), dp(10))

        topBar.addView(
            sectionPill(Lang.t("已显示", "已顯示", "Shown"), primary = true),
            LinearLayout.LayoutParams(-2, -2)
        )
        topBar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))

        val resetBtn: MaterialButton = M3Ui.tonalButton(this, pal, Lang.t("重置", "重置", "Reset")) {
            OverviewLayoutPrefs.reset(this)
            order = OverviewLayoutPrefs.DEFAULT_ORDER.toMutableList()
            hidden.clear()
            rebuildLists()
            Toast.makeText(
                this,
                Lang.t("已恢复默认布局", "已恢復預設版面", "Default layout restored"),
                Toast.LENGTH_SHORT
            ).show()
        }
        resetBtn.textSize = 12f
        resetBtn.minimumWidth = 0
        resetBtn.setPadding(dp(14), 0, dp(14), 0)
        resetBtn.insetTop = dp(2)
        resetBtn.insetBottom = dp(2)
        topBar.addView(resetBtn, LinearLayout.LayoutParams(-2, dp(36)))
        body.addView(topBar, LinearLayout.LayoutParams(-1, -2))

        visibleHost = LinearLayout(this)
        visibleHost.orientation = LinearLayout.VERTICAL
        visibleHost.clipChildren = false
        visibleHost.clipToPadding = false
        body.addView(visibleHost, LinearLayout.LayoutParams(-1, -2))

        hiddenSection = LinearLayout(this)
        hiddenSection.orientation = LinearLayout.VERTICAL
        val hiddenBar = LinearLayout(this)
        hiddenBar.orientation = LinearLayout.HORIZONTAL
        hiddenBar.gravity = Gravity.CENTER_VERTICAL
        hiddenBar.setPadding(dp(4), dp(20), dp(4), dp(10))
        hiddenBar.addView(
            sectionPill(Lang.t("已隐藏", "已隱藏", "Hidden"), primary = false),
            LinearLayout.LayoutParams(-2, -2)
        )
        hiddenSection.addView(hiddenBar, LinearLayout.LayoutParams(-1, -2))

        hiddenHost = LinearLayout(this)
        hiddenHost.orientation = LinearLayout.VERTICAL
        hiddenSection.addView(hiddenHost, LinearLayout.LayoutParams(-1, -2))
        body.addView(hiddenSection, LinearLayout.LayoutParams(-1, -2))

        rebuildLists()
        page.sv.addView(body, LinearLayout.LayoutParams(-1, -2))
        setContentView(page.container)
        M3Ui.fitSystemBars(this, pal)
    }

    private fun sectionPill(text: String, primary: Boolean): TextView {
        val blurOn = M3Blur.isEnabled(this)
        val base = pal.surfaceContainerHigh
        val fill = if (blurOn) {
            M3Blur.resolveTintColorWithMinAlpha(
                base,
                M3Blur.SurfaceRole.CARD,
                pal.dark,
                pal.amoledOn,
                ThemeUtil.contrastLevel(this),
                blurred = true,
                transparencyPercent = M3Blur.transparencyPercent(this),
                minAlpha = 180
            )
        } else {
            base
        }
        return TextView(this).apply {
            this.text = text
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(if (primary) pal.primary else pal.onSurface)
            setPadding(dp(12), dp(5), dp(12), dp(5))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(fill)
                if (blurOn || pal.amoledOn) {
                    setStroke(M3Ui.hairline(this@OverviewCardsActivity), M3Blur.borderColor(pal, blurOn))
                }
            }
        }
    }

    private fun saveCurrentState() {
        OverviewLayoutPrefs.saveOrder(this, order)
        OverviewLayoutPrefs.saveHidden(this, hidden)
    }

    private fun buildIconChip(meta: CardMeta, dimmed: Boolean): FrameLayout {
        val (chipBg, chipFg) = M3Ui.iconChipColors(pal, meta.iconRes)
        val chip = FrameLayout(this)
        chip.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(chipBg)
        }
        val iv = ImageView(this)
        iv.setImageResource(meta.iconRes)
        iv.imageTintList = ColorStateList.valueOf(chipFg)
        chip.addView(iv, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        chip.alpha = if (dimmed) 0.55f else 1f
        return chip
    }

    private fun buildDragHandle(): FrameLayout {
        val handle = FrameLayout(this)
        handle.contentDescription = Lang.t("拖动排序", "拖動排序", "Drag to reorder")
        val iv = ImageView(this)
        iv.setImageResource(R.drawable.ic_drag_handle)
        iv.imageTintList = ColorStateList.valueOf(pal.onVariant)
        handle.addView(iv, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        return handle
    }

    private fun rebuildLists() {
        visibleHost.removeAllViews()
        hiddenHost.removeAllViews()

        val visibleIds = order.filter { it !in hidden && it in cardMetas }
        val hiddenIds = order.filter { it in hidden && it in cardMetas }

        for ((index, id) in visibleIds.withIndex()) {
            val meta = cardMetas[id] ?: continue
            val card = buildTileCard(meta, index, visibleIds.size, isVisible = true)
            val clp = LinearLayout.LayoutParams(-1, -2)
            if (index > 0) clp.topMargin = dp(2)
            visibleHost.addView(card, clp)
        }

        if (visibleIds.isEmpty()) {
            val emptyCard = M3Ui.buildCardContainer(this, pal, M3Ui.RADIUS_CARD, M3Ui.RADIUS_CARD)
            val empty = TextView(this)
            empty.text = Lang.t("暂无显示中的卡片", "暫無顯示中的卡片", "No visible cards")
            empty.textSize = 14f
            empty.setTextColor(pal.onVariant)
            empty.gravity = Gravity.CENTER
            empty.setPadding(dp(16), dp(24), dp(16), dp(24))
            emptyCard.addView(empty, ViewGroup.LayoutParams(-1, -2))
            visibleHost.addView(emptyCard, LinearLayout.LayoutParams(-1, -2))
        }

        hiddenSection.visibility = if (hiddenIds.isEmpty()) View.GONE else View.VISIBLE
        for ((index, id) in hiddenIds.withIndex()) {
            val meta = cardMetas[id] ?: continue
            val card = buildTileCard(meta, index, hiddenIds.size, isVisible = false)
            val clp = LinearLayout.LayoutParams(-1, -2)
            if (index > 0) clp.topMargin = dp(2)
            hiddenHost.addView(card, clp)
        }
    }

    private fun buildTileCard(
        meta: CardMeta,
        index: Int,
        count: Int,
        isVisible: Boolean
    ): BackdropBlurFrameLayout {
        val (topDp, bottomDp) = M3Ui.segmentedCornerRadiiDp(index, count)
        val baseColor = if (isVisible) pal.card else pal.surfaceContainer
        val card = M3Ui.buildCardContainer(this, pal, topDp, bottomDp, baseColor = baseColor)
        card.tag = meta.id

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.minimumHeight = dp(72)
        row.setPadding(dp(8), dp(10), dp(12), dp(10))

        if (isVisible) {
            val handle = buildDragHandle()
            attachDragListener(handle, card)
            row.addView(handle, LinearLayout.LayoutParams(dp(40), dp(48)))
        } else {
            row.addView(View(this), LinearLayout.LayoutParams(dp(8), dp(1)))
        }

        val chip = buildIconChip(meta, dimmed = !isVisible)
        val clp = LinearLayout.LayoutParams(dp(40), dp(40))
        clp.marginStart = dp(4)
        clp.marginEnd = dp(14)
        row.addView(chip, clp)

        val textCol = LinearLayout(this)
        textCol.orientation = LinearLayout.VERTICAL
        val titleTv = TextView(this)
        titleTv.text = meta.title()
        titleTv.textSize = 16f
        titleTv.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        titleTv.setTextColor(if (isVisible) pal.onSurface else pal.onVariant)
        textCol.addView(titleTv, LinearLayout.LayoutParams(-1, -2))

        val catTv = TextView(this)
        catTv.text = meta.category()
        catTv.textSize = 13f
        catTv.setTextColor(pal.onVariant)
        catTv.setPadding(0, dp(2), 0, 0)
        textCol.addView(catTv, LinearLayout.LayoutParams(-1, -2))
        row.addView(textCol, LinearLayout.LayoutParams(0, -2, 1f))

        if (isVisible) {
            val hideBtn = FrameLayout(this)
            hideBtn.contentDescription = Lang.t("隐藏卡片", "隱藏卡片", "Hide card")
            val mask = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
            }
            hideBtn.background = RippleDrawable(
                ColorStateList.valueOf((pal.onSurface and 0x00FFFFFF) or 0x1F000000),
                null,
                mask
            )
            val iv = ImageView(this)
            iv.setImageResource(R.drawable.ic_visibility_off)
            iv.imageTintList = ColorStateList.valueOf(pal.onVariant)
            hideBtn.addView(iv, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
            hideBtn.setOnClickListener {
                hidden.add(meta.id)
                saveCurrentState()
                rebuildLists()
            }
            row.addView(hideBtn, LinearLayout.LayoutParams(dp(44), dp(44)))
        } else {
            val addBtn: MaterialButton = M3Ui.tonalButton(this, pal, Lang.t("添加", "新增", "Show")) {
                hidden.remove(meta.id)
                order.remove(meta.id)
                val firstHidden = order.indexOfFirst { it in hidden }
                if (firstHidden >= 0) order.add(firstHidden, meta.id) else order.add(meta.id)
                saveCurrentState()
                rebuildLists()
            }
            addBtn.textSize = 12f
            addBtn.minimumWidth = 0
            addBtn.setPadding(dp(14), 0, dp(14), 0)
            addBtn.insetTop = dp(4)
            addBtn.insetBottom = dp(4)
            row.addView(addBtn, LinearLayout.LayoutParams(-2, dp(40)))
        }

        card.addView(row, ViewGroup.LayoutParams(-1, -2))
        return card
    }

    private fun attachDragListener(handle: View, card: BackdropBlurFrameLayout) {
        var dragging = false
        var startRawY = 0f
        var lastRawY = 0f
        var startScrollY = 0
        var startIndex = -1
        var curIndex = -1
        var startCenterY = 0f
        var slotCenters = FloatArray(0)
        var dragStep = 0f
        val svLoc = IntArray(2)
        var svTop = 0
        var svBottom = 0
        var scrollDir = 0

        fun updateNeighborOffsets(target: Int) {
            val count = visibleHost.childCount
            for (i in 0 until count) {
                if (i == startIndex) continue
                val child = visibleHost.getChildAt(i) ?: continue
                val targetY = when {
                    target > startIndex && i in (startIndex + 1)..target -> -dragStep
                    target < startIndex && i in target until startIndex -> dragStep
                    else -> 0f
                }
                if (child.translationY != targetY) {
                    child.animate().translationY(targetY).setDuration(120).start()
                }
            }
        }

        fun updateDragPosition() {
            val dy = (lastRawY - startRawY) + (scrollView.scrollY - startScrollY)
            card.translationY = dy
            val dragCenterY = startCenterY + dy
            val count = slotCenters.size
            var target = startIndex
            if (dragCenterY > startCenterY) {
                for (j in (startIndex + 1) until count) {
                    if (dragCenterY > slotCenters[j]) target = j else break
                }
            } else if (dragCenterY < startCenterY) {
                for (j in (startIndex - 1) downTo 0) {
                    if (dragCenterY < slotCenters[j]) target = j else break
                }
            }
            if (target != curIndex) {
                curIndex = target
                updateNeighborOffsets(target)
                card.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
        }

        val autoScrollRunnable = object : Runnable {
            override fun run() {
                if (!dragging || scrollDir == 0) return
                val step = dp(8) * scrollDir
                val before = scrollView.scrollY
                scrollView.scrollBy(0, step)
                if (scrollView.scrollY != before) {
                    updateDragPosition()
                    scrollView.postOnAnimation(this)
                }
            }
        }

        handle.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val count = visibleHost.childCount
                    startIndex = visibleHost.indexOfChild(card)
                    if (startIndex < 0 || count <= 1) return@setOnTouchListener false
                    dragging = true
                    curIndex = startIndex
                    startRawY = ev.rawY
                    lastRawY = ev.rawY
                    startScrollY = scrollView.scrollY
                    dragStep = (card.height + dp(2)).toFloat()
                    slotCenters = FloatArray(count) { i ->
                        val c = visibleHost.getChildAt(i)
                        c.top + c.height / 2f
                    }
                    startCenterY = slotCenters[startIndex]
                    scrollView.getLocationOnScreen(svLoc)
                    svTop = svLoc[1]
                    svBottom = svTop + scrollView.height
                    scrollView.requestDisallowInterceptTouchEvent(true)
                    // Bring above siblings via translationZ (no removeView/addView, so touch stream never cancels).
                    card.translationZ = dp(12).toFloat()
                    card.elevation = dp(8).toFloat()
                    card.animate().scaleX(1.02f).scaleY(1.02f).setDuration(100).start()
                    card.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!dragging) return@setOnTouchListener false
                    lastRawY = ev.rawY
                    updateDragPosition()

                    val edgeZone = dp(56)
                    val newScrollDir = when {
                        ev.rawY < svTop + edgeZone -> -1
                        ev.rawY > svBottom - edgeZone -> 1
                        else -> 0
                    }
                    if (newScrollDir != scrollDir) {
                        scrollDir = newScrollDir
                        scrollView.removeCallbacks(autoScrollRunnable)
                        if (scrollDir != 0) scrollView.postOnAnimation(autoScrollRunnable)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!dragging) return@setOnTouchListener false
                    dragging = false
                    scrollDir = 0
                    scrollView.removeCallbacks(autoScrollRunnable)
                    scrollView.requestDisallowInterceptTouchEvent(false)

                    if (curIndex != startIndex &&
                        startIndex in 0 until visibleHost.childCount &&
                        curIndex in 0 until visibleHost.childCount
                    ) {
                        val dragId = visibleHost.getChildAt(startIndex).tag as String
                        val targetId = visibleHost.getChildAt(curIndex).tag as String
                        val fromPos = order.indexOf(dragId)
                        val toPos = order.indexOf(targetId)
                        if (fromPos >= 0 && toPos >= 0 && fromPos != toPos) {
                            order = OverviewLayoutPrefs.moveItem(order, fromPos, toPos).toMutableList()
                            saveCurrentState()
                        }
                    }
                    for (i in 0 until visibleHost.childCount) {
                        visibleHost.getChildAt(i)?.let { v ->
                            v.animate().cancel()
                            v.translationY = 0f
                            v.translationZ = 0f
                            v.elevation = 0f
                            v.scaleX = 1f
                            v.scaleY = 1f
                        }
                    }
                    rebuildLists()
                    true
                }
                else -> false
            }
        }
    }
}
