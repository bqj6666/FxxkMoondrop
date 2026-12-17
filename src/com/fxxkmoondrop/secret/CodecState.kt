package com.fxxkmoondrop.secret

/**
 * Codec 状态（feature 0x10，QTILFeature.CODEC_TYPE）。
 *
 * 官方 V3CodecPlugin 的命令号拆分：
 * - GET（无载荷）：1=LC3 / 2=LDAC / 5=LHDC，响应载荷第 0 字节 1=开 0=关
 * - SET（单字节 1/0）：3=LC3 / 4=LDAC / 6=LHDC，仅收 ACK 不携带状态
 *
 * 回包按 codec 常量（[LC3]/[LDAC]/[LHDC]）归一化缓存；未收到 GET 回包视为未知/不支持。
 */
object CodecState {

    const val LC3 = GaiaCommands.CODEC_LC3
    const val LDAC = GaiaCommands.CODEC_LDAC
    const val LHDC = GaiaCommands.CODEC_LHDC

    @JvmField
    val ALL = intArrayOf(LDAC, LHDC, LC3)

    /** codec 常量 → 最近一次读到的状态（true=开）。 */
    private val states = HashMap<Int, Boolean>()

    /** codec 常量 → 是否收到过 GET 回包（收到过即认为该机型支持此项）。 */
    private val known = HashSet<Int>()

    /**
     * 解析 feature 0x10 的 GET 响应。
     * 返回归一化后的 codec 常量（[LC3]/[LDAC]/[LHDC]），非 GET 命令或非法载荷返回 -1。
     */
    @JvmStatic
    @Synchronized
    fun onResponse(command: Int, payload: ByteArray): Int {
        val codec = when (command) {
            GaiaCommands.C_CODEC_GET_LC3_STATE -> LC3
            GaiaCommands.C_CODEC_GET_LDAC_STATE -> LDAC
            GaiaCommands.C_CODEC_GET_LHDC_STATE -> LHDC
            else -> return -1
        }
        if (payload.size != 1) return -1
        val raw = payload[0].toInt() and 0xFF
        if (raw !in 0..1) return -1
        val enabled = raw == 1
        states[codec] = enabled
        known.add(codec)
        AppLog.i("CodecState", "codec " + codec + " (cmd=" + command + ") -> " + enabled)
        return codec
    }

    @JvmStatic
    @Synchronized
    fun isKnown(codec: Int): Boolean = known.contains(codec)

    @JvmStatic
    @Synchronized
    fun isOn(codec: Int): Boolean = states[codec] ?: false

    @JvmStatic
    @Synchronized
    fun clear() {
        states.clear()
        known.clear()
    }
}
