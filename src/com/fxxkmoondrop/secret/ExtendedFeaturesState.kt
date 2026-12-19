package com.fxxkmoondrop.secret

/**
 * 扩展 GAIA 特性状态缓存（pure JVM，无 Android 依赖）：
 * - `DUAL_MIC_ENC (35 / 0x23)` 双麦降噪开关
 * - `ANC_V3 (33 / 0x21)` 抗风噪状态与 5B 开关配置
 * - `TOUCHV4 (31 / 0x1F)` 敲击开关与默认/当前 10 项手势动作（0..7）
 */
object ExtendedFeaturesState {

    @Volatile private var dualMicEncState: Int = -1
    @Volatile private var anc3AntiWindState: Int = -1
    @Volatile private var anc3SwitchConf: ByteArray? = null
    @Volatile private var touch4KnockState: Int = -1
    @Volatile private var touch4DefaultActions: IntArray? = null
    @Volatile private var touch4CurrentActions: IntArray? = null
    @Volatile private var voiceConf: GaiaCommands.VoiceConf? = null

    @JvmStatic
    @Synchronized
    fun onVoiceConf(conf: GaiaCommands.VoiceConf?): Boolean {
        if (conf == null || conf.volume !in 0..GaiaCommands.VOICE_VOLUME_MAX || conf.index !in 0..0xFF) return false
        voiceConf = conf
        return true
    }

    @JvmStatic
    @Synchronized
    fun onDualMicEncState(raw: Int): Boolean {
        if (raw !in 0..1) return false
        dualMicEncState = raw
        return true
    }

    @JvmStatic
    @Synchronized
    fun onAnc3AntiWindState(raw: Int): Boolean {
        if (raw !in 0..1) return false
        anc3AntiWindState = raw
        return true
    }

    @JvmStatic
    @Synchronized
    fun onAnc3SwitchConf(conf: ByteArray?): Boolean {
        if (conf == null || conf.size != 5) return false
        anc3SwitchConf = conf.copyOf()
        return true
    }

    @JvmStatic
    @Synchronized
    fun onTouch4KnockState(raw: Int): Boolean {
        if (raw !in 0..1) return false
        touch4KnockState = raw
        return true
    }

    @JvmStatic
    @Synchronized
    fun onTouch4DefaultActions(actions: IntArray?): Boolean {
        if (actions == null || actions.size != 10 || actions.any { it !in 0..7 }) return false
        touch4DefaultActions = actions.copyOf()
        return true
    }

    @JvmStatic
    @Synchronized
    fun onTouch4CurrentActions(actions: IntArray?): Boolean {
        if (actions == null || actions.size != 10 || actions.any { it !in 0..7 }) return false
        touch4CurrentActions = actions.copyOf()
        return true
    }

    @JvmStatic @Synchronized fun getDualMicEncState(): Int = dualMicEncState
    @JvmStatic @Synchronized fun isDualMicEncKnown(): Boolean = dualMicEncState in 0..1
    @JvmStatic @Synchronized fun isDualMicEncOn(): Boolean = dualMicEncState == 1

    @JvmStatic @Synchronized fun getAnc3AntiWindState(): Int = anc3AntiWindState
    @JvmStatic @Synchronized fun isAnc3AntiWindKnown(): Boolean = anc3AntiWindState in 0..1
    @JvmStatic @Synchronized fun isAnc3AntiWindOn(): Boolean = anc3AntiWindState == 1

    @JvmStatic @Synchronized fun getAnc3SwitchConf(): ByteArray? = anc3SwitchConf?.copyOf()

    @JvmStatic @Synchronized fun getTouch4KnockState(): Int = touch4KnockState
    @JvmStatic @Synchronized fun isTouch4KnockKnown(): Boolean = touch4KnockState in 0..1
    @JvmStatic @Synchronized fun isTouch4KnockOn(): Boolean = touch4KnockState == 1

    @JvmStatic @Synchronized fun getTouch4DefaultActions(): IntArray? = touch4DefaultActions?.copyOf()
    @JvmStatic @Synchronized fun getTouch4CurrentActions(): IntArray? = touch4CurrentActions?.copyOf()

    @JvmStatic @Synchronized fun getVoiceConf(): GaiaCommands.VoiceConf? = voiceConf
    @JvmStatic @Synchronized fun isVoiceKnown(): Boolean = voiceConf != null
    @JvmStatic @Synchronized fun isVoiceEnabled(): Boolean = voiceConf?.enabled == true
    @JvmStatic @Synchronized fun hasVoiceVolume(): Boolean = voiceConf?.hasVolume == true
    @JvmStatic @Synchronized fun getVoiceVolume(): Int = voiceConf?.let { if (it.hasVolume) it.volume else -1 } ?: -1

    @JvmStatic
    @Synchronized
    fun clear() {
        dualMicEncState = -1
        anc3AntiWindState = -1
        anc3SwitchConf = null
        touch4KnockState = -1
        touch4DefaultActions = null
        touch4CurrentActions = null
        voiceConf = null
    }
}
