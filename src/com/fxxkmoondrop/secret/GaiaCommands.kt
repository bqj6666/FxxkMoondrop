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
    const val F_TOUCHV4 = 31         // 触控 V4 (QTILFeature.TOUCHV4)
    const val F_ANC_V2 = 32          // ANC V2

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

    // ANC 开关配置字段（官方 AncV2Handler / V3AudioCurationPlugin SWITCH_CONF payload 顺序）
    @JvmField
    val ANC2_SWITCH_CONF_FIELDS = arrayOf("STATE", "ANC_ON", "ANC_OFF", "TP", "ORDER")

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
    // 13. Moondrop 私有 BleSourceSwitch 协议（9ECAxxxx，2.25.0c）
    //     帧: [0xA5][0x01][msgId][payloadLen][payload<=255]
    //     全部编解码委托给 BleSourceProtocol，避免重复实现漂移。
    // ============================================================
    const val SRC_SERVICE = "9eca0000-7f3a-4f32-9a38-a91b2c6e0100"
    const val SRC_COMMAND = "9eca0001-7f3a-4f32-9a38-a91b2c6e0100"
    const val SRC_NOTIFICATION = "9eca0003-7f3a-4f32-9a38-a91b2c6e0100"
    const val SRC_CCCD = "00002902-0000-1000-8000-00805f9b34fb"

    // 音源（BleSourceSwitchFrames.SourceId）
    const val SRC_ID_BLUETOOTH = BleSourceProtocol.SRC_BLUETOOTH
    const val SRC_ID_USB_AUDIO = BleSourceProtocol.SRC_USB_AUDIO
    const val SRC_ID_WIRELESS_2_4G = BleSourceProtocol.SRC_WIRELESS_2_4G
    const val SRC_ID_AUX_LINE_IN = BleSourceProtocol.SRC_AUX_LINE_IN
    const val SRC_ID_OPTICAL_SPDIF = BleSourceProtocol.SRC_OPTICAL_SPDIF
    const val SRC_ID_COAXIAL = BleSourceProtocol.SRC_COAXIAL
    const val SRC_ID_HDMI_ARC = BleSourceProtocol.SRC_HDMI_ARC
    const val SRC_ID_LOCAL_PLAYER = BleSourceProtocol.SRC_LOCAL_PLAYER
    const val SRC_ID_AUTO_SELECT = BleSourceProtocol.SRC_AUTO_SELECT
    const val SRC_ID_NO_SIGNAL = BleSourceProtocol.SRC_NO_SIGNAL
    const val SRC_ID_UNKNOWN = BleSourceProtocol.SRC_UNKNOWN_INVALID

    // 命令（BleSourceCommand，2.25.0c）
    const val SRC_CMD_GET_FW_VERSION = BleSourceProtocol.CMD_GET_FW_VERSION
    const val SRC_CMD_GET_AUDIO_SOURCE = BleSourceProtocol.CMD_GET_AUDIO_SOURCE
    const val SRC_CMD_SET_AUDIO_SOURCE = BleSourceProtocol.CMD_SET_AUDIO_SOURCE
    const val SRC_CMD_GET_CAPABILITY = BleSourceProtocol.CMD_GET_CAPABILITY
    const val SRC_CMD_SET_POWER_OFF = BleSourceProtocol.CMD_SET_POWER_OFF
    const val SRC_CMD_GET_DEVICE_VOLUME = BleSourceProtocol.CMD_GET_DEVICE_VOLUME
    const val SRC_CMD_SET_DEVICE_VOLUME = BleSourceProtocol.CMD_SET_DEVICE_VOLUME
    const val SRC_CMD_GET_PRESET_EQ = BleSourceProtocol.CMD_GET_PRESET_EQ
    const val SRC_CMD_SET_PRESET_EQ = BleSourceProtocol.CMD_SET_PRESET_EQ
    const val SRC_CMD_GET_PEQ_CONFIG = BleSourceProtocol.CMD_GET_PEQ_CONFIG
    const val SRC_CMD_SET_PEQ_PREGAIN = BleSourceProtocol.CMD_SET_PEQ_PREGAIN
    const val SRC_CMD_GET_PEQ_POINT = BleSourceProtocol.CMD_GET_PEQ_POINT
    const val SRC_CMD_SET_PEQ_POINT = BleSourceProtocol.CMD_SET_PEQ_POINT
    const val SRC_CMD_COMMIT_PEQ = BleSourceProtocol.CMD_COMMIT_PEQ
    const val SRC_CMD_GET_MIC_GAIN = BleSourceProtocol.CMD_GET_MIC_GAIN
    const val SRC_CMD_SET_MIC_GAIN = BleSourceProtocol.CMD_SET_MIC_GAIN
    const val SRC_CMD_GET_EARBUD_COLOR = BleSourceProtocol.CMD_GET_EARBUD_COLOR
    const val SRC_CMD_GET_EARBUD_LANGUAGE = BleSourceProtocol.CMD_GET_EARBUD_LANGUAGE
    const val SRC_CMD_GET_EARBUD_SN_LEFT = BleSourceProtocol.CMD_GET_EARBUD_SN_LEFT
    const val SRC_CMD_GET_EARBUD_SN_RIGHT = BleSourceProtocol.CMD_GET_EARBUD_SN_RIGHT

    // 通知 ID（BleSourceNotificationId，2.25.0c）
    const val SRC_NOTIF_PRESET_EQ_CHANGED = BleSourceProtocol.NOTIF_PRESET_EQ_CHANGED
    const val SRC_NOTIF_PEQ_COMMITTED = BleSourceProtocol.NOTIF_PEQ_COMMITTED
    const val SRC_NOTIF_MIC_GAIN_CHANGED = BleSourceProtocol.NOTIF_MIC_GAIN_CHANGED

    /** 构造 2.25.0c 私有协议命令帧 */
    @JvmStatic
    fun srcCommand(cmd: Int, payload: ByteArray?): ByteArray = BleSourceProtocol.buildCommand(cmd, payload)

    /** 查询固件版本 */
    @JvmStatic fun srcGetFirmwareVersion(): ByteArray = BleSourceProtocol.cmdGetFirmwareVersion()

    /** 查询当前音源 */
    @JvmStatic fun srcGetAudioSource(): ByteArray = BleSourceProtocol.cmdGetAudioSource()

    /** 切换音源（1 字节 sourceId） */
    @JvmStatic fun srcSetAudioSource(sourceId: Int): ByteArray = BleSourceProtocol.cmdSetAudioSource(sourceId)

    /** 查询支持的音源列表 */
    @JvmStatic fun srcGetCapability(): ByteArray = BleSourceProtocol.cmdGetCapability()

    /** 关机 */
    @JvmStatic fun srcPowerOff(): ByteArray = BleSourceProtocol.cmdPowerOff()

    /** 查询设备音量 */
    @JvmStatic fun srcGetDeviceVolume(): ByteArray = BleSourceProtocol.cmdGetDeviceVolume()

    /** 设置设备音量（1 字节 volume 0..255） */
    @JvmStatic fun srcSetDeviceVolume(volume: Int): ByteArray = BleSourceProtocol.cmdSetDeviceVolume(volume)

    /** 查询预设 EQ */
    @JvmStatic fun srcGetPresetEq(): ByteArray = BleSourceProtocol.cmdGetPresetEq()

    /** 设置预设 EQ（presetIndex 0..7） */
    @JvmStatic fun srcSetPresetEq(presetIndex: Int): ByteArray = BleSourceProtocol.cmdSetPresetEq(presetIndex)

    /** 查询 PEQ 配置 */
    @JvmStatic fun srcGetPeqConfig(): ByteArray = BleSourceProtocol.cmdGetPeqConfig()

    /** 设置 PEQ 前置增益（单位 0.01 dB，i16le） */
    @JvmStatic fun srcSetPeqPregain(pregain: Int): ByteArray = BleSourceProtocol.cmdSetPeqPregain(pregain)

    /** 查询 PEQ 点 */
    @JvmStatic fun srcGetPeqPoint(point: Int): ByteArray = BleSourceProtocol.cmdGetPeqPoint(point)

    /** 设置 PEQ 点（index, freqHz u16le, gainRaw i16le, qRaw u16le, filterId） */
    @JvmStatic fun srcSetPeqPoint(index: Int, freq: Int, gain: Int, q: Int, filterType: Int): ByteArray =
            BleSourceProtocol.cmdSetPeqPoint(index, freq, gain, q, filterType)

    /** 提交 PEQ（action 0..2, revision u16le） */
    @JvmStatic fun srcCommitPeq(action: Int, revision: Int): ByteArray =
            BleSourceProtocol.cmdCommitPeq(action, revision)

    /** 查询麦克风增益 */
    @JvmStatic fun srcGetMicGain(): ByteArray = BleSourceProtocol.cmdGetMicGain()

    /** 设置麦克风增益（单位 0.1 dB，i16le） */
    @JvmStatic fun srcSetMicGain(gain: Int): ByteArray = BleSourceProtocol.cmdSetMicGain(gain)

    /** 查询耳机颜色/语言/SN */
    @JvmStatic fun srcGetEarbudColor(): ByteArray = BleSourceProtocol.cmdGetEarbudColor()
    @JvmStatic fun srcGetEarbudLanguage(): ByteArray = BleSourceProtocol.cmdGetEarbudLanguage()
    @JvmStatic fun srcGetEarbudSnLeft(offset: Int = 0): ByteArray = BleSourceProtocol.cmdGetEarbudSnLeft(offset)
    @JvmStatic fun srcGetEarbudSnRight(offset: Int = 0): ByteArray = BleSourceProtocol.cmdGetEarbudSnRight(offset)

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
    /** 关机命令：官方 V3PowerControlPlugin.sendPacket(1, new byte[]{(byte) cmd}) 发送 1 字节载荷。 */
    @JvmStatic @JvmOverloads fun powerOff(cmd: Int = 1): ByteArray =
            v3Packet(F_POWER_CONTROL, C_POWER_SET_PWR_OFF, byteArrayOf(cmd.toByte()))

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

    // ============================================================
    // 14. 能力探测与 ANC 路径选择（alpha2.14：跨型号自适应）
    //     GET_SUPPORTED_FEATURES 响应 = 32-bit word 序列（BE），
    //     word i 覆盖 feature 32*i .. 32*i+31，bit(feature) = feature % 32
    // ============================================================
    const val ANC_PATH_AUDIO_CURATION = 8   // feature F_AUDIO_CURATION（GA2 现行路径）
    const val ANC_PATH_ANC_V1 = 2           // feature F_ANC
    const val ANC_PATH_ANC_V2 = 32          // feature F_ANC_V2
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
        return p.isNotEmpty() && p.size % 2 == 1 && (p[0].toInt() and 0xFF) <= 1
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

    /** 由能力集合推导 ANC 路径（优先级：AudioCuration > ANC V2 > ANC V1 > 未知） */
    @JvmStatic
    fun ancPathFrom(features: Set<Int>): Int = when {
        F_AUDIO_CURATION in features -> ANC_PATH_AUDIO_CURATION
        F_ANC_V2 in features -> ANC_PATH_ANC_V2
        F_ANC in features -> ANC_PATH_ANC_V1
        else -> ANC_PATH_UNKNOWN
    }

    /** 设备模式 -> UI 模式（0关 1降噪 2透传 3抗风；按 ANC 路径区分语义）。
     *  alpha2.26.2: AudioCuration 官方编码为 1-based（1=关/2=降噪/3=透传/4=抗风），
     *  不再硬编码恒等映射；custom 为用户自定义映射（index=UI模式，value=设备码）。 */
    @JvmStatic
    fun ancUiFromDev(path: Int, dev: Int, custom: IntArray? = null, getMap: IntArray? = null): Int = when (path) {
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
