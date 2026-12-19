package com.fxxkmoondrop.secret

import android.os.Handler
import android.util.Log

/**
 * ANC 能力探测状态机（alpha2.27 从 GaiaBleClient 提取）。
 *
 * 每次成功建立 GATT 会话后，发送阶梯探测包确定 ANC 协议路径：
 * 1. GET_SUPPORTED_FEATURES → 能力位图 → ancPath（主路径）
 * 2. AudioCuration / ANC_V2 各发 GET_MODE + GET_SWITCH_CONF（备用探测，靠回包确认路径）
 * 3. 超时自愈：阶梯重发一次；二次超时后强制结束（无 ANC 结论）
 *
 * 状态流转：UNKNOWN → (探测中) → ANC_V2 / ANC_V1 / AUDIO_CURATION / UNKNOWN(截断/无ANC)
 *
 * alpha2.41.4: 响应驱动降级（适配 Space Travel 2 等不回能力位图的设备）：
 * a) onFeatureResponseSeen(): 任何 feature 的实际响应都记入 features —— 位图缺失时
 *    DAC/LED/空间音频等能力靠真实回包驱动，hasFeature() 结果完全来自设备行为，无硬编码；
 * b) onBasicAlive(): BASIC 响应（版本/型号）证明链路活着，超时结论"无ANC"可信；
 * c) startProbes() 节流：8s 内重复调用（RFCOMM 抖动重连风暴）只轻量补发
 *    cmd1/cmd4，跳过 ANC 阶梯与超时重发链，防止探测循环叠加刷屏。
 */
class CapabilityProbe(
    private val handler: Handler,
    private val isConnected: () -> Boolean,
    private val isGattReady: () -> Boolean,
    private val lock: Any = Any(),
    private val onNoResponseTimeout: () -> Unit = {},
    private val scheduleDelayed: (Runnable, Long) -> Unit = { r, d -> handler.postDelayed(r, d) },
    private val onFeaturesUpdated: () -> Unit = {},
    private val writeCommand: (Int, Int, ByteArray) -> Unit
) {
    companion object {
        private const val TAG = "CapabilityProbe"
        private const val PROBE_DELAY_BASE = 400L
        private const val PROBE_DELAY_STEP = 250L
        private const val PROBE_TIMEOUT_MS = 3500L
        private const val MAX_FEATURE_PAGES = 128 // GAIA feature IDs are seven bits.
        /** alpha2.41.4: startProbes 节流窗口（防重连风暴叠加探测循环） */
        private const val START_THROTTLE_MS = 8000L
    }

    @Volatile var ancPath: Int = GaiaCommands.ANC_PATH_UNKNOWN
        private set

    @Volatile var probeDone: Boolean = false
        private set

    @Volatile var probeTruncated: Boolean = false
        private set

    @Volatile var acProbeActive: Boolean = false
        private set

    @Volatile var featureProbeSent: Boolean = false
        private set

    /** alpha2.41.4: BASIC 链路存活（收到过版本/型号响应） */
    @Volatile var basicAlive: Boolean = false
        private set

    /** alpha2.31: 完整能力位图（用于增益/LED/空间音频等按需查询） */
    @Volatile var features: Set<Int> = emptySet()
        private set

    /** 是否已拿到完整的 GET_SUPPORTED_FEATURES 清单（区别于局部响应触发的 onFeatureResponseSeen）。 */
    @Volatile var featureListComplete: Boolean = false
        private set

    /** alpha2.41.4: 节流基准（上次全量 startProbes 的墙钟时间） */
    @Volatile private var lastFullStartAt = 0L

    private var featurePages = 0
    @Volatile private var featurePageTimeout: Runnable? = null
    private var probeGeneration = 0L

    /** 重置全部探测状态（断开/重连/设备切换时调用） */
    fun reset(): Unit = synchronized(lock) {
        probeGeneration++
        featurePageTimeout?.let { handler.removeCallbacks(it) }
        featurePageTimeout = null
        featurePages = 0
        featureProbeSent = false
        ancPath = GaiaCommands.ANC_PATH_UNKNOWN
        probeDone = false
        probeTruncated = false
        acProbeActive = false
        features = emptySet()
        featureListComplete = false
        basicAlive = false
        lastFullStartAt = 0L  // alpha2.41.4: 节流基准一并清零（设备切换后允许全量探测）
    }

    /** 能力状态：0=探测中 1=有ANC 2=无ANC/截断 */
    fun status(): Int = when {
        !probeDone -> 0
        ancPath != GaiaCommands.ANC_PATH_UNKNOWN -> 1
        else -> 2
    }

    /** alpha2.41.31: 查询设备是否支持指定 GAIA feature bit */
    fun hasFeature(id: Int): Boolean = id in features

    /** 能力表是否已经拿到（区分「没这个 feature」和「还没探测完」）。 */
    fun hasFeatures(): Boolean = features.isNotEmpty()

    /** 是否已收到完整权威的 GET_SUPPORTED_FEATURES 列表。 */
    fun hasAuthoritativeFeatureList(): Boolean = featureListComplete

    /**
     * alpha2.41.4: 响应驱动能力标记 —— 设备对某 feature 的任何成功响应
     * 都证明该 feature 受支持（无需能力位图）。由 GaiaPacketHandler 调用。
     */
    fun onFeatureResponseSeen(feature: Int): Unit = synchronized(lock) {
        if (feature !in features) {
            features = features + feature
            Log.d(TAG, "feature 0x" + Integer.toHexString(feature) + " confirmed by response")
            onFeaturesUpdated()
        }
    }

    /**
     * alpha2.41.4: BASIC 链路存活信号（版本/型号响应到达）。
     * 证明 GAIA 链路活着 —— 超时后"无ANC"结论可信，不是链路死掉导致的静默。
     */
    fun onBasicAlive(): Unit = synchronized(lock) {
        basicAlive = true
    }

    /** 启动能力探测阶梯（在 onServicesDiscovered 成功后调用） */
    fun startProbes(): Unit = synchronized(lock) {
        if (featurePageTimeout != null) return // Do not restart the device's pagination cursor.
        val gen = probeGeneration
        // alpha2.41.4: 节流 —— 8s 内重复调用（RFCOMM 重连风暴）只轻量补发，
        // 跳过 ANC 阶梯与超时重发链，防止探测循环叠加。
        val now = android.os.SystemClock.elapsedRealtime()
        if (featureProbeSent && lastFullStartAt > 0 &&
                now - lastFullStartAt < START_THROTTLE_MS) {
            Log.w(TAG, "startProbes throttled (reconnect storm?), light probe only")
            writeCommand(GaiaConstants.FEATURE_BASIC, GaiaConstants.CMD_GET_SUPPORTED_FEATURES, ByteArray(0))
            writeCommand(GaiaConstants.FEATURE_BASIC, GaiaConstants.CMD_GET_VARIANT, ByteArray(0))
            // 幂等兜底：确保探测终态（若上一轮还没结束，3.5s 后强制收口）
            scheduleDelayed(Runnable { synchronized(lock) {
                if (gen == probeGeneration && !probeDone && featurePageTimeout == null) {
                    probeDone = true
                    try { AncBridge.sendAncStatus(status()) } catch (_: Exception) { }
                    if (!basicAlive && features.isEmpty()) onNoResponseTimeout()
                }
            } }, PROBE_TIMEOUT_MS)
            return
        }
        featureProbeSent = true
        lastFullStartAt = now

        writeCommand(GaiaConstants.FEATURE_BASIC, GaiaConstants.CMD_GET_SUPPORTED_FEATURES, ByteArray(0))
        writeCommand(GaiaConstants.FEATURE_BASIC, GaiaConstants.CMD_GET_VARIANT, ByteArray(0))

        val probePairs = arrayOf(
            intArrayOf(GaiaConstants.F_AUDIO_CURATION, GaiaConstants.CMD_AC_GET_MODE),
            intArrayOf(GaiaConstants.F_AUDIO_CURATION, GaiaConstants.CMD_AC_GET_SWITCH_CONF),
            intArrayOf(GaiaConstants.FEATURE_ANC_V2, GaiaConstants.CMD_GET_CURRENT_MODE),
            intArrayOf(GaiaConstants.FEATURE_ANC_V2, GaiaConstants.CMD_AC_GET_SWITCH_CONF)
        )
        if (!acProbeActive) {
            acProbeActive = true
            for (i in probePairs.indices) {
                val f = probePairs[i][0]
                val c = probePairs[i][1]
                scheduleDelayed(Runnable { synchronized(lock) {
                    if (gen == probeGeneration && isConnected() && isGattReady()) writeCommand(f, c, ByteArray(0))
                } }, PROBE_DELAY_BASE + i * PROBE_DELAY_STEP)
            }
        }

        // 超时自愈：阶梯重发（仅一次），二次超时强制收口
        scheduleDelayed(Runnable { synchronized(lock) {
            if (gen == probeGeneration && isConnected() && isGattReady() &&
                    ancPath == GaiaCommands.ANC_PATH_UNKNOWN && featurePageTimeout == null) {
                Log.w(TAG, "capability probe timeout, re-send (basicAlive=" + basicAlive + ")")
                writeCommand(GaiaConstants.FEATURE_BASIC, GaiaConstants.CMD_GET_SUPPORTED_FEATURES, ByteArray(0))
                writeCommand(GaiaConstants.FEATURE_BASIC, GaiaConstants.CMD_GET_VARIANT, ByteArray(0))
                acProbeActive = true
                for (i in probePairs.indices) {
                    val f = probePairs[i][0]
                    val c = probePairs[i][1]
                    scheduleDelayed(Runnable { synchronized(lock) {
                        if (gen == probeGeneration && isConnected() && isGattReady()) writeCommand(f, c, ByteArray(0))
                    } }, PROBE_DELAY_BASE + i * PROBE_DELAY_STEP)
                }
                scheduleDelayed(Runnable { synchronized(lock) {
                    if (gen == probeGeneration && !probeDone && featurePageTimeout == null) {
                        probeDone = true
                        Log.w(TAG, "probe finalized by timeout, basicAlive=" + basicAlive +
                                " features=" + features.sorted().joinToString(",") +
                                " -> ancPath=" + ancPath + " (no-ANC conclusion)")
                        AppLog.w(TAG, "probe timeout: basicAlive=" + basicAlive +
                                " features=" + features.sorted().joinToString(",") +
                                " -> ancPath=" + ancPath)
                        try { AncBridge.sendAncStatus(status()) } catch (_: Exception) { }
                        if (!basicAlive && features.isEmpty()) onNoResponseTimeout()
                    }
                } }, PROBE_TIMEOUT_MS)
            }
        } }, PROBE_TIMEOUT_MS)
    }

    /** Accept complete bitmap words or SDK feature/version pages, preserving response evidence. */
    fun handleFeatureResponse(payload: ByteArray, command: Int = GaiaConstants.CMD_GET_SUPPORTED_FEATURES): Unit = synchronized(lock) {
        val pairList = GaiaCommands.isFeaturePairList(payload)
        if (payload.isEmpty() || (!pairList && payload.size < 4)) return
        val truncated = GaiaCommands.isFeaturePayloadTruncated(payload)
        val next = command == GaiaCommands.C_BASIC_GET_SUPPORTED_FEATURES_NEXT
        if (next && (featurePageTimeout == null || !pairList)) return
        if (!next && featurePageTimeout != null) return // Duplicate first page during pagination.
        if (!next) {
            featurePages = 0
            featureListComplete = false
        }
        val feats = GaiaCommands.parseSupportedFeatures(payload)
        if (feats.any { it !in 0..127 }) return
        onBasicAlive()
        features = features + feats
        ancPath = GaiaCommands.ancPathFrom(features)
        // 把累积的支持列表同步给功能表：界面据此决定显示哪些功能块
        DeviceFeatures.onSupported(features.toIntArray())
        featurePages++
        val more = pairList && payload[0].toInt() == 1
        if (more && featurePages < MAX_FEATURE_PAGES) {
            probeDone = false
            featurePageTimeout?.let { handler.removeCallbacks(it) }
            val timeout = object : Runnable {
                override fun run() {
                    synchronized(lock) {
                        if (featurePageTimeout === this) finishFeaturePages(true)
                    }
                }
            }
            featurePageTimeout = timeout
            handler.postDelayed(timeout, PROBE_TIMEOUT_MS)
            writeCommand(GaiaConstants.FEATURE_BASIC, GaiaCommands.C_BASIC_GET_SUPPORTED_FEATURES_NEXT, ByteArray(0))
        } else {
            finishFeaturePages(more || truncated)
        }
    }

    private fun finishFeaturePages(incomplete: Boolean) {
        featurePageTimeout?.let { handler.removeCallbacks(it) }
        featurePageTimeout = null
        probeTruncated = incomplete
        featureListComplete = !incomplete && featurePages > 0
        probeDone = true
        try { AncBridge.sendAncStatus(status()) } catch (_: Exception) { }
        onFeaturesUpdated()
        AppLog.d(TAG, "probe: pages=$featurePages truncated=$incomplete ancPath=$ancPath features=${features.sorted()}")
    }

    /** 处理 ANC 探测响应（AudioCuration / ANC_V2 回包确认路径）。
     *  返回 true 表示已处理此响应（路径已确定）。 */
    fun handleAncProbeResponse(feature: Int, command: Int): Boolean = synchronized(lock) {
        if (!acProbeActive || ancPath != GaiaCommands.ANC_PATH_UNKNOWN) return false

        var probeOk = false
        if (feature == GaiaConstants.FEATURE_ANC_V3 && (command == GaiaConstants.CMD_ANC3_GET_CURRENT_MODE ||
                command == GaiaConstants.CMD_ANC3_SET_CURRENT_MODE ||
                command == GaiaConstants.CMD_ANC3_GET_SWITCH_CONF ||
                command == GaiaConstants.CMD_ANC3_SET_SWITCH_CONF ||
                command == GaiaConstants.CMD_ANC3_NOTIFY_ANTI_WIND ||
                command == GaiaConstants.CMD_ANC3_NOTIFY_SWITCH_CONF)) {
            ancPath = GaiaCommands.ANC_PATH_ANC_V3
            probeOk = true
            Log.d(TAG, "ANC_V3 probe answered -> path=ANC_V3")
        } else if (feature == GaiaConstants.FEATURE_ANC_V2 && (command == GaiaConstants.CMD_GET_CURRENT_MODE ||
                command == GaiaConstants.CMD_SET_CURRENT_MODE ||
                command == GaiaConstants.CMD_AC_GET_SWITCH_CONF ||
                command == GaiaConstants.CMD_AC_SET_SWITCH_CONF || command == 0x01)) {
            ancPath = GaiaCommands.ANC_PATH_ANC_V2
            probeOk = true
            Log.d(TAG, "ANC_V2 probe answered -> path=ANC_V2")
        } else if (feature == GaiaConstants.F_AUDIO_CURATION &&
                (command == GaiaConstants.CMD_AC_GET_SWITCH_CONF || command == GaiaConstants.CMD_AC_GET_MODE)) {
            ancPath = GaiaCommands.ANC_PATH_AUDIO_CURATION
            probeOk = true
            Log.d(TAG, "AudioCuration probe answered -> path=AUDIO_CURATION")
        }

        if (probeOk) {
            onFeatureResponseSeen(feature)  // alpha2.41.4: 响应驱动标记
            acProbeActive = false
            probeDone = featurePageTimeout == null
            try { AncBridge.sendAncStatus(status()) } catch (_: Exception) { }
        }
        return probeOk
    }
}
