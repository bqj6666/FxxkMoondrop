package com.fxxkmoondrop.secret

/**
 * 官方服务命令库 —— 完整逆向自 Moondrop 官方 App 内嵌高通 gaiaclient（GAIA V3 / QTiL）
 * 以及 Moondrop 私有 BleSourceSwitch 协议（9ECAxxxx 服务）。
 *
 * 全部命令/枚举/帧构造均已对照官方源码逐条核实，供上层（ANC、风噪、EQ、蓝牙协议、
 * 音源切换等）后续调用。纯字节构造，无 Android 依赖。
 */
object GaiaCommands {

    // ============================================================
    // 1. QTiL Feature ID（GAIA V3 commandValue = (feature<<9)|(type<<7)|cmd）
    // ============================================================
    const val F_BASIC = 0
    const val F_EARBUD = 1
    const val F_ANC = 2            // ANC V1
    const val F_VOICE_UI = 3
    const val F_DEBUG = 4
    const val F_MUSIC_PROCESSING = 5 // EQ
    const val F_UPGRADE = 6
    const val F_HANDSET_SERVICE = 7
    const val F_AUDIO_CURATION = 8   // 风噪/透传/自动透传/防啸叫/噪声识别
    const val F_EARBUD_FIT = 9
    const val F_VOICE_PROCESSING = 10
    const val F_GESTURE_CONFIGURATION = 11 // 触控手势
    const val F_STATISTICS = 12
    const val F_BATTERY = 13
    const val F_VOICE = 14
    const val F_DAC_GAIN = 15
    const val F_CODEC_TYPE = 16      // LC3/LDAC/LHDC 蓝牙协议
    const val F_LIGHT_SENSOR = 17
    const val F_SPATIAL_AUDIO = 18   // 空间音频/头部追踪
    const val F_LED = 19
    const val F_ONEBRINGTWO = 20
    const val F_BT_ADDRESS = 21
    const val F_TOUCHV2 = 22
    const val F_AUDIO_RESOURCE = 23
    const val F_POWER_CONTROL = 24   // 关机
    const val F_POWER_TIMEOUT = 25
    const val F_TOUCHV3 = 26
    const val F_DYBASS = 27          // 动态低音
    const val F_AUDIO_FILE_STORAGE = 29
    const val F_LR_CHANNEL = 30      // 左右声道反转
    const val F_TOUCHV4 = 31         // 触控 V4
    const val F_ANC_V2 = 32          // ANC V2
    const val F_ANC_V3 = 33          // ANC V3
    const val F_FIND_EARBUD = 34     // 查找耳机
    const val F_DUAL_MIC_ENC = 35    // 双麦降噪

    // ============================================================
    // 2. BASIC(0)
    // ============================================================
    const val C_BASIC_GET_GAIA_VERSION = 0
    const val C_BASIC_GET_SUPPORTED_FEATURES = 1
    const val C_BASIC_GET_SUPPORTED_FEATURES_NEXT = 2
    const val C_BASIC_GET_SERIAL_NUMBER = 3
    const val C_BASIC_GET_VARIANT = 4
    const val C_BASIC_GET_APPLICATION_VERSION = 5
    const val C_BASIC_REGISTER_NOTIFICATION = 7
    const val C_BASIC_CANCEL_NOTIFICATION = 8
    const val C_BASIC_DATA_TRANSFER_SETUP = 9
    const val C_BASIC_DATA_TRANSFER_GET = 10
    const val C_BASIC_GET_EARBUD_COLOR = 18
    const val C_BASIC_GET_EARBUD_LANG = 19
    const val C_BASIC_GET_EARBUD_SN_L = 20
    const val C_BASIC_GET_EARBUD_SN_R = 21
    const val C_BASIC_GET_TWS_CONNECTION_STATUS = 22

    // ============================================================
    // 3. EARBUD(1)
    // ============================================================
    const val C_EARBUD_GET_WHAT_PRIMARY_IS = 0
    const val C_EARBUD_GET_SECONDARY_SERIAL_NUMBER = 1
    const val C_EARBUD_GET_CURRENT_BUTTON_ACTION = 2
    const val C_EARBUD_SET_EARDBUD_BUTTON_ACTION = 3

    // ============================================================
    // 4. ANC V1(2)
    // ============================================================
    const val C_ANC1_GET_ANC_STATE = 1
    const val C_ANC1_SET_ANC_STATE = 2
    const val C_ANC1_GET_NUM_ANC_MODES = 3
    const val C_ANC1_GET_CURRENT_ANC_MODE = 4
    const val C_ANC1_SET_ANC_MODE = 5
    const val C_ANC1_GET_CONFIGURED_LEAKTHROUGH_GAIN = 6
    const val C_ANC1_SET_LEAKTHROUGH_GAIN = 7

    // ============================================================
    // 5. AUDIO_CURATION(8)：风噪/透传/自动透传/防啸叫/噪声识别
    // ============================================================
    const val C_AC_V1_GET_AC_STATE = 0
    const val C_AC_V1_SET_AC_STATE = 1
    const val C_AC_V1_GET_MODES_COUNT = 2
    const val C_AC_V1_GET_CURRENT_MODE = 3
    const val C_AC_V1_SET_MODE = 4
    const val C_AC_V1_GET_GAIN = 5
    const val C_AC_V1_SET_GAIN = 6
    const val C_AC_V1_GET_TOGGLE_CONFIGURATION_COUNT = 7
    const val C_AC_V1_GET_TOGGLE_CONFIGURATION = 8
    const val C_AC_V1_SET_TOGGLE_CONFIGURATION = 9
    const val C_AC_V1_GET_SCENARIO_CONFIGURATION = 10
    const val C_AC_V1_SET_SCENARIO_CONFIGURATION = 11
    const val C_AC_V1_GET_DEMO_SUPPORT = 12
    const val C_AC_V1_GET_DEMO_STATE = 13
    const val C_AC_V1_SET_DEMO_STATE = 14
    const val C_AC_V1_GET_ADAPTATION_STATE = 15
    const val C_AC_V1_SET_ADAPTATION = 16
    const val C_AC_V2_GET_LEAKTHROUGH_GAIN_CONFIGURATION = 17
    const val C_AC_V2_GET_LEAKTHROUGH_GAIN_STEP = 18
    const val C_AC_V2_SET_LEAKTHROUGH_GAIN_STEP = 19
    const val C_AC_V2_GET_LEFT_RIGHT_BALANCE = 20
    const val C_AC_V2_SET_LEFT_RIGHT_BALANCE = 21
    const val C_AC_V2_GET_WIND_NOISE_REDUCTION_SUPPORT = 22
    const val C_AC_V2_GET_WIND_NOISE_DETECTION_STATE = 23
    const val C_AC_V2_SET_WIND_NOISE_DETECTION_STATE = 24
    const val C_AC_V4_GET_AUTO_TRANSPARENCY_SUPPORT = 25
    const val C_AC_V4_GET_AUTO_TRANSPARENCY_STATE = 26
    const val C_AC_V4_SET_AUTO_TRANSPARENCY_STATE = 27
    const val C_AC_V4_GET_AUTO_TRANSPARENCY_RELEASE_TIME = 28
    const val C_AC_V4_SET_AUTO_TRANSPARENCY_RELEASE_TIME = 29
    const val C_AC_V5_GET_HOWLING_DETECTION_SUPPORT = 30
    const val C_AC_V5_GET_HOWLING_DETECTION_STATE = 31
    const val C_AC_V5_SET_HOWLING_DETECTION_STATE = 32
    const val C_AC_V5_GET_FEEDBACK_GAIN = 33
    const val C_AC_V6_GET_NOISE_ID_SUPPORT = 34
    const val C_AC_V6_GET_NOISE_ID_STATE = 35
    const val C_AC_V6_SET_NOISE_ID_STATE = 36
    const val C_AC_V6_GET_NOISE_ID_CATEGORY = 37
    const val C_AC_V7_GET_ADVERSE_ACOUSTIC_HANDLER_SUPPORT = 38
    const val C_AC_V7_GET_ADVERSE_ACOUSTIC_HANDLER_STATE = 39
    const val C_AC_V7_SET_ADVERSE_ACOUSTIC_HANDLER_STATE = 40
    const val C_AC_V7_GET_CURRENT_ANC_SWITCH_CONF = 41
    const val C_AC_V7_SET_ANC_SWITCH_CONF = 42

    // ============================================================
    // 6. GESTURE_CONFIGURATION(11)：触控手势自定义
    // ============================================================
    const val C_GEST_GET_NUMBER_OF_TOUCHPADS = 0
    const val C_GEST_GET_SUPPORTED_GESTURES = 1
    const val C_GEST_GET_SUPPORTED_CONTEXTS = 2
    const val C_GEST_GET_SUPPORTED_ACTIONS = 3
    const val C_GEST_GET_CONFIGURATION_FOR_GESTURE = 4
    const val C_GEST_SET_CONFIGURATION_FOR_GESTURE = 5
    const val C_GEST_RESET_CONFIGURATION_TO_DEFAULT = 6

    // ============================================================
    // 7. BATTERY(13)
    // ============================================================
    const val C_BATT_GET_SUPPORTED_BATTERIES = 0
    const val C_BATT_GET_BATTERY_LEVELS = 1

    // ============================================================
    // 8. MUSIC_PROCESSING(5)：EQ
    // ============================================================
    const val C_EQ_GET_EQ_STATE = 0
    const val C_EQ_GET_AVAILABLE_EQ_PRE_SETS = 1
    const val C_EQ_GET_EQ_SET = 2
    const val C_EQ_SET_EQ_SET = 3
    const val C_EQ_GET_USER_SET_NUMBER_OF_BANDS = 4
    const val C_EQ_GET_USER_SET_CONFIGURATION = 5
    const val C_EQ_SET_USER_SET_CONFIGURATION = 6
    const val C_EQ_SET_USER_SET_STORAGE = 7
    const val C_EQ_SET_NV_ID = 8

    // ============================================================
    // 9. CODEC_TYPE(16)：蓝牙协议（LC3/LDAC/LHDC）
    // ============================================================
    const val C_CODEC_GET_LC3_STATE = 1
    const val C_CODEC_GET_LDAC_STATE = 2
    const val C_CODEC_SET_LC3_STATE = 3
    const val C_CODEC_SET_LDAC_STATE = 4
    const val C_CODEC_GET_LHDC_STATE = 5
    const val C_CODEC_SET_LHDC_STATE = 6

    // ============================================================
    // 10. 其他功能 feature
    // ============================================================
    const val C_DAC_GET_GAIN = 1
    const val C_DAC_SET_GAIN = 2
    const val C_SPATIAL_GET_SPATIAL_AUDIO_STATE = 1
    const val C_SPATIAL_SET_SPATIAL_AUDIO_STATE = 2
    const val C_SPATIAL_GET_HEAD_TRACKING_STATE = 3
    const val C_SPATIAL_SET_HEAD_TRACKING_AUDIO_STATE = 4
    const val C_LED_GET_LED_STATE = 1
    const val C_LED_SET_LED_STATE = 2
    const val C_DYBASS_GET_DYBASS_STATE = 1
    const val C_DYBASS_SET_DYBASS_STATE = 2
    const val C_LR_GET_IF_LR_CHANNEL_REVERSED = 1
    const val C_LR_SET_IF_LR_CHANNEL_REVERSED = 2
    const val C_POWER_SET_PWR_OFF = 1

    // ============================================================
    // 10b. ONEBRINGTWO(20)：水月雨私有双设备连接（官方 ul3 / sl3 / rl3 / ja1）
    // ============================================================
    const val C_OBT_GET_STATE = 1
    const val C_OBT_SET_STATE = 2
    const val C_OBT_GET_TIMEOUT = 3
    const val C_OBT_SET_TIMEOUT = 4
    const val C_OBT_GET_CURRENT_DEVICE = 5
    const val C_OBT_GET_CURRENT_DEVICE_NEXT = 6
    const val C_OBT_DISCONNECT_DEVICE = 7

    // BT_ADDRESS(21)（官方 we5）
    const val C_BT_ADDR_GET = 1
    const val C_BT_ADDR_SET = 2

    // VOICE(14)（官方 V3VoicePlugin：提示音开关 + 音量 0..100 + 索引）
    const val C_VOICE_GET_CONF = 1
    const val C_VOICE_SET_CONF = 2
    const val VOICE_VOLUME_MAX = 100

    // DUAL_MIC_ENC(35)（官方 Laf5;）
    const val C_DMIC_GET_STATE = 1
    const val C_DMIC_SET_STATE = 2

    // FIND_EARBUD(34)（官方 Lff5; + Lua1;.c: 0=left, 1=right, 2=both）
    const val C_FIND_RING = 1
    const val C_FIND_STOP = 2
    const val FIND_TARGET_LEFT = 0
    const val FIND_TARGET_RIGHT = 1
    const val FIND_TARGET_BOTH = 2

    // ANC_V3(33)（官方 Loe5;）
    const val C_ANC3_NOTIFY_ANTI_WIND = 1
    const val C_ANC3_NOTIFY_SWITCH_CONF = 2
    const val C_ANC3_GET_CURRENT_MODE = 3
    const val C_ANC3_SET_CURRENT_MODE = 4
    const val C_ANC3_GET_ANTI_WIND = 5
    const val C_ANC3_SET_ANTI_WIND = 6
    const val C_ANC3_GET_SWITCH_CONF = 41
    const val C_ANC3_SET_SWITCH_CONF = 42

    // TOUCHV2(22)（官方 Lag5; + Lr15; + Lxi4;）
    const val C_TOUCH2_GET_DEFAULT_ACTION = 1
    const val C_TOUCH2_GET_CURRENT_ACTION = 2
    const val C_TOUCH2_SET_CURRENT_ACTION = 3

    // TOUCHV3(26)（官方 Lcg5; + Ls15; + Lrc2;）
    const val C_TOUCH3_GET_DEFAULT_ACTION = 1
    const val C_TOUCH3_GET_CURRENT_ACTION = 2
    const val C_TOUCH3_SET_CURRENT_ACTION = 3

    // TOUCHV4(31)（官方 Leg5; + Lr15;）
    const val C_TOUCH4_GET_KNOCK_STATE = 1
    const val C_TOUCH4_SET_KNOCK_STATE = 2
    const val C_TOUCH4_DEFAULT_ACTION = 3
    const val C_TOUCH4_GET_CURRENT_ACTION = 4
    const val C_TOUCH4_SET_CURRENT_ACTION = 5

    // ============================================================
    // 11. ANC V2(32)（Moondrop AncV2Handler 使用的版本）
    // ============================================================
    const val C_ANC2_GET_CURRENT_MODE = 3
    const val C_ANC2_SET_CURRENT_MODE = 4
    const val C_ANC2_GET_CURRENT_ANC_SWITCH_CONF = 41
    const val C_ANC2_SET_ANC_SWITCH_CONF = 42

    // ANC V2 模式（官方 AncV2Handler 常量）
    const val ANC2_MODE_OFF = 0
    const val ANC2_MODE_ON = 1
    const val ANC2_MODE_TRANSPARENT = 2
    const val ANC2_MODE_ANTI_WIND = 3
    const val ANC2_MODE_ADAPTIVE = 4
    const val ANC2_MODE_LIVE = 5

    // ANC 开关配置字段（SWITCH_CONF payload 顺序，核自官方 Lnd;.c / Ltd;.c）
    @JvmField
    val ANC2_SWITCH_CONF_FIELDS = arrayOf("STATE", "ANC_ON", "ANC_OFF", "TP", "ORDER")

    // 官方 Lw0;（byte[0..3] 开关枚举）
    const val SWITCH_CONF_DISABLED = 0
    const val SWITCH_CONF_ENABLED = 1
    const val SWITCH_CONF_UNSET = 0xFF

    // 官方 Ly0;（byte[4] ANC 切换顺序枚举）
    const val SWITCH_ORDER_ON_OFF_TP = 0
    const val SWITCH_ORDER_OFF_ON_TP = 1
    const val SWITCH_ORDER_TP_ON_OFF = 2
    const val SWITCH_ORDER_ON_TP_OFF = 3
    const val SWITCH_ORDER_OFF_TP_ON = 4
    const val SWITCH_ORDER_TP_OFF_ON = 5

    // ANC V1 状态
    const val ANC1_STATE_DISABLE = 0
    const val ANC1_STATE_ENABLE = 1

    // 风噪检测状态（WindNoiseReductionState）
    const val WIND_NOT_DETECTED = 0
    const val WIND_DETECTED = 1

    // 耳塞位置（LeftRightBalance）
    const val POS_LEFT = 0
    const val POS_RIGHT = 1

    // ============================================================
    // 12. GAIA V3 包构造
    //    [vendor 2B BE][commandValue 2B BE][payload]
    //    commandValue = (feature << 9) | (type << 7) | command
    // ============================================================
    const val GAIA_VENDOR = 0x1D
    const val TYPE_COMMAND = 0
    const val TYPE_NOTIFICATION = 1
    const val TYPE_RESPONSE = 2

    @JvmStatic
    fun v3Packet(feature: Int, command: Int, payload: ByteArray?): ByteArray =
            v3PacketVendor(GAIA_VENDOR, feature, TYPE_COMMAND, command, payload)

    @JvmStatic
    fun v3PacketVendor(vendor: Int, feature: Int, type: Int, command: Int, payload: ByteArray?): ByteArray {
        val cmdValue = (feature shl 9) or (type shl 7) or (command and 0x7F)
        val p = payload ?: ByteArray(0)
        val out = ByteArray(4 + p.size)
        out[0] = ((vendor shr 8) and 0xFF).toByte()
        out[1] = (vendor and 0xFF).toByte()
        out[2] = ((cmdValue shr 8) and 0xFF).toByte()
        out[3] = (cmdValue and 0xFF).toByte()
        if (p.isNotEmpty()) System.arraycopy(p, 0, out, 4, p.size)
        return out
    }

    // ============================================================
    // 13. Moondrop 私有 BleSourceSwitch 协议（9ECAxxxx）
    //     帧: [0xA5][0x01][frameType][commandId][seq][payloadLen][payload<=14]
    // ============================================================
    const val SRC_SERVICE = "9eca0000-7f3a-4f32-9a38-a91b2c6e0100"
    const val SRC_COMMAND = "9eca0001-7f3a-4f32-9a38-a91b2c6e0100"
    const val SRC_RESPONSE = "9eca0002-7f3a-4f32-9a38-a91b2c6e0100"
    const val SRC_NOTIFICATION = "9eca0003-7f3a-4f32-9a38-a91b2c6e0100"
    const val SRC_CAPABILITY = "9eca0004-7f3a-4f32-9a38-a91b2c6e0100"
    const val SRC_FW_INFO = "9eca0005-7f3a-4f32-9a38-a91b2c6e0100"
    const val SRC_CCCD = "00002902-0000-1000-8000-00805f9b34fb"

    const val SRC_FRAME_COMMAND = 1
    const val SRC_FRAME_RESPONSE = 2
    const val SRC_FRAME_NOTIFICATION = 3

    // 音源（BleSourceSwitchFrames.SourceId）
    const val SRC_ID_BLUETOOTH = 0
    const val SRC_ID_USB_AUDIO = 1
    const val SRC_ID_WIRELESS_2_4G = 2
    const val SRC_ID_AUX_LINE_IN = 3
    const val SRC_ID_OPTICAL_SPDIF = 4
    const val SRC_ID_COAXIAL = 5
    const val SRC_ID_HDMI_ARC = 6
    const val SRC_ID_LOCAL_PLAYER = 7
    const val SRC_ID_AUTO_SELECT = 127
    const val SRC_ID_NO_SIGNAL = 254
    const val SRC_ID_UNKNOWN = 255

    // 设置选项（SetOption 位掩码）
    const val SRC_OPT_PERSIST_DEFAULT = 1
    const val SRC_OPT_MUTE_DURING_SWITCH = 4
    const val SRC_OPT_NO_BT_AUTO_RESUME = 8

    // 命令（BleSourceCommand）
    const val SRC_CMD_GET_AUDIO_SOURCE = 1
    const val SRC_CMD_SET_AUDIO_SOURCE = 2
    const val SRC_CMD_GET_CAPABILITY = 3
    const val SRC_CMD_GET_FW_VERSION = 4
    const val SRC_CMD_GET_DEVICE_VOLUME = 5
    const val SRC_CMD_SET_DEVICE_VOLUME = 6
    const val SRC_CMD_GET_PRESET_EQ = 7
    const val SRC_CMD_SET_PRESET_EQ = 8
    const val SRC_CMD_GET_PEQ_CONFIG = 9
    const val SRC_CMD_SET_PEQ_PREGAIN = 10
    const val SRC_CMD_GET_PEQ_POINT = 11
    const val SRC_CMD_SET_PEQ_POINT = 12
    const val SRC_CMD_COMMIT_PEQ = 13
    const val SRC_CMD_GET_MIC_GAIN = 14
    const val SRC_CMD_SET_MIC_GAIN = 15
    const val SRC_CMD_GET_EARBUD_COLOR = 18
    const val SRC_CMD_GET_EARBUD_LANGUAGE = 19
    const val SRC_CMD_GET_EARBUD_SN_LEFT = 20
    const val SRC_CMD_GET_EARBUD_SN_RIGHT = 21
    const val SRC_CMD_PING = 127

    // 通知 ID（BleSourceNotificationId）
    const val SRC_NOTIF_AUDIO_SOURCE_CHANGED = 129
    const val SRC_NOTIF_SWITCH_STATE_CHANGED = 130
    const val SRC_NOTIF_CAPABILITY_CHANGED = 131
    const val SRC_NOTIF_VOLUME_CHANGED = 133
    const val SRC_NOTIF_PRESET_EQ_CHANGED = 134
    const val SRC_NOTIF_PEQ_COMMITTED = 135
    const val SRC_NOTIF_MIC_GAIN_CHANGED = 136

    /** 构造私有协议命令帧 */
    @JvmStatic
    fun srcCommand(cmd: Int, seq: Int, payload: ByteArray?): ByteArray {
        val p = payload ?: ByteArray(0)
        require(p.size <= 14) { "payload > 14 bytes" }
        val out = ByteArray(6 + p.size)
        out[0] = 0xA5.toByte()
        out[1] = 0x01
        out[2] = SRC_FRAME_COMMAND.toByte()
        out[3] = cmd.toByte()
        out[4] = seq.toByte()
        out[5] = p.size.toByte()
        if (p.isNotEmpty()) System.arraycopy(p, 0, out, 6, p.size)
        return out
    }

    /** 查询当前音源 */
    @JvmStatic fun srcGetAudioSource(seq: Int): ByteArray = srcCommand(SRC_CMD_GET_AUDIO_SOURCE, seq, null)

    /** 切换音源：sourceId + options + fade(0-60)，官方默认 options=0 fade=5 */
    @JvmStatic
    fun srcSetAudioSource(seq: Int, sourceId: Int, options: Int, fadeSec0: Int): ByteArray {
        var fadeSec = fadeSec0
        if (fadeSec < 0) fadeSec = 0
        if (fadeSec > 60) fadeSec = 60
        return srcCommand(SRC_CMD_SET_AUDIO_SOURCE, seq,
                byteArrayOf(sourceId.toByte(), options.toByte(), fadeSec.toByte()))
    }

    /** 切换音源（默认选项：不持久化、不静音、自动恢复） */
    @JvmStatic fun srcSetAudioSource(seq: Int, sourceId: Int): ByteArray =
            srcSetAudioSource(seq, sourceId, 0, 5)

    /** 查询能力页 */
    @JvmStatic fun srcGetCapability(seq: Int, page: Int): ByteArray =
            srcCommand(SRC_CMD_GET_CAPABILITY, seq, byteArrayOf(page.toByte()))

    /** 查询固件版本 */
    @JvmStatic fun srcGetFirmwareVersion(seq: Int): ByteArray = srcCommand(SRC_CMD_GET_FW_VERSION, seq, null)

    /** 查询设备音量 */
    @JvmStatic fun srcGetDeviceVolume(seq: Int): ByteArray = srcCommand(SRC_CMD_GET_DEVICE_VOLUME, seq, null)

    /** 设置设备音量（left,right 0-255，mute 0/1） */
    @JvmStatic fun srcSetDeviceVolume(seq: Int, left: Int, right: Int, mute: Int): ByteArray =
            srcCommand(SRC_CMD_SET_DEVICE_VOLUME, seq,
                    byteArrayOf(left.toByte(), right.toByte(), mute.toByte()))

    /** 查询预设 EQ 列表 */
    @JvmStatic fun srcGetPresetEq(seq: Int): ByteArray = srcCommand(SRC_CMD_GET_PRESET_EQ, seq, null)

    /** 设置预设 EQ（presetIndex） */
    @JvmStatic fun srcSetPresetEq(seq: Int, presetIndex: Int): ByteArray =
            srcCommand(SRC_CMD_SET_PRESET_EQ, seq, byteArrayOf(presetIndex.toByte()))

    /** 查询 PEQ 配置 */
    @JvmStatic fun srcGetPeqConfig(seq: Int): ByteArray = srcCommand(SRC_CMD_GET_PEQ_CONFIG, seq, null)

    /** 设置 PEQ 前置增益（委托 BleSourceProtocol 保留 s16le 与 USER_PEQ_PRESET） */
    @JvmStatic fun srcSetPeqPregain(seq: Int, pregain: Int): ByteArray =
            BleSourceProtocol.cmdSetPeqPregain(seq, pregain)

    /** 查询 PEQ 点 */
    @JvmStatic fun srcGetPeqPoint(seq: Int, point: Int): ByteArray =
            BleSourceProtocol.cmdGetPeqPoint(seq, point)

    /** 设置 PEQ 点（委托 BleSourceProtocol 保留 16 位 freq/gain/q） */
    @JvmStatic fun srcSetPeqPoint(seq: Int, index: Int, freq: Int, gain: Int, q: Int, filterType: Int): ByteArray =
            BleSourceProtocol.cmdSetPeqPoint(seq, index, freq, gain, q, filterType)

    /** 提交 PEQ（委托 BleSourceProtocol 保留 16 位 revision） */
    @JvmOverloads
    @JvmStatic fun srcCommitPeq(seq: Int, type: Int, revision: Int = 0): ByteArray =
            BleSourceProtocol.cmdCommitPeq(seq, type, revision)

    /** 查询麦克风增益 */
    @JvmStatic fun srcGetMicGain(seq: Int): ByteArray = BleSourceProtocol.cmdGetMicGain(seq)

    /** 设置麦克风增益（委托 BleSourceProtocol 保留 s16le） */
    @JvmStatic fun srcSetMicGain(seq: Int, gain: Int): ByteArray =
            BleSourceProtocol.cmdSetMicGain(seq, gain)

    /** 查询耳机颜色/语言/SN */
    @JvmStatic fun srcGetEarbudColor(seq: Int): ByteArray = srcCommand(SRC_CMD_GET_EARBUD_COLOR, seq, null)
    @JvmStatic fun srcGetEarbudLanguage(seq: Int): ByteArray = srcCommand(SRC_CMD_GET_EARBUD_LANGUAGE, seq, null)
    @JvmOverloads
    @JvmStatic fun srcGetEarbudSnLeft(seq: Int, offset: Int = 0): ByteArray =
            BleSourceProtocol.cmdGetEarbudSnLeft(seq, offset)
    @JvmOverloads
    @JvmStatic fun srcGetEarbudSnRight(seq: Int, offset: Int = 0): ByteArray =
            BleSourceProtocol.cmdGetEarbudSnRight(seq, offset)

    /** Ping */
    @JvmStatic fun srcPing(seq: Int): ByteArray = srcCommand(SRC_CMD_PING, seq, null)

    // ============================================================
    // 14. 便捷高层封装（对 GaiaBleClient 暴露的语义化方法）
    // ============================================================

    /** 查询当前 ANC V2 模式 */
    @JvmStatic fun anc2GetMode(): ByteArray = v3Packet(F_ANC_V2, C_ANC2_GET_CURRENT_MODE, null)

    /** 设置 ANC V2 模式：0=关闭 1=降噪 3=抗风噪 */
    @JvmStatic fun anc2SetMode(mode: Int): ByteArray =
            v3Packet(F_ANC_V2, C_ANC2_SET_CURRENT_MODE, byteArrayOf(mode.toByte()))

    /** 查询 ANC 开关配置 */
    @JvmStatic fun anc2GetSwitchConf(): ByteArray = v3Packet(F_ANC_V2, C_ANC2_GET_CURRENT_ANC_SWITCH_CONF, null)

    /** 设置 ANC 开关配置：STATE + ANC_ON + ANC_OFF + TP + ORDER 五个字段 */
    @JvmStatic fun anc2SetSwitchConf(conf5: ByteArray): ByteArray =
            v3Packet(F_ANC_V2, C_ANC2_SET_ANC_SWITCH_CONF, conf5)

    /** 风噪：查询当前检测状态（AUDIO_CURATION V2） */
    @JvmStatic fun windGetDetectionState(): ByteArray =
            v3Packet(F_AUDIO_CURATION, C_AC_V2_GET_WIND_NOISE_DETECTION_STATE, null)

    /** 风噪：设置检测开关（state: 0=关 1=开） */
    @JvmStatic fun windSetDetectionState(state: Int): ByteArray =
            v3Packet(F_AUDIO_CURATION, C_AC_V2_SET_WIND_NOISE_DETECTION_STATE, byteArrayOf(state.toByte()))

    /** 风噪：查询是否支持 */
    @JvmStatic fun windGetSupport(): ByteArray =
            v3Packet(F_AUDIO_CURATION, C_AC_V2_GET_WIND_NOISE_REDUCTION_SUPPORT, null)

    /** 透传增益步进 */
    @JvmStatic fun acGetLeakthroughGainStep(): ByteArray =
            v3Packet(F_AUDIO_CURATION, C_AC_V2_GET_LEAKTHROUGH_GAIN_STEP, null)
    @JvmStatic fun acSetLeakthroughGainStep(step: Int): ByteArray =
            v3Packet(F_AUDIO_CURATION, C_AC_V2_SET_LEAKTHROUGH_GAIN_STEP, byteArrayOf(step.toByte()))

    /** 左右平衡：[position(0=左,1=右)][gain] */
    @JvmStatic fun acGetLeftRightBalance(): ByteArray =
            v3Packet(F_AUDIO_CURATION, C_AC_V2_GET_LEFT_RIGHT_BALANCE, null)
    @JvmStatic fun acSetLeftRightBalance(position: Int, gain: Int): ByteArray =
            v3Packet(F_AUDIO_CURATION, C_AC_V2_SET_LEFT_RIGHT_BALANCE,
                    byteArrayOf(position.toByte(), gain.toByte()))

    /** 自动透传 */
    @JvmStatic fun acGetAutoTransparencySupport(): ByteArray =
            v3Packet(F_AUDIO_CURATION, C_AC_V4_GET_AUTO_TRANSPARENCY_SUPPORT, null)
    @JvmStatic fun acGetAutoTransparencyState(): ByteArray =
            v3Packet(F_AUDIO_CURATION, C_AC_V4_GET_AUTO_TRANSPARENCY_STATE, null)
    @JvmStatic fun acSetAutoTransparencyState(state: Int): ByteArray =
            v3Packet(F_AUDIO_CURATION, C_AC_V4_SET_AUTO_TRANSPARENCY_STATE, byteArrayOf(state.toByte()))
    @JvmStatic fun acGetAutoTransparencyReleaseTime(): ByteArray =
            v3Packet(F_AUDIO_CURATION, C_AC_V4_GET_AUTO_TRANSPARENCY_RELEASE_TIME, null)
    @JvmStatic fun acSetAutoTransparencyReleaseTime(time: Int): ByteArray =
            v3Packet(F_AUDIO_CURATION, C_AC_V4_SET_AUTO_TRANSPARENCY_RELEASE_TIME, byteArrayOf(time.toByte()))

    /** 防啸叫 */
    @JvmStatic fun acGetHowlingSupport(): ByteArray =
            v3Packet(F_AUDIO_CURATION, C_AC_V5_GET_HOWLING_DETECTION_SUPPORT, null)
    @JvmStatic fun acGetHowlingState(): ByteArray =
            v3Packet(F_AUDIO_CURATION, C_AC_V5_GET_HOWLING_DETECTION_STATE, null)
    @JvmStatic fun acSetHowlingState(state: Int): ByteArray =
            v3Packet(F_AUDIO_CURATION, C_AC_V5_SET_HOWLING_DETECTION_STATE, byteArrayOf(state.toByte()))

    /** 噪声识别 */
    @JvmStatic fun acGetNoiseIdSupport(): ByteArray =
            v3Packet(F_AUDIO_CURATION, C_AC_V6_GET_NOISE_ID_SUPPORT, null)
    @JvmStatic fun acGetNoiseIdState(): ByteArray =
            v3Packet(F_AUDIO_CURATION, C_AC_V6_GET_NOISE_ID_STATE, null)
    @JvmStatic fun acSetNoiseIdState(state: Int): ByteArray =
            v3Packet(F_AUDIO_CURATION, C_AC_V6_SET_NOISE_ID_STATE, byteArrayOf(state.toByte()))
    @JvmStatic fun acGetNoiseIdCategory(): ByteArray =
            v3Packet(F_AUDIO_CURATION, C_AC_V6_GET_NOISE_ID_CATEGORY, null)

    /** 蓝牙协议（CODEC_TYPE）：LC3/LDAC/LHDC 开关（state 0/1） */
    @JvmStatic fun codecGetLc3(): ByteArray = v3Packet(F_CODEC_TYPE, C_CODEC_GET_LC3_STATE, null)
    @JvmStatic fun codecSetLc3(state: Int): ByteArray =
            v3Packet(F_CODEC_TYPE, C_CODEC_SET_LC3_STATE, byteArrayOf(state.toByte()))
    @JvmStatic fun codecGetLdac(): ByteArray = v3Packet(F_CODEC_TYPE, C_CODEC_GET_LDAC_STATE, null)
    @JvmStatic fun codecSetLdac(state: Int): ByteArray =
            v3Packet(F_CODEC_TYPE, C_CODEC_SET_LDAC_STATE, byteArrayOf(state.toByte()))
    @JvmStatic fun codecGetLhdc(): ByteArray = v3Packet(F_CODEC_TYPE, C_CODEC_GET_LHDC_STATE, null)
    @JvmStatic fun codecSetLhdc(state: Int): ByteArray =
            v3Packet(F_CODEC_TYPE, C_CODEC_SET_LHDC_STATE, byteArrayOf(state.toByte()))

    /** EQ（MUSIC_PROCESSING） */
    @JvmStatic fun eqGetState(): ByteArray = v3Packet(F_MUSIC_PROCESSING, C_EQ_GET_EQ_STATE, null)
    @JvmStatic fun eqGetAvailablePresets(): ByteArray =
            v3Packet(F_MUSIC_PROCESSING, C_EQ_GET_AVAILABLE_EQ_PRE_SETS, null)
    @JvmStatic fun eqGetSet(): ByteArray = v3Packet(F_MUSIC_PROCESSING, C_EQ_GET_EQ_SET, null)
    @JvmStatic fun eqSetSet(preset: Int): ByteArray =
            v3Packet(F_MUSIC_PROCESSING, C_EQ_SET_EQ_SET, byteArrayOf(preset.toByte()))
    @JvmStatic fun eqGetUserBandCount(): ByteArray =
            v3Packet(F_MUSIC_PROCESSING, C_EQ_GET_USER_SET_NUMBER_OF_BANDS, null)
    @JvmStatic fun eqGetUserConfig(): ByteArray =
            v3Packet(F_MUSIC_PROCESSING, C_EQ_GET_USER_SET_CONFIGURATION, null)

    /** 手势（GESTURE_CONFIGURATION） */
    @JvmStatic fun gestGetTouchpadCount(): ByteArray =
            v3Packet(F_GESTURE_CONFIGURATION, C_GEST_GET_NUMBER_OF_TOUCHPADS, null)
    @JvmStatic fun gestGetSupportedGestures(): ByteArray =
            v3Packet(F_GESTURE_CONFIGURATION, C_GEST_GET_SUPPORTED_GESTURES, null)
    @JvmStatic fun gestGetSupportedContexts(): ByteArray =
            v3Packet(F_GESTURE_CONFIGURATION, C_GEST_GET_SUPPORTED_CONTEXTS, null)
    @JvmStatic fun gestGetSupportedActions(): ByteArray =
            v3Packet(F_GESTURE_CONFIGURATION, C_GEST_GET_SUPPORTED_ACTIONS, null)
    @JvmStatic fun gestGetConfig(gesture: Int, context: Int): ByteArray =
            v3Packet(F_GESTURE_CONFIGURATION, C_GEST_GET_CONFIGURATION_FOR_GESTURE,
                    byteArrayOf(gesture.toByte(), context.toByte()))
    @JvmStatic fun gestResetDefault(): ByteArray =
            v3Packet(F_GESTURE_CONFIGURATION, C_GEST_RESET_CONFIGURATION_TO_DEFAULT, null)

    /** 空间音频 / 头部追踪 */
    @JvmStatic fun spatialGetState(): ByteArray = v3Packet(F_SPATIAL_AUDIO, C_SPATIAL_GET_SPATIAL_AUDIO_STATE, null)
    @JvmStatic fun spatialSetState(state: Int): ByteArray =
            v3Packet(F_SPATIAL_AUDIO, C_SPATIAL_SET_SPATIAL_AUDIO_STATE, byteArrayOf(state.toByte()))
    @JvmStatic fun spatialGetHeadTracking(): ByteArray =
            v3Packet(F_SPATIAL_AUDIO, C_SPATIAL_GET_HEAD_TRACKING_STATE, null)
    @JvmStatic fun spatialSetHeadTracking(state: Int): ByteArray =
            v3Packet(F_SPATIAL_AUDIO, C_SPATIAL_SET_HEAD_TRACKING_AUDIO_STATE, byteArrayOf(state.toByte()))

    /** 动态低音 / LED / 左右声道 / 关机 */
    @JvmStatic fun dybassGet(): ByteArray = v3Packet(F_DYBASS, C_DYBASS_GET_DYBASS_STATE, null)
    @JvmStatic fun dybassSet(state: Int): ByteArray =
            v3Packet(F_DYBASS, C_DYBASS_SET_DYBASS_STATE, byteArrayOf(state.toByte()))
    @JvmStatic fun ledGet(): ByteArray = v3Packet(F_LED, C_LED_GET_LED_STATE, null)
    @JvmStatic fun ledSet(state: Int): ByteArray =
            v3Packet(F_LED, C_LED_SET_LED_STATE, byteArrayOf(state.toByte()))
    /** DAC 增益（低/中/高 = 0/1/2） */
    @JvmStatic fun dacGainGet(): ByteArray = v3Packet(F_DAC_GAIN, C_DAC_GET_GAIN, null)
    @JvmStatic fun dacGainSet(level: Int): ByteArray =
            v3Packet(F_DAC_GAIN, C_DAC_SET_GAIN, byteArrayOf(level.toByte()))
    @JvmStatic fun lrChannelGet(): ByteArray = v3Packet(F_LR_CHANNEL, C_LR_GET_IF_LR_CHANNEL_REVERSED, null)
    @JvmStatic fun lrChannelSet(reversed: Int): ByteArray =
            v3Packet(F_LR_CHANNEL, C_LR_SET_IF_LR_CHANNEL_REVERSED, byteArrayOf(reversed.toByte()))
    @JvmStatic fun powerOff(): ByteArray = v3Packet(F_POWER_CONTROL, C_POWER_SET_PWR_OFF, null)

    /** 设备信息（BASIC） */
    @JvmStatic fun basicGetGaiaVersion(): ByteArray = v3Packet(F_BASIC, C_BASIC_GET_GAIA_VERSION, null)
    @JvmStatic fun basicGetSupportedFeatures(): ByteArray = v3Packet(F_BASIC, C_BASIC_GET_SUPPORTED_FEATURES, null)
    @JvmStatic fun basicGetSerialNumber(): ByteArray = v3Packet(F_BASIC, C_BASIC_GET_SERIAL_NUMBER, null)
    @JvmStatic fun basicGetVariant(): ByteArray = v3Packet(F_BASIC, C_BASIC_GET_VARIANT, null)
    @JvmStatic fun basicGetAppVersion(): ByteArray = v3Packet(F_BASIC, C_BASIC_GET_APPLICATION_VERSION, null)
    @JvmStatic fun basicGetEarbudColor(): ByteArray = v3Packet(F_BASIC, C_BASIC_GET_EARBUD_COLOR, null)
    @JvmStatic fun basicGetEarbudLang(): ByteArray = v3Packet(F_BASIC, C_BASIC_GET_EARBUD_LANG, null)
    @JvmStatic fun basicGetEarbudSnL(): ByteArray = v3Packet(F_BASIC, C_BASIC_GET_EARBUD_SN_L, null)
    @JvmStatic fun basicGetEarbudSnR(): ByteArray = v3Packet(F_BASIC, C_BASIC_GET_EARBUD_SN_R, null)
    @JvmStatic fun basicGetTwsStatus(): ByteArray = v3Packet(F_BASIC, C_BASIC_GET_TWS_CONNECTION_STATUS, null)
    @JvmStatic fun basicRegisterNotification(feature: Int): ByteArray =
            v3Packet(F_BASIC, C_BASIC_REGISTER_NOTIFICATION, byteArrayOf((feature and 0x7F).toByte()))

    /**
     * ONEBRINGTWO(20) 已连接设备信息（对照官方 `Lja1;` 帧结构）。
     * Payload: `[deviceNum: 1B][btAddr: 6B][name: UTF-8...]`
     */
    data class ConnectedPeer(
        val deviceNum: Int,
        val address: ByteArray,
        val name: String
    ) {
        init {
            require(address.size == 6) { "Bluetooth address must be 6 bytes, got ${address.size}" }
        }

        val isZeroAddress: Boolean
            get() = address.all { it == 0.toByte() }

        val isEmptySlot: Boolean
            get() = isZeroAddress && name.isBlank()

        fun macString(): String =
            address.joinToString(":") { "%02X".format(it.toInt() and 0xFF) }

        fun addressCopy(): ByteArray = address.copyOf()

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is ConnectedPeer) return false
            return deviceNum == other.deviceNum &&
                    address.contentEquals(other.address) &&
                    name == other.name
        }

        override fun hashCode(): Int {
            var result = deviceNum
            result = 31 * result + address.contentHashCode()
            result = 31 * result + name.hashCode()
            return result
        }
    }

    /** 双设备连接（ONEBRINGTWO = 20）构包与解析 */
    @JvmStatic fun onebringtwoGetState(): ByteArray = v3Packet(F_ONEBRINGTWO, C_OBT_GET_STATE, null)
    @JvmStatic fun onebringtwoSetState(state: Int): ByteArray =
            v3Packet(F_ONEBRINGTWO, C_OBT_SET_STATE, byteArrayOf(if (state != 0) 1 else 0))
    @JvmStatic fun onebringtwoSetState(enabled: Boolean): ByteArray =
            onebringtwoSetState(if (enabled) 1 else 0)
    @JvmStatic fun onebringtwoGetTimeout(): ByteArray = v3Packet(F_ONEBRINGTWO, C_OBT_GET_TIMEOUT, null)
    @JvmStatic fun onebringtwoSetTimeout(timeout: Int): ByteArray {
        require(timeout in 0..0xFF) { "ONEBRINGTWO timeout out of range: $timeout" }
        return v3Packet(F_ONEBRINGTWO, C_OBT_SET_TIMEOUT, byteArrayOf(timeout.toByte()))
    }
    @JvmStatic fun onebringtwoGetCurrentDevice(): ByteArray =
            v3Packet(F_ONEBRINGTWO, C_OBT_GET_CURRENT_DEVICE, null)
    @JvmStatic fun onebringtwoGetCurrentDeviceNext(): ByteArray =
            v3Packet(F_ONEBRINGTWO, C_OBT_GET_CURRENT_DEVICE_NEXT, null)
    @JvmStatic fun onebringtwoDisconnectDevice(btAddr: ByteArray): ByteArray {
        require(btAddr.size == 6) { "btAddr must be 6 bytes, got ${btAddr.size}" }
        return v3Packet(F_ONEBRINGTWO, C_OBT_DISCONNECT_DEVICE, btAddr.copyOf())
    }

    /** 蓝牙地址（BT_ADDRESS = 21） */
    @JvmStatic fun btAddressGet(): ByteArray = v3Packet(F_BT_ADDRESS, C_BT_ADDR_GET, null)
    @JvmStatic fun btAddressSet(address: ByteArray): ByteArray =
            v3Packet(F_BT_ADDRESS, C_BT_ADDR_SET, address.copyOf())

    /** 解析 ONEBRINGTWO 开关状态响应/通知：仅接受单字节 0/1，否则返回 -1。 */
    @JvmStatic
    fun parseOnebringtwoState(payload: ByteArray?): Int {
        val p = payload ?: return -1
        if (p.size != 1) return -1
        val state = p[0].toInt() and 0xFF
        return if (state in 0..1) state else -1
    }

    /** 解析 ONEBRINGTWO 断连超时响应/通知：仅接受单字节 0..255，否则返回 -1。 */
    @JvmStatic
    fun parseOnebringtwoTimeout(payload: ByteArray?): Int {
        val p = payload ?: return -1
        if (p.size != 1) return -1
        return p[0].toInt() and 0xFF
    }

    /**
     * 解析 ONEBRINGTWO 当前/另一台设备响应/通知（官方 `Lja1;`）。
     * Payload: `[deviceNum: 1B][btAddr: 6B][name: UTF-8...]`，不足 7 字节视为无效并返回 null。
     */
    @JvmStatic
    fun parseOnebringtwoPeer(payload: ByteArray?): ConnectedPeer? {
        val p = payload ?: return null
        if (p.size < 7) return null
        val deviceNum = p[0].toInt() and 0xFF
        val addr = p.copyOfRange(1, 7)
        val name = if (p.size > 7) {
            String(p.copyOfRange(7, p.size), Charsets.UTF_8).trim { it == '\u0000' || it <= ' ' }
        } else ""
        return ConnectedPeer(deviceNum, addr, name)
    }

    /** 通用单字节 0/1 状态解析，非法返回 -1。 */
    @JvmStatic
    fun parseBinaryState(payload: ByteArray?): Int {
        val p = payload ?: return -1
        if (p.size != 1) return -1
        val state = p[0].toInt() and 0xFF
        return if (state in 0..1) state else -1
    }

    /**
     * VOICE(14 / 0x0E) 提示音配置（官方 V3VoicePlugin 实机确认）。
     * - format=3 (V2): `[enabled(0/1)][volume(0..100)][index(0..255)]`
     * - format=2: `[enabled(0/1)][volume(0..100)]`
     * - format=1: `[enabled(0/1)]`
     */
    data class VoiceConf(
        val enabled: Boolean,
        val volume: Int = 0,
        val index: Int = 0,
        val format: Int = 3
    ) {
        val hasVolume: Boolean get() = format >= 2
        val hasIndex: Boolean get() = format >= 3
    }

    @JvmStatic fun voiceGetConf(): ByteArray = v3Packet(F_VOICE, C_VOICE_GET_CONF, null)

    @JvmStatic
    fun voiceSetConf(enabled: Boolean, volume: Int, index: Int): ByteArray {
        require(volume in 0..VOICE_VOLUME_MAX) { "VOICE volume out of range: $volume" }
        require(index in 0..0xFF) { "VOICE index out of range: $index" }
        return v3Packet(
            F_VOICE,
            C_VOICE_SET_CONF,
            byteArrayOf(if (enabled) 1 else 0, volume.toByte(), index.toByte())
        )
    }

    @JvmStatic
    fun voiceSetConf(conf: VoiceConf): ByteArray {
        val en = if (conf.enabled) 1.toByte() else 0.toByte()
        return when {
            conf.format >= 3 -> voiceSetConf(conf.enabled, conf.volume, conf.index)
            conf.format == 2 -> {
                require(conf.volume in 0..VOICE_VOLUME_MAX) { "VOICE volume out of range: ${conf.volume}" }
                v3Packet(F_VOICE, C_VOICE_SET_CONF, byteArrayOf(en, conf.volume.toByte()))
            }
            else -> v3Packet(F_VOICE, C_VOICE_SET_CONF, byteArrayOf(en))
        }
    }

    /**
     * 解析 VOICE(14) V2 GET 响应：`[enabled(0/1)][volume(0..100)][index(0..255)]`。
     * 官方 V3VoicePlugin(Lhg5;.B) 中 `size <= 2` 为旧版仅 `voiceIndex`，不含 enabled/volume，返回 null 避免误判。
     */
    @JvmStatic
    fun parseVoiceConf(payload: ByteArray?): VoiceConf? {
        val p = payload ?: return null
        if (p.size < 3) return null
        val enRaw = p[0].toInt() and 0xFF
        if (enRaw !in 0..1) return null
        val vol = p[1].toInt() and 0xFF
        if (vol !in 0..VOICE_VOLUME_MAX) return null
        return VoiceConf(enRaw == 1, vol, p[2].toInt() and 0xFF, format = 3)
    }

    /** 双麦降噪（DUAL_MIC_ENC = 35，官方 Laf5;） */
    @JvmStatic fun dualMicEncGetState(): ByteArray = v3Packet(F_DUAL_MIC_ENC, C_DMIC_GET_STATE, null)
    @JvmStatic fun dualMicEncSetState(state: Int): ByteArray =
            v3Packet(F_DUAL_MIC_ENC, C_DMIC_SET_STATE, byteArrayOf(if (state != 0) 1 else 0))
    @JvmStatic fun dualMicEncSetState(enabled: Boolean): ByteArray =
            dualMicEncSetState(if (enabled) 1 else 0)
    @JvmStatic fun parseDualMicEncState(payload: ByteArray?): Int = parseBinaryState(payload)

    /** 查找耳机（FIND_EARBUD = 34，官方 Lff5; + Lua1;.c: 0=左耳, 1=右耳, 2=双耳） */
    @JvmStatic fun findEarbudRing(arg: Int): ByteArray {
        require(arg in 0..0xFF) { "FIND_EARBUD ring arg out of range: $arg" }
        return v3Packet(F_FIND_EARBUD, C_FIND_RING, byteArrayOf(arg.toByte()))
    }
    @JvmStatic fun findEarbudStop(): ByteArray = v3Packet(F_FIND_EARBUD, C_FIND_STOP, null)

    /** 降噪 V3（ANC_V3 = 33，官方 Loe5;） */
    @JvmStatic fun anc3GetMode(): ByteArray = v3Packet(F_ANC_V3, C_ANC3_GET_CURRENT_MODE, null)
    @JvmStatic fun anc3SetMode(mode: Int): ByteArray {
        require(mode in 0..4) { "ANC_V3 mode out of range: $mode" }
        return v3Packet(F_ANC_V3, C_ANC3_SET_CURRENT_MODE, byteArrayOf(mode.toByte()))
    }
    @JvmStatic fun anc3GetAntiWind(): ByteArray = v3Packet(F_ANC_V3, C_ANC3_GET_ANTI_WIND, null)
    @JvmStatic fun anc3SetAntiWind(state: Int): ByteArray =
            v3Packet(F_ANC_V3, C_ANC3_SET_ANTI_WIND, byteArrayOf(if (state != 0) 1 else 0))
    @JvmStatic fun anc3SetAntiWind(enabled: Boolean): ByteArray =
            anc3SetAntiWind(if (enabled) 1 else 0)
    @JvmStatic fun anc3GetSwitchConf(): ByteArray = v3Packet(F_ANC_V3, C_ANC3_GET_SWITCH_CONF, null)
    @JvmStatic fun anc3SetSwitchConf(conf5: ByteArray): ByteArray {
        require(conf5.size == 5) { "ANC_V3 switch conf must be 5 bytes, got ${conf5.size}" }
        return v3Packet(F_ANC_V3, C_ANC3_SET_SWITCH_CONF, conf5.copyOf())
    }
    @JvmStatic
    fun parseAnc3Mode(payload: ByteArray?): Int {
        val p = payload ?: return -1
        if (p.size != 1) return -1
        val mode = p[0].toInt() and 0xFF
        return if (mode in 0..4) mode else -1
    }
    @JvmStatic fun parseAnc3AntiWindState(payload: ByteArray?): Int = parseBinaryState(payload)
    @JvmStatic
    fun parseSwitchConf5(payload: ByteArray?): ByteArray? {
        val p = payload ?: return null
        return if (p.size == 5) p.copyOf() else null
    }

    /**
     * ANC 按键设置 / 切换顺序（5 字节，核自官方 Lnd;.c / Ltd;.c / Lec;）：
     * `[STATE, ANC_ON, ANC_OFF, TP, ORDER]`
     * - `byte[0..3]` ∈ `{0=DISABLED, 1=ENABLED, 0xFF=UNSET}`
     * - `byte[4]` ∈ `{0..5, 0xFF=UNSET}`
     */
    data class AncSwitchConf(
        val state: Int,
        val ancOn: Int,
        val ancOff: Int,
        val tp: Int,
        val order: Int
    ) {
        fun normalized(): AncSwitchConf = AncSwitchConf(
            state = if (state == SWITCH_CONF_ENABLED) SWITCH_CONF_ENABLED else SWITCH_CONF_DISABLED,
            ancOn = if (ancOn == SWITCH_CONF_ENABLED) SWITCH_CONF_ENABLED else SWITCH_CONF_DISABLED,
            ancOff = if (ancOff == SWITCH_CONF_ENABLED) SWITCH_CONF_ENABLED else SWITCH_CONF_DISABLED,
            tp = if (tp == SWITCH_CONF_ENABLED) SWITCH_CONF_ENABLED else SWITCH_CONF_DISABLED,
            order = if (order in 0..5) order else SWITCH_ORDER_ON_OFF_TP
        )

        fun toBytes(): ByteArray = byteArrayOf(
            (state and 0xFF).toByte(),
            (ancOn and 0xFF).toByte(),
            (ancOff and 0xFF).toByte(),
            (tp and 0xFF).toByte(),
            (order and 0xFF).toByte()
        )
    }

    @JvmStatic
    fun parseAncSwitchConf(payload: ByteArray?): AncSwitchConf? {
        val p = payload ?: return null
        if (p.size != 5) return null
        val s = p[0].toInt() and 0xFF
        val on = p[1].toInt() and 0xFF
        val off = p[2].toInt() and 0xFF
        val tp = p[3].toInt() and 0xFF
        val order = p[4].toInt() and 0xFF
        val validFlag = { v: Int -> v == SWITCH_CONF_DISABLED || v == SWITCH_CONF_ENABLED || v == SWITCH_CONF_UNSET }
        if (!validFlag(s) || !validFlag(on) || !validFlag(off) || !validFlag(tp)) return null
        if (order !in 0..5 && order != SWITCH_CONF_UNSET) return null
        return AncSwitchConf(s, on, off, tp, order)
    }

    @JvmStatic
    fun ancSwitchConfGetPacket(feature: Int): ByteArray =
        v3Packet(feature, C_ANC2_GET_CURRENT_ANC_SWITCH_CONF, null)

    @JvmStatic
    fun ancSwitchConfSetPacket(feature: Int, conf: AncSwitchConf): ByteArray {
        val bytes = conf.toBytes()
        require(parseAncSwitchConf(bytes) != null) { "Invalid ANC switch conf: ${bytes.contentToString()}" }
        return v3Packet(feature, C_ANC2_SET_ANC_SWITCH_CONF, bytes)
    }

    /** 解码 TOUCHV2(5B)/TOUCHV3(7B)/TOUCHV4(5B) 手势配置（每字节高 4-bit=左耳，低 4-bit=右耳）。 */
    @JvmStatic
    fun decodeTouchNibbleActions(payload: ByteArray?, byteCount: Int): IntArray? {
        val p = payload ?: return null
        if (p.size < byteCount) return null
        val out = IntArray(byteCount * 2)
        for (i in 0 until byteCount) {
            val b = p[i].toInt() and 0xFF
            out[i * 2] = (b shr 4) and 0x0F
            out[i * 2 + 1] = b and 0x0F
        }
        return out
    }

    /** 编码 TOUCHV2(10 项->5B)/TOUCHV3(14 项->7B) 手势配置（保留 0..15 全部半字节值）。 */
    @JvmStatic
    fun encodeTouchNibbleActions(actions: IntArray, byteCount: Int): ByteArray {
        require(actions.size == byteCount * 2) {
            "Touch actions must have ${byteCount * 2} items, got ${actions.size}"
        }
        val out = ByteArray(byteCount)
        for (i in 0 until byteCount) {
            val hi = actions[i * 2]
            val lo = actions[i * 2 + 1]
            require(hi in 0..0x0F && lo in 0..0x0F) {
                "Touch action out of nibble range 0..15 at pair $i: ($hi, $lo)"
            }
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    /** 触控 V2（TOUCHV2 = 22，官方 Lag5; + Lr15; + Lxi4;） */
    @JvmStatic fun touch2GetDefaultAction(): ByteArray = v3Packet(F_TOUCHV2, C_TOUCH2_GET_DEFAULT_ACTION, null)
    @JvmStatic fun touch2GetCurrentAction(): ByteArray = v3Packet(F_TOUCHV2, C_TOUCH2_GET_CURRENT_ACTION, null)
    @JvmStatic fun touch2SetCurrentAction(actions10: IntArray): ByteArray =
            v3Packet(F_TOUCHV2, C_TOUCH2_SET_CURRENT_ACTION, encodeTouchNibbleActions(actions10, 5))

    /** 触控 V3（TOUCHV3 = 26，官方 Lcg5; + Ls15; + Lrc2;） */
    @JvmStatic fun touch3GetDefaultAction(): ByteArray = v3Packet(F_TOUCHV3, C_TOUCH3_GET_DEFAULT_ACTION, null)
    @JvmStatic fun touch3GetCurrentAction(): ByteArray = v3Packet(F_TOUCHV3, C_TOUCH3_GET_CURRENT_ACTION, null)
    @JvmStatic fun touch3SetCurrentAction(actions14: IntArray): ByteArray =
            v3Packet(F_TOUCHV3, C_TOUCH3_SET_CURRENT_ACTION, encodeTouchNibbleActions(actions14, 7))

    /** 触控 V4（TOUCHV4 = 31，官方 Leg5; + Lr15;） */
    @JvmStatic fun touch4GetKnockState(): ByteArray = v3Packet(F_TOUCHV4, C_TOUCH4_GET_KNOCK_STATE, null)
    @JvmStatic fun touch4SetKnockState(state: Int): ByteArray =
            v3Packet(F_TOUCHV4, C_TOUCH4_SET_KNOCK_STATE, byteArrayOf(if (state != 0) 1 else 0))
    @JvmStatic fun touch4SetKnockState(enabled: Boolean): ByteArray =
            touch4SetKnockState(if (enabled) 1 else 0)
    @JvmStatic fun touch4GetDefaultAction(): ByteArray = v3Packet(F_TOUCHV4, C_TOUCH4_DEFAULT_ACTION, null)
    @JvmStatic fun touch4SetDefaultAction(actions10: IntArray): ByteArray =
            v3Packet(F_TOUCHV4, C_TOUCH4_DEFAULT_ACTION, encodeTouch4Actions(actions10))
    @JvmStatic fun touch4GetCurrentAction(): ByteArray = v3Packet(F_TOUCHV4, C_TOUCH4_GET_CURRENT_ACTION, null)
    @JvmStatic fun touch4SetCurrentAction(actions10: IntArray): ByteArray =
            v3Packet(F_TOUCHV4, C_TOUCH4_SET_CURRENT_ACTION, encodeTouch4Actions(actions10))
    @JvmStatic fun parseTouch4KnockState(payload: ByteArray?): Int = parseBinaryState(payload)

    /** 解码 Lr15; 5 字节手势配置为 10 个 action（每个 4-bit nibble，合法范围 0..7）。 */
    @JvmStatic
    fun decodeTouch4Actions(payload: ByteArray?): IntArray? {
        val p = payload ?: return null
        if (p.size != 5) return null
        val out = IntArray(10)
        for (i in 0 until 5) {
            val b = p[i].toInt() and 0xFF
            val hi = (b shr 4) and 0x0F
            val lo = b and 0x0F
            if (hi !in 0..7 || lo !in 0..7) return null
            out[i * 2] = hi
            out[i * 2 + 1] = lo
        }
        return out
    }

    /** 编码 10 个 action（0..7）为 Lr15; 5 字节 payload（高 4-bit 在前）。 */
    @JvmStatic
    fun encodeTouch4Actions(actions: IntArray): ByteArray {
        require(actions.size == 10) { "TOUCHV4 actions must have 10 items, got ${actions.size}" }
        val out = ByteArray(5)
        for (i in 0 until 5) {
            val hi = actions[i * 2]
            val lo = actions[i * 2 + 1]
            require(hi in 0..7 && lo in 0..7) { "TOUCHV4 action out of range 0..7 at pair $i: ($hi, $lo)" }
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    // ============================================================
    // 14. 能力探测与 ANC 路径选择（alpha2.14：跨型号自适应）
    //     GET_SUPPORTED_FEATURES 响应 = 32-bit word 序列（BE），
    //     word i 覆盖 feature 32*i .. 32*i+31，bit(feature) = feature % 32
    // ============================================================
    const val ANC_PATH_AUDIO_CURATION = 8   // feature F_AUDIO_CURATION（GA2 现行路径）
    const val ANC_PATH_ANC_V1 = 2           // feature F_ANC
    const val ANC_PATH_ANC_V2 = 32          // feature F_ANC_V2
    const val ANC_PATH_ANC_V3 = 33          // feature F_ANC_V3
    const val ANC_PATH_UNKNOWN = -1

    /**
     * 解析 GET_SUPPORTED_FEATURES 响应 -> 支持的 feature id 集合。
     *
     * 3.0.3（issue #4）：真机实测存在**两种封装**，都要认。
     *
     * 1. **特征对列表**（官方 GAIA SDK 的格式）—— 反编译官方 Moondrop App 内
     *    `com.qualcomm.qti.gaiaclient.core.gaia.qtil.data.GetSupportedFeaturesData`：
     *    `byte0 = hasMoreData(0/1)`，其后每 2 字节一组 `featureId | version`。
     *    布丁（PUDDING）即此格式，23 字节：
     *    `00 | 00 02 | 01 01 | 05 01 | 0D 01 | 0E 01 | 0F 01 | 10 01 | 13 01 | 14 01 | 16 01 | 20 01`
     *    -> feature = 0x00(BASIC) 0x01 0x05 0x0D(BATTERY) 0x0E 0x0F(DAC) 0x10 0x13(LED) 0x14 0x16 0x20(ANC_V2)
     *    （与 PuddingPods 文档、本仓库布丁档案三项全部吻合：有电量/增益/LED、无空间音频、ANC 走 V2）
     * 2. **32 位位图**（旧实现唯一假设的格式，长度恒为 4 的倍数）。
     *
     * 判别只看长度奇偶：对列表恒为奇数长度，位图恒为偶数长度，不会歧义。
     * 位图那条分支保持原样，GA2 等老固件的既有行为不受影响。
     */
    @JvmStatic
    fun parseSupportedFeatures(payload: ByteArray?): Set<Int> {
        val p = payload ?: return emptySet()
        if (isFeaturePairList(p)) {
            val features = HashSet<Int>()
            var i = 1
            while (i + 1 < p.size) {
                features.add(p[i].toInt() and 0xFF)
                i += 2
            }
            return features
        }
        val features = HashSet<Int>()
        var wordIdx = 0
        var i = 0
        while (i + 3 < p.size) {
            val word = ((p[i].toInt() and 0xFF) shl 24) or
                    ((p[i + 1].toInt() and 0xFF) shl 16) or
                    ((p[i + 2].toInt() and 0xFF) shl 8) or
                    (p[i + 3].toInt() and 0xFF)
            for (bit in 0 until 32) {
                if (word and (1 shl bit) != 0) features.add(wordIdx * 32 + bit)
            }
            wordIdx++
            i += 4
        }
        return features
    }

    /**
     * 该 payload 是否为官方「特征对列表」格式（byte0 = hasMoreData，其后 featureId/version 成对）。
     *
     * 判别依据（实测 + 官方 SDK 解析器结构）：长度奇数 —— 1 + 2n 恒为奇数；
     * 且首字节是 0/1（hasMoreData 只有这两个取值）。位图格式长度恒为 4 的倍数，
     * 二者不会同时成立，因此这个判别无歧义。
     */
    @JvmStatic
    fun isFeaturePairList(payload: ByteArray?): Boolean {
        val p = payload ?: return false
        if (p.size == 1) return (p[0].toInt() and 0xFF) == 0
        if (p.size < 3 || p.size % 2 != 1 || (p[0].toInt() and 0xFF) > 1) return false
        var i = 1
        while (i + 1 < p.size) {
            val featureId = p[i].toInt() and 0xFF
            val version = p[i + 1].toInt() and 0xFF
            if (featureId > 0x7F || version < 1) return false
            i += 2
        }
        return true
    }

    /** 能力位图是否被截断（位图长度非 4 的倍数，末尾 feature word 会丢失）。
     *  3.0.3: 对列表格式长度天然为奇数，不适用此判定，直接返回 false。 */
    @JvmStatic
    fun isFeaturePayloadTruncated(payload: ByteArray?): Boolean {
        val p = payload ?: return false
        if (isFeaturePairList(p)) return false
        return p.size % 4 != 0
    }

    // ── Codec 设置（feature 0x10，反编译官方 V3CodecPlugin$COMMANDS：GET=1/2/5, SET=3/4/6）──
    const val F_CODEC = F_CODEC_TYPE
    const val CODEC_LC3 = C_CODEC_SET_LC3_STATE
    const val CODEC_LDAC = C_CODEC_SET_LDAC_STATE
    const val CODEC_LHDC = C_CODEC_SET_LHDC_STATE

    /** Map a codec identifier (or its GET/SET command) to the V3CodecPlugin GET command ID. */
    @JvmStatic
    fun codecGetCommand(codec: Int): Int = when (codec) {
        CODEC_LC3, C_CODEC_GET_LC3_STATE -> C_CODEC_GET_LC3_STATE
        CODEC_LDAC, C_CODEC_GET_LDAC_STATE -> C_CODEC_GET_LDAC_STATE
        CODEC_LHDC, C_CODEC_GET_LHDC_STATE -> C_CODEC_GET_LHDC_STATE
        else -> -1
    }

    /** Map a codec identifier (or its GET/SET command) to the V3CodecPlugin SET command ID. */
    @JvmStatic
    fun codecSetCommand(codec: Int): Int = when (codec) {
        CODEC_LC3, C_CODEC_GET_LC3_STATE -> C_CODEC_SET_LC3_STATE
        CODEC_LDAC, C_CODEC_GET_LDAC_STATE -> C_CODEC_SET_LDAC_STATE
        CODEC_LHDC, C_CODEC_GET_LHDC_STATE -> C_CODEC_SET_LHDC_STATE
        else -> -1
    }

    /** 设置某个 codec 开关：SET 命令（3=LC3 / 4=LDAC / 6=LHDC），载荷单字节 1=开 0=关。 */
    @JvmStatic
    fun codecSet(codec: Int, on: Boolean): ByteArray {
        val cmd = codecSetCommand(codec)
        require(cmd >= 0) { "Unknown codec: $codec" }
        return v3Packet(F_CODEC, cmd, byteArrayOf(if (on) 1 else 0))
    }

    /** 读某个 codec 当前状态：GET 命令（1=LC3 / 2=LDAC / 5=LHDC），无载荷。 */
    @JvmStatic
    fun codecGet(codec: Int): ByteArray {
        val cmd = codecGetCommand(codec)
        require(cmd >= 0) { "Unknown codec: $codec" }
        return v3Packet(F_CODEC, cmd, null)
    }

    /** 由能力集合推导 ANC 路径（优先级：AudioCuration > ANC V3 > ANC V2 > ANC V1 > 未知） */
    @JvmStatic
    fun ancPathFrom(features: Set<Int>): Int = when {
        F_AUDIO_CURATION in features -> ANC_PATH_AUDIO_CURATION
        F_ANC_V3 in features -> ANC_PATH_ANC_V3
        F_ANC_V2 in features -> ANC_PATH_ANC_V2
        F_ANC in features -> ANC_PATH_ANC_V1
        else -> ANC_PATH_UNKNOWN
    }

    /** 设备模式 -> UI 模式（0关 1降噪 2透传 3抗风；按 ANC 路径区分语义）。
     *  alpha2.26.2: AudioCuration 官方编码为 1-based（1=关/2=降噪/3=透传/4=抗风），
     *  不再硬编码恒等映射；custom 为用户自定义映射（index=UI模式，value=设备码）。 */
    @JvmStatic
    fun ancUiFromDev(path: Int, dev: Int, custom: IntArray? = null, getMap: IntArray? = null): Int = when (path) {
        ANC_PATH_ANC_V3 -> if (dev in 0..4) dev else -1
        // 3.0.3: ANC_V2 也可由型号档案给出 dev -> UI（布丁 1=自适应 / 4=基础降噪，非恒等）；
        // 无档案时保持恒等（官方 AncV2Handler 0-5 直传），旧行为不变。
        ANC_PATH_ANC_V2 -> if (getMap != null) {
            if (dev in getMap.indices) getMap[dev] else -1
        } else if (dev in 0..5) dev else -1
        ANC_PATH_ANC_V1 -> if (dev == 0) 0 else 1
        ANC_PATH_AUDIO_CURATION -> {
            // alpha2.26.9: 型号档案可提供独立的 GET 映射（如 GA2 固件读回 0=关/1=降/2=透传/3=抗风，0-based 直传）
            if (getMap != null) {
                if (dev in getMap.indices) getMap[dev] else -1
            } else {
                val map = custom ?: DEFAULT_ANC_MAP
                map.indexOf(dev)
            }
        }
        else -> -1 // ANC_PATH_UNKNOWN：无ANC
    }

    /** UI 模式 -> 设备模式（负数 = 该路径不支持此 UI 模式）。
     *  @param custom AudioCuration 路径的 4 档映射（null 用官方默认）
     *  @param v2Map  ANC_V2 路径的型号档案映射（UI -> dev，-1 = 不支持该档；null = 恒等映射） */
    @JvmStatic
    fun ancDevFromUi(path: Int, ui: Int, custom: IntArray? = null, v2Map: IntArray? = null): Int = when (path) {
        ANC_PATH_ANC_V3 -> if (ui in 0..4) ui else -1
        ANC_PATH_ANC_V2 -> if (v2Map != null) {         // 3.0.3: 型号档案优先（布丁 降噪=4 / 自适应=1）
            if (ui in v2Map.indices) v2Map[ui] else -1
        } else if (ui in 0..5) ui else -1               // 无档案：恒等映射；超范围返回 -1（禁止发送）
        ANC_PATH_ANC_V1 -> if (ui == 0) 0 else 1
        ANC_PATH_AUDIO_CURATION -> {
            val map = custom ?: DEFAULT_ANC_MAP
            if (ui in 0..3) map[ui] else -1
        }
        else -> -1 // ANC_PATH_UNKNOWN：能力未就绪/无ANC，禁止发送
    }

    /** alpha2.26.9: AudioCuration 名义默认映射（1=关/2=降噪/3=透传/4=抗风），仅作回退。
     *  实际生效映射由 AncProfileLib 按设备名解析——如梦回二/Golden Ages 2 实测 1=关/2=降/3=抗风/4=透传。
     *  用户自定义（SP anc_map_custom=1）优先级最高。仅 GAIA 路径使用，9ECA 蓝讯系不参与。 */
    private val DEFAULT_ANC_MAP = AncProfileLib.DEFAULT_MAP
}
