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
    private val onCodecResult: (Int, Int) -> Unit = { codec, state ->
        deviceControlCallbackProvider()?.let { cb -> handler.post { cb.onCodecResult(codec, state) } }
    },
    private val onCodecSetAck: (Int) -> Unit = {},
    private val onDualDeviceSetAck: (Int) -> Unit = {},
    private val onExtraFeatureSetAck: (Int, Int) -> Unit = { _, _ -> }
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

            val modeNotification = type == GaiaConstants.TYPE_NOTIFICATION && command == 0x01 &&
                    (feature == GaiaConstants.FEATURE_ANC_V2 || feature == GaiaConstants.F_AUDIO_CURATION)
            val obtNotification = type == GaiaConstants.TYPE_NOTIFICATION &&
                    feature == GaiaConstants.FEATURE_ONEBRINGTWO &&
                    (command == GaiaConstants.CMD_OBT_GET_STATE ||
                            command == GaiaConstants.CMD_OBT_GET_TIMEOUT ||
                            command == GaiaConstants.CMD_OBT_GET_CURRENT_DEVICE ||
                            command == GaiaConstants.CMD_OBT_GET_CURRENT_DEVICE_NEXT)
            val anc3Notification = type == GaiaConstants.TYPE_NOTIFICATION &&
                    feature == GaiaConstants.FEATURE_ANC_V3 &&
                    (command == GaiaConstants.CMD_ANC3_NOTIFY_ANTI_WIND ||
                            command == GaiaConstants.CMD_ANC3_NOTIFY_SWITCH_CONF ||
                            command == GaiaConstants.CMD_ANC3_GET_CURRENT_MODE)
            if (type != GaiaConstants.TYPE_RESPONSE && !modeNotification && !obtNotification && !anc3Notification) return

            if (feature == GaiaConstants.FEATURE_BATTERY && command == GaiaConstants.CMD_GET_BATTERY_LEVELS) {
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
                            val state = if (CodecState.isOn(codec)) 1 else 0
                            onCodecResult(codec, state)
                        }
                    }
                    GaiaConstants.CMD_CODEC_SET_LC3_STATE,
                    GaiaConstants.CMD_CODEC_SET_LDAC_STATE,
                    GaiaConstants.CMD_CODEC_SET_LHDC_STATE -> {
                        Log.d(TAG, "Codec SET ACK cmd=0x" + Integer.toHexString(command))
                        onCodecSetAck(command)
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
                            modeNotification)) {
                val switchConfig = command == GaiaConstants.CMD_AC_GET_SWITCH_CONF ||
                        command == GaiaConstants.CMD_AC_SET_SWITCH_CONF
                if (payload.isEmpty() && !(command == GaiaConstants.CMD_AC_SET_SWITCH_CONF && type == GaiaConstants.TYPE_RESPONSE)) return
                if (!switchConfig) {
                    if ((payload[0].toInt() and 0xFF) !in 0..5) return
                    // ANC_V2 的 GET_CURRENT_MODE 是单字节（保持原严格校验）；
                    // 但 AudioCuration 路径实测有多字节回包：GA2 回 4 字节 [2, 1, 0, 0]，
                    // 3.3.1 用「size != 1 就丢」把整包扔了，导致冷启动/重连读不到档位。
                    if (feature == GaiaConstants.FEATURE_ANC_V2 && payload.size != 1) return
                }
                // A response to command 1 is not a MODE_CHANGE notification.
                probe.handleAncProbeResponse(feature, command)

                // cmd=41/42 返回的是 SWITCH_CONF 字节流，与 cmd=3 的 Mode 单字节语义不同。
                // 仅当严格符合官方 5B 结构（STATE/ANC_ON/ANC_OFF/TP/ORDER）时更新状态，不调用 parseAncMode。
                if (switchConfig) {
                    val hex = AppLog.hex(payload)
                    Log.d(TAG, "ANC switch conf RX feat=$feature cmd=0x" + Integer.toHexString(command) +
                            " payload=" + payload.contentToString() + " hex=" + hex)
                    AppLog.d(TAG, "ancSwitchConf feat=$feature cmd=0x${Integer.toHexString(command)} hex=$hex")
                    if (command == GaiaConstants.CMD_AC_GET_SWITCH_CONF) {
                        val parsed = GaiaCommands.parseAncSwitchConf(payload)
                        if (parsed != null) {
                            val bytes = parsed.toBytes()
                            ExtendedFeaturesState.onAncSwitchConf(feature, bytes)
                            deviceControlCallbackProvider()?.let { cb ->
                                handler.post { cb.onAncSwitchConfResult(feature, bytes) }
                            }
                        }
                    } else if (type == GaiaConstants.TYPE_RESPONSE) {
                        onExtraFeatureSetAck(feature, command)
                    }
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
            } else if (feature == GaiaConstants.FEATURE_ONEBRINGTWO) {
                when (command) {
                    GaiaConstants.CMD_OBT_GET_STATE -> {
                        val state = GaiaCommands.parseOnebringtwoState(payload)
                        if (state in 0..1) {
                            Log.d(TAG, "ONEBRINGTWO state RX=" + state)
                            AppLog.d(TAG, "obtState=" + state)
                            DualDeviceState.onState(state)
                            probe.onFeatureResponseSeen(GaiaConstants.FEATURE_ONEBRINGTWO)
                            deviceControlCallbackProvider()?.let { cb ->
                                handler.post { cb.onDualDeviceStateResult(state) }
                            }
                        }
                    }
                    GaiaConstants.CMD_OBT_SET_STATE -> {
                        if (type == GaiaConstants.TYPE_RESPONSE) {
                            Log.d(TAG, "ONEBRINGTWO state SET ACK")
                            onDualDeviceSetAck(command)
                        }
                    }
                    GaiaConstants.CMD_OBT_GET_TIMEOUT -> {
                        val timeout = GaiaCommands.parseOnebringtwoTimeout(payload)
                        if (timeout in 0..0xFF) {
                            Log.d(TAG, "ONEBRINGTWO timeout RX=" + timeout)
                            AppLog.d(TAG, "obtTimeout=" + timeout)
                            DualDeviceState.onTimeout(timeout)
                            probe.onFeatureResponseSeen(GaiaConstants.FEATURE_ONEBRINGTWO)
                            deviceControlCallbackProvider()?.let { cb ->
                                handler.post { cb.onDualDeviceTimeoutResult(timeout) }
                            }
                        }
                    }
                    GaiaConstants.CMD_OBT_SET_TIMEOUT -> {
                        if (type == GaiaConstants.TYPE_RESPONSE) {
                            Log.d(TAG, "ONEBRINGTWO timeout SET ACK")
                            onDualDeviceSetAck(command)
                        }
                    }
                    GaiaConstants.CMD_OBT_GET_CURRENT_DEVICE,
                    GaiaConstants.CMD_OBT_GET_CURRENT_DEVICE_NEXT -> {
                        val peer = GaiaCommands.parseOnebringtwoPeer(payload)
                        if (peer != null) {
                            val slot = if (command == GaiaConstants.CMD_OBT_GET_CURRENT_DEVICE) 0 else 1
                            val normalized = if (peer.isEmptySlot) null else peer
                            Log.d(TAG, "ONEBRINGTWO peer slot=$slot num=${peer.deviceNum} mac=${peer.macString()} name=${peer.name}")
                            AppLog.d(TAG, "obtPeer slot=$slot mac=${peer.macString()} name=${peer.name}")
                            DualDeviceState.onPeer(slot, normalized)
                            probe.onFeatureResponseSeen(GaiaConstants.FEATURE_ONEBRINGTWO)
                            deviceControlCallbackProvider()?.let { cb ->
                                handler.post { cb.onDualDevicePeerResult(slot, normalized) }
                            }
                        }
                    }
                    GaiaConstants.CMD_OBT_DISCONNECT_DEVICE -> {
                        if (type == GaiaConstants.TYPE_RESPONSE) {
                            Log.d(TAG, "ONEBRINGTWO disconnect SET ACK")
                            onDualDeviceSetAck(command)
                        }
                    }
                }
            } else if (feature == GaiaConstants.FEATURE_DUAL_MIC_ENC) {
                when (command) {
                    GaiaConstants.CMD_DMIC_GET_STATE -> {
                        val state = GaiaCommands.parseDualMicEncState(payload)
                        if (state in 0..1) {
                            Log.d(TAG, "DUAL_MIC_ENC state RX=" + state)
                            AppLog.d(TAG, "dualMicEnc=" + state)
                            ExtendedFeaturesState.onDualMicEncState(state)
                            probe.onFeatureResponseSeen(GaiaConstants.FEATURE_DUAL_MIC_ENC)
                            deviceControlCallbackProvider()?.let { cb ->
                                handler.post { cb.onDualMicEncResult(state) }
                            }
                        }
                    }
                    GaiaConstants.CMD_DMIC_SET_STATE -> {
                        if (type == GaiaConstants.TYPE_RESPONSE) {
                            Log.d(TAG, "DUAL_MIC_ENC SET ACK")
                            onExtraFeatureSetAck(feature, command)
                        }
                    }
                }
            } else if (feature == GaiaConstants.FEATURE_ANC_V3) {
                when (command) {
                    GaiaConstants.CMD_ANC3_GET_CURRENT_MODE,
                    GaiaConstants.CMD_ANC3_SET_CURRENT_MODE -> {
                        val mode = GaiaCommands.parseAnc3Mode(payload)
                        if (mode in 0..4) {
                            probe.onFeatureResponseSeen(GaiaConstants.FEATURE_ANC_V3)
                            probe.handleAncProbeResponse(feature, command)
                            parseAncMode(payload, GaiaCommands.ANC_PATH_ANC_V3)
                        }
                    }
                    GaiaConstants.CMD_ANC3_NOTIFY_ANTI_WIND,
                    GaiaConstants.CMD_ANC3_GET_ANTI_WIND -> {
                        val state = GaiaCommands.parseAnc3AntiWindState(payload)
                        if (state in 0..1) {
                            Log.d(TAG, "ANC_V3 anti-wind RX=" + state)
                            AppLog.d(TAG, "anc3AntiWind=" + state)
                            ExtendedFeaturesState.onAnc3AntiWindState(state)
                            probe.onFeatureResponseSeen(GaiaConstants.FEATURE_ANC_V3)
                            deviceControlCallbackProvider()?.let { cb ->
                                handler.post { cb.onAnc3AntiWindResult(state) }
                            }
                        }
                    }
                    GaiaConstants.CMD_ANC3_SET_ANTI_WIND -> {
                        if (type == GaiaConstants.TYPE_RESPONSE) {
                            Log.d(TAG, "ANC_V3 anti-wind SET ACK")
                            onExtraFeatureSetAck(feature, command)
                        }
                    }
                    GaiaConstants.CMD_ANC3_NOTIFY_SWITCH_CONF,
                    GaiaConstants.CMD_ANC3_GET_SWITCH_CONF -> {
                        val conf = GaiaCommands.parseSwitchConf5(payload)
                        if (conf != null) {
                            Log.d(TAG, "ANC_V3 switch conf RX=" + AppLog.hex(conf))
                            ExtendedFeaturesState.onAnc3SwitchConf(conf)
                            probe.onFeatureResponseSeen(GaiaConstants.FEATURE_ANC_V3)
                            val parsed = GaiaCommands.parseAncSwitchConf(conf)
                            if (parsed != null) {
                                ExtendedFeaturesState.onAncSwitchConf(feature, conf)
                            }
                            deviceControlCallbackProvider()?.let { cb ->
                                handler.post {
                                    cb.onAnc3SwitchConfResult(conf)
                                    if (parsed != null) cb.onAncSwitchConfResult(feature, conf)
                                }
                            }
                        }
                    }
                    GaiaConstants.CMD_ANC3_SET_SWITCH_CONF -> {
                        if (type == GaiaConstants.TYPE_RESPONSE) {
                            Log.d(TAG, "ANC_V3 switch conf SET ACK")
                            onExtraFeatureSetAck(feature, command)
                        }
                    }
                }
            } else if (feature == GaiaConstants.FEATURE_TOUCHV4) {
                when (command) {
                    GaiaConstants.CMD_TOUCH4_GET_KNOCK_STATE -> {
                        val state = GaiaCommands.parseTouch4KnockState(payload)
                        if (state in 0..1) {
                            Log.d(TAG, "TOUCHV4 knock RX=" + state)
                            AppLog.d(TAG, "touch4Knock=" + state)
                            ExtendedFeaturesState.onTouch4KnockState(state)
                            probe.onFeatureResponseSeen(GaiaConstants.FEATURE_TOUCHV4)
                            deviceControlCallbackProvider()?.let { cb ->
                                handler.post { cb.onTouch4KnockResult(state) }
                            }
                        }
                    }
                    GaiaConstants.CMD_TOUCH4_SET_KNOCK_STATE -> {
                        if (type == GaiaConstants.TYPE_RESPONSE) {
                            Log.d(TAG, "TOUCHV4 knock SET ACK")
                            onExtraFeatureSetAck(feature, command)
                        }
                    }
                    GaiaConstants.CMD_TOUCH4_DEFAULT_ACTION -> {
                        val actions = GaiaCommands.decodeTouch4Actions(payload)
                        if (actions != null) {
                            Log.d(TAG, "TOUCHV4 default actions RX=" + actions.contentToString())
                            ExtendedFeaturesState.onTouch4DefaultActions(actions)
                            probe.onFeatureResponseSeen(GaiaConstants.FEATURE_TOUCHV4)
                            deviceControlCallbackProvider()?.let { cb ->
                                handler.post { cb.onTouch4DefaultActionsResult(actions) }
                            }
                        }
                    }
                    GaiaConstants.CMD_TOUCH4_GET_CURRENT_ACTION -> {
                        val actions = GaiaCommands.decodeTouch4Actions(payload)
                        if (actions != null) {
                            Log.d(TAG, "TOUCHV4 current actions RX=" + actions.contentToString())
                            ExtendedFeaturesState.onTouch4CurrentActions(actions)
                            probe.onFeatureResponseSeen(GaiaConstants.FEATURE_TOUCHV4)
                            deviceControlCallbackProvider()?.let { cb ->
                                handler.post { cb.onTouch4CurrentActionsResult(actions) }
                            }
                        }
                    }
                    GaiaConstants.CMD_TOUCH4_SET_CURRENT_ACTION -> {
                        if (type == GaiaConstants.TYPE_RESPONSE) {
                            Log.d(TAG, "TOUCHV4 current actions SET ACK")
                            onExtraFeatureSetAck(feature, command)
                        }
                    }
                }
            } else if (feature == GaiaConstants.FEATURE_TOUCHV2) {
                when (command) {
                    GaiaConstants.CMD_TOUCH2_GET_DEFAULT_ACTION -> {
                        val actions = GaiaCommands.decodeTouchNibbleActions(payload, 5)
                        if (actions != null) {
                            Log.d(TAG, "TOUCHV2 default actions RX=" + actions.contentToString())
                            ExtendedFeaturesState.onTouch2DefaultActions(actions)
                            probe.onFeatureResponseSeen(GaiaConstants.FEATURE_TOUCHV2)
                            deviceControlCallbackProvider()?.let { cb ->
                                handler.post { cb.onTouch2DefaultActionsResult(actions) }
                            }
                        }
                    }
                    GaiaConstants.CMD_TOUCH2_GET_CURRENT_ACTION -> {
                        val actions = GaiaCommands.decodeTouchNibbleActions(payload, 5)
                        if (actions != null) {
                            Log.d(TAG, "TOUCHV2 current actions RX=" + actions.contentToString())
                            ExtendedFeaturesState.onTouch2CurrentActions(actions)
                            probe.onFeatureResponseSeen(GaiaConstants.FEATURE_TOUCHV2)
                            deviceControlCallbackProvider()?.let { cb ->
                                handler.post { cb.onTouch2CurrentActionsResult(actions) }
                            }
                        }
                    }
                    GaiaConstants.CMD_TOUCH2_SET_CURRENT_ACTION -> {
                        if (type == GaiaConstants.TYPE_RESPONSE) {
                            Log.d(TAG, "TOUCHV2 current actions SET ACK payload=" + AppLog.hex(payload))
                            onExtraFeatureSetAck(feature, command)
                        }
                    }
                }
            } else if (feature == GaiaConstants.FEATURE_TOUCHV3) {
                when (command) {
                    GaiaConstants.CMD_TOUCH3_GET_DEFAULT_ACTION -> {
                        val actions = GaiaCommands.decodeTouchNibbleActions(payload, 7)
                        if (actions != null) {
                            Log.d(TAG, "TOUCHV3 default actions RX=" + actions.contentToString())
                            ExtendedFeaturesState.onTouch3DefaultActions(actions)
                            probe.onFeatureResponseSeen(GaiaConstants.FEATURE_TOUCHV3)
                            deviceControlCallbackProvider()?.let { cb ->
                                handler.post { cb.onTouch3DefaultActionsResult(actions) }
                            }
                        }
                    }
                    GaiaConstants.CMD_TOUCH3_GET_CURRENT_ACTION -> {
                        val actions = GaiaCommands.decodeTouchNibbleActions(payload, 7)
                        if (actions != null) {
                            Log.d(TAG, "TOUCHV3 current actions RX=" + actions.contentToString())
                            ExtendedFeaturesState.onTouch3CurrentActions(actions)
                            probe.onFeatureResponseSeen(GaiaConstants.FEATURE_TOUCHV3)
                            deviceControlCallbackProvider()?.let { cb ->
                                handler.post { cb.onTouch3CurrentActionsResult(actions) }
                            }
                        }
                    }
                    GaiaConstants.CMD_TOUCH3_SET_CURRENT_ACTION -> {
                        if (type == GaiaConstants.TYPE_RESPONSE) {
                            Log.d(TAG, "TOUCHV3 current actions SET ACK payload=" + AppLog.hex(payload))
                            onExtraFeatureSetAck(feature, command)
                        }
                    }
                }
            } else if (feature == GaiaConstants.FEATURE_VOICE) {
                when (command) {
                    GaiaConstants.CMD_VOICE_GET_CONF -> {
                        val conf = GaiaCommands.parseVoiceConf(payload)
                        if (conf != null) {
                            Log.d(TAG, "VOICE conf RX enabled=${conf.enabled} vol=${conf.volume} idx=${conf.index}")
                            AppLog.d(TAG, "voiceConf RX enabled=${conf.enabled} vol=${conf.volume} idx=${conf.index} raw=${AppLog.hex(payload)}")
                            probe.onFeatureResponseSeen(GaiaConstants.FEATURE_VOICE)
                            if (ExtendedFeaturesState.onVoiceConfFromDevice(conf)) {
                                deviceControlCallbackProvider()?.let { cb ->
                                    handler.post { cb.onVoiceConfResult(conf) }
                                }
                            } else {
                                AppLog.d(TAG, "voiceConf GET suppressed (SET pending) vol=${conf.volume}")
                            }
                        } else {
                            // 官方 V3VoicePlugin(Lhg5;.B): size <= 2 为旧版 voiceIndex，不可当作 enabled/volume 覆盖状态
                            Log.d(TAG, "VOICE GET non-V2 payload len=${payload.size} raw=${AppLog.hex(payload)}")
                            AppLog.d(TAG, "voiceConf GET short len=${payload.size} raw=${AppLog.hex(payload)}")
                        }
                    }
                    GaiaConstants.CMD_VOICE_SET_CONF -> {
                        if (type == GaiaConstants.TYPE_RESPONSE) {
                            // 官方 V3VoicePlugin(Lhg5;.B) 忽略 cmd=2 响应体；始终记录原始字节并回读 cmd=1，
                            // 避免将 1B 状态码（如 0x00=OK）误解析为 enabled=false 而导致开关异常关闭。
                            Log.d(TAG, "VOICE SET ACK len=${payload.size} raw=${AppLog.hex(payload)} -> readback")
                            AppLog.d(TAG, "voiceConf SET ACK len=${payload.size} raw=${AppLog.hex(payload)}")
                            onExtraFeatureSetAck(feature, command)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "handlePacket error", e)
        }
    }

    /** 解析 Moondrop 私有协议响应帧：[0xA5][0x01][frameType][msgId][seq][len][payload] */
    fun handleSrcPacket(value: ByteArray) {
        try {
            if (value.size < 6) return
            AppLog.d(TAG, "SRC RX " + AppLog.hex(value))
            if ((value[0].toInt() and 0xFF) != 0xA5 || (value[1].toInt() and 0xFF) != 0x01) return
            val frameType = value[2].toInt() and 0xFF
            val msgId = value[3].toInt() and 0xFF
            val seq = value[4].toInt() and 0xFF
            val len = value[5].toInt() and 0xFF
            val payload = if (value.size > 6)
                value.copyOfRange(6, Math.min(value.size, 6 + len)) else ByteArray(0)
            Log.d(TAG, "SRC RX type=" + frameType + " msg=0x" + Integer.toHexString(msgId) +
                    " seq=" + seq + " " + payload.contentToString())
        } catch (e: Exception) {
            Log.e(TAG, "src packet error", e)
        }
    }

    private fun parseBatteryLevels(payload: ByteArray) {
        if (payload.size < 2 || payload.size % 2 != 0) return
        probe.onFeatureResponseSeen(GaiaConstants.FEATURE_BATTERY)
        var leftLevel = -1
        var rightLevel = -1
        var i = 0
        while (i + 1 < payload.size) {
            val id = payload[i].toInt() and 0xFF
            val level = payload[i + 1].toInt() and 0xFF
            val validLevel = if (level in 0..100) level else -1
            Log.d(TAG, "battery id=" + id + " level=" + level)
            when (id) {
                1 -> leftLevel = validLevel
                2 -> rightLevel = validLevel
            }
            callbackProvider()?.let { cb ->
                handler.post { cb.onBatteryLevel(id, validLevel) }
            }
            i += 2
        }
        // alpha2.31: 缺失组件保留旧值，避免电量显示跳动
        try {
            batteryBroadcastSender(leftLevel, rightLevel)
        } catch (_: Throwable) { }
    }

    private fun parseAncMode(payload: ByteArray, explicitPath: Int? = null) {
        if (payload.isEmpty()) return
        val dev = payload[0].toInt() and 0xFF
        val path = explicitPath ?: if (probe.ancPath == GaiaCommands.ANC_PATH_UNKNOWN)
            GaiaCommands.ANC_PATH_AUDIO_CURATION else probe.ancPath
        val setMap = ancMapProvider()
        val getMap = ancGetMapProvider()
        val mode = GaiaCommands.ancUiFromDev(path, dev, setMap, getMap)
        Log.d(TAG, "anc mode path=" + probe.ancPath + " dev=" + dev + " ui=" + mode +
                " setMap=" + setMap.contentToString() +
                " getMap=" + (getMap?.contentToString() ?: "null"))
        AppLog.d(TAG, "ancModeParse path=" + probe.ancPath + " dev=" + dev + " ui=" + mode)
        if (mode >= 0) {
            val ancCb = ancCallbackProvider()
            if (ancCb != null) {
                handler.post { ancCb.onAncModeResult(mode) }
            } else {
                callbackProvider()?.let { cb ->
                    handler.post { cb.onAncMode(mode) }
                }
            }
        }
    }
    /** 增益 feature：默认 15，部分型号（布丁）为 0x1E —— 以型号档案为准。 */
    private fun isGainFeature(feature: Int): Boolean {
        if (feature == GaiaConstants.FEATURE_DAC_GAIN) return true
        val name = runCatching { GaiaBleClient.getInstance().getConnectedDeviceName() }.getOrNull()
        return feature == AncProfileLib.gainFeatureFor(name)
    }

    /** 指示灯 feature：默认 19，部分型号（布丁）为 0x26。 */
    private fun isLedFeature(feature: Int): Boolean {
        if (feature == GaiaConstants.FEATURE_LED) return true
        val name = runCatching { GaiaBleClient.getInstance().getConnectedDeviceName() }.getOrNull()
        return feature == AncProfileLib.ledFeatureFor(name)
    }

}
