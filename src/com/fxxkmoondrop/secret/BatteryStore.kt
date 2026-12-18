package com.fxxkmoondrop.secret

import java.util.concurrent.ConcurrentHashMap

/**
 * 蓝牙设备电量缓存：
 *  - 系统蓝牙广播（ACTION_BATTERY_LEVEL_CHANGED）→ 单值
 *  - GAIA 直读（GaiaBleClient）→ 左右耳分离（LEFT=1, RIGHT=2）
 */
class BatteryStore {
    companion object {
        private val levels = ConcurrentHashMap<String, Int>()
        private val gaiaLeft = ConcurrentHashMap<String, Int>()
        private val gaiaRight = ConcurrentHashMap<String, Int>()
        private val gaiaCase = ConcurrentHashMap<String, Int>()

        private fun norm(address: String?): String? =
            address?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }

        /** 系统广播电量 */
        @JvmStatic
        fun set(address: String?, level: Int) {
            val k = norm(address) ?: return
            if (level in 0..100) levels[k] = level else levels.remove(k)
        }

        /** 系统广播电量读取 */
        @JvmStatic
        fun get(address: String?): Int {
            val k = norm(address) ?: return -1
            return levels[k] ?: -1
        }

        /** GAIA 左右耳电量写入；batteryId: 1=左耳 2=右耳 3=充电盒 */
        @JvmStatic
        fun setGaiaLevel(address: String?, batteryId: Int, level: Int) {
            val k = norm(address) ?: return
            when (batteryId) {
                1 -> if (level in 0..100) gaiaLeft[k] = level else gaiaLeft.remove(k)
                2 -> if (level in 0..100) gaiaRight[k] = level else gaiaRight.remove(k)
                3 -> if (level in 0..100) gaiaCase[k] = level else gaiaCase.remove(k) // alpha2.31: 充电盒独立缓存
            }
        }

        /**
         * 该侧耳机当前是否真的连着手机。
         *
         * 实测：只取出一侧耳机时，留在舱内的那一侧依旧会被上报电量 0%，
         * 直接显示「0%」会让人以为电量耗尽。这里统一把 0 视为「未连接 / 在舱内」，
         * 由界面显示为「未连接」。真正耗尽（0%）的耳机此时也已关机，不会上报。
         */
        @JvmStatic
        fun isSideConnected(address: String?, side: Int): Boolean = when (side) {
            1 -> getLeft(address) > 0
            2 -> getRight(address) > 0
            else -> false
        }

        /** GAIA 左耳电量（纯 GAIA 表，不回退系统值；用于弹窗左右耳优先显示） */
        @JvmStatic
        fun getGaiaLeft(address: String?): Int {
            val k = norm(address) ?: return -1
            return gaiaLeft[k] ?: -1
        }

        /** GAIA 右耳电量（纯 GAIA 表，不回退系统值） */
        @JvmStatic
        fun getGaiaRight(address: String?): Int {
            val k = norm(address) ?: return -1
            return gaiaRight[k] ?: -1
        }

        /** GAIA 充电盒电量 */
        @JvmStatic
        fun getGaiaCase(address: String?): Int {
            val k = norm(address) ?: return -1
            return gaiaCase[k] ?: -1
        }

        /** GAIA 左耳电量，无则回退系统值 */
        @JvmStatic
        fun getLeft(address: String?): Int {
            val k = norm(address) ?: return -1
            return gaiaLeft[k] ?: get(k)
        }

        /** GAIA 右耳电量，无则回退系统值 */
        @JvmStatic
        fun getRight(address: String?): Int {
            val k = norm(address) ?: return -1
            return gaiaRight[k] ?: get(k)
        }

        data class ResolvedBattery(
            val left: Int,
            val right: Int,
            val system: Int,
            val hasGaia: Boolean
        )

        /** 按主地址（通常为 GAIA LE/RFCOMM 地址）与备选地址（BR/EDR 地址）解析当前可用电量。 */
        @JvmStatic
        fun resolve(primaryAddr: String?, secondaryAddr: String? = null): ResolvedBattery {
            var gL = getGaiaLeft(primaryAddr)
            var gR = getGaiaRight(primaryAddr)
            if (gL < 0 && gR < 0 && secondaryAddr != null && !secondaryAddr.equals(primaryAddr, ignoreCase = true)) {
                gL = getGaiaLeft(secondaryAddr)
                gR = getGaiaRight(secondaryAddr)
            }
            var sys = get(primaryAddr)
            if (sys < 0 && secondaryAddr != null) {
                sys = get(secondaryAddr)
            }
            return ResolvedBattery(gL, gR, sys, gL >= 0 || gR >= 0)
        }

        @JvmStatic
        fun clearGaia(address: String?) {
            val k = norm(address) ?: return
            gaiaLeft.remove(k)
            gaiaRight.remove(k)
            gaiaCase.remove(k)
        }
    }
}
