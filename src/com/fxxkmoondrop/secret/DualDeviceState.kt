package com.fxxkmoondrop.secret

/**
 * 双设备连接状态（feature 20 / 0x14，水月雨私有 `ONEBRINGTWO`）。
 *
 * 与 [CodecState] 保持一致：纯 JVM 状态容器，仅缓存来自设备的真实响应/通知，
 * 断连或切换设备时调用 [clear] 归零。
 */
object DualDeviceState {

    /** 开关状态：-1=未知，0=关闭，1=开启。 */
    @Volatile private var state: Int = -1

    /** 断连超时原始档位：-1=未知，0..255=设备上报值（0..4 对应时长待真机校准）。 */
    @Volatile private var timeout: Int = -1

    /** 槽位 0（cmd=5 CurrentDevice）与槽位 1（cmd=6 CurrentDeviceNext）。 */
    private val slots = arrayOfNulls<GaiaCommands.ConnectedPeer>(2)

    /** 本会话内某 MAC 曾上报过的非空名称，供固件后续省略名称时回退。 */
    private val knownNamesByMac = HashMap<String, String>()

    @JvmStatic
    @Synchronized
    fun onState(raw: Int): Boolean {
        if (raw !in 0..1) return false
        state = raw
        return true
    }

    @JvmStatic
    @Synchronized
    fun onTimeout(raw: Int): Boolean {
        if (raw !in 0..0xFF) return false
        timeout = raw
        return true
    }

    /**
     * 更新指定槽位的已连接设备。
     * 空槽位（全零 MAC 且无名称）归一化为 null，避免界面展示幽灵设备。
     */
    @JvmStatic
    @Synchronized
    fun onPeer(slot: Int, peer: GaiaCommands.ConnectedPeer?): Boolean {
        if (slot !in slots.indices) return false
        val normalized = if (peer == null || peer.isEmptySlot) null else peer
        slots[slot] = normalized
        if (normalized != null && normalized.name.isNotBlank()) {
            knownNamesByMac[normalized.macString().uppercase()] = normalized.name
        }
        return true
    }

    @JvmStatic
    @Synchronized
    fun cachedNameFor(mac: String): String? = knownNamesByMac[mac.uppercase()]

    /**
     * 解析双设备列表中某个对端 MAC 的展示名，优先级：
     * 1. 手机已配对设备记录的 MAC 对应名称（alias / name）
     * 2. 本机蓝牙 MAC 命中时使用本机设备名
     * 3. 耳机端上报的非空名称（peer.name）
     * 4. 本会话内该 MAC 曾上报过的名称
     * 5. 未命中返回 null（由 UI 层回退显示「未知设备」）
     */
    @JvmStatic
    fun resolvePeerName(
        peer: GaiaCommands.ConnectedPeer,
        bondedNamesByMac: Map<String, String> = emptyMap(),
        localBtAddress: String? = null,
        localDeviceName: String? = null
    ): String? {
        val mac = peer.macString().uppercase()
        bondedNamesByMac[mac]?.takeIf { it.isNotBlank() }?.let { return it }
        if (!localBtAddress.isNullOrBlank() &&
            localBtAddress.equals(mac, ignoreCase = true) &&
            !localDeviceName.isNullOrBlank()
        ) {
            return localDeviceName
        }
        peer.name.takeIf { it.isNotBlank() }?.let { return it }
        cachedNameFor(mac)?.takeIf { it.isNotBlank() }?.let { return it }
        return null
    }

    @JvmStatic
    @Synchronized
    fun isStateKnown(): Boolean = state in 0..1

    @JvmStatic
    @Synchronized
    fun isEnabled(): Boolean = state == 1

    @JvmStatic
    @Synchronized
    fun getState(): Int = state

    @JvmStatic
    @Synchronized
    fun isTimeoutKnown(): Boolean = timeout in 0..0xFF

    @JvmStatic
    @Synchronized
    fun getTimeout(): Int = timeout

    @JvmStatic
    @Synchronized
    fun getPeer(slot: Int): GaiaCommands.ConnectedPeer? =
        if (slot in slots.indices) slots[slot] else null

    @JvmStatic
    @Synchronized
    fun peers(): List<GaiaCommands.ConnectedPeer> {
        val out = ArrayList<GaiaCommands.ConnectedPeer>(slots.size)
        for (peer in slots) {
            if (peer == null || peer.isEmptySlot) continue
            val existingIdx = out.indexOfFirst { it.address.contentEquals(peer.address) }
            if (existingIdx < 0) {
                out.add(peer)
            } else if (out[existingIdx].name.isBlank() && peer.name.isNotBlank()) {
                out[existingIdx] = peer
            }
        }
        return out
    }

    @JvmStatic
    @Synchronized
    fun clear() {
        state = -1
        timeout = -1
        slots[0] = null
        slots[1] = null
        knownNamesByMac.clear()
    }
}
