package com.fxxkmoondrop.secret

import android.content.Context

/**
 * 概览页卡片排序与显隐持久化（核心规范与序列化逻辑纯 JVM 可测）。
 */
object OverviewLayoutPrefs {

    const val PREF_ORDER = "overview_card_order"
    const val PREF_HIDDEN = "overview_card_hidden"

    const val CARD_STATUS_PANEL = "status_panel"
    const val CARD_DEVICE_INFO = "device_info"
    const val CARD_ANC_CONTROL = "anc_control"
    const val CARD_DC_CONTROL = "dc_control"
    const val CARD_DUAL_DEVICE = "dual_device"
    const val CARD_VOICE_PROMPT = "voice_prompt"
    const val CARD_TOUCH_GESTURE = "touch_gesture"
    const val CARD_ANC_SWITCH_CONF = "anc_switch_conf"
    const val CARD_EXTRA_FEATURES = "extra_features"

    @JvmField
    val DEFAULT_ORDER: List<String> = listOf(
        CARD_STATUS_PANEL,
        CARD_DEVICE_INFO,
        CARD_ANC_CONTROL,
        CARD_DC_CONTROL,
        CARD_DUAL_DEVICE,
        CARD_VOICE_PROMPT,
        CARD_TOUCH_GESTURE,
        CARD_ANC_SWITCH_CONF,
        CARD_EXTRA_FEATURES
    )

    private val VALID_IDS: Set<String> = DEFAULT_ORDER.toSet()

    @JvmStatic
    fun normalizeOrder(raw: String?): List<String> {
        val result = ArrayList<String>(DEFAULT_ORDER.size)
        if (!raw.isNullOrBlank()) {
            for (token in raw.split(',')) {
                val id = token.trim()
                if (id in VALID_IDS && id !in result) {
                    result.add(id)
                }
            }
        }
        for (id in DEFAULT_ORDER) {
            if (id !in result) result.add(id)
        }
        return result
    }

    @JvmStatic
    fun parseHidden(raw: String?): Set<String> {
        if (raw.isNullOrBlank()) return emptySet()
        val result = LinkedHashSet<String>()
        for (token in raw.split(',')) {
            val id = token.trim()
            if (id in VALID_IDS) result.add(id)
        }
        return result
    }

    @JvmStatic
    fun serializeOrder(order: List<String>): String =
        normalizeOrder(order.joinToString(",")).joinToString(",")

    @JvmStatic
    fun serializeHidden(hidden: Set<String>): String =
        hidden.filter { it in VALID_IDS }.distinct().joinToString(",")

    @JvmStatic
    fun moveItem(order: List<String>, fromIndex: Int, toIndex: Int): List<String> {
        val list = normalizeOrder(order.joinToString(",")).toMutableList()
        if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) {
            return list
        }
        val item = list.removeAt(fromIndex)
        list.add(toIndex, item)
        return list
    }

    @JvmStatic
    fun layoutSignature(order: List<String>, hidden: Set<String>): String =
        serializeOrder(order) + "|" + serializeHidden(hidden).split(',').filter { it.isNotEmpty() }.sorted().joinToString(",")

    @JvmStatic
    fun loadOrder(ctx: Context): List<String> {
        val raw = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).getString(PREF_ORDER, null)
        return normalizeOrder(raw)
    }

    @JvmStatic
    fun saveOrder(ctx: Context, order: List<String>) {
        ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
            .edit()
            .putString(PREF_ORDER, serializeOrder(order))
            .commit()
    }

    @JvmStatic
    fun loadHidden(ctx: Context): Set<String> {
        val raw = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).getString(PREF_HIDDEN, null)
        return parseHidden(raw)
    }

    @JvmStatic
    fun saveHidden(ctx: Context, hidden: Set<String>) {
        ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
            .edit()
            .putString(PREF_HIDDEN, serializeHidden(hidden))
            .commit()
    }

    @JvmStatic
    fun reset(ctx: Context) {
        ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
            .edit()
            .remove(PREF_ORDER)
            .remove(PREF_HIDDEN)
            .commit()
    }
}
