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
        slots[slot] = if (peer == null || peer.isEmptySlot) null else peer
        return true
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
    }
}
