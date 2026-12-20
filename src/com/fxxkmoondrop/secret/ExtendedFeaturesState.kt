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
    @Volatile private var ancSwitchConf: ByteArray? = null
    @Volatile private var ancSwitchConfFeature: Int = -1
    @Volatile private var touch2DefaultActions: IntArray? = null
    @Volatile private var touch2CurrentActions: IntArray? = null
    @Volatile private var touch3DefaultActions: IntArray? = null
    @Volatile private var touch3CurrentActions: IntArray? = null
    @Volatile private var touch4KnockState: Int = -1
    @Volatile private var touch4DefaultActions: IntArray? = null
    @Volatile private var touch4CurrentActions: IntArray? = null
    @Volatile private var voiceConf: GaiaCommands.VoiceConf? = null
    private var voicePendingCount: Int = 0
    private var voicePendingUntilMs: Long = 0L

    private fun isValidVoiceConf(conf: GaiaCommands.VoiceConf?): Boolean =
        conf != null && conf.volume in 0..GaiaCommands.VOICE_VOLUME_MAX && conf.index in 0..0xFF

    @JvmStatic
    @Synchronized
    fun onVoiceConf(conf: GaiaCommands.VoiceConf?): Boolean {
        if (!isValidVoiceConf(conf)) return false
        voiceConf = conf
        return true
    }

    @JvmStatic
    @Synchronized
    @JvmOverloads
    fun markVoiceSetPending(
        conf: GaiaCommands.VoiceConf,
        nowMs: Long = System.currentTimeMillis(),
        ttlMs: Long = 2000L
    ): Boolean {
        if (!isValidVoiceConf(conf)) return false
        if (nowMs >= voicePendingUntilMs) {
            voicePendingCount = 0
        }
        voicePendingCount++
        voicePendingUntilMs = nowMs + ttlMs
        voiceConf = conf
        return true
    }

    @JvmStatic
    @Synchronized
    fun onVoiceSetAck(): Boolean {
        if (voicePendingCount > 0) {
            voicePendingCount--
        }
        if (voicePendingCount == 0) {
            voicePendingUntilMs = 0L
            return true
        }
        return false
    }

    @JvmStatic
    @Synchronized
    @JvmOverloads
    fun onVoiceConfFromDevice(
        conf: GaiaCommands.VoiceConf?,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (!isValidVoiceConf(conf)) return false
        if (voicePendingCount > 0 && nowMs < voicePendingUntilMs) {
            return false
        }
        voicePendingCount = 0
        voicePendingUntilMs = 0L
        voiceConf = conf
        return true
    }

    @JvmStatic
    @Synchronized
    @JvmOverloads
    fun isVoiceSetPending(nowMs: Long = System.currentTimeMillis()): Boolean =
        voicePendingCount > 0 && nowMs < voicePendingUntilMs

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
    fun onAncSwitchConf(feature: Int, conf: ByteArray?): Boolean {
        if (conf == null || GaiaCommands.parseAncSwitchConf(conf) == null) return false
        ancSwitchConfFeature = feature
        ancSwitchConf = conf.copyOf()
        return true
    }

    @JvmStatic
    @Synchronized
    fun onTouch2DefaultActions(actions: IntArray?): Boolean {
        if (actions == null || actions.size != 10 || actions.any { it !in 0..0x0F }) return false
        touch2DefaultActions = actions.copyOf()
        return true
    }

    @JvmStatic
    @Synchronized
    fun onTouch2CurrentActions(actions: IntArray?): Boolean {
        if (actions == null || actions.size != 10 || actions.any { it !in 0..0x0F }) return false
        touch2CurrentActions = actions.copyOf()
        return true
    }

    @JvmStatic
    @Synchronized
    fun onTouch3DefaultActions(actions: IntArray?): Boolean {
        if (actions == null || actions.size != 14 || actions.any { it !in 0..0x0F }) return false
        touch3DefaultActions = actions.copyOf()
        return true
    }

    @JvmStatic
    @Synchronized
    fun onTouch3CurrentActions(actions: IntArray?): Boolean {
        if (actions == null || actions.size != 14 || actions.any { it !in 0..0x0F }) return false
        touch3CurrentActions = actions.copyOf()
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
    @JvmStatic @Synchronized fun getAncSwitchConf(): ByteArray? = ancSwitchConf?.copyOf()
    @JvmStatic @Synchronized fun getAncSwitchConfFeature(): Int = ancSwitchConfFeature

    @JvmStatic @Synchronized fun getTouch2DefaultActions(): IntArray? = touch2DefaultActions?.copyOf()
    @JvmStatic @Synchronized fun getTouch2CurrentActions(): IntArray? = touch2CurrentActions?.copyOf()

    @JvmStatic @Synchronized fun getTouch3DefaultActions(): IntArray? = touch3DefaultActions?.copyOf()
    @JvmStatic @Synchronized fun getTouch3CurrentActions(): IntArray? = touch3CurrentActions?.copyOf()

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
        ancSwitchConf = null
        ancSwitchConfFeature = -1
        touch2DefaultActions = null
        touch2CurrentActions = null
        touch3DefaultActions = null
        touch3CurrentActions = null
        touch4KnockState = -1
        touch4DefaultActions = null
        touch4CurrentActions = null
        voiceConf = null
        voicePendingCount = 0
        voicePendingUntilMs = 0L
    }
}
