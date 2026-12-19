package com.fxxkmoondrop.secret

/**
 * 设备功能表（官方 App 的 feature 枚举，值取自反编译的 r14）。
 *
 * 用途：连接后向 feature 0x00 读「支持的 feature 列表」，据此决定界面显示哪些功能块 ——
 * 换别的水月雨机型时不需要改代码，设备自己回答它支持什么。
 *
 * 展示顺序按产品逻辑固定为：降噪 → 增益 → 空间音频 → 音频处理 → 设备设置。
 * 这个顺序只影响 UI，不影响能力判定。
 */
object DeviceFeatures {

    /** feature id → 显示名（简中 / 繁中 / 英，完整对照官方 r14 枚举，共 35 项，跳过 28）。 */
    private val NAMES: Map<Int, Triple<String, String, String>> = mapOf(
            0 to Triple("基础", "基礎", "Basic"),
            1 to Triple("耳机", "耳機", "Earbud"),
            2 to Triple("降噪", "降噪", "ANC"),
            3 to Triple("语音助手", "語音助理", "Voice UI"),
            4 to Triple("调试", "除錯", "Debug"),
            5 to Triple("音乐处理", "音樂處理", "Music processing"),
            6 to Triple("固件升级", "韌體升級", "Upgrade"),
            7 to Triple("多点连接", "多點連線", "Handset service"),
            8 to Triple("音频定制", "音訊客製", "Audio curation"),
            9 to Triple("佩戴检测", "配戴偵測", "Earbud fit"),
            10 to Triple("语音处理", "語音處理", "Voice processing"),
            11 to Triple("手势设置", "手勢設定", "Gestures"),
            12 to Triple("统计", "統計", "Statistics"),
            13 to Triple("电量", "電量", "Battery"),
            14 to Triple("语音", "語音", "Voice"),
            15 to Triple("增益", "增益", "Gain"),
            16 to Triple("编解码器", "編解碼器", "Codec"),
            17 to Triple("光感", "光感", "Light sensor"),
            18 to Triple("空间音频", "空間音訊", "Spatial audio"),
            19 to Triple("指示灯", "指示燈", "LED"),
            20 to Triple("双设备连接", "雙裝置連線", "Dual device"),
            21 to Triple("蓝牙地址", "藍牙位址", "BT address"),
            22 to Triple("触控 V2", "觸控 V2", "Touch V2"),
            23 to Triple("音频资源", "音訊資源", "Audio resource"),
            24 to Triple("电源控制", "電源控制", "Power control"),
            25 to Triple("超时关机", "逾時關機", "Power timeout"),
            26 to Triple("触控 V3", "觸控 V3", "Touch V3"),
            27 to Triple("动圈增强", "動圈增強", "Dyn bass"),
            29 to Triple("音频存储", "音訊儲存", "Audio storage"),
            30 to Triple("左右声道", "左右聲道", "L/R channel"),
            31 to Triple("触控 V4", "觸控 V4", "Touch V4"),
            32 to Triple("降噪 V2", "降噪 V2", "ANC V2"),
            33 to Triple("降噪 V3", "降噪 V3", "ANC V3"),
            34 to Triple("查找耳机", "尋找耳機", "Find earbud"),
            35 to Triple("双麦降噪", "雙麥降噪", "Dual-mic ENC"))

    /** 展示顺序：先音频控制，再设备设置。未列出的 id 排在最后。 */
    private val ORDER = intArrayOf(
            32, 33, 2,                // 降噪
            15, 27,                   // 增益 / 动圈增强
            18, 8,                    // 空间音频 / 音频定制
            5, 10, 35,                // 音乐处理 / 语音处理 / 双麦
            20, 7,                    // 双设备连接 / 多点连接
            11, 31, 26, 22, 9, 17,    // 手势 / 触控 / 佩戴检测 / 光感
            16, 19, 25, 24, 13,       // 编解码器 / 指示灯 / 超时 / 电源 / 电量
            34, 30, 21, 23, 29, 14,   // 查找 / 声道 / 地址 / 资源 / 存储 / 语音
            3, 6, 12, 4, 1, 0)

    private val supported = LinkedHashSet<Int>()

    @JvmStatic
    @Synchronized
    fun onSupported(ids: IntArray) {
        supported.clear()
        ids.forEach { if (it in NAMES.keys) supported.add(it) }
        AppLog.i("DeviceFeatures", "supported=" + supported.joinToString(","))
    }

    @JvmStatic
    @Synchronized
    fun clear() = supported.clear()

    @JvmStatic
    @Synchronized
    fun supports(feature: Int): Boolean = supported.contains(feature)

    @JvmStatic
    fun name(feature: Int): String {
        val n = NAMES[feature] ?: return "0x" + Integer.toHexString(feature)
        return Lang.t(n.first, n.second, n.third)
    }

    /** 已支持的功能，按产品展示顺序排列。 */
    @JvmStatic
    @Synchronized
    fun ordered(): List<Int> {
        val out = ArrayList<Int>()
        ORDER.forEach { if (supported.contains(it)) out.add(it) }
        supported.forEach { if (!out.contains(it)) out.add(it) }
        return out
    }
}
