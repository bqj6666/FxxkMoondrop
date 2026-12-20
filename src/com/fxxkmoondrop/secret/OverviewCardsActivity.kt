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
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton

/**
 * 概览卡片管理（参考 Pixel Watch「管理小工具」：左侧 `=` 拖拽排序 + 圆形缩略预览 + 右侧隐藏/恢复）。
 */
class OverviewCardsActivity : BaseActivity() {

    private data class CardMeta(
        val id: String,
        val iconRes: Int,
        val title: () -> String,
        val category: () -> String,
        val previewAccent: (ThemeUtil.Palette) -> Int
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
            { Lang.t("状态", "狀態", "Status") },
            { it.green }
        ),
        CardMeta(
            OverviewLayoutPrefs.CARD_DEVICE_INFO,
            R.drawable.ic_info,
            { Lang.t("设备信息", "裝置資訊", "Device info") },
            { Lang.t("设备", "裝置", "Device") },
            { it.primary }
        ),
        CardMeta(
            OverviewLayoutPrefs.CARD_ANC_CONTROL,
            R.drawable.ic_anc_on,
            { Lang.t("降噪控制", "降噪控制", "Noise control") },
            { Lang.t("降噪", "降噪", "ANC") },
            { it.primary }
        ),
        CardMeta(
            OverviewLayoutPrefs.CARD_DC_CONTROL,
            R.drawable.ic_tune,
            { Lang.t("设备控制", "裝置控制", "Device controls") },
            { Lang.t("控制", "控制", "Controls") },
            { it.secondary }
        ),
        CardMeta(
            OverviewLayoutPrefs.CARD_DUAL_DEVICE,
            R.drawable.ic_devices,
            { Lang.t("双设备连接", "雙裝置連線", "Dual device") },
            { Lang.t("连接", "連線", "Link") },
            { it.tertiary }
        ),
        CardMeta(
            OverviewLayoutPrefs.CARD_VOICE_PROMPT,
            R.drawable.ic_headphones,
            { Lang.t("提示音", "提示音", "Prompt tone") },
            { Lang.t("音频", "音訊", "Audio") },
            { it.secondary }
        ),
        CardMeta(
            OverviewLayoutPrefs.CARD_TOUCH_GESTURE,
            R.drawable.ic_sensors,
            { Lang.t("触控设置", "觸控設定", "Touch controls") },
            { Lang.t("交互", "互動", "Gesture") },
            { it.primary }
        ),
        CardMeta(
            OverviewLayoutPrefs.CARD_ANC_SWITCH_CONF,
            R.drawable.ic_settings_ethernet,
            { Lang.t("ANC 按键设置", "ANC 按鍵設定", "ANC button") },
            { Lang.t("按键", "按鍵", "Button") },
            { it.tertiary }
        ),
        CardMeta(
            OverviewLayoutPrefs.CARD_EXTRA_FEATURES,
            R.drawable.ic_bolt,
            { Lang.t("更多功能", "更多功能", "More controls") },
            { Lang.t("扩展", "擴展", "Extra") },
            { it.secondary }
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

        body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        body.setPadding(dp(12), dp(8), dp(12), dp(28))

        val topBar = LinearLayout(this)
        topBar.orientation = LinearLayout.HORIZONTAL
        topBar.gravity = Gravity.CENTER_VERTICAL
        topBar.setPadding(dp(6), dp(4), dp(2), dp(6))
        val visLabel = TextView(this)
        visLabel.text = Lang.t("已显示", "已顯示", "Shown")
        visLabel.textSize = 13f
        visLabel.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        visLabel.setTextColor(pal.primary)
        topBar.addView(visLabel, LinearLayout.LayoutParams(0, -2, 1f))

        val resetBtn = M3Ui.textActionButton(this, pal, Lang.t("重置", "重置", "Reset")) {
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
        topBar.addView(resetBtn, LinearLayout.LayoutParams(-2, -2))
        body.addView(topBar, LinearLayout.LayoutParams(-1, -2))

        visibleHost = LinearLayout(this)
        visibleHost.orientation = LinearLayout.VERTICAL
        body.addView(visibleHost, LinearLayout.LayoutParams(-1, -2))

        hiddenSection = LinearLayout(this)
        hiddenSection.orientation = LinearLayout.VERTICAL
        val hLabel = TextView(this)
        hLabel.text = Lang.t("已隐藏", "已隱藏", "Hidden")
        hLabel.textSize = 13f
        hLabel.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        hLabel.setTextColor(pal.onVariant)
        hLabel.setPadding(dp(6), dp(20), dp(6), dp(8))
        hiddenSection.addView(hLabel, LinearLayout.LayoutParams(-1, -2))

        hiddenHost = LinearLayout(this)
        hiddenHost.orientation = LinearLayout.VERTICAL
        hiddenSection.addView(hiddenHost, LinearLayout.LayoutParams(-1, -2))
        body.addView(hiddenSection, LinearLayout.LayoutParams(-1, -2))

        rebuildLists()
        page.sv.addView(body, LinearLayout.LayoutParams(-1, -2))
        setContentView(page.container)
        M3Ui.fitSystemBars(this, pal)
    }

    private fun saveCurrentState() {
        OverviewLayoutPrefs.saveOrder(this, order)
        OverviewLayoutPrefs.saveHidden(this, hidden)
    }

    private fun segmentBg(index: Int, count: Int, dimmed: Boolean): GradientDrawable {
        val outer = dp(24).toFloat()
        val inner = dp(6).toFloat()
        val top = if (count <= 1 || index == 0) outer else inner
        val bottom = if (count <= 1 || index == count - 1) outer else inner
        val base = if (dimmed) pal.surfaceContainer else pal.surfaceContainerHigh
        val fill = if (M3Blur.isEnabled(this)) {
            M3Blur.resolveTintColor(this, base, M3Blur.SurfaceRole.CARD, pal, blurred = true)
        } else {
            base
        }
        return GradientDrawable().apply {
            cornerRadii = floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom)
            setColor(fill)
            if (pal.amoledOn || M3Blur.isEnabled(this@OverviewCardsActivity)) {
                setStroke(M3Ui.hairline(this@OverviewCardsActivity), M3Blur.borderColor(pal, M3Blur.isEnabled(this@OverviewCardsActivity)))
            }
        }
    }

    private fun buildPreviewCircle(meta: CardMeta, dimmed: Boolean): FrameLayout {
        val accent = meta.previewAccent(pal)
        val circle = FrameLayout(this)
        circle.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (pal.dark) Color.parseColor("#111318") else Color.parseColor("#171A21"))
            setStroke(Math.max(1, dp(1)), (accent and 0x00FFFFFF) or (if (dimmed) 0x33000000 else 0x80000000.toInt()))
        }
        val pill = FrameLayout(this)
        pill.background = GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            setColor((accent and 0x00FFFFFF) or 0x33000000)
        }
        val iv = ImageView(this)
        iv.setImageResource(meta.iconRes)
        iv.imageTintList = ColorStateList.valueOf(accent)
        pill.addView(iv, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
        circle.addView(pill, FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER))
        circle.alpha = if (dimmed) 0.55f else 1f
        return circle
    }

    private fun buildDragHandle(): LinearLayout {
        val handle = LinearLayout(this)
        handle.orientation = LinearLayout.VERTICAL
        handle.gravity = Gravity.CENTER
        handle.contentDescription = Lang.t("拖动排序", "拖動排序", "Drag to reorder")
        val barColor = (pal.onVariant and 0x00FFFFFF) or 0xB8000000.toInt()
        for (i in 0..1) {
            val bar = View(this)
            bar.background = GradientDrawable().apply {
                cornerRadius = dp(2).toFloat()
                setColor(barColor)
            }
            val blp = LinearLayout.LayoutParams(dp(18), dp(2))
            if (i == 1) blp.topMargin = dp(5)
            handle.addView(bar, blp)
        }
        return handle
    }

    private fun rebuildLists() {
        visibleHost.removeAllViews()
        hiddenHost.removeAllViews()

        val visibleIds = order.filter { it !in hidden && it in cardMetas }
        val hiddenIds = order.filter { it in hidden && it in cardMetas }

        for ((index, id) in visibleIds.withIndex()) {
            val meta = cardMetas[id] ?: continue
            val row = buildTileRow(meta, index, visibleIds.size, isVisible = true)
            val rlp = LinearLayout.LayoutParams(-1, -2)
            if (index > 0) rlp.topMargin = dp(3)
            visibleHost.addView(row, rlp)
        }

        if (visibleIds.isEmpty()) {
            val empty = TextView(this)
            empty.text = Lang.t("暂无显示中的卡片", "暫無顯示中的卡片", "No visible cards")
            empty.textSize = 13f
            empty.setTextColor(pal.onVariant)
            empty.gravity = Gravity.CENTER
            empty.setPadding(dp(16), dp(24), dp(16), dp(24))
            visibleHost.addView(empty, LinearLayout.LayoutParams(-1, -2))
        }

        hiddenSection.visibility = if (hiddenIds.isEmpty()) View.GONE else View.VISIBLE
        for ((index, id) in hiddenIds.withIndex()) {
            val meta = cardMetas[id] ?: continue
            val row = buildTileRow(meta, index, hiddenIds.size, isVisible = false)
            val rlp = LinearLayout.LayoutParams(-1, -2)
            if (index > 0) rlp.topMargin = dp(3)
            hiddenHost.addView(row, rlp)
        }
    }

    private fun buildTileRow(meta: CardMeta, index: Int, count: Int, isVisible: Boolean): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.tag = meta.id
        row.minimumHeight = dp(76)
        row.setPadding(dp(8), dp(10), dp(10), dp(10))
        row.background = segmentBg(index, count, dimmed = !isVisible)

        if (isVisible) {
            val handle = buildDragHandle()
            val hlp = LinearLayout.LayoutParams(dp(42), dp(52))
            attachDragListener(handle, row)
            row.addView(handle, hlp)
        } else {
            val spacer = View(this)
            row.addView(spacer, LinearLayout.LayoutParams(dp(10), dp(1)))
        }

        val preview = buildPreviewCircle(meta, dimmed = !isVisible)
        val plp = LinearLayout.LayoutParams(dp(50), dp(50))
        plp.marginEnd = dp(14)
        row.addView(preview, plp)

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
        catTv.textSize = 12f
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
        return row
    }

    private fun refreshVisibleSegmentBackgrounds() {
        val n = visibleHost.childCount
        for (i in 0 until n) {
            visibleHost.getChildAt(i)?.background = segmentBg(i, n, dimmed = false)
        }
    }

    private fun attachDragListener(handle: View, row: LinearLayout) {
        var dragging = false
        var startY = 0f
        var startIndex = -1
        var curIndex = -1

        handle.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    curIndex = visibleHost.indexOfChild(row)
                    if (curIndex < 0) return@setOnTouchListener false
                    dragging = true
                    startY = ev.rawY
                    startIndex = curIndex
                    scrollView.requestDisallowInterceptTouchEvent(true)
                    row.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    row.elevation = dp(8).toFloat()
                    row.animate().scaleX(1.02f).scaleY(1.02f).setDuration(100).start()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!dragging) return@setOnTouchListener false
                    val dy = ev.rawY - startY
                    row.translationY = dy

                    val myCenterY = row.top + row.height / 2f + dy
                    val count = visibleHost.childCount
                    var target = curIndex
                    if (curIndex > 0) {
                        val prev = visibleHost.getChildAt(curIndex - 1)
                        if (myCenterY < prev.top + prev.height / 2f) {
                            target = curIndex - 1
                        }
                    }
                    if (target == curIndex && curIndex < count - 1) {
                        val next = visibleHost.getChildAt(curIndex + 1)
                        if (myCenterY > next.top + next.height / 2f) {
                            target = curIndex + 1
                        }
                    }

                    if (target != curIndex) {
                        val swappedView = visibleHost.getChildAt(target)
                        val neighborH = (swappedView?.height ?: row.height) + dp(3)
                        val dragId = row.tag as String
                        val targetId = swappedView.tag as String
                        visibleHost.removeViewAt(curIndex)
                        visibleHost.addView(row, target)
                        refreshVisibleSegmentBackgrounds()

                        val fromPos = order.indexOf(dragId)
                        val toPos = order.indexOf(targetId)
                        if (fromPos >= 0 && toPos >= 0) {
                            order = OverviewLayoutPrefs.moveItem(order, fromPos, toPos).toMutableList()
                        }

                        // Compensate startY after re-parent layout shift so the card stays glued to the finger.
                        startY += if (target > curIndex) neighborH else -neighborH
                        row.translationY = ev.rawY - startY
                        curIndex = target
                        row.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!dragging) return@setOnTouchListener false
                    dragging = false
                    scrollView.requestDisallowInterceptTouchEvent(false)
                    row.elevation = 0f
                    row.animate().translationY(0f).scaleX(1f).scaleY(1f).setDuration(140).start()
                    if (curIndex != startIndex) {
                        saveCurrentState()
                    }
                    rebuildLists()
                    true
                }
                else -> false
            }
        }
    }
}
