package com.fxxkmoondrop.secret

import android.os.Handler
import android.util.Log

/**
 * GAIA V3 数据包解析器（alpha2.27 从 GaiaBleClient 提取）。
 *
 * 职责：
 * - 解析 GAIA V3 响应包，分发到 BatteryStore / AncBridge / AncControlCallback
 * - 解析 Moondrop 私有 9ECA 响应帧（handleSrcPacket）
 * - 解析 ANC 模式回包（parseAncMode）和电量回包（parseBatteryLevels）
 *
 * 不持有连接状态，纯解析+回调分发。
 *
 * @param handler 主线程 Handler（回调投递）
 * @param callbackProvider GAIA 回调（连接/断开/电量/ANC模式/错误）
 * @param ancCallbackProvider ANC 控制回调（模式结果/错误）
 * @param probe 能力探测状态机（读取 ancPath）
 * @param ancMapProvider SET 方向映射 provider
 * @param ancGetMapProvider GET 方向映射 provider（nullable）
 */
class GaiaPacketHandler(
    private val handler: Handler,
    private val callbackProvider: () -> GaiaBleClient.Callback?,
    private val ancCallbackProvider: () -> GaiaBleClient.AncControlCallback?,
    private val probe: CapabilityProbe,
    private val ancMapProvider: () -> IntArray,
    private val ancGetMapProvider: () -> IntArray?,
    private val batteryBroadcastSender: (Int, Int) -> Unit,
    private val deviceControlCallbackProvider: () -> GaiaBleClient.DeviceControlCallback?,
    private val onLdacResult: (Int) -> Unit = { state ->
        deviceControlCallbackProvider()?.let { cb -> handler.post { cb.onLdacResult(state) } }
    },
    private val onLdacSetAck: () -> Unit = {},
    private val onSupportedBatteries: (IntArray) -> Unit = {}
) {
    companion object {
        private const val TAG = "GaiaPacketHandler"
    }

    /** 解析 GAIA V3 数据包（由 onCharacteristicChanged / onCharacteristicRead 调用） */
    fun handlePacket(value: ByteArray) {
        try {
            if (value.size < 4) return
            Log.d(TAG, "RX raw " + AppLog.hex(value))
            AppLog.d(TAG, "GAIA RX " + AppLog.hex(value))
            val vendor = ((value[0].toInt() and 0xFF) shl 8) or (value[1].toInt() and 0xFF)
            val cmdValue = ((value[2].toInt() and 0xFF) shl 8) or (value[3].toInt() and 0xFF)
            if (vendor != GaiaConstants.GAIA_VENDOR) {
                Log.w(TAG, "RX non-gaia vendor=0x" + Integer.toHexString(vendor) +
                        " raw=" + AppLog.hex(value))
                return
            }
            val feature = (cmdValue shr 9) and 0x7F
            val type = (cmdValue shr 7) and 0x03
            val command = cmdValue and 0x7F
            val payload = if (value.size > 4) value.copyOfRange(4, value.size) else ByteArray(0)
            Log.d(TAG, "RX feature=0x" + Integer.toHexString(feature) +
                    " type=" + type + " cmd=0x" + Integer.toHexString(command) +
                    " " + payload.contentToString())

            val modeNotification = type == GaiaConstants.TYPE_NOTIFICATION &&
                    ((feature == GaiaConstants.FEATURE_ANC_V2 && command == 0x01) ||
                            (feature == GaiaConstants.F_AUDIO_CURATION && command == 0x01))
            val toggleConfigurationNotification = type == GaiaConstants.TYPE_NOTIFICATION &&
                    feature == GaiaConstants.F_AUDIO_CURATION && command == 0x03
            val batteryNotification = type == GaiaConstants.TYPE_NOTIFICATION &&
                    feature == GaiaConstants.FEATURE_BATTERY &&
                    (command == GaiaConstants.CMD_GET_SUPPORTED_BATTERIES ||
                            command == GaiaConstants.CMD_GET_BATTERY_LEVELS)
            if (type != GaiaConstants.TYPE_RESPONSE && !modeNotification &&
                    !toggleConfigurationNotification && !batteryNotification) return

            if (feature == GaiaConstants.FEATURE_BATTERY && command == GaiaConstants.CMD_GET_SUPPORTED_BATTERIES) {
                parseSupportedBatteries(payload)
            } else if (feature == GaiaConstants.FEATURE_BATTERY && command == GaiaConstants.CMD_GET_BATTERY_LEVELS) {
                parseBatteryLevels(payload)
            } else if (feature == GaiaConstants.FEATURE_BASIC &&
                    (command == GaiaConstants.CMD_GET_SUPPORTED_FEATURES ||
                            command == GaiaCommands.C_BASIC_GET_SUPPORTED_FEATURES_NEXT)) {
                AppLog.d(TAG, "supported-features RX cmd=0x" + Integer.toHexString(command) +
                        " len=" + payload.size + " hex=" +
                        payload.joinToString(" ") { "%02X".format(it) })
                probe.handleFeatureResponse(payload, command)
            } else if (feature == GaiaConstants.FEATURE_CODEC_TYPE) {
                when (command) {
                    GaiaConstants.CMD_CODEC_GET_LC3_STATE,
                    GaiaConstants.CMD_CODEC_GET_LDAC_STATE,
                    GaiaConstants.CMD_CODEC_GET_LHDC_STATE -> {
                        val codec = CodecState.onResponse(command, payload)
                        if (codec >= 0) {
                            probe.onFeatureResponseSeen(GaiaConstants.FEATURE_CODEC_TYPE)
                            if (codec == CodecState.LDAC) {
                                val state = if (CodecState.isOn(CodecState.LDAC)) 1 else 0
                                onLdacResult(state)
                            }
                        }
                    }
                    GaiaConstants.CMD_CODEC_SET_LDAC_STATE -> {
                        Log.d(TAG, "LDAC SET ACK")
                        onLdacSetAck()
                    }
                }
            } else if (feature == GaiaConstants.FEATURE_BASIC &&
                    (command == GaiaConstants.CMD_GET_VARIANT || command == GaiaConstants.CMD_GET_APP_VERSION ||
                            command == GaiaConstants.CMD_GET_GAIA_VERSION)) {
                // alpha2.41.4: BASIC 版本/型号响应证明 GAIA 链路活着（Space Travel 2 只回 cmd0/cmd4）
                if (payload.isEmpty()) return
                probe.onBasicAlive()
                // 设备型号/版本（仅记录日志，不驱动状态）
                try {
                    val v = String(payload, Charsets.UTF_8).trim { it <= ' ' }
                    if (v.isNotEmpty()) Log.d(TAG, "device info: $v")
                } catch (_: Exception) { }
            } else if ((feature == GaiaConstants.FEATURE_ANC_V2 || feature == GaiaConstants.F_AUDIO_CURATION) &&
                    (command == GaiaConstants.CMD_GET_CURRENT_MODE || command == GaiaConstants.CMD_SET_CURRENT_MODE ||
                            command == GaiaConstants.CMD_AC_GET_SWITCH_CONF || command == GaiaConstants.CMD_AC_SET_SWITCH_CONF ||
                            modeNotification || toggleConfigurationNotification)) {
                val switchConfig = command == GaiaConstants.CMD_AC_GET_SWITCH_CONF ||
                        command == GaiaConstants.CMD_AC_SET_SWITCH_CONF || toggleConfigurationNotification
                if (payload.isEmpty()) return
                if (!switchConfig) {
                    if ((payload[0].toInt() and 0xFF) !in 0..5) return
                    // ANC_V2 的 GET_CURRENT_MODE 是单字节（保持原严格校验）；
                    // 但 AudioCuration 路径实测有多字节回包：GA2 回 4 字节 [2, 1, 0, 0]，
                    // 3.3.1 用「size != 1 就丢」把整包扔了，导致冷启动/重连读不到档位。
                    if (feature == GaiaConstants.FEATURE_ANC_V2 && payload.size != 1) return
                }
                // A response to command 1 is not a MODE_CHANGE notification.
                probe.handleAncProbeResponse(feature, command)

                // Switch and toggle configurations describe actions, not the current ANC mode.
                if (switchConfig) {
                    Log.d(TAG, "ANC switch conf RX cmd=0x" + Integer.toHexString(command) +
                            " payload=" + payload.contentToString() + " hex=" + AppLog.hex(payload))
                } else {
                    parseAncMode(payload)
                }
            } else if (feature == GaiaConstants.FEATURE_ANC_V1 &&
                    (command == GaiaConstants.CMD_ANC1_GET_ANC_STATE || command == GaiaConstants.CMD_ANC1_SET_ANC_STATE)) {
                parseAncMode(payload)
            } else if (isGainFeature(feature) &&
                    command == GaiaConstants.CMD_DAC_GET_GAIN) {
                if (payload.isNotEmpty()) {
                    val level = payload[0].toInt() and 0xFF
                    Log.d(TAG, "DAC gain GET RX level=" + level)
                    AppLog.d(TAG, "dacGain=" + level)
                    probe.onFeatureResponseSeen(GaiaConstants.FEATURE_DAC_GAIN)  // alpha2.41.4: 响应驱动能力标记
                    deviceControlCallbackProvider()?.let { cb ->
                        handler.post { cb.onGainResult(level) }
                    }
                }
            } else if (isGainFeature(feature) &&
                    command == GaiaConstants.CMD_DAC_SET_GAIN) {
                Log.d(TAG, "DAC gain SET ACK (ignored)")
                deviceControlCallbackProvider()?.let { cb ->
                    handler.postDelayed({ GaiaBleClient.getInstance().fetchGain() }, 300)
                }
            } else if (isLedFeature(feature) &&
                    command == GaiaConstants.CMD_LED_GET_STATE) {
                if (payload.isNotEmpty()) {
                    val state = payload[0].toInt() and 0xFF
                    Log.d(TAG, "LED GET RX state=" + state)
                    AppLog.d(TAG, "ledState=" + state)
                    probe.onFeatureResponseSeen(GaiaConstants.FEATURE_LED)  // alpha2.41.4: 响应驱动能力标记
                    deviceControlCallbackProvider()?.let { cb ->
                        handler.post { cb.onLedResult(state) }
                    }
                }
            } else if (isLedFeature(feature) &&
                    command == GaiaConstants.CMD_LED_SET_STATE) {
                Log.d(TAG, "LED SET ACK (ignored)")
                deviceControlCallbackProvider()?.let { cb ->
                    handler.postDelayed({ GaiaBleClient.getInstance().fetchLed() }, 300)
                }
            } else if (feature == GaiaConstants.FEATURE_SPATIAL_AUDIO) {
                when (command) {
                    GaiaConstants.CMD_SPATIAL_GET_STATE -> {
                        if (payload.isNotEmpty()) {
                            val state = payload[0].toInt() and 0xFF
                            Log.d(TAG, "spatial GET RX state=" + state)
                            AppLog.d(TAG, "spatialState=" + state)
                            probe.onFeatureResponseSeen(GaiaConstants.FEATURE_SPATIAL_AUDIO)  // alpha2.41.4: 响应驱动能力标记
                            deviceControlCallbackProvider()?.let { cb ->
                                handler.post { cb.onSpatialResult(state) }
                            }
                        }
                    }
                    GaiaConstants.CMD_SPATIAL_SET_STATE -> {
                        Log.d(TAG, "spatial SET ACK (ignored)")
                        deviceControlCallbackProvider()?.let { cb ->
                            handler.postDelayed({ GaiaBleClient.getInstance().fetchSpatial() }, 300)
                        }
                    }
                    GaiaConstants.CMD_SPATIAL_GET_HEAD_TRACKING -> {
                        if (payload.isNotEmpty()) {
                            val state = payload[0].toInt() and 0xFF
                            Log.d(TAG, "head tracking GET RX state=" + state)
                            AppLog.d(TAG, "headTracking=" + state)
                            deviceControlCallbackProvider()?.let { cb ->
                                handler.post { cb.onHeadTrackingResult(state) }
                            }
                        }
                    }
                    GaiaConstants.CMD_SPATIAL_SET_HEAD_TRACKING -> {
                        Log.d(TAG, "head tracking SET ACK (ignored)")
                        deviceControlCallbackProvider()?.let { cb ->
                            handler.postDelayed({ GaiaBleClient.getInstance().fetchHeadTracking() }, 300)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "handlePacket error", e)
        }
    }

    /** 解析 Moondrop 私有协议帧（2.25.0c）：[0xA5][0x01][msgId][len][payload] */
    fun handleSrcPacket(value: ByteArray) {
        try {
            AppLog.d(TAG, "SRC RX " + AppLog.hex(value))
            if (!BleSourceProtocol.isFrame(value)) return
            val msgId = value[2].toInt() and 0xFF
            val len = value[3].toInt() and 0xFF
            val payload = if (len > 0) value.copyOfRange(4, 4 + len) else ByteArray(0)
            Log.d(TAG, "SRC RX msg=0x" + Integer.toHexString(msgId) + " " + payload.contentToString())
        } catch (e: Exception) {
            Log.e(TAG, "src packet error", e)
        }
    }

    private fun parseSupportedBatteries(payload: ByteArray) {
        if (payload.isEmpty()) return
        val ids = LinkedHashSet<Int>()
        for (b in payload) {
            val id = b.toInt() and 0xFF
            if (id in GaiaConstants.BATTERY_SINGLE..GaiaConstants.BATTERY_CASE) ids.add(id)
        }
        if (ids.isEmpty()) return
        probe.onFeatureResponseSeen(GaiaConstants.FEATURE_BATTERY)
        val arr = ids.toIntArray()
        Log.d(TAG, "supported batteries=" + arr.contentToString())
        onSupportedBatteries(arr)
    }

    private fun parseBatteryLevels(payload: ByteArray) {
        if (payload.size < 2 || payload.size % 2 != 0) return
        var leftLevel = -1
        var rightLevel = -1
        var validAny = false
        var i = 0
        while (i + 1 < payload.size) {
            val id = payload[i].toInt() and 0xFF
            val level = payload[i + 1].toInt() and 0xFF
            Log.d(TAG, "battery id=" + id + " level=" + level)
            if (level in 0..100) {
                validAny = true
                when (id) {
                    GaiaConstants.BATTERY_LEFT -> leftLevel = level
                    GaiaConstants.BATTERY_RIGHT -> rightLevel = level
                }
                callbackProvider()?.let { cb ->
                    handler.post { cb.onBatteryLevel(id, level) }
                }
            }
            i += 2
        }
        if (validAny) probe.onFeatureResponseSeen(GaiaConstants.FEATURE_BATTERY)
        // alpha2.31: 缺失组件保留旧值，避免电量显示跳动
        if (leftLevel >= 0 || rightLevel >= 0) {
            try {
                batteryBroadcastSender(leftLevel, rightLevel)
            } catch (_: Throwable) { }
        }
    }

    private fun parseAncMode(payload: ByteArray) {
        if (payload.isEmpty()) return
        val dev = payload[0].toInt() and 0xFF
        val path = if (probe.ancPath == GaiaCommands.ANC_PATH_UNKNOWN)
            GaiaCommands.ANC_PATH_AUDIO_CURATION else probe.ancPath
        val setMap = ancMapProvider()
        val getMap = ancGetMapProvider()
        val mode = GaiaCommands.ancUiFromDev(path, dev, setMap, getMap)
        Log.d(TAG, "anc mode path=" + probe.ancPath + " dev=" + dev + " ui=" + mode +
                " setMap=" + setMap.contentToString() +
                " getMap=" + (getMap?.contentToString() ?: "null"))
        AppLog.d(TAG, "ancModeParse path=" + probe.ancPath + " dev=" + dev + " ui=" + mode)
        if (mode >= 0) {
            ancCallbackProvider()?.let { cb ->
                handler.post { cb.onAncModeResult(mode) }
            }
        }
    }
    /** 增益 feature（默认 15 = FEATURE_DAC_GAIN，以型号档案为准）。 */
    private fun isGainFeature(feature: Int): Boolean {
        if (feature == GaiaConstants.FEATURE_DAC_GAIN) return true
        val name = runCatching { GaiaBleClient.getInstance().getConnectedDeviceName() }.getOrNull()
        return feature == AncProfileLib.gainFeatureFor(name)
    }

    /** 指示灯 feature（默认 19 = FEATURE_LED，以型号档案为准）。 */
    private fun isLedFeature(feature: Int): Boolean {
        if (feature == GaiaConstants.FEATURE_LED) return true
        val name = runCatching { GaiaBleClient.getInstance().getConnectedDeviceName() }.getOrNull()
        return feature == AncProfileLib.ledFeatureFor(name)
    }

}
