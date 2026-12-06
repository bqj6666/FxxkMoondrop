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
        private val gaiaSingle = ConcurrentHashMap<String, Int>()
        private val gaiaLeft = ConcurrentHashMap<String, Int>()
        private val gaiaRight = ConcurrentHashMap<String, Int>()
        private val gaiaCase = ConcurrentHashMap<String, Int>()

        /** 系统广播电量 */
        @JvmStatic
        fun set(address: String?, level: Int) {
            if (address != null && level in 0..100) levels[address] = level
        }

        /** 系统广播电量读取 */
        @JvmStatic
        fun get(address: String?): Int {
            if (address == null) return -1
            return levels[address] ?: gaiaSingle[address] ?: -1
        }

        /** GAIA 电量写入；batteryId: 0=单设备 1=左耳 2=右耳 3=充电盒；0xFF 为官方未知占位值，拒绝落库 */
        @JvmStatic
        fun setGaiaLevel(address: String?, batteryId: Int, level: Int) {
            if (address == null || level !in 0..100) return
            when (batteryId) {
                GaiaConstants.BATTERY_SINGLE -> gaiaSingle[address] = level
                GaiaConstants.BATTERY_LEFT -> gaiaLeft[address] = level
                GaiaConstants.BATTERY_RIGHT -> gaiaRight[address] = level
                GaiaConstants.BATTERY_CASE -> gaiaCase[address] = level // alpha2.31: 充电盒独立缓存
            }
        }

        /** GAIA 单设备电量（头戴式/单机，batteryId=0） */
        @JvmStatic
        fun getGaiaSingle(address: String?): Int {
            if (address == null) return -1
            return gaiaSingle[address] ?: -1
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
            if (address == null) return -1
            return gaiaLeft[address] ?: -1
        }

        /** GAIA 右耳电量（纯 GAIA 表，不回退系统值） */
        @JvmStatic
        fun getGaiaRight(address: String?): Int {
            if (address == null) return -1
            return gaiaRight[address] ?: -1
        }

        /** GAIA 充电盒电量 */
        @JvmStatic
        fun getGaiaCase(address: String?): Int {
            if (address == null) return -1
            return gaiaCase[address] ?: -1
        }

        /** GAIA 左耳电量，无则回退系统值 */
        @JvmStatic
        fun getLeft(address: String?): Int {
            if (address == null) return -1
            return gaiaLeft[address] ?: get(address)
        }

        /** GAIA 右耳电量，无则回退系统值 */
        @JvmStatic
        fun getRight(address: String?): Int {
            if (address == null) return -1
            return gaiaRight[address] ?: get(address)
        }

        @JvmStatic
        fun clearGaia(address: String?) {
            if (address == null) return
            gaiaSingle.remove(address)
            gaiaLeft.remove(address)
            gaiaRight.remove(address)
            gaiaCase.remove(address)
        }
    }
}
