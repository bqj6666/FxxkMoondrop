package com.fxxkmoondrop.secret

import android.content.Context
import android.content.SharedPreferences
import android.util.Log

/**
 * alpha2.34: DeviceControlBridge 重构为单一 DeviceControlCallback 实现。
 * 不再每次 fetch/set 覆写 GaiaBleClient.deviceControlCallback（旧设计 race condition
 * 导致空间音频响应丢失）。bridge 自身就是永久 callback，连接时设到 GaiaBleClient，
 * 所有 DC 响应统一路由到此处。
 *
 * 增益映射（gainMap）由 AncProfileLib.DcProfile 提供，UI index <-> device value 双向映射。
 */
object DeviceControlBridge : GaiaBleClient.DeviceControlCallback {

    private const val TAG = "DeviceControlBridge"

    /** 用户在软件内手动把追踪模式设为「关闭追踪」的偏好键。 */
    private const val KEY_USER_TRACKING_OFF = "track_user_off"


    @Volatile private var spatialState = -1
    @Volatile private var headTracking = -1
    @Volatile private var gainDeviceLevel = -1
    @Volatile private var ledState = -1
    private val codecStates = java.util.concurrent.ConcurrentHashMap<Int, Int>()
    @Volatile private var pendingCodec = -1
    private val version = java.util.concurrent.atomic.AtomicInteger(0)
    @Volatile private var stateListener: (() -> Unit)? = null

    private data class ProfileState(
        val gainMap: IntArray = AncProfileLib.DEFAULT_DC.gainMap,
        val gainLabels: List<String> = AncProfileLib.DEFAULT_DC.gainLabels,
        val gainCount: Int = AncProfileLib.DEFAULT_DC.gainCount,
        val trackingLabels: Array<String> = AncProfileLib.DEFAULT_DC.trackingLabels
    )

    @Volatile private var profileState = ProfileState()

    fun getVersion(): Int = version.get()
    private fun bumpVersion() { version.incrementAndGet() }

    @JvmStatic
    fun setStateListener(l: (() -> Unit)?) { stateListener = l }
    private fun notifyStateChanged() { bumpVersion(); stateListener?.invoke(); CtrlBus.postDcChanged() }

    /** 取应用上下文用于标签本地化；拿不到就按中文原样显示（不阻断流程）。 */
    private fun appCtx(): android.content.Context? =
            try { GaiaBleClient.getInstance().getContext() } catch (_: Exception) { null }

    @JvmStatic
    fun applyProfile(profile: AncProfileLib.DcProfile, prefs: SharedPreferences? = cfg()) {
        val lctx = appCtx()
        profileState = if (prefs != null) {
            val customGain = IntArray(profile.gainCount) { i ->
                prefs.getInt("gain_map_" + i, profile.gainMap.getOrElse(i) { i })
            }
            val customLabels = Array(profile.trackingLabels.size) { i ->
                val def = profile.trackingLabels[i]
                val stored = prefs.getString("track_label_" + i, def) ?: def
                // 存量数据里可能存的就是默认中文名，英文界面下同样要翻译
                AncProfileLib.localizeLabel(lctx, stored)
            }
            ProfileState(
                gainMap = customGain,
                gainLabels = profile.gainLabels.map { AncProfileLib.localizeLabel(lctx, it) },
                gainCount = profile.gainCount,
                trackingLabels = customLabels
            )
        } else {
            ProfileState(
                gainMap = profile.gainMap,
                gainLabels = profile.gainLabels.map { AncProfileLib.localizeLabel(lctx, it) },
                gainCount = profile.gainCount,
                trackingLabels = profile.trackingLabels.map { AncProfileLib.localizeLabel(lctx, it) }.toTypedArray()
            )
        }
        notifyStateChanged()
    }

    fun refreshProfile(ctx: Context) {
        applyProfile(AncProfileLib.resolveDc(GaiaBleClient.getInstance().getConnectedDeviceName()),
                ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE))
    }

    fun gainLabels(): List<String> = profileState.gainLabels
    fun gainCount(): Int = profileState.gainCount
    fun trackingLabels(): Array<String> = profileState.trackingLabels

    fun gainDeviceCode(uiLevel: Int): Int? {
        val ps = profileState
        return ps.gainMap.getOrNull(uiLevel)?.takeIf { uiLevel in 0 until ps.gainCount && it in 0..9 }
    }

    fun isSpatialOn(): Boolean = spatialState == 1
    /** 面板 / 官方行读到的档位：空间音频开着就不会读到「关闭」，除非用户手动关过。 */
    fun spatialUiMode(): Int = AncProfileLib.displayTrackingMode(
            spatialOn = spatialState == 1,
            gaiaTracking = headTracking,
            userClosedTracking = userClosedTrackingPref())
    fun getGainLevel(): Int = if (gainDeviceLevel >= 0) profileState.gainMap.indexOf(gainDeviceLevel) else -1
    fun getLedState(): Int = ledState
    fun getCodecState(codec: Int): Int = codecStates[codec] ?: -1
    fun isCodecKnown(codec: Int): Boolean = getCodecState(codec) in 0..1
    fun isCodecOn(codec: Int): Boolean = getCodecState(codec) == 1
    fun getPendingCodec(): Int = pendingCodec
    fun isCodecPending(codec: Int): Boolean = pendingCodec == codec
    fun isAnyCodecPending(): Boolean = pendingCodec >= 0

    fun getLdacState(): Int = getCodecState(CodecState.LDAC)
    fun isLdacKnown(): Boolean = isCodecKnown(CodecState.LDAC)
    fun isLdacOn(): Boolean = isCodecOn(CodecState.LDAC)
    fun isLdacPending(): Boolean = isCodecPending(CodecState.LDAC)

    override fun onSpatialResult(state: Int) {
        spatialState = state
        if (state == 1) {
            GaiaBleClient.getInstance().fetchHeadTracking()
        } else {
            headTracking = -1
        }
        notifyStateChanged()
    }

    override fun onHeadTrackingResult(state: Int) {
        headTracking = state
        fixTrackingModeIfClosed()
        notifyStateChanged()
    }

    override fun onGainResult(level: Int) {
        gainDeviceLevel = level
        notifyStateChanged()
    }

    override fun onLedResult(state: Int) {
        ledState = state
        notifyStateChanged()
    }

    override fun onCodecResult(codec: Int, state: Int) {
        if (state in 0..1) codecStates[codec] = state else codecStates.remove(codec)
        notifyStateChanged()
    }

    override fun onCodecPending(codec: Int, pending: Boolean) {
        if (pending) {
            pendingCodec = codec
        } else if (pendingCodec == codec) {
            pendingCodec = -1
        }
        notifyStateChanged()
    }

    override fun onLdacResult(state: Int) = onCodecResult(CodecState.LDAC, state)

    override fun onLdacPending(pending: Boolean) = onCodecPending(CodecState.LDAC, pending)

    override fun onDeviceControlError(message: String) {
        Log.w(TAG, "DC error: " + message)
    }

    @JvmStatic
    fun fetchSpatial() {
        GaiaBleClient.getInstance().fetchSpatial()
    }

    @JvmStatic
    fun fetchHeadTracking() {
        GaiaBleClient.getInstance().fetchHeadTracking()
    }

    @JvmStatic
    fun fetchGain() {
        GaiaBleClient.getInstance().fetchGain()
    }

    @JvmStatic
    fun fetchLed() {
        GaiaBleClient.getInstance().fetchLed()
    }

    @JvmStatic
    fun fetchCodec(codec: Int) {
        GaiaBleClient.getInstance().fetchCodec(codec)
    }

    @JvmStatic
    fun fetchLdac() = fetchCodec(CodecState.LDAC)

    @JvmStatic
    fun setSpatialEnabled(enabled: Boolean) {
        Log.d("DeviceControlBridge", "setSpatialEnabled=" + enabled)
        spatialState = if (enabled) 1 else 0
        if (!enabled) headTracking = -1
        notifyStateChanged()
        GaiaBleClient.getInstance().setSpatial(if (enabled) 1 else 0)
    }

    /**
     * 用户自己在软件界面点的三档。
     *
     * 「本来在 30° / 全方位、用户自己切到关闭追踪」= 手动关，记下来之后不再自动补档；
     * 用户点回 30° / 全方位说明他要追踪，把记录清掉。
     */
    @JvmStatic
    fun setTrackingModeByUser(mode: Int) {
        if (mode != 0) {
            cfg()?.edit()?.putBoolean(KEY_USER_TRACKING_OFF, false)?.apply()
        } else if (AncProfileLib.isManualTrackingClose(pickedMode = mode, currentMode = spatialUiMode())) {
            cfg()?.edit()?.putBoolean(KEY_USER_TRACKING_OFF, true)?.apply()
        }
        setTrackingMode(mode)
    }

    /**
     * 打开空间音频时耳机端报来「关闭追踪」的话，补上应有的档位（默认 30°）。
     *
     * 只在空间音频开着、且用户没在软件内手动关过追踪时才补；否则保持耳机端报来的值。
     */
    private fun fixTrackingModeIfClosed() {
        val fix = AncProfileLib.correctedTrackingMode(
                spatialOn = spatialState == 1,
                gaiaTracking = headTracking,
                userClosedTracking = userClosedTrackingPref()) ?: return
        Log.d(TAG, "tracking mode auto-fixed to " + fix)
        headTracking = fix
        GaiaBleClient.getInstance().setHeadTracking(fix)
    }

    /** 用户手动关过追踪吗（偏好在 cfg 里，与增益映射同一份）。 */
    private fun userClosedTrackingPref(): Boolean =
            cfg()?.getBoolean(KEY_USER_TRACKING_OFF, false) ?: false

    /** 用户偏好在 cfg 里，与增益映射同一份。 */
    private fun cfg() = try {
        GaiaBleClient.getInstance().getContext()?.getSharedPreferences("cfg", 0)
    } catch (_: Exception) { null }

    @JvmStatic
    fun setTrackingMode(mode: Int) {
        headTracking = mode
        notifyStateChanged()
        GaiaBleClient.getInstance().setHeadTracking(mode)
    }

    @JvmStatic
    fun setGain(level: Int) {
        val ps = profileState
        Log.d("DeviceControlBridge", "setGain uiLevel=" + level + " gainCount=" + ps.gainCount + " gainMap=" + ps.gainMap.contentToString())
        val code = gainDeviceCode(level) ?: return
        gainDeviceLevel = code
        notifyStateChanged()
        GaiaBleClient.getInstance().setGain(code)
    }

    @JvmStatic
    fun setLed(state: Int) {
        ledState = state
        notifyStateChanged()
        GaiaBleClient.getInstance().setLed(state)
    }

    @JvmOverloads
    @JvmStatic
    fun setCodecEnabled(codec: Int, enabled: Boolean, generation: Long? = null) {
        Log.d(TAG, "setCodecEnabled codec=" + codec + " enabled=" + enabled)
        GaiaBleClient.getInstance().setCodec(codec, enabled, generation)
    }

    @JvmOverloads
    @JvmStatic
    fun setLdacEnabled(enabled: Boolean, generation: Long? = null) =
        setCodecEnabled(CodecState.LDAC, enabled, generation)

    @JvmStatic
    fun fetchAll() {
        Log.d("DeviceControlBridge", "fetchAll called")
        try {
            val c = GaiaBleClient.getInstance()
            c.fetchSpatial()
            c.fetchGain()
            c.fetchLed()
            c.fetchHeadTracking()
            for (codec in CodecState.ALL) c.fetchCodec(codec)
        } catch (e: Exception) { Log.w(TAG, "fetchAll error", e) }
    }

    @JvmStatic
    fun reset() {
        spatialState = -1; headTracking = -1; gainDeviceLevel = -1; ledState = -1
        codecStates.clear()
        pendingCodec = -1
        CodecState.clear()
        notifyStateChanged()
    }
}
